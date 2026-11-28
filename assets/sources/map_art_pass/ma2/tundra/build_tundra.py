#!/usr/bin/env python3
"""
Build and verify MA.2 Tundra deliverables (29 native frames + scene preview):
- Reuses 27 frames verbatim from ma1/rev4 via ma2_common.copy_rev4_verbatim
- Authors 2 new native props (tundra_frost_stone_low, tundra_dry_sedge_tuft)
- Authors scene_tundra_sample.json (12x8 = 384x256)
- Renders atlases, exports 29 native PNGs, runs pixel_art.py inspect,
  and builds ground_study, repetition_3x3_seams, contact_sheet, and labeled scene previews.
"""

from __future__ import annotations

import json
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[5]
SHARED_DIR = ROOT / "assets/sources/map_art_pass/ma2/shared"
sys.path.insert(0, str(SHARED_DIR))

import ma2_common as mc  # noqa: E402

TUNDRA_SRC = ROOT / "assets/sources/map_art_pass/ma2/tundra"
TUNDRA_PREV = ROOT / "docs/previews/map_art_pass/ma2/tundra"


def _frost_stone_low_rows() -> list[str]:
    # 30x22, pivot [15, 22], 135 deg top-left light, #14101a outline ('o')
    # Low stratified angular permafrost slab with stepped snow ridge, orange crustose lichen, and seafoam base moss.
    rows = [
        "..............................",
        "..............................",
        "..............................",
        "..............................",
        "..............................",
        "..............................",
        ".......ooooooo................",
        "......oSSSSSSSoo..............",
        ".....oSRRRRRRSSSooo...........",
        "....oSRrrzzrrrRRSSSoo.........",
        "....oSrzllmmmmrRSSSSSo........",
        "...oSSzllmmgAmlzRRrrSSo.......",
        "..oSRrmllmAaaAmlzrcczcco......",
        "..oSrmmmlmmmmmmlmmcciico......",
        "..oRllmmssmmmmlmssccciio......",
        "..ozllmsscsmgAmsmsccciio......",
        "..omTmscccmaAamsscccciio......",
        "..oTTtcccccccccsscccciio......",
        "..ovttTccccciicccccccico......",
        "...ovvvccccccciiiiiiico.......",
        "....oooyGyyiiiiiiiiooo........",
        ".......oooooooooooo...........",
    ]
    assert len(rows) == 22
    for i, r in enumerate(rows):
        assert len(r) == 30, f"frost_stone_low row {i} len={len(r)}"
    return rows


def _dry_sedge_tuft_rows() -> list[str]:
    # 24x22, pivot [12, 22], 135 deg top-left light, #14101a outline ('o')
    # Wind-bent frozen golden sedge blades (tipped with frost) over a pale seafoam lichen cushion.
    rows = [
        "........................",
        "........................",
        "........................",
        "...............oo.......",
        "........oo....oRSo......",
        ".......oRSo...oGYo......",
        "....oo.oGYo..oGYo..oo...",
        "...oRSo.oGYooGYo..oRSo..",
        "...oGYo..oGYGYo..oGYo...",
        "....oGYo..oGYo..oGYo....",
        "..oooGYo.oGYyo.oGYyo....",
        ".oRSoGYyoGYyyo.oYyo.....",
        ".oGYoYyyoYyybo.oYbo.....",
        "..oYYyyboyybboooYbo.....",
        "...oYyyboyybbTTtybo.....",
        "....oyybbyybtTTTtbo.....",
        "....obbbbbybtTTttbo.....",
        ".....obTttbbtttTvbo.....",
        "....ootTTtvvvttvvvo.....",
        "...otTTTTtvvvvvvvbo.....",
        "...ovtttvvvbbbbbboo.....",
        "....ooooooooooooo.......",
    ]
    assert len(rows) == 22
    for i, r in enumerate(rows):
        assert len(r) == 24, f"dry_sedge_tuft row {i} len={len(r)}"
    return rows


def _assert_sealed_outline(rows: list[str], name: str, ink: str = "o") -> None:
    h, w = len(rows), len(rows[0])
    breaks = []
    for y in range(h):
        for x in range(w):
            ch = rows[y][x]
            if ch in (".", ink):
                continue
            for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
                nx, ny = x + dx, y + dy
                if nx < 0 or nx >= w or ny < 0 or ny >= h or rows[ny][nx] == ".":
                    breaks.append((x, y, ch))
                    break
    assert not breaks, f"{name}: non-{ink} outer perimeter pixels: {breaks}"


