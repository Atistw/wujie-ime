import Foundation

/// The bytes of one user-imported Liu `.cin` code table (1...4 MiB, `SHANJIE_LIU_TABLE_MAX_BYTES`).
///
/// R2: user data. Deliberately not an `Error` and not `CustomStringConvertible` or `CustomDebugStringConvertible`.
public struct LiuTableData: Sendable, Equatable {
    let bytes: [UInt8]
    public init(_ bytes: [UInt8]) { self.bytes = bytes }
}

/// Where the Liu mode switch and imported table display name are kept: keys `liuMode` (`Bool`) and `liuTableName` (sanitized basename, never a path).
@MainActor
public protocol LiuStore: AnyObject {
    var liuMode: Bool? { get set }
    var liuTableName: String? { get set }
}

/// In-memory LiuStore for tests.
@MainActor
public final class MemoryLiuStore: LiuStore {
    public var liuMode: Bool?
    public var liuTableName: String?
    public init(liuMode: Bool? = nil, tableName: String? = nil) {
        self.liuMode = liuMode
        self.liuTableName = tableName
    }
}

/// Where the imported `liu.cin` file is kept. `load` fails closed on missing or invalid files; `save` is atomic.
@MainActor
public protocol LiuFileStore: AnyObject {
    func load() -> LiuTableData?
    func save(_ data: LiuTableData) -> Bool
    func delete() -> Bool
}

/// In-memory LiuFileStore for tests.
@MainActor
public final class MemoryLiuFileStore: LiuFileStore {
    public var stored: LiuTableData?
    public var failSave = false
    public init(_ stored: LiuTableData? = nil) { self.stored = stored }
    public func load() -> LiuTableData? { stored }
    public func save(_ data: LiuTableData) -> Bool {
        guard !failSave else { return false }
        stored = data
        return true
    }
    public func delete() -> Bool {
        stored = nil
        return true
    }
}

/// The imported Liu `.cin` file in the container, `<directory>/liu.cin` (`Shell.liuTablesURL()`):
/// accessed through a `O_NOFOLLOW` directory descriptor owned by this user, with 0700 dir and 0600 atomic write.
@MainActor
public final class DiskLiuFileStore: LiuFileStore {
    static let fileName = "liu.cin"
    static let tempName = "liu.cin.tmp"
    private let directory: URL

    public init(directory: URL) { self.directory = directory }

    private func openDirectory(create: Bool) -> Int32? {
        directory.withUnsafeFileSystemRepresentation { path -> Int32? in
            guard let path else { return nil }
            if create, mkdir(path, 0o700) != 0, errno != EEXIST { return nil }
            let fd = open(path, O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC)
            guard fd >= 0 else { return nil }
            var st = stat()
            guard fstat(fd, &st) == 0, st.st_mode & S_IFMT == S_IFDIR, st.st_uid == geteuid() else {
                close(fd)
                return nil
            }
            return fd
        }
    }

    public func load() -> LiuTableData? {
        guard let dir = openDirectory(create: false) else { return nil }
        defer { close(dir) }
        let fd = openat(dir, Self.fileName, O_RDONLY | O_NOFOLLOW | O_NONBLOCK | O_CLOEXEC)
        guard fd >= 0 else { return nil }
        defer { close(fd) }
        var st = stat()
        guard fstat(fd, &st) == 0, st.st_mode & S_IFMT == S_IFREG, st.st_uid == geteuid(),
              (1...Int64(CoreEngine.liuTableMaxBytes)).contains(Int64(st.st_size)) else { return nil }
        guard case .ok(let data) = LiuImporter.readBounded(fd) else { return nil }
        return data
    }

