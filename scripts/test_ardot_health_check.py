import json
import os
import sys
import tempfile
import importlib.util

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
_spec = importlib.util.spec_from_file_location(
    "ardot_health_check",
    os.path.join(os.path.dirname(os.path.abspath(__file__)), "ardot-health-check.py"))
hc = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(hc)


def solid(r, g, b):
    return {"type": "SOLID", "color": {"r": r, "g": g, "b": b}}


def node(nid, name, children=None, fills=None, w=100, h=40, ntype="FRAME", **extra):
    value = {"id": nid, "name": name, "type": ntype, "width": w, "height": h}
    if fills is not None:
        value["fills"] = fills
    if children:
        value["children"] = children
    value.update(extra)
    return value


def write_jsonl(rows):
    fd, path = tempfile.mkstemp(suffix=".jsonl")
    with os.fdopen(fd, "w") as file:
        file.write(json.dumps({"_meta": "fixture"}) + "\n")
        for row in rows:
            file.write(json.dumps(row) + "\n")
    return path


VARS = write_jsonl([
    {"id": "1:1", "name": "scheme/surface", "type": "COLOR",
     "valuesByMode": {"2:0": {"r": 0.03, "g": 0.08, "b": 0.06}, "79:1": {"r": 0.95, "g": 0.98, "b": 0.96}}},
])


def card(nid):
    return node(nid, "card", children=[
        node(nid + ".1", "bg", fills=["$1:1"], ntype="RECTANGLE"),
        node(nid + ".2", "title", ntype="TEXT"),
        node(nid + ".3", "subtitle", ntype="TEXT"),
    ])


def load_roots(jsonl_paths):
    return hc.load_roots(jsonl_paths, hc.load_kernel())


def catalog_entry(name, node_id):
    return {"name": name, "nodeId": node_id, "page": "Components", "purpose": "x",
            "darkPng": "d.png", "lightPng": "l.png", "tokenBound": True, "variants": [], "rules": "r"}


def write_catalog(components):
    path = tempfile.mktemp(suffix=".json")
    with open(path, "w") as file:
        json.dump({"version": 1, "updated": "2026-09-20", "components": components}, file)
    return path


def test_variable_colors_and_literal_detection():
    kernel = hc.load_kernel()
    assert hc.load_var_rgb(VARS, kernel) == {"1:1": (8, 20, 15)}

    frame = node("10:1", "gallery/grid", children=[
        node("10:2", "chip", fills=[solid(1, 1, 1)]),
        node("10:3", "tab", fills=["$1:1"]),
        node("10:4", "photo", fills=[{"type": "IMAGE"}]),
    ])
    findings = hc.check_literals(load_roots([write_jsonl([frame])]), kernel)
    assert len(findings) == 1 and findings[0]["id"] == "10:2"


def test_duplicate_detection_and_component_exclusion():
    duplicates_jsonl = write_jsonl([
        node("20:1", "gallery/grid", children=[card("20:2")]),
        node("21:1", "search/result", children=[card("21:2")]),
        node("22:1", "unique/frame", children=[node("22:2", "solo")]),
    ])
    kernel = hc.load_kernel()
    colors = hc.load_var_rgb(VARS, kernel)
    duplicates = hc.find_duplicates(load_roots([duplicates_jsonl]), colors, kernel, min_nodes=4, ignore=[])
    assert len(duplicates) == 1 and len(duplicates[0]["locations"]) == 2

    instance = card("30:2")
    instance["componentId"] = "c-1"
    typed_instance = card("31:2")
    typed_instance["type"] = "INSTANCE"
    instances_jsonl = write_jsonl([
        node("30:1", "page/a", children=[instance]),
        node("31:1", "page/b", children=[typed_instance]),
    ])
    assert hc.find_duplicates(load_roots([instances_jsonl]), colors, kernel, min_nodes=4, ignore=[]) == []


def test_boolean_gaps_and_catalog_drift():
    kernel = hc.load_kernel()
    bad = node("40:1", "camera/idle", children=[node("40:2", "sysbar-dark")])
    good = node("41:1", "chat/empty", children=[
        node("41:2", "sysbar-dark"), node("41:3", "sysbar-light", visible=False)])
    assert hc.find_boolean_gaps(load_roots([write_jsonl([bad, good])]), kernel) == ["camera/idle"]

    component = node("50:1", "component/top_bar", children=[node("50:2", "bg", fills=[solid(0, 0, 0)])])
    roots = load_roots([write_jsonl([component])])
    drift = hc.check_catalog(
        [catalog_entry("component/top_bar", "50:1"), catalog_entry("component/ghost", "99:99")],
        hc.build_node_index(roots),
        kernel,
    )
    issues = {(item["nodeId"], item["issue"].split("=")[0]) for item in drift}
    assert ("99:99", "missing") in issues and ("50:1", "literal") in issues


