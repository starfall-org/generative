"""Offline regression coverage for the feature model import rules."""

from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from check_architecture import import_violations  # noqa: E402


class FeatureModelBoundaryTest(unittest.TestCase):
    def check_import(self, source: str, target: str) -> list[str]:
        path = Path(source)
        return import_violations(path, "features", "home", target, f"{source}:3")

    def test_rejects_nested_model_imports_of_feature_ui_and_logic(self):
        for target in ("chat.ui.ChatScreen", "chat.logic.ChatViewModel", "ui.*", "logic.*"):
            with self.subTest(target=target):
                violations = self.check_import(
                    "features/home/chat/model/ChatState.kt",
                    f"org.starfall.generative.features.home.{target}",
                )
                self.assertEqual(1, len(violations))
                self.assertIn("feature model imports UI/logic", violations[0])

    def test_allows_ui_and_logic_to_import_the_feature_model(self):
        for area in ("ui", "logic", "model"):
            with self.subTest(area=area):
                self.assertEqual(
                    [],
                    self.check_import(
                        f"features/home/chat/{area}/Example.kt",
                        "org.starfall.generative.features.home.shared.model.ChatState",
                    ),
                )


if __name__ == "__main__":
    unittest.main()
