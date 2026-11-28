#!/usr/bin/env python3
"""
MA.2 Worker A — Forest family builder & verifier.

- Reuses 27 MA.1 rev4 frames verbatim via ma2_common.copy_rev4_verbatim.
- Authors 2 new Forest props (forest_fallen_log 40x24, forest_mossy_boulder 32x28).
- Authors scene_forest_sample.json (12x8 = 384x256) with all 4 Forest props & canonical ref actors.
- Renders atlases, exports native PNGs, runs pixel_art.py inspect, and generates study/seam/contact/scene sheets.
"""

from __future__ import annotations

import json
import math
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[5]
SHARED_DIR = ROOT / "assets/sources/map_art_pass/ma2/shared"
sys.path.insert(0, str(SHARED_DIR))

import ma2_common as mc  # noqa: E402

FOREST_SRC = ROOT / "assets/sources/map_art_pass/ma2/forest"
FOREST_PREV = ROOT / "docs/previews/map_art_pass/ma2/forest"


def build_forest_fallen_log() -> list[str]:
    """
    40x24 hollow mossy woodland log with bark ridges, shelf fungi, and grounded fern wisps.
    Pivot: [20, 24], light from top-left (135 deg), #14101a outline ('o').
    """
    W, H = 40, 24
    g = mc.new_canvas(W, H, ".")

    # Log body lying slightly obliquely (x=5..34, shifted +2px down so outline touches y=22..23)
    for x in range(5, 34):
        t = (x - 5) / 28.0
        cy = 16.4 + 0.8 * math.sin(t * math.pi * 1.1) - 0.6 * t
        half_h = 4.9 - 0.5 * math.sin(t * math.pi)
        y0 = int(round(cy - half_h))
        y1 = int(round(cy + half_h))
        for y in range(max(6, y0), min(H - 1, y1 + 1)):
            ny = (y - cy) / max(1.0, half_h)
            # Organic stepped splintered right end (no 1px comb teeth)
            if x == 33 and not (13 <= y <= 15 or 17 <= y <= 19):
                continue
            if x == 32 and y == y0:
                continue
            # Lengthwise bark ridges with gentle organic break
            ridge = ((y + ((x + y) // 5)) % 3 == 0)
            if ny < -0.62:
                g[y][x] = "U" if ridge else "u"
            elif ny < -0.20:
                g[y][x] = "u" if ridge else "w"
            elif ny < 0.25:
                g[y][x] = "w" if not ridge else "b"
            elif ny < 0.65:
                g[y][x] = "b" if not ridge else "k"
            else:
                g[y][x] = "k" if ny < 0.85 else "K"

    # Left cut/hollow cross-section oval (x=4..10)
    for y in range(11, 22):
        for x in range(3, 11):
            dx = (x - 6.8) / 3.2
            dy = (y - 16.3) / 4.8
            d = math.hypot(dx, dy)
            if d <= 1.0:
                if d < 0.54:
                    g[y][x] = "i" if dx > 0.1 else "K"
                elif d < 0.78:
                    g[y][x] = "k" if dy > 0.15 else "b"
                else:
                    g[y][x] = "U" if (dx < 0.0 and dy < 0.1) else ("u" if dy < 0.35 else "w")

    # Root snag / stubby branch spur on upper-right side
    mc.stamp_pattern(g, 24, 8, [
        "..uK.",
        ".Uuwk",
        ".uwbk",
        "..wb.",
    ])

    # Lush olive/emerald moss blanket draped across upper-left & mid-top ridge (135 deg light)
    moss_blobs = [
        (10, 9, [
            "...hLh...",
            ".hLLLlm..",
            "LllmmmdD.",
            ".lmmdDdv.",
            "..dDv....",
        ]),
        (18, 10, [
            "..hLh..",
            ".hLLlm.",
            ".llmmmd",
            "..mdDd.",
        ]),
        (26, 11, [
            ".Lh.",
            "Llm.",
            "mdD.",
        ]),
        (14, 17, [
            ".hL.",
            "Llm.",
            ".dD.",
        ]),
    ]
    for mx, my, pat in moss_blobs:
        for ry, row in enumerate(pat):
            for rx, ch in enumerate(row):
                if ch != "." and 0 <= my + ry < H and 0 <= mx + rx < W:
                    if g[my + ry][mx + rx] != "." or ry <= 1:
                        g[my + ry][mx + rx] = ch

    # Warm cream/tan shelf fungi brackets jutting from the shaded side
    mc.stamp_pattern(g, 19, 15, [
        ".ccc.",
        "cFFFf",
        ".fff.",
    ])
    mc.stamp_pattern(g, 23, 17, [
        ".cc..",
        "cFFf.",
        ".ff..",
    ])

    # Grounded small ferns & mossy root wisps at bottom contact (y = 20..22, outline y = 22..23)
    mc.stamp_pattern(g, 9, 19, [
        ".hL.",
        "Llm.",
        "dDv.",
    ])
    mc.stamp_pattern(g, 28, 19, [
        ".Lh.",
        "lmm.",
        "dDv.",
    ])
    mc.stamp_pattern(g, 13, 21, ["bkb", "kKK"])
    mc.stamp_pattern(g, 22, 21, ["bk", "KK"])

    # Bark knots
    mc.stamp_pattern(g, 14, 14, [".K.", "kKb"])
    mc.stamp_pattern(g, 29, 15, ["Kb"])

    mc.outline_silhouette(g, "o")
    return mc.to_rows(g)


def build_forest_mossy_boulder() -> list[str]:
    """
    32x28 craggy rounded woodland boulder draped with cascading olive moss & tiny ferns.
    Pivot: [16, 28], light from top-left (135 deg), #14101a outline ('o').
    """
    W, H = 32, 28
    g = mc.new_canvas(W, H, ".")

    # Sculpt asymmetric faceted woodland boulder (main dome + lower-right shelf + left shoulder)
    for y in range(6, 26):
        for x in range(3, 29):
            d_main = math.hypot((x - 14.2) / 9.8, (y - 16.0) / 8.8)
            d_right = math.hypot((x - 21.5) / 5.8, (y - 19.2) / 5.2)
            d_left = math.hypot((x - 8.2) / 4.2, (y - 19.8) / 4.4)
            facet = 0.08 * math.sin(x * 0.42 + y * 0.18) + 0.05 * math.cos(x * 0.65 - y * 0.5)
            d = min(d_main, d_right, d_left) + facet
            if y >= 25:
                continue
            if y >= 23 and d > 0.96:
                continue
            if d <= 1.0:
                nx = (x - 14.0) / 10.2
                ny = (y - 15.2) / 8.8
                light = -(nx * 0.62 + ny * 0.68)
                # Subtle organic stone bevels (no regular dot lattice!)
                bevel = 0.10 * math.sin(x * 0.35 + 1.2 * math.sin(y * 0.55))
                val = light + bevel
                if ny > 0.78 or (nx > 0.74 and ny > 0.35):
                    g[y][x] = "i"
                elif val > 0.42:
                    g[y][x] = "r"
                elif val > 0.04:
                    g[y][x] = "S"
                elif val > -0.45:
                    g[y][x] = "s"
                else:
                    g[y][x] = "i"

    # Hand-placed stone shelf crack & chisel facets (135 deg top-left lip highlight, dark underside)
    mc.stamp_pattern(g, 9, 14, [
        "..rS.",
        ".Sssi",
        "ssii.",
    ])
    mc.stamp_pattern(g, 18, 16, [
        ".rS..",
        "Ssi..",
        ".ii..",
    ])

    # Organic cascading olive-emerald moss mantle draped unevenly from upper-left brow down center cleft
    moss_cascade = [
        "....hhhL.......",
        "..hhLLLLlm.....",
        ".hLLlllmmmd....",
        ".LllmmmdDdv....",
        "..lmmdDdmLlm...",
        "...dD..LlmmdD..",
        ".......mdDdv...",
        "........dDv....",
    ]
    for ry, row in enumerate(moss_cascade):
        for rx, ch in enumerate(row):
            px, py = 7 + rx, 6 + ry
            if ch != "." and 0 <= px < W and 0 <= py < H:
                if g[py][px] != "." or ry <= 2:
                    g[py][px] = ch

    # Secondary moss tuft on right shoulder ledge
    mc.stamp_pattern(g, 20, 15, [
        ".hLl.",
        "Llmmd",
        ".dDv.",
    ])

    # Crisp tiny woodland fern fronds & pebbles grounded at y=20..25
    mc.stamp_pattern(g, 4, 20, [
        ".hL.",
        "Llm.",
        "dDv.",
    ])
    mc.stamp_pattern(g, 23, 20, [
        ".Lh.",
        "lmm.",
        "dDv.",
    ])
    mc.stamp_pattern(g, 12, 22, [
        ".hLl.",
        "LmmDd",
    ])
    mc.stamp_pattern(g, 8, 24, ["Sr", "si"])
    mc.stamp_pattern(g, 20, 24, ["Ss", "ii"])

    mc.outline_silhouette(g, "o")
    return mc.to_rows(g)


def build_scene_forest_sample() -> dict:
    return {
        "tile_size": 32,
        "size": [12, 8],
        "tilesets": [
            "forest_ground.json",
            "forest_motif_3x3.json",
            "forest_transitions.json",
            "forest_prop_canopy_tree.json",
            "forest_prop_moss_stump.json",
            "forest_prop_fallen_log.json",
            "forest_prop_mossy_boulder.json",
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
                    "G": "forest_ground_base",
                    "V": "forest_ground_var_leaves",
                    "R": "forest_ground_var_moss_ferns",
                    "B": "forest_ground_base",
                    "L": "forest_loam_fill",
                    "1": "forest_motif_r0c0",
                    "2": "forest_motif_r0c1",
                    "3": "forest_motif_r0c2",
                    "4": "forest_motif_r1c0",
                    "5": "forest_motif_r1c1",
                    "6": "forest_motif_r1c2",
                    "7": "forest_motif_r2c0",
                    "8": "forest_motif_r2c1",
                    "9": "forest_motif_r2c2",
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
                    "N": "forest_over_loam_edge_n",
                    "S": "forest_over_loam_edge_s",
                    "W": "forest_over_loam_edge_w",
                    "E": "forest_over_loam_edge_e",
                    "Z": "forest_over_loam_corner_nw",
                    "Y": "forest_over_loam_corner_ne",
                    "X": "forest_over_loam_corner_sw",
                    "Q": "forest_over_loam_corner_se",
                    "i": "forest_over_loam_inner_nw",
                    "j": "forest_over_loam_inner_ne",
                    "k": "forest_over_loam_inner_sw",
                    "l": "forest_over_loam_inner_se",
                },
            },
        ],
        "objects": [
            {"sprite": "forest_canopy_tree", "tile": [2, 2], "shadow": True, "seat": -2},
            {"sprite": "forest_canopy_tree", "tile": [9, 2], "shadow": True, "seat": -2},
            {"sprite": "forest_canopy_tree", "tile": [1, 6], "shadow": True, "seat": -2},
            {"sprite": "forest_moss_stump", "tile": [9, 5], "shadow": True, "seat": -2},
            {"sprite": "forest_moss_stump", "tile": [8, 1], "shadow": True, "seat": -2},
            {"sprite": "forest_fallen_log", "tile": [3, 6], "shadow": True, "seat": -2},
            {"sprite": "forest_mossy_boulder", "tile": [10, 6], "shadow": True, "seat": -2},
            {"sprite": "forest_mossy_boulder", "tile": [5, 0], "shadow": True, "seat": -2},
            {"sprite": "wizard_idle_frame0", "tile": [5, 3], "shadow": True, "seat": -3},
            {"sprite": "melee_fiend", "tile": [7, 3], "shadow": True, "seat": -3, "flip": "x"},
            {"sprite": "spell_fire", "at": [196, 102], "z": 10},
            {"sprite": "spell_ice", "at": [132, 110], "z": 10},
            {"sprite": "wizard_idle_frame0", "tile": [6, 7], "shadow": True, "seat": -3},
            {"sprite": "melee_fiend", "tile": [8, 7], "shadow": True, "seat": -3, "flip": "x"},
            {"sprite": "spell_fire", "at": [228, 228], "z": 10},
            {"sprite": "spell_ice", "at": [164, 236], "z": 10},
        ],
    }


def main() -> None:
    FOREST_SRC.mkdir(parents=True, exist_ok=True)
    FOREST_PREV.mkdir(parents=True, exist_ok=True)

    manifest = mc.load_manifest()
    forest_entries = [a for a in manifest["assets"] if a["biome"] == "FOREST"]

    for entry in forest_entries:
        if entry["origin"] == "reused_from_ma1_rev4":
            mc.copy_rev4_verbatim(entry["reused_source"], ROOT / entry["source"])

    mc.save_grid(
        FOREST_SRC,
        "forest_prop_fallen_log.json",
        "forest_fallen_log",
        [40, 24],
        [20, 24],
        "forest_props",
        [("forest_fallen_log", build_forest_fallen_log())],
    )
    mc.save_grid(
        FOREST_SRC,
        "forest_prop_mossy_boulder.json",
        "forest_mossy_boulder",
        [32, 28],
        [16, 28],
        "forest_props",
        [("forest_mossy_boulder", build_forest_mossy_boulder())],
    )

    inspect_results = []
    for entry in forest_entries:
        inspect_results.extend(mc.render_asset_to_atlas_and_native(entry))
    assert len(inspect_results) == 29, f"Expected 29 forest frames, got {len(inspect_results)}"

    mc.render_ground_study_sheet(
        "FOREST",
        FOREST_SRC / "forest_ground.json",
        FOREST_SRC / "forest_motif_3x3.json",
        "forest_ground_base",
        "forest_ground_var_leaves",
        "forest_ground_var_moss_ferns",
        "forest_motif",
        FOREST_PREV,
    )
    mc.render_seam_sheet(
        "FOREST",
        FOREST_SRC / "forest_ground.json",
        FOREST_SRC / "forest_motif_3x3.json",
        FOREST_SRC / "forest_transitions.json",
        "forest_ground_base",
        "forest_ground_var_leaves",
        "forest_ground_var_moss_ferns",
        "forest_loam_fill",
        "forest_motif",
        "forest_over_loam",
        FOREST_PREV,
    )
    mc.render_family_contact_sheet("FOREST", forest_entries, FOREST_PREV)

    scene_path = FOREST_SRC / "scene_forest_sample.json"
    scene_path.write_text(json.dumps(build_scene_forest_sample(), indent=2) + "\n", encoding="utf-8")
    scene_chk = mc.render_and_check_scene(scene_path, FOREST_PREV / "scenes/forest_sample", "FOREST")

    print(json.dumps({
        "biome": "FOREST",
        "frame_count": len(inspect_results),
        "frames": inspect_results,
        "scene": scene_chk,
    }, indent=2))


if __name__ == "__main__":
    main()
