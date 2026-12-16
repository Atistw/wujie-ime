import XCTest
@testable import ShanjieKit

/// docs/spec/macos-shell.md §9.2 左欄頁尾: the three icon-only links, in order, with their URLs and SF Symbols.
final class SidebarLinksTests: XCTestCase {
    func testLinksAreTheWebsiteGitHubAndSponsorInOrder() {
        XCTAssertEqual(SidebarLinks.all, [
            .init(name: "專案首頁", symbol: "globe", url: "https://github.com/Atistw/wujie-ime"),
            .init(name: "上游善解", symbol: "chevron.left.forwardslash.chevron.right", url: "https://github.com/Nanako0129/BopoMola"),
            .init(name: "贊助原作者", symbol: "heart", url: "https://www.patreon.com/cw/Nanako0129/membership"),
        ])
    }

    func testEveryURLParses() {
        for item in SidebarLinks.all { XCTAssertNotNil(URL(string: item.url), item.name) }
    }
}
