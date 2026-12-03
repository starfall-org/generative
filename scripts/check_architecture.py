#!/usr/bin/env python3
"""Check the application dependency boundaries without the Android toolchain."""

from pathlib import Path
import re
import sys


ROOT = Path(__file__).resolve().parents[1]
SOURCE_ROOT = ROOT / "app" / "src" / "main" / "kotlin" / "org" / "starfall" / "generative"
PACKAGE = re.compile(r"^package\s+([\w.]+)", re.MULTILINE)
IMPORT = re.compile(r"^\s*import\s+([\w.*]+)", re.MULTILINE)
APP_PREFIX = "org.starfall.generative."
LAYER_ORDER = {
    "extensions": 0,
    "shared": 0,
    "integrations": 1,
    "database": 2,
    "features": 3,
    "navigation": 4,
    "appwiring": 5,
}
COMPOSE_PREFIXES = (
    "androidx.compose.foundation.",
    "androidx.compose.material.",
    "androidx.compose.material3.",
    "androidx.compose.ui.",
)


def package_area(path: Path) -> tuple[str, str | None]:
    relative = path.relative_to(SOURCE_ROOT)
    parts = relative.parts
    if not parts:
        return "root", None
    area = parts[0]
    feature = parts[1] if area == "features" and len(parts) > 1 else None
    return area, feature


def package_path_violation(source: Path, text: str, location: str) -> str | None:
    expected = ".".join(("org.starfall.generative", *source.parts[:-1]))
    declared = PACKAGE.search(text)
    if declared is None or declared.group(1) != expected:
        return f"{location}: package must match source directory ({expected})"
    return None


def imports(path: Path) -> list[tuple[int, str]]:
    text = path.read_text(encoding="utf-8")
    return [
        (text[: match.start()].count("\n") + 1, match.group(1))
        for match in IMPORT.finditer(text)
    ]


def layer_dependency_violation(area: str, imported: str, location: str) -> str | None:
    if not imported.startswith(APP_PREFIX) or area not in LAYER_ORDER:
        return None
    target = imported.removeprefix(APP_PREFIX).split(".")[0]
    upward = target in LAYER_ORDER and LAYER_ORDER[target] > LAYER_ORDER[area]
    app_entry = target in {"MainActivity", "GenerativeApplication", "BuildConfig"}
    if upward or (area in {"shared", "integrations"} and app_entry):
        return f"{location}: {area} imports upward dependency {imported}"
    return None


def shared_helper_violation(source: Path, imported: str, location: str) -> str | None:
    if source.parts[:2] == ("shared", "helpers") and imported.startswith(APP_PREFIX + "integrations."):
        return f"{location}: shared helper imports integration {imported}"
    return None


def feature_logic_violation(source: Path, area: str, imported: str, location: str) -> str | None:
    if area != "features" or "logic" not in source.parts[2:-1]:
        return None
    target = imported_feature(imported)
    feature_ui = target is not None and "ui" in target[1].split(".")[:-1]
    if imported.startswith("androidx.compose.material3.") or imported == "androidx.compose.runtime.Composable" or feature_ui:
        return f"{location}: feature logic imports UI {imported}"
    return None


def shared_model_violation(source: Path, imported: str, location: str) -> str | None:
    if source.parts[:2] == ("shared", "model") and imported.startswith(
        tuple(APP_PREFIX + "shared." + part + "." for part in ("ui", "helpers", "state", "subfeatures"))
    ):
        return f"{location}: shared model imports non-model shared code {imported}"
    return None


def compose_dependency_violation(area: str, imported: str, location: str) -> str | None:
    if area in {"database", "integrations"} and imported.startswith(COMPOSE_PREFIXES):
        return f"{location}: {area} imports Compose rendering {imported}"
    return None


def imported_feature(imported: str) -> tuple[str, str] | None:
    if not imported.startswith("org.starfall.generative.features."):
        return None
    parts = imported.split(".")
    if len(parts) <= 4:
        return None
    return parts[4], ".".join(parts[5:])


def cross_feature_violation(
    area: str, feature: str | None, imported: str, location: str
) -> str | None:
    target = imported_feature(imported)
    if area == "features" and feature and target and target[0] != feature:
        return f"{location}: feature {feature} imports feature {target[0]}"
    return None


def model_boundary_violation(
    source: Path, feature: str | None, imported: str, location: str
) -> str | None:
    if feature is None or "model" not in source.parts[2:-1]:
        return None
    target = imported_feature(imported)
    if target and target[0] == feature:
        target_package = target[1].split(".")[:-1]
        if "ui" in target_package or "logic" in target_package:
            return f"{location}: feature model imports UI/logic {imported}"
    return None


def import_violations(
    source: Path, area: str, feature: str | None, imported: str, location: str
) -> list[str]:
    violations: list[str] = []
    checks = (
        layer_dependency_violation(area, imported, location),
        shared_helper_violation(source, imported, location),
        shared_model_violation(source, imported, location),
        feature_logic_violation(source, area, imported, location),
        compose_dependency_violation(area, imported, location),
        cross_feature_violation(area, feature, imported, location),
        model_boundary_violation(source, feature, imported, location),
    )
    violations.extend(check for check in checks if check is not None)
    return violations


def main() -> int:
    errors: list[str] = []
    files = sorted(SOURCE_ROOT.rglob("*.kt"))
    if not files:
        print(f"No Kotlin sources found: {SOURCE_ROOT}", file=sys.stderr)
        return 1
    for path in files:
        area, feature = package_area(path)
        source = path.relative_to(SOURCE_ROOT)
        mismatch = package_path_violation(source, path.read_text(encoding="utf-8"), str(path.relative_to(ROOT)))
        if mismatch:
            errors.append(mismatch)
        for line, imported in imports(path):
            location = f"{path.relative_to(ROOT)}:{line}"
            errors.extend(import_violations(source, area, feature, imported, location))

    if errors:
        print("Architecture dependency violations:")
        print("\n".join(errors))
        return 1
    print(f"Architecture dependency boundaries passed ({len(files)} Kotlin files).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
