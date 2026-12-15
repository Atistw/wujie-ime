import Foundation
import XCTest
@testable import ShanjieKit

@MainActor
final class LiuModeTests: XCTestCase {
    private let validCin = Data("%chardef begin\nix 我\nix 偶\n%chardef end\n".utf8)

    func testValidateLiuTableAcceptsValidCinAndRejectsEmptyOrGarbage() {
        XCTAssertEqual(CoreEngine.validateLiuTable(LiuTableData(Array(validCin))), 0)
        XCTAssertEqual(CoreEngine.validateLiuTable(LiuTableData([])), 1)
        XCTAssertEqual(CoreEngine.validateLiuTable(LiuTableData(Array("not a cin table".utf8))), 2)
        XCTAssertEqual(CoreEngine.validateLiuTable(LiuTableData([0xFF, 0xFE])), 2)
    }

    func testDiskLiuFileStoreRoundTripAndDelete() throws {
        let tmp = FileManager.default.temporaryDirectory
            .appendingPathComponent("shanjie-liu-test-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: tmp) }
        let store = DiskLiuFileStore(directory: tmp)
        XCTAssertNil(store.load())
        let data = LiuTableData(Array(validCin))
        XCTAssertTrue(store.save(data))
        XCTAssertEqual(store.load(), data)
        XCTAssertTrue(store.delete())
        XCTAssertNil(store.load())
    }

    func testShellImportEnableAndClearLiuMode() {
        let liuStore = MemoryLiuStore()
        let fileStore = MemoryLiuFileStore()
        let shell = Shell(liuStore: liuStore, liuFileStore: fileStore)
        XCTAssertFalse(shell.hasLiuTable)
        XCTAssertFalse(shell.liuModeOn)

        // Enabling without a table stays off.
        shell.applyLiuMode(true)
        XCTAssertFalse(shell.liuModeOn)

        // Importing stores the table and allows enabling Liu mode.
        let err = shell.importLiuTable(LiuTableData(Array(validCin)), name: "liu.cin")
        XCTAssertNil(err)
        XCTAssertTrue(shell.hasLiuTable)
        XCTAssertEqual(shell.liuTableName, "liu.cin")

        shell.applyLiuMode(true)
        XCTAssertTrue(shell.liuModeOn)
        XCTAssertEqual(liuStore.liuMode, true)

        // Clearing removes the table and disables Liu mode.
        XCTAssertTrue(shell.clearLiuTable())
        XCTAssertFalse(shell.hasLiuTable)
        XCTAssertFalse(shell.liuModeOn)
        XCTAssertEqual(liuStore.liuMode, false)
    }
}
