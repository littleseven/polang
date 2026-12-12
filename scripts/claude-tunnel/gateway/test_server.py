import asyncio
import json
import os

os.environ.setdefault("CT_REPO_URL", "unused")

import pytest  # noqa: E402
from aiohttp import web  # noqa: E402

import server  # noqa: E402


def test_build_cmd_flags_and_mcp_config(monkeypatch, tmp_path):
    mcp_config = tmp_path / "app-tools.mcp.json"
    monkeypatch.setattr(server, "MCP_CONFIG_PATH", str(mcp_config))
    server.write_mcp_config()

    cmd = server.build_cmd("do something", "csid123")
    assert cmd[0] == server.CLAUDE
    assert "-p" in cmd and "do something" in cmd
    assert "--output-format" in cmd
    assert "--max-turns" in cmd
    assert "--settings" in cmd and os.path.exists(cmd[cmd.index("--settings") + 1])
    assert "--resume" in cmd and cmd[cmd.index("--resume") + 1] == "csid123"
    assert "--mcp-config" in cmd and cmd[cmd.index("--mcp-config") + 1] == str(mcp_config)
    assert "mcp__app_tools" in cmd[cmd.index("--allowedTools") + 1]
    assert "--append-system-prompt" in cmd
    assert "--resume" not in server.build_cmd("do something", None)

    args = json.loads(mcp_config.read_text())["mcpServers"]["app_tools"]["args"]
    assert args[0].endswith("app_tools_mcp.py") and args[0].startswith("/")


def test_build_env_injects_session_sid():
    env = server.build_env("sidX")
    assert env["CT_SESSION_SID"] == "sidX"
    assert env["IS_SANDBOX"] == "1"


class _FakeResp:
    def __init__(self):
        self.frames = []

    async def write(self, data: bytes):
        self.frames.append(data.decode("utf-8"))

    def tool_request_data(self):
        assert self.frames, "no SSE frame pushed"
        frame = self.frames[0]
        assert frame.startswith("event: app_tool_request\n")
        return json.loads(frame.split("data: ", 1)[1])


async def _wait_tool_request_data(fake):
    for _ in range(200):
        if fake.frames:
            return fake.tool_request_data()
        await asyncio.sleep(0.01)
    raise AssertionError("no app_tool_request SSE frame pushed")


async def test_tool_result_roundtrip(aiohttp_client):
    app = web.Application()
    app.router.add_post("/app-tool-request", server.app_tool_request)
    app.router.add_post("/tool-result", server.tool_result)
    client = await aiohttp_client(app)
    fake = _FakeResp()
    server.SSE_HUB["sid1"] = fake

    async def post_result():
        request_id = (await _wait_tool_request_data(fake))["requestId"]
        return await client.post("/tool-result", json={"requestId": request_id, "payload": {"logs": "hello"}})

    try:
        result, result_response = await asyncio.gather(
            client.post("/app-tool-request", json={"sid": "sid1", "tool": "app_get_logs", "args": {"lines": 50}}),
            post_result(),
        )
        body = await result.json()
        assert body["ok"] is True
        assert body["payload"] == {"logs": "hello"}
        assert (await result_response.json())["ok"] is True
        data = fake.tool_request_data()
        assert data["requestId"]
        assert data["tool"] == "app_get_logs"
        assert data["args"] == {"lines": 50}
    finally:
        server.SSE_HUB.pop("sid1", None)


async def test_app_tool_request_no_active_sse(aiohttp_client):
    app = web.Application()
    app.router.add_post("/app-tool-request", server.app_tool_request)
    client = await aiohttp_client(app)
    response = await client.post("/app-tool-request", json={"sid": "ghost", "tool": "app_get_logs", "args": {}})
    body = await response.json()
    assert body["ok"] is False
    assert "offline" in body["error"]


