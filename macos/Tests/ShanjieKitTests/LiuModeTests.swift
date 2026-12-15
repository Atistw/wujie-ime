import Foundation
import XCTest
@testable import ShanjieKit

@MainActor
final class LiuModeTests: XCTestCase {
    private let validCin = Data("%chardef begin\nix 我\nix 偶\n%chardef end\n".utf8)
    private var resources: URL!
    private var temp: URL!

    override func setUp() async throws {
        let fm = FileManager.default
        temp = fm.temporaryDirectory.appendingPathComponent("shanjie-liu-\(UUID().uuidString)", isDirectory: true)
        try fm.createDirectory(at: temp, withIntermediateDirectories: true)
        let res = temp.appendingPathComponent("res", isDirectory: true)
        try fm.createDirectory(at: res, withIntermediateDirectories: true)
        let lex = TestData.repo.appendingPathComponent("data/lexicon", isDirectory: true)
        for name in ["mcbpmf-data.txt", "overlay-add.tsv", "sandhi-add.tsv", "names-add.tsv", "demote.tsv", "variant-order.tsv", "rerank-protect.tsv"] {
            try fm.createSymbolicLink(at: res.appendingPathComponent(name), withDestinationURL: lex.appendingPathComponent(name))
        }
        resources = res
    }

    override func tearDown() async throws {
        if let temp { try? FileManager.default.removeItem(at: temp) }
    }

    private func makeShell(liuStore: LiuStore, liuFileStore: LiuFileStore) -> Shell {
        let shell = Shell(
            resources: resources,
            panel: FakePanel(),
            isSecureInput: { false },
            layoutStore: MemoryLayoutStore(nil),
            learningDirectory: nil,
            dialogs: FakeDialogs(),
            demoteStore: MemoryDemoteStore(),
            predictionStore: MemoryPredictionStore(),
            abbreviationStore: MemoryAbbreviationStore(),
            englishStore: MemoryEnglishStore(overwrite: true),
            acgPackStore: MemoryAcgPackStore(),
            quotePackStore: MemoryQuotePackStore(),
            glassTintStore: MemoryGlassTintStore(),
            candidateOrientationStore: MemoryCandidateOrientationStore(),
            rerankStore: MemoryRerankStore(),
            rerankRunner: HeldRerankRunner(),
            profileModeStore: MemoryProfileModeStore(),
            appProfileStore: MemoryAppProfileStore(),
            packBuilder: ImmediatePackBuilder(),
            spacingStore: MemorySpacingStore(),
            liuStore: liuStore,
            liuFileStore: liuFileStore
        )
        XCTAssertNotNil(shell.engine)
        return shell
    }

    func testValidateLiuTableAcceptsValidCinAndRejectsEmptyOrGarbage() {
        XCTAssertEqual(CoreEngine.validateLiuTable(LiuTableData(Array(validCin))), 0)
        XCTAssertEqual(CoreEngine.validateLiuTable(LiuTableData([])), 1)
        XCTAssertEqual(CoreEngine.validateLiuTable(LiuTableData(Array("not a cin table".utf8))), 2)
        XCTAssertEqual(CoreEngine.validateLiuTable(LiuTableData([0xFF, 0xFE])), 2)
    }

    func testDiskLiuFileStoreRoundTripAndDelete() throws {
        let tmp = temp.appendingPathComponent("store", isDirectory: true)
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
        let shell = makeShell(liuStore: liuStore, liuFileStore: fileStore)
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