def test_catalog_rejects_missing_required_fields():
    bad = write_jsonl([{"name": "x"}])
    try:
        hc.load_catalog(bad)
        assert False, "应抛 ValueError"
    except ValueError:
        pass


def test_main_exit_codes_cover_findings_and_bad_inputs():
    out = tempfile.mkdtemp()
    catalog = write_catalog([])
    clean = write_jsonl([node("60:1", "ok/frame", children=[node("60:2", "bg", fills=["$1:1"])])])
    assert hc.main(["--jsonl", clean, "--vars", VARS, "--components", catalog, "--out-dir", out]) == 0

    dirty = write_jsonl([node("61:1", "bad/frame", children=[node("61:2", "bg", fills=[solid(1, 1, 1)])])])
    assert hc.main(["--jsonl", dirty, "--vars", VARS, "--components", catalog, "--out-dir", out]) == 1
    assert hc.main(["--jsonl", "/nonexistent/x.jsonl", "--vars", VARS, "--components", catalog,
                    "--out-dir", tempfile.mkdtemp()]) == 2
    assert hc.main(["--jsonl", clean, "--vars", VARS, "--components", catalog,
                    "--out-dir", tempfile.mkdtemp(), "--ignore-file", "/nonexistent/x.txt"]) == 2


def test_fingerprint_handles_mixed_fill_types_in_sibling_ties():
    kernel = hc.load_kernel()
    frame = node("70:1", "gallery/grid", children=[
        node("70:2", "solid_bg", fills=[solid(0.5, 0.5, 0.5)], ntype="RECTANGLE"),
        node("70:3", "image_bg", fills=[{"type": "IMAGE"}], ntype="RECTANGLE"),
    ])
    children = hc.fingerprint(frame, hc.load_var_rgb(VARS, kernel), kernel)[4]
    assert len(children) == 2 and children[0] != children[1]
    assert list(children) == sorted(children, key=str)


def test_ignore_file_exempts_all_finding_types():
    kernel = hc.load_kernel()
    component = node("80:1", "component/brand_row", children=[node("80:2", "tag", fills=[solid(0, 0.78, 0.29)])])
    roots = load_roots([write_jsonl([component])])
    components = [catalog_entry("component/brand_row", "80:1")]
    index = hc.build_node_index(roots)
    assert len(hc.check_catalog(components, index, kernel)) == 1
    assert hc.check_catalog(components, index, kernel, ("component/brand_row/tag",)) == []

    literal = node("70:1", "Camera/camera/panel_filter/inline_panel/thumb_1",
                   children=[node("70:2", "swatch", fills=[solid(1, 1, 1)])])
    boolean = node("71:1", "Exempt/page", children=[node("71:2", "sysbar-dark")])
    duplicate_a = node("72:1", "Play Store Assets/x", children=[card("72:2")])
    duplicate_b = node("73:1", "Play Store Assets/y", children=[card("73:2")])
    jsonl = write_jsonl([literal, boolean, duplicate_a, duplicate_b, component])
    ignore = tempfile.mktemp()
    with open(ignore, "w") as file:
        file.write("Camera/camera/panel_filter\nExempt/\nPlay Store Assets/\ncomponent/brand_row/tag\n")
    catalog = write_catalog([catalog_entry("component/brand_row", "80:1")])
    out = tempfile.mkdtemp()
    assert hc.main(["--jsonl", jsonl, "--vars", VARS, "--components", catalog,
                    "--out-dir", out, "--ignore-file", ignore]) == 0
    with open(os.path.join(out, "health.json")) as file:
        report = json.load(file)
    assert report["catalog_drift"] == []
    assert report["ignored"] == {"literal": 2, "boolean_gaps": 1, "duplicate_groups": 1, "catalog_drift": 1}


if __name__ == "__main__":
    tests = [value for key, value in sorted(globals().items()) if key.startswith("test_") and callable(value)]
    for test in tests:
        test()
        print(f"PASS {test.__name__}")
