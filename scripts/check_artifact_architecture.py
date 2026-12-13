#!/usr/bin/env python3
"""Reject tool-to-chat persistence outside the Artifact/ConversationStore boundary."""

from pathlib import Path
import sys

EXEMPT = {
    "androidApp/src/main/java/com/mamba/picme/data/local/ChatMessageParts.kt",
    "androidApp/src/main/java/com/mamba/picme/data/local/RoomConversationStore.kt",
    "androidApp/src/main/java/com/mamba/picme/data/artifact/LegacyArtifactMigration.kt",
    "iosApp/PoLang/Features/Chat/ChatConversationStore.swift",
}
WRITE_TOKENS = ("insertPartsMessage", "replacePartsMessage")
DAO_RESTRICTED_PARTS = ("/capability/", "/capabilities/", "/js/", "/mcp/", "/artifact/", "/artifacts/")
STORE_RESTRICTED_PARTS = ("/artifacts/",)
SKIP_PARTS = (
    "/.git/", "/.worktrees/", "/worktrees/", "/build/", "/Pods/",
    "/src/test/", "/src/androidTest/", "/PoLangTests/",
)


def find_violations(root: Path) -> list[str]:
    violations = []
    for path in sorted(root.rglob("*")):
        if path.suffix not in {".kt", ".swift"} or not path.is_file():
            continue
        relative = path.relative_to(root).as_posix()
        normalized = f"/{relative}"
        if any(part in normalized for part in SKIP_PARTS):
            continue
        backup_boundary = "/backup/" in normalized.lower()
        if relative in EXEMPT or backup_boundary:
            continue
        for line_number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
            stripped = line.strip()
            if stripped.startswith("//") or stripped.startswith("*"):
                continue
            for token in WRITE_TOKENS:
                if token in line:
                    violations.append(f"{relative}:{line_number}: direct chat write: {token}")
            if "ChatMessageDao" in line and any(part in normalized.lower() for part in DAO_RESTRICTED_PARTS):
                violations.append(f"{relative}:{line_number}: capability/resource depends on ChatMessageDao")
            if "ConversationStore" in line and any(part in normalized.lower() for part in STORE_RESTRICTED_PARTS):
                violations.append(f"{relative}:{line_number}: artifact producer depends on ConversationStore")
            if "ChatHistoryStore.shared.saveMessages" in line:
                violations.append(f"{relative}:{line_number}: direct iOS history write")
    return violations


def main() -> int:
    root = Path(sys.argv[1] if len(sys.argv) > 1 else ".").resolve()
    violations = find_violations(root)
    if violations:
        print("Artifact architecture check failed:", file=sys.stderr)
        for violation in violations:
            print(f"  {violation}", file=sys.stderr)
        return 1
    print("Artifact architecture check passed")
    return 0


if __name__ == "__main__":
    sys.exit(main())