def write_scene_recipe() -> Path:
    scene = {
        "tile_size": 32,
        "size": [12, 8],
        "tilesets": [
            "tundra_ground.json",
            "tundra_motif_3x3.json",
            "tundra_transitions.json",
            "tundra_prop_frost_boulder.json",
            "tundra_prop_frost_scrub.json",
            "tundra_prop_frost_stone_low.json",
            "tundra_prop_dry_sedge_tuft.json",
            "../../ma1/ref_actors/wizard_idle_frame0.png",
            "../../ma1/ref_actors/melee_fiend.png",
            "../../ma1/ref_actors/spell_fire.png",
            "../../ma1/ref_actors/spell_ice.png",
        ],
        "layers": [
            {
                "name": "ground",
                "rows": [
                    "123GBVGVB123",
                    "456RLLLLR456",
                    "789LLLLLL789",
                    "BVGLLLLLLGVB",
                    "GBGLLLLLL123",
                    "123LLLLGG456",
                    "456GGVRBG789",
                    "789VGGBVGGVG",
                ],
                "legend": {
                    "G": "tundra_ground_base",
                    "V": "tundra_ground_var_frost",
                    "R": "tundra_ground_var_lichen",
                    "B": "tundra_ground_base",
                    "L": "tundra_frost_path_fill",
                    "1": "tundra_motif_r0c0",
                    "2": "tundra_motif_r0c1",
                    "3": "tundra_motif_r0c2",
                    "4": "tundra_motif_r1c0",
                    "5": "tundra_motif_r1c1",
                    "6": "tundra_motif_r1c2",
                    "7": "tundra_motif_r2c0",
                    "8": "tundra_motif_r2c1",
                    "9": "tundra_motif_r2c2",
                },
            },
            {
                "name": "transitions",
                "rows": [
                    "............",
                    "....ZNNY....",
                    "...Zi..jY...",
                    "...W....E...",
                    "...W..lSQ...",
                    "...XSSQ.....",
                    "............",
                    "............",
                ],
                "legend": {
                    "N": "tundra_over_path_edge_n",
                    "S": "tundra_over_path_edge_s",
                    "W": "tundra_over_path_edge_w",
                    "E": "tundra_over_path_edge_e",
                    "Z": "tundra_over_path_corner_nw",
                    "Y": "tundra_over_path_corner_ne",
                    "X": "tundra_over_path_corner_sw",
                    "Q": "tundra_over_path_corner_se",
                    "i": "tundra_over_path_inner_nw",
                    "j": "tundra_over_path_inner_ne",
                    "k": "tundra_over_path_inner_sw",
                    "l": "tundra_over_path_inner_se",
                },
            },
        ],
        "objects": [
            {"sprite": "tundra_frost_monolith", "tile": [2, 2], "shadow": True, "seat": -2},
            {"sprite": "tundra_frost_monolith", "tile": [9, 2], "shadow": True, "seat": -2},
            {"sprite": "tundra_frost_stone_low", "tile": [1, 6], "shadow": True, "seat": -2},
            {"sprite": "tundra_frost_stone_low", "tile": [10, 5], "shadow": True, "seat": -2},
            {"sprite": "tundra_frost_scrub", "tile": [4, 5], "shadow": True, "seat": -2},
            {"sprite": "tundra_frost_scrub", "tile": [8, 1], "shadow": True, "seat": -2},
            {"sprite": "tundra_dry_sedge_tuft", "tile": [3, 6], "shadow": True, "seat": -1},
            {"sprite": "tundra_dry_sedge_tuft", "tile": [9, 5], "shadow": True, "seat": -1},
            {"sprite": "tundra_dry_sedge_tuft", "tile": [2, 4], "shadow": True, "seat": -1},
            {"sprite": "wizard_idle_frame0", "tile": [5, 3], "shadow": True, "seat": -3},
            {"sprite": "melee_fiend", "tile": [7, 3], "shadow": True, "seat": -3, "flip": "x"},
            {"sprite": "spell_fire", "at": [196, 102], "z": 10},
            {"sprite": "spell_ice", "at": [132, 110], "z": 10},
            {"sprite": "wizard_idle_frame0", "tile": [5, 7], "shadow": True, "seat": -3},
            {"sprite": "melee_fiend", "tile": [7, 7], "shadow": True, "seat": -3, "flip": "x"},
            {"sprite": "spell_fire", "at": [196, 232], "z": 10},
            {"sprite": "spell_ice", "at": [132, 238], "z": 10},
        ],
    }
    out_path = TUNDRA_SRC / "scene_tundra_sample.json"
    out_path.write_text(json.dumps(scene, indent=2) + "\n", encoding="utf-8")
    return out_path


