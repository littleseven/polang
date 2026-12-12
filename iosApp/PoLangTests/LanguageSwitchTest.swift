import XCTest
@testable import PoLang

final class LanguageSwitchTest: XCTestCase {
    private var originalLanguage: String!

    override func setUp() {
        super.setUp()
        originalLanguage = LanguageManager.shared.currentLanguage
    }

    override func tearDown() {
        LanguageManager.shared.currentLanguage = originalLanguage
        originalLanguage = nil
        super.tearDown()
    }

    func testLprojBundlesExist() {
        for lang in ["en", "zh-Hans", "es", "fr"] {
            XCTAssertNotNil(Bundle.main.path(forResource: lang, ofType: "lproj"), "缺 \(lang).lproj")
        }
    }

    func testTranslatePerLanguageAndSwitchBack() {
        let lm = LanguageManager.shared
        // (语言, L("Settings") 期望)
        let cases: [(String, String)] = [
            ("chinese_simplified", "设置"),
            ("english", "Settings"),
            ("spanish", "Ajustes"),
            ("french", "Réglages"),
        ]
        for (language, expected) in cases {
            lm.currentLanguage = language
            XCTAssertEqual(L("Settings"), expected, "language=\(language)")
        }
        // 来回切换后仍取到对应语言文案
        lm.currentLanguage = "chinese_simplified"
        XCTAssertEqual(L("Settings"), "设置")
        lm.currentLanguage = "english"
        XCTAssertEqual(L("Settings"), "Settings")

        // 跟随系统语言不得崩溃（取值随设备语言，不断言具体文案）
        lm.currentLanguage = "system"
        _ = L("Settings")
    }
}
