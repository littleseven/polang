import importlib.util
import json
import os

SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
_spec = importlib.util.spec_from_file_location("gen_design_tokens", os.path.join(SCRIPT_DIR, "gen-design-tokens.py"))
gen = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(gen)


def test_openui_tokens_generate_all_mirrors():
    tokens = json.loads(gen.JSON_PATH.read_text(encoding="utf-8"))
    assert "openUiCard" in tokens
    assert gen.ENUM_NAMES["openUiCard"] == "OpenUiCardTokens"
    assert "openUiCard" in gen.IOS_ORDER
    assert "openUiCard" in gen.ANDROID_TOKENS_ORDER

    android = gen.gen_kotlin_tokens(tokens)
    assert "object OpenUiCardTokens" in android
    assert "val statValueFontSize = 28.sp" in android
    assert "val statDividerHeight = 36.dp" in android
    assert "val secondaryTextAlpha = 0.62f" in android
    assert "val chartBlue = Color(0xFF64B5F6)" in android

    ios = gen.gen_swift(tokens)
    assert "enum OpenUiCardTokens" in ios
    assert "static let statValueFontSize: CGFloat = 28" in ios
    assert "static let statDividerHeight: CGFloat = 36" in ios
    assert "static let secondaryTextAlpha: Double = 0.62" in ios
    assert 'static let chartBlue = Color(hex: "FF64B5F6")' in ios

    variables = gen.gen_ardot_payload(tokens)["PoLang Tokens"]["variables"]
    assert variables["openUiCard/statValueFontSize"]["value"] == 28
    assert variables["openUiCard/secondaryTextAlpha"]["value"] == 0.62
    assert variables["openUiCard/chartBlue"]["type"] == "COLOR"


if __name__ == "__main__":
    test_openui_tokens_generate_all_mirrors()
    print("PASS OpenUI token codegen")
