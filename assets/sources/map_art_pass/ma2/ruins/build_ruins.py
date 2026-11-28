#!/usr/bin/env python3
"""
Verify and render MA.2 Ruins landmark props (4 new frames), atlases, native PNGs,
contact sheet, and E.1-compatible ruins landmark cluster showcase scene.
"""

from __future__ import annotations

from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[5]
SHARED_DIR = ROOT / "assets/sources/map_art_pass/ma2/shared"
sys.path.insert(0, str(SHARED_DIR))

import ma2_common as mc  # noqa: E402

RUINS_SRC = ROOT / "assets/sources/map_art_pass/ma2/ruins"
RUINS_PREV = ROOT / "docs/previews/map_art_pass/ma2/ruins"


def main() -> None:
    RUINS_SRC.mkdir(parents=True, exist_ok=True)
    RUINS_PREV.mkdir(parents=True, exist_ok=True)

    manifest = mc.load_manifest()
    ruins_entries = [a for a in manifest["assets"] if a["biome"] == "RUINS"]
    all_checks = []
    for entry in ruins_entries:
        all_checks.extend(mc.render_asset_to_atlas_and_native(entry))
    assert len(all_checks) == 4, f"Expected 4 Ruins frames, got {len(all_checks)}"

    mc.render_family_contact_sheet("RUINS (4 LANDMARK FRAMES)", ruins_entries, RUINS_PREV)
    scene_res = mc.render_and_check_scene(
        RUINS_SRC / "scene_ruins_sample.json",
        RUINS_PREV / "scenes/ruins_sample",
        "MA.2 RUINS (320x256)",
    )
    print(f"Ruins full build OK: {len(all_checks)} frames verified, scene={scene_res}")


if __name__ == "__main__":
    main()
