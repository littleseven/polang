# scripts/test_openui_design_tokens.py
# OpenUI token codegen TDD；standalone runner：python3 scripts/test_openui_design_tokens.py
import importlib.util
import json
import os

SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
_spec = importlib.util.spec_from_file_location("gen_design_tokens", os.path.join(SCRIPT_DIR, "gen-design-tokens.py"))
gen = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(gen)


def test_openui_group_is_registered():
    tokens = json.loads(gen.JSON_PATH.read_text(encoding="utf-8"))
    assert "openUiCard" in tokens, "design-tokens.json 缺少 openUiCard 组"
    assert gen.ENUM_NAMES["openUiCard"] == "OpenUiCardTokens"
    assert "openUiCard" in gen.IOS_ORDER
    assert "openUiCard" in gen.ANDROID_TOKENS_ORDER
    return tokens


def test_android_mirror_contains_dp_sp_color_and_alpha():
    tokens = test_openui_group_is_registered()
    output = gen.gen_kotlin_tokens(tokens)
    assert "object OpenUiCardTokens" in output
    assert "val statValueFontSize = 28.sp" in output
    assert "val statDividerHeight = 36.dp" in output
    assert "val secondaryTextAlpha = 0.62f" in output
    assert "val chartBlue = Color(0xFF64B5F6)" in output


def test_ios_mirror_contains_same_values():
    tokens = test_openui_group_is_registered()
    output = gen.gen_swift(tokens)
    assert "enum OpenUiCardTokens" in output
    assert "static let statValueFontSize: CGFloat = 28" in output
    assert "static let statDividerHeight: CGFloat = 36" in output
    assert "static let secondaryTextAlpha: Double = 0.62" in output
    assert 'static let chartBlue = Color(hex: "FF64B5F6")' in output


def test_ardot_payload_contains_openui_values():
    tokens = test_openui_group_is_registered()
    variables = gen.gen_ardot_payload(tokens)["PoLang Tokens"]["variables"]
    assert variables["openUiCard/statValueFontSize"]["value"] == 28
    assert variables["openUiCard/secondaryTextAlpha"]["value"] == 0.62
    assert variables["openUiCard/chartBlue"]["type"] == "COLOR"


def main():
    tests = [
        test_openui_group_is_registered,
        test_android_mirror_contains_dp_sp_color_and_alpha,
        test_ios_mirror_contains_same_values,
        test_ardot_payload_contains_openui_values,
    ]
    for test in tests:
        test()
        print(f"PASS {test.__name__}")
    print(f"✅ {len(tests)} OpenUI token codegen tests passed")


if __name__ == "__main__":
    main()
