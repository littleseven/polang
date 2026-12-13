#!/usr/bin/env python3
import importlib.util
import tempfile
import unittest
from pathlib import Path

SPEC = importlib.util.spec_from_file_location(
    "check_artifact_architecture",
    Path(__file__).with_name("check_artifact_architecture.py"),
)
MODULE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(MODULE)


class ArtifactArchitectureTest(unittest.TestCase):
    def test_rejects_capability_quickjs_mcp_and_factory_chat_writes(self):
        cases = {
            "androidApp/src/main/java/com/mamba/picme/features/chat/js/Capability.kt": (
                "import com.mamba.picme.data.local.insertPartsMessage\n"
                "suspend fun write() = dao.insertPartsMessage()\n"
            ),
            "shared/src/commonMain/kotlin/com/mamba/picme/agent/core/mcp/McpResourceStore.kt": (
                "import com.mamba.picme.data.local.ChatMessageDao\n"
            ),
            "shared/src/commonMain/kotlin/com/mamba/picme/domain/artifact/DraftFactory.kt": (
                "fun write() = conversation.replacePartsMessage()\n"
            ),
            "androidApp/src/main/java/com/mamba/picme/features/chat/artifacts/PhotoSetArtifactDelivery.kt": (
                "class PhotoSetArtifactDelivery(store: ConversationStore)\n"
            ),
            "iosApp/PoLang/Features/Chat/Tool.swift": (
                "ChatHistoryStore.shared.saveMessages(sessionId: id, messages: messages)\n"
            ),
        }
        for name, content in cases.items():
            with self.subTest(name=name), tempfile.TemporaryDirectory() as root:
                path = Path(root, name)
                path.parent.mkdir(parents=True)
                path.write_text(content, encoding="utf-8")
                violations = MODULE.find_violations(Path(root))
                self.assertTrue(violations)
                self.assertIn(name, violations[0])

    def test_ignores_linked_worktree_containers(self):
        with tempfile.TemporaryDirectory() as root:
            for container in (".worktrees", "worktrees"):
                path = Path(root, container, "feature/shared/src/commonMain/Capability.kt")
                path.parent.mkdir(parents=True)
                path.write_text("dao.insertPartsMessage()\n", encoding="utf-8")
            self.assertEqual([], MODULE.find_violations(Path(root)))

    def test_only_store_migration_and_backup_are_precise_exemptions(self):
        allowed = {
            "androidApp/src/main/java/com/mamba/picme/data/local/RoomConversationStore.kt":
                "messages.insertPartsMessage()",
            "androidApp/src/main/java/com/mamba/picme/data/artifact/LegacyArtifactMigration.kt":
                "db.chatMessageDao().replacePartsMessage(row, parts)",
            "androidApp/src/main/java/com/mamba/picme/domain/backup/Restore.kt":
                "chatMessageDao.insertPartsMessages(rows)",
            "iosApp/PoLang/Features/Chat/ChatConversationStore.swift":
                "history.saveMessages(sessionId: id, messages: messages)",
            "iosApp/PoLang/Features/Chat/ChatHistoryStore.swift":
                "ChatHistoryStoreCodec.shared.encode(messages: messages)",
        }
        with tempfile.TemporaryDirectory() as root:
            for name, content in allowed.items():
                path = Path(root, name)
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text(content, encoding="utf-8")
            self.assertEqual([], MODULE.find_violations(Path(root)))


if __name__ == "__main__":
    unittest.main()