async def test_app_tool_request_timeout(aiohttp_client, monkeypatch):
    monkeypatch.setattr(server, "APP_TOOL_TIMEOUT", 0.05)
    app = web.Application()
    app.router.add_post("/app-tool-request", server.app_tool_request)
    app.router.add_post("/tool-result", server.tool_result)
    client = await aiohttp_client(app)
    fake = _FakeResp()
    server.SSE_HUB["sid1"] = fake
    try:
        response = await client.post("/app-tool-request", json={"sid": "sid1", "tool": "app_get_logs", "args": {}})
        body = await response.json()
        assert body["ok"] is False
        assert "timeout" in body["error"]
        assert server.PENDING == {}
        request_id = fake.tool_request_data()["requestId"]
        late = await client.post("/tool-result", json={"requestId": request_id, "payload": {}})
        assert late.status == 404
    finally:
        server.SSE_HUB.pop("sid1", None)


class _FakeProc:
    def __init__(self, rc=0, stdout=b"", stderr=b""):
        self.returncode = rc
        self._stdout = stdout
        self._stderr = stderr

    async def communicate(self):
        return self._stdout, self._stderr

    async def wait(self):
        return self.returncode

    def kill(self):
        pass


class _SubprocMocker:
    def __init__(self):
        self.calls = []
        self._responses = {}

    def set(self, cmd_prefix, rc=0, stdout=b"", stderr=b""):
        self._responses[tuple(cmd_prefix)] = (rc, stdout, stderr)

    async def __call__(self, *cmd, **kwargs):
        self.calls.append(cmd)
        for prefix, (rc, out, err) in self._responses.items():
            if len(cmd) < len(prefix):
                continue
            if all(expected is None or cmd[index] == expected for index, expected in enumerate(prefix)):
                return _FakeProc(rc, out, err)
        return _FakeProc(0)


@pytest.fixture
def deliver_env(tmp_path, monkeypatch):
    work_root = tmp_path / "work"
    work_root.mkdir()
    manager = server.session.SessionManager(str(work_root), "unused")
    monkeypatch.setattr(server, "sm", manager)
    mocker = _SubprocMocker()
    monkeypatch.setattr(asyncio, "create_subprocess_exec", mocker)
    return {"sm": manager, "mocker": mocker}


def _make_repo(deliver_env):
    sid = "abc123"
    repo = deliver_env["sm"].repo_dir(sid)
    os.makedirs(os.path.join(repo, ".git"))
    return sid, repo


async def _deliver_client(aiohttp_client):
    app = web.Application()
    app.router.add_post("/deliver", server.deliver)
    return await aiohttp_client(app)


async def test_deliver_rejects_invalid_mode_and_unknown_sid(aiohttp_client, deliver_env):
    client = await _deliver_client(aiohttp_client)
    sid, _ = _make_repo(deliver_env)
    invalid = await client.post("/deliver", json={"sid": sid, "mode": "bad"})
    assert invalid.status == 400
    assert "invalid mode" in (await invalid.json())["error"]
    unknown = await client.post("/deliver", json={"sid": "nosuch", "mode": "push"})
    assert unknown.status == 404


async def test_deliver_push_ok(aiohttp_client, deliver_env):
    client = await _deliver_client(aiohttp_client)
    sid, repo = _make_repo(deliver_env)
    response = await client.post("/deliver", json={"sid": sid, "mode": "push"})
    body = await response.json()
    assert response.status == 200
    assert body["ok"] is True
    assert body["branch"] == "claude-chat/{}".format(sid)
    calls = deliver_env["mocker"].calls
    assert list(calls[0]) == ["git", "-C", repo, "add", "-A"]
    assert calls[1][:4] == ("git", "-C", repo, "commit")
    assert calls[2][:3] == ("git", "-C", repo)
    assert calls[2][-2:] == ("origin", "claude-chat/{}".format(sid))


async def test_deliver_commit_fails(aiohttp_client, deliver_env):
    deliver_env["mocker"].set(["git", None, None, "commit"], rc=1, stderr=b"nothing to commit")
    client = await _deliver_client(aiohttp_client)
    sid, _ = _make_repo(deliver_env)
    response = await client.post("/deliver", json={"sid": sid, "mode": "push"})
    body = await response.json()
    assert response.status == 500
    assert body["ok"] is False
    assert "commit failed" in body["error"]


