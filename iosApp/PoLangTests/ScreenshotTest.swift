import XCTest
@testable import PoLang

/// 截图工具：截取 App 当前屏幕保存到 Documents 目录，
/// 供 devicectl 拉取后做 Android/iOS 对比。
///
/// 用法（scripts/ios_ui_driver.py 依赖本用例全名 PoLangTests/ScreenshotTest/testCaptureAll）：
/// xcodebuild test -only-testing:PoLangTests/ScreenshotTest/testCaptureAll
/// → 截图保存到 Documents/screenshots/current.png
/// → xcrun devicectl device copy from --domain-type appDataContainer 拉取
final class ScreenshotTest: XCTestCase {

    private var screenshotsDir: String {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        return docs.appendingPathComponent("screenshots").path
    }

    override func setUp() {
        super.setUp()
        try? FileManager.default.createDirectory(
            atPath: screenshotsDir, withIntermediateDirectories: true)
    }

    /// 截取当前 App 屏幕并保存到 Documents/screenshots/<name>.png
    private func capture(_ name: String) {
        // 单元测试 host 在 App 进程内，可以用 UIKit 截图
        guard let window = UIApplication.shared.connectedScenes
            .compactMap({ $0 as? UIWindowScene })
            .flatMap({ $0.windows })
            .first(where: { $0.isKeyWindow }) else {
            print("⚠️ No key window found for screenshot")
            return
        }

        let renderer = UIGraphicsImageRenderer(size: window.bounds.size)
        let image = renderer.image { _ in
            window.drawHierarchy(in: window.bounds, afterScreenUpdates: true)
        }

        let path = "\(screenshotsDir)/\(name).png"
        if let data = image.pngData() {
            try? data.write(to: URL(fileURLWithPath: path))
            print("📸 Screenshot saved: \(path) (\(data.count) bytes)")
        }
    }

    /// 截取当前页面，并列出 Documents/screenshots 下所有已保存的截图
    func testCaptureAll() {
        // 当前页面截图
        capture("current")

        // 列出所有已保存的截图
        let files = (try? FileManager.default.contentsOfDirectory(atPath: screenshotsDir)) ?? []
        print("📸 All screenshots: \(files)")
    }
}
