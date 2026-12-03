"""Offline regression coverage for architecture import rules."""

from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from check_architecture import import_violations, package_path_violation  # noqa: E402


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


class LayerBoundaryTest(unittest.TestCase):
    def check_import(self, source: str, target: str) -> list[str]:
        path = Path(source)
        area = path.parts[0]
        feature = path.parts[1] if area == "features" else None
        return import_violations(path, area, feature, target, f"{source}:3")

    def test_rejects_upward_application_dependencies(self):
        for source, target in (
            ("shared/ui/Example.kt", "database.repositories.ModelRepository"),
            ("integrations/remote/Example.kt", "features.home.ChatScreen"),
            ("database/repositories/Example.kt", "features.home.ChatScreen"),
            ("features/home/ui/Example.kt", "navigation.AppNavigation"),
            ("navigation/Example.kt", "appwiring.AppContainer"),
        ):
            with self.subTest(source=source, target=target):
                self.assertTrue(self.check_import(source, "org.starfall.generative." + target))

    def test_allows_downward_application_dependencies(self):
        for source, target in (
            ("features/home/logic/Example.kt", "database.repositories.ModelRepository"),
            ("database/repositories/Example.kt", "integrations.security.Cipher"),
            ("navigation/Example.kt", "features.home.ChatScreen"),
            ("appwiring/Example.kt", "navigation.AppNavigation"),
            ("shared/helpers/Example.kt", "shared.model.Example"),
        ):
            with self.subTest(source=source, target=target):
                self.assertEqual([], self.check_import(source, "org.starfall.generative." + target))

    def test_rejects_shared_helpers_importing_integrations(self):
        self.assertTrue(self.check_import(
            "shared/helpers/networking/Example.kt",
            "org.starfall.generative.integrations.remote.Example",
        ))

    def test_rejects_material3_in_feature_logic_but_allows_runtime_state(self):
        source = "features/home/chat/logic/Example.kt"
        self.assertTrue(self.check_import(source, "androidx.compose.material3.MaterialTheme"))
        self.assertTrue(self.check_import(source, "androidx.compose.runtime.Composable"))
        self.assertTrue(self.check_import(source, "org.starfall.generative.features.home.chat.ui.ChatScreen"))
        self.assertEqual([], self.check_import(source, "androidx.compose.runtime.MutableState"))
        self.assertEqual([], self.check_import(
            "features/home/chat/ui/Example.kt", "androidx.compose.material3.MaterialTheme"
        ))

    def test_rejects_shared_model_importing_helpers_and_ui(self):
        for target in ("helpers.Example", "ui.Example", "state.Example", "subfeatures.Example"):
            with self.subTest(target=target):
                self.assertTrue(self.check_import(
                    "shared/model/Example.kt", "org.starfall.generative.shared." + target
                ))
        self.assertEqual([], self.check_import("shared/model/Example.kt", "org.starfall.generative.shared.model.Other"))

    def test_rejects_misplaced_package(self):
        source = Path("database/room/dao/Example.kt")
        self.assertIsNone(package_path_violation(source, "package org.starfall.generative.database.room.dao\n", "example"))
        self.assertIsNotNone(package_path_violation(source, "package org.starfall.generative.features.home\n", "example"))
        self.assertIsNotNone(package_path_violation(source, "", "example"))

    def test_rejects_cross_feature_imports(self):
        self.assertTrue(self.check_import(
            "features/home/ui/Example.kt", "org.starfall.generative.features.providers.ui.Example"
        ))

    def test_rejects_compose_rendering_in_database_and_integrations(self):
        for source in ("database/Example.kt", "integrations/Example.kt"):
            self.assertTrue(self.check_import(source, "androidx.compose.ui.Modifier"))


if __name__ == "__main__":
    unittest.main()
