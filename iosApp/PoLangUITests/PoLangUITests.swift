import XCTest

/// 相册屏 UI 自动化回归：滑页切换与悬浮 Tab 导航。
/// 运行：xcodebuild test -workspace PoLang.xcworkspace -scheme PoLang \
///        -destination 'id=<UDID>' -only-testing:PoLangUITests
final class PoLangUITests: XCTestCase {

    private var app: XCUIApplication!

    override func setUpWithError() throws {
        continueAfterFailure = false
        app = XCUIApplication()
        app.launchArguments = ["-uitest"]
        // 系统权限弹窗（相册添加/相机）自动允许
        addUIInterruptionMonitor(withDescription: "permission alerts") { alert in
            for label in ["Allow Full Access", "Allow", "OK", "允许完全访问", "允许", "好"] {
                let button = alert.buttons[label]
                if button.exists { button.tap(); return true }
            }
            return false
        }
        app.launch()
    }

    override func tearDownWithError() throws {
        app = nil
    }

    // MARK: - 用例 1：左右滑切页（对标 Android HorizontalPager）

    func testSwipeBetweenPages() throws {
        try requireElement("gallery_grid", timeout: 10, "初始页应为相册网格")

        // 相册 → 左滑 → 整理页（page 1）
        app.swipeLeft()
        try requireElement("organize_segment_organize", timeout: 12, "相册左滑应到整理页")
        attachScreenshot(name: "swipe_organize")

        // 整理 → 左滑 → Chat 页（page 2）
        app.swipeLeft()
        try requireElement("chat_input", timeout: 12, "整理左滑应到 Chat 页")
        attachScreenshot(name: "swipe_chat")

        // Chat → 右滑两次 → 回相册（页序 Gallery(0)/Organize(1)/Chat(2)/Person(3)/Memories(4)；
        // 相机已移出 Pager 改 fullScreenCover 路由，不在滑动序列中）
        app.swipeRight()
        app.swipeRight()
        try requireElement("gallery_grid", timeout: 12, "右滑两次应回相册页")
    }

    // MARK: - 用例 2：人物页悬浮 Tab 可跳出（回归：早期 chat 占位页点 Tab 无反应）

    func testTabNavigationFromPlaceholder() throws {
        try requireElement("gallery_grid", timeout: 12, "初始页应为相册网格")

        // 到人物页（page 3，真实人物页非占位），点回忆 Tab 必须能跳到回忆页
        app.swipeLeft()
        app.swipeLeft()
        app.swipeLeft()
        try requireElement("person_root", timeout: 12, "应在人物页")
        app.buttons["tab_memories"].tap()
        try requireElement("memories_root", timeout: 12, "人物页点回忆 Tab 应跳回忆页")

        // 回忆页点聊天 Tab 验证跳转到真实 Chat 页（聊天页沉浸式不渲染底 bar）
        app.buttons["tab_chat"].tap()
        try requireElement("chat_input", timeout: 12, "点 chat Tab 应到 Chat 页")
    }

    // MARK: - helpers

    private func element(_ id: String) -> XCUIElement {
        app.descendants(matching: .any)[id].firstMatch
    }

    private func requireElement(_ id: String, timeout: TimeInterval, _ message: String,
                                file: StaticString = #filePath, line: UInt = #line) throws {
        let query = app.descendants(matching: .any)[id]
        XCTAssertTrue(query.waitForExistence(timeout: timeout), message, file: file, line: line)
    }

    /// requireElement + 失败时 dump 无障碍树
    private func requireElementOrDump(_ id: String, timeout: TimeInterval, _ message: String,
                                      file: StaticString = #filePath, line: UInt = #line) throws {
        guard app.descendants(matching: .any)[id].waitForExistence(timeout: timeout) else {
            print("A11Y-DUMP-BEGIN (missing: \(id))")
            print(app.debugDescription.prefix(12000))
            print("A11Y-DUMP-END")
            XCTFail(message, file: file, line: line)
            return
        }
    }

    private func attachScreenshot(name: String) {
        let shot = XCUIScreen.main.screenshot()
        let attachment = XCTAttachment(screenshot: shot)
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }
}