    public func save(_ data: LiuTableData) -> Bool {
        guard (1...CoreEngine.liuTableMaxBytes).contains(data.bytes.count), let dir = openDirectory(create: true) else { return false }
        defer { close(dir) }
        var st = stat()
        guard fstat(dir, &st) == 0 else { return false }
        if st.st_mode & 0o077 != 0, fchmod(dir, 0o700) != 0 { return false }
        if unlinkat(dir, Self.tempName, 0) != 0, errno != ENOENT { return false }
        let fd = openat(dir, Self.tempName, O_WRONLY | O_CREAT | O_EXCL | O_NOFOLLOW | O_CLOEXEC, 0o600)
        guard fd >= 0 else { return false }
        var ok = fchmod(fd, 0o600) == 0 && Self.writeAll(fd, data.bytes)
            && (fcntl(fd, F_BARRIERFSYNC) == 0 || fcntl(fd, F_FULLFSYNC) == 0)
        ok = close(fd) == 0 && ok
        ok = ok && renameat(dir, Self.tempName, dir, Self.fileName) == 0
        if !ok { unlinkat(dir, Self.tempName, 0) }
        return ok
    }

    public func delete() -> Bool {
        guard let dir = openDirectory(create: false) else {
            return directory.withUnsafeFileSystemRepresentation { p in p.map { var st = stat(); return lstat($0, &st) != 0 && errno == ENOENT } ?? false }
        }
        defer { close(dir) }
        var ok = true
        for name in [Self.fileName, Self.tempName] where unlinkat(dir, name, 0) != 0 && errno != ENOENT { ok = false }
        return ok
    }

    private static func writeAll(_ fd: Int32, _ bytes: [UInt8]) -> Bool {
        bytes.withUnsafeBytes { buf -> Bool in
            var off = 0
            while off < buf.count {
                let n = write(fd, buf.baseAddress! + off, buf.count - off)
                if n < 0 {
                    if errno == EINTR { continue }
                    return false
                }
                if n == 0 { return false }
                off += n
            }
            return true
        }
    }
}

/// Why a Liu `.cin` import was refused. No path, name, length or system error is kept (R2).
public enum LiuImportFailure: Sendable, Equatable {
    case unreadable
    case size
    case invalid
    case save
}

public enum LiuImportResult: Sendable {
    case ok(LiuTableData)
    case failed(LiuImportFailure)
}

/// Reads a user-picked `.cin` file off the main thread and validates it with `shanjie_liu_validate`.
public enum LiuImporter {
    public nonisolated static func read(_ url: URL) -> LiuImportResult {
        let scoped = url.startAccessingSecurityScopedResource()
        defer { if scoped { url.stopAccessingSecurityScopedResource() } }
        let result: LiuImportResult = url.withUnsafeFileSystemRepresentation { path in
            guard let path else { return .failed(.unreadable) }
            let fd = open(path, O_RDONLY | O_NONBLOCK | O_CLOEXEC)
            guard fd >= 0 else { return .failed(.unreadable) }
            defer { close(fd) }
            var st = stat()
            guard fstat(fd, &st) == 0, st.st_mode & S_IFMT == S_IFREG else { return .failed(.unreadable) }
            guard (1...Int64(CoreEngine.liuTableMaxBytes)).contains(Int64(st.st_size)) else { return .failed(.size) }
            return readBounded(fd)
        }
        guard case .ok(let data) = result else { return result }
        return CoreEngine.validateLiuTable(data) == 0 ? .ok(data) : .failed(.invalid)
    }

    nonisolated static func readBounded(_ fd: Int32) -> LiuImportResult {
        let cap = CoreEngine.liuTableMaxBytes + 1
        var bytes = [UInt8](repeating: 0, count: cap)
        var got = 0
        let ok = bytes.withUnsafeMutableBytes { buf -> Bool in
            while got < cap {
                let n = Darwin.read(fd, buf.baseAddress! + got, cap - got)
                if n < 0 {
                    if errno == EINTR { continue }
                    return false
                }
                if n == 0 { break }
                got += n
            }
            return true
        }
        guard ok else { return .failed(.unreadable) }
        guard (1...CoreEngine.liuTableMaxBytes).contains(got) else { return .failed(.size) }
        bytes.removeSubrange(got...)
        return .ok(LiuTableData(bytes))
    }
}

extension Shell {
    /// `~/Library/Application Support/shanjie-liu` for the app (in the container when sandboxed).
    public static func liuTablesURL() -> URL? {
        FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first?
            .appendingPathComponent("shanjie-liu", isDirectory: true)
    }
}
