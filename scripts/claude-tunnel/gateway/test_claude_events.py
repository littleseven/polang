import json

from claude_events import translate_stream_line, format_sse


def test_stream_lifecycle_events():
    init = json.dumps({"type": "system", "subtype": "init", "session_id": "abc123"})
    assert translate_stream_line(init) == [{"event": "session", "data": {"sid": "abc123"}}]

    assistant = json.dumps({"type": "assistant", "message": {"role": "assistant", "content": [{"type": "text", "text": "hello"}]}})
    assert translate_stream_line(assistant) == [{"event": "assistant_text", "data": {"delta": "hello"}}]

    done = json.dumps({"type": "result", "subtype": "success", "num_turns": 3})
    assert translate_stream_line(done) == [{"event": "done", "data": {"turns": 3}}]

    error = json.dumps({"type": "result", "is_error": True, "result": "boom"})
    assert translate_stream_line(error) == [{"event": "error", "data": {"message": "boom"}}]


def test_tool_events_and_summaries():
    tool = json.dumps({"type": "assistant", "message": {"role": "assistant", "content": [
        {"type": "tool_use", "name": "Edit", "input": {"file_path": "src/Foo.kt"}}]}})
    events = translate_stream_line(tool)
    assert {"event": "tool_use", "data": {"tool": "Edit", "input": {"file_path": "src/Foo.kt"}}} in events
    assert {"event": "file_change", "data": {"path": "src/Foo.kt", "action": "modified"}} in events

    ok = json.dumps({"type": "user", "message": {"content": [
        {"type": "tool_result", "content": "tests passed", "is_error": False}]}})
    assert translate_stream_line(ok) == [{"event": "tool_result", "data": {"ok": True, "summary": "tests passed"}}]

    long_error = json.dumps({"type": "user", "message": {"content": [
        {"type": "tool_result", "content": "x" * 500, "is_error": True}]}})
    error_events = translate_stream_line(long_error)
    assert error_events[0]["data"]["ok"] is False
    assert len(error_events[0]["data"]["summary"]) == 300


def test_invalid_lines_and_sse_formatting():
    assert translate_stream_line("") == []
    assert translate_stream_line("not json") == []
    assert format_sse({"event": "done", "data": {"turns": 3}}) == 'event: done\ndata: {"turns": 3}\n\n'
