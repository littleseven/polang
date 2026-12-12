from match import compare, NormNode


def figma(name, role="text"):
    return NormNode(label=name, role=role, x=0, y=0, w=10, h=10)


def ios(label, role="text"):
    return NormNode(label=label, role=role, x=0, y=0, w=10, h=10)


def test_missing_and_extra_elements_are_reported():
    missing = compare([figma("磨皮"), figma("美白")], [ios("磨皮")])
    assert missing.missing == [NormNode("美白", "text", 0, 0, 10, 10)]
    assert missing.ok is False

    extra = compare([figma("磨皮")], [ios("磨皮"), ios("鬼影", "button")])
    assert extra.ok is True
    assert [element.label for element in extra.extra] == ["鬼影"]


def test_labels_aliases_and_debug_overlays_are_normalized():
    assert compare([figma(" 磨皮 ")], [ios("磨皮")]).ok is True

    aliases = compare(
        [figma("美颜"), figma("滤镜")],
        [ios("mat_autofix", "button"), ios("mat_filter_b_and_w", "button")],
    )
    assert aliases.ok is True

    debug = compare(
        [figma("磨皮")],
        [ios("磨皮"), ios("beauty.eye: 0.000"), ios("camera.fps: 61"), ios("截屏", "button")],
    )
    assert debug.ok is True
    assert debug.extra == []


def test_role_mismatch_is_warning_not_gap():
    report = compare([figma("0.6x", "text")], [ios("0.6x", "button")])

    assert report.ok is True
    assert len(report.role_mismatch) == 1
    assert report.missing == []


if __name__ == "__main__":
    tests = [value for key, value in sorted(globals().items()) if key.startswith("test_") and callable(value)]
    for test in tests:
        test()
        print(f"PASS {test.__name__}")