async def test_deliver_pr_success_and_failure(aiohttp_client, deliver_env):
    pr_url = "https://github.com/org/repo/pull/7"
    mocker = deliver_env["mocker"]
    mocker.set(["gh", "pr", "create"], rc=0, stdout=(pr_url + "\n").encode())
    mocker.set(["gh", "pr", "view"], rc=0, stdout=(pr_url + "\n").encode())
    client = await _deliver_client(aiohttp_client)
    sid, _ = _make_repo(deliver_env)
    success = await client.post("/deliver", json={"sid": sid, "mode": "pr"})
    body = await success.json()
    assert success.status == 200 and body["ok"] is True
    assert body["prUrl"] == pr_url
    assert body["branch"] == "claude-chat/{}".format(sid)

    mocker.set(["gh", "pr", "create"], rc=1, stderr=b"gh not authenticated")
    failure = await client.post("/deliver", json={"sid": sid, "mode": "pr"})
    body = await failure.json()
    assert failure.status == 500 and body["ok"] is False
    assert "gh pr create failed" in body["error"]


async def test_deliver_auto_merge_and_test_failure(aiohttp_client, deliver_env):
    mocker = deliver_env["mocker"]
    mocker.set(["./gradlew"], rc=0)
    client = await _deliver_client(aiohttp_client)
    sid, _ = _make_repo(deliver_env)
    success = await client.post("/deliver", json={"sid": sid, "mode": "auto"})
    body = await success.json()
    assert success.status == 200 and body["ok"] is True
    assert body["merged"] is True and body["branch"] == "main"
    assert len([call for call in mocker.calls if call and call[0] == "./gradlew"]) == 1

    mocker.set(["./gradlew"], rc=1)
    failure = await client.post("/deliver", json={"sid": sid, "mode": "auto"})
    body = await failure.json()
    assert failure.status == 200 and body["ok"] is True
    assert body["merged"] is False and body["tested"] is False
    assert body["branch"] == "claude-chat/{}".format(sid)


def test_annotate_truncated_variants():
    truncated = server.annotate_truncated({"event": "done", "data": {"turns": 20}}, max_turns=20)
    assert truncated["data"]["truncated"] is True
    assert truncated["data"]["reason"] == "max_turns"
    short = server.annotate_truncated({"event": "done", "data": {"turns": 3}}, max_turns=20)
    assert "truncated" not in short["data"]
    other = {"event": "assistant_text", "data": {"delta": "hi"}}
    assert server.annotate_truncated(other, max_turns=20) is other


def test_phase_timeout_event_carries_truncation():
    event = server.phase_timeout_event(300)
    assert event["event"] == "error"
    assert event["data"]["truncated"] is True
    assert event["data"]["reason"] == "phase_timeout"
    assert "300" in event["data"]["message"]


async def test_chat_stream_survives_long_stream_json_line(aiohttp_client, monkeypatch, tmp_path):
    work_root = tmp_path / "work"
    work_root.mkdir()
    manager = server.session.SessionManager(str(work_root), "unused")
    monkeypatch.setattr(server, "sm", manager)
    sid = "longline"
    os.makedirs(os.path.join(manager.repo_dir(sid), ".git"))
    long_text = "x" * (256 * 1024)
    stub = tmp_path / "stub-claude-longline.py"
    stub.write_text(
        "#!/usr/bin/env python3\n"
        "import json\n"
        "print(json.dumps({'type': 'system', 'subtype': 'init', 'session_id': 'cs-long'}), flush=True)\n"
        "print(json.dumps({'type': 'assistant', 'message': {'content': [{'type': 'text', 'text': '%s'}]}}), flush=True)\n"
        "print(json.dumps({'type': 'result', 'num_turns': 1}), flush=True)\n" % long_text)
    stub.chmod(0o755)
    monkeypatch.setattr(server, "CLAUDE", str(stub))
    app = web.Application()
    app.router.add_post("/chat", server.chat)
    client = await aiohttp_client(app)
    response = await client.post("/chat", json={"sid": sid, "message": "hi"})
    body = await response.text()
    assert "event: error" not in body
    assert "assistant_text" in body
    assert long_text in body