def main() -> None:
    TUNDRA_SRC.mkdir(parents=True, exist_ok=True)
    TUNDRA_PREV.mkdir(parents=True, exist_ok=True)

    manifest = mc.load_manifest()
    tundra_entries = [a for a in manifest["assets"] if a["biome"] == "TUNDRA"]

    # 1. Copy 5 reused MA.1 rev4 files verbatim (27 frames)
    reused_hashes = {}
    for entry in tundra_entries:
        if entry["origin"] == "reused_from_ma1_rev4":
            dst = ROOT / entry["source"]
            reused_hashes[entry["id"]] = mc.copy_rev4_verbatim(entry["reused_source"], dst)

    # 2. Author 2 new Tundra props
    stone_rows = _frost_stone_low_rows()
    sedge_rows = _dry_sedge_tuft_rows()
    _assert_sealed_outline(stone_rows, "tundra_frost_stone_low")
    _assert_sealed_outline(sedge_rows, "tundra_dry_sedge_tuft")
    mc.save_grid(
        TUNDRA_SRC,
        "tundra_prop_frost_stone_low.json",
        "tundra_frost_stone_low",
        [30, 22],
        [15, 22],
        "tundra_props",
        [("tundra_frost_stone_low", stone_rows)],
    )
    mc.save_grid(
        TUNDRA_SRC,
        "tundra_prop_dry_sedge_tuft.json",
        "tundra_dry_sedge_tuft",
        [24, 22],
        [12, 22],
        "tundra_props",
        [("tundra_dry_sedge_tuft", sedge_rows)],
    )

    # 3. Render atlases + native PNGs + CLI pixel_art.py inspect for all 29 frames
    inspect_results = []
    for entry in tundra_entries:
        inspect_results.extend(mc.render_asset_to_atlas_and_native(entry))
    assert len(inspect_results) == 29, f"Expected 29 Tundra frames, got {len(inspect_results)}"

    # 4. Ground study + 3x3 seam & L-junction sheet + contact sheet
    stats = mc.render_ground_study_sheet(
        "TUNDRA",
        TUNDRA_SRC / "tundra_ground.json",
        TUNDRA_SRC / "tundra_motif_3x3.json",
        "tundra_ground_base",
        "tundra_ground_var_frost",
        "tundra_ground_var_lichen",
        "tundra_motif",
        TUNDRA_PREV,
    )
    mc.render_seam_sheet(
        "TUNDRA",
        TUNDRA_SRC / "tundra_ground.json",
        TUNDRA_SRC / "tundra_motif_3x3.json",
        TUNDRA_SRC / "tundra_transitions.json",
        "tundra_ground_base",
        "tundra_ground_var_frost",
        "tundra_ground_var_lichen",
        "tundra_frost_path_fill",
        "tundra_motif",
        "tundra_over_path",
        TUNDRA_PREV,
    )
    mc.render_family_contact_sheet("TUNDRA", tundra_entries, TUNDRA_PREV)

    # 5. Scene recipe + render + scale=3 inspect
    scene_recipe = write_scene_recipe()
    scene_res = mc.render_and_check_scene(
        scene_recipe,
        TUNDRA_PREV / "scenes/tundra_sample",
        "MA.2 TUNDRA (384x256)",
    )

    report = {
        "biome": "TUNDRA",
        "frame_count": len(inspect_results),
        "reused_sha256": reused_hashes,
        "ground_stats": stats,
        "scene": scene_res,
        "frames": inspect_results,
    }
    (TUNDRA_PREV / "tundra_verification.json").write_text(
        json.dumps(report, indent=2) + "\n", encoding="utf-8"
    )
    print(json.dumps({"biome": "TUNDRA", "frames": len(inspect_results), "scene": scene_res}, indent=2))


if __name__ == "__main__":
    main()
