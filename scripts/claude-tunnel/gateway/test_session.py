import os
import shutil
import subprocess
import tempfile

from session import SessionManager


def _make_fake_repo(path):
    os.makedirs(path, exist_ok=True)
    subprocess.run(["git", "init", "-q"], cwd=path, check=True)
    subprocess.run(["git", "config", "user.email", "t@t"], cwd=path, check=True)
    subprocess.run(["git", "config", "user.name", "t"], cwd=path, check=True)
    with open(os.path.join(path, "README"), "w") as file:
        file.write("hi")
    subprocess.run(["git", "add", "-A"], cwd=path, check=True)
    subprocess.run(["git", "commit", "-qm", "init"], cwd=path, check=True)
    subprocess.run(["git", "branch", "-M", "main"], cwd=path, check=True)


def test_session_worktree_and_claude_id_roundtrip():
    root = tempfile.mkdtemp()
    src = tempfile.mkdtemp()
    _make_fake_repo(src)
    try:
        manager = SessionManager(work_root=root, repo_url=src, base_branch="main")
        session_id = manager.create()
        assert session_id
        assert manager.exists(session_id)
        output = subprocess.run(
            ["git", "-C", manager.repo_dir(session_id), "rev-parse", "--abbrev-ref", "HEAD"],
            capture_output=True,
            text=True,
            check=True,
        )
        assert output.stdout.strip() == "claude-chat/{}".format(session_id)

        other = SessionManager(work_root=root, repo_url="unused", base_branch="main")
        os.makedirs(other.session_dir("deadbeef"), exist_ok=True)
        assert other.get_claude_session("deadbeef") is None
        other.set_claude_session("deadbeef", "csid-1")
        assert other.get_claude_session("deadbeef") == "csid-1"
    finally:
        shutil.rmtree(root, ignore_errors=True)
        shutil.rmtree(src, ignore_errors=True)
