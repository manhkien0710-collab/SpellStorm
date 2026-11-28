#!/usr/bin/env python3
"""
Coordinator assembly, exhaustive batch verification, global preview rendering,
and freeze inventory writer for MA.2 / SS-044.
"""

from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
import subprocess
import sys

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[5]
SHARED_DIR = ROOT / "assets/sources/map_art_pass/ma2/shared"
MA2_SRC = ROOT / "assets/sources/map_art_pass/ma2"
MA2_PREV = ROOT / "docs/previews/map_art_pass/ma2"
REV4_INV = ROOT / "docs/reviews/MA1_REV4_ACCEPTED_SHA256.json"
REF_DIR = ROOT / "assets/sources/map_art_pass/ma1/ref_actors"

sys.path.insert(0, str(SHARED_DIR))
import ma2_common as mc  # noqa: E402

SKILL_DIR = mc.SKILL_DIR
sys.path.insert(0, str(SKILL_DIR))
import art_common  # noqa: E402
import pixel_art as pa  # noqa: E402
import tilemap as tm  # noqa: E402


def verify_ma1_rev4_intact() -> int:
    inv = json.loads(REV4_INV.read_text(encoding="utf-8"))
    for rec in inv["files"]:
        p = ROOT / rec["path"]
        assert p.exists(), f"Missing rev4 baseline file: {rec['path']}"
        raw = p.read_bytes()
        assert mc.sha256_bytes(raw) == rec["sha256"] and len(raw) == rec["bytes"], f"Rev4 baseline mutated: {rec['path']}"
    return len(inv["files"])


def verify_motif_biome(base_path: Path, motif_path: Path, base_name: str, motif_prefix: str) -> dict:
    base_im = art_common.load_frames(base_path)[base_name]
    tiled = mc.make_grid_canvas([[base_im] * 3 for _ in range(3)])
    mot_frames = art_common.load_frames(motif_path)
    motif_im = mc.make_grid_canvas([[mot_frames[f"{motif_prefix}_r{r}c{c}"] for c in range(3)] for r in range(3)])
    px_t, px_m = tiled.load(), motif_im.load()
    # Exact outer perimeter parity
    for x in range(96):
        assert px_t[x, 0] == px_m[x, 0], f"{motif_prefix} top perimeter mismatch at x={x}"
        assert px_t[x, 95] == px_m[x, 95], f"{motif_prefix} bottom perimeter mismatch at x={x}"
    for y in range(96):
        assert px_t[0, y] == px_m[0, y], f"{motif_prefix} left perimeter mismatch at y={y}"
        assert px_t[95, y] == px_m[95, y], f"{motif_prefix} right perimeter mismatch at y={y}"

    # Count pairs changed on BOTH sides of internal seams x/y = 32, 64
    def both_changed_x(cx: int) -> int:
        return sum(1 for y in range(96) if px_m[cx - 1, y] != px_t[cx - 1, y] and px_m[cx, y] != px_t[cx, y])

    def both_changed_y(cy: int) -> int:
        return sum(1 for x in range(96) if px_m[x, cy - 1] != px_t[x, cy - 1] and px_m[x, cy] != px_t[x, cy])

    return {
        "outer_perimeter_exact": True,
        "x=32": both_changed_x(32),
        "y=32": both_changed_y(32),
        "x=64": both_changed_x(64),
        "y=64": both_changed_y(64),
    }


def build_global_junction_recipes() -> list[tuple[str, Path, Path]]:
    junc_src = MA2_SRC / "shared/junction_scenes"
    junc_src.mkdir(parents=True, exist_ok=True)
    specs = [
        {
            "id": "plains_forest",
            "title": "PLAINS <-> FOREST",
            "tilesets": [
                "../../plains/plains_ground.json",
                "../../plains/plains_transitions.json",
                "../../plains/plains_prop_meadow_shrub.json",
                "../../plains/plains_prop_wildflower_patch.json",
                "../../forest/forest_ground.json",
                "../../forest/forest_transitions.json",
                "../../forest/forest_prop_canopy_tree.json",
                "../../forest/forest_prop_mossy_boulder.json",
                "../../../ma1/ref_actors/wizard_idle_frame0.png",
                "../../../ma1/ref_actors/melee_fiend.png",
                "../../../ma1/ref_actors/spell_fire.png",
                "../../../ma1/ref_actors/spell_ice.png",
            ],
            "ground": [
                "PPWPPFFMFF",
                "PCPLPFFFFL",
                "PPPFFFFFFF",
                "PPFMMMFFFF",
                "PFFFFFFLFF",
                "FFFFFFMFFF",
            ],
            "legend": {
                "P": "plains_ground_base",
                "W": "plains_ground_var_wildflowers",
                "C": "plains_ground_var_clover_tussock",
                "L": "forest_ground_base",
                "F": "forest_ground_base",
                "M": "forest_ground_var_moss_ferns",
            },
            "trans": [
                "..........",
                "..........",
                "..........",
                "..........",
                "..........",
                "..........",
            ],
            "tlegend": {},
            "objects": [
                {"sprite": "plains_meadow_shrub", "tile": [1, 1], "shadow": True, "seat": -2},
                {"sprite": "plains_wildflower_patch", "tile": [2, 3], "shadow": False, "seat": -1},
                {"sprite": "forest_canopy_tree", "tile": [8, 2], "shadow": True, "seat": -2},
                {"sprite": "forest_mossy_boulder", "tile": [6, 4], "shadow": True, "seat": -2},
                {"sprite": "wizard_idle_frame0", "tile": [4, 3], "shadow": True, "seat": -3},
                {"sprite": "melee_fiend", "tile": [6, 3], "shadow": True, "seat": -3, "flip": "x"},
                {"sprite": "spell_fire", "at": [156, 102], "z": 10},
                {"sprite": "spell_ice", "at": [96, 108], "z": 10},
            ],
        },
        {
            "id": "forest_taiga",
            "title": "FOREST <-> TAIGA",
            "tilesets": [
                "../../forest/forest_ground.json",
                "../../forest/forest_prop_canopy_tree.json",
                "../../forest/forest_prop_fallen_log.json",
                "../../taiga/taiga_ground.json",
                "../../taiga/taiga_prop_spruce_tree.json",
                "../../taiga/taiga_prop_lichen_rock.json",
                "../../../ma1/ref_actors/wizard_idle_frame0.png",
                "../../../ma1/ref_actors/melee_fiend.png",
                "../../../ma1/ref_actors/spell_fire.png",
                "../../../ma1/ref_actors/spell_ice.png",
            ],
            "ground": [
                "FFLFFTTNTT",
                "FMFFFTTTBT",
                "FFFTTTTTTT",
                "FFTTTTBTTT",
                "TTTTNTTTTT",
                "TTBTTTTNTT",
            ],
            "legend": {
                "F": "forest_ground_base",
                "M": "forest_ground_var_moss_ferns",
                "L": "forest_ground_var_leaves",
                "T": "taiga_ground_base",
                "N": "taiga_ground_var_pine_needles",
                "B": "taiga_ground_var_boreal_lichen",
            },
            "trans": [
                "..........",
                "..........",
                "..........",
                "..........",
                "..........",
                "..........",
            ],
            "tlegend": {},
            "objects": [
                {"sprite": "forest_canopy_tree", "tile": [1, 2], "shadow": True, "seat": -2},
                {"sprite": "forest_fallen_log", "tile": [2, 4], "shadow": True, "seat": -2},
                {"sprite": "taiga_spruce_tree", "tile": [8, 2], "shadow": True, "seat": -2},
                {"sprite": "taiga_lichen_rock", "tile": [7, 4], "shadow": True, "seat": -2},
                {"sprite": "wizard_idle_frame0", "tile": [4, 3], "shadow": True, "seat": -3},
                {"sprite": "melee_fiend", "tile": [6, 3], "shadow": True, "seat": -3, "flip": "x"},
                {"sprite": "spell_fire", "at": [156, 102], "z": 10},
                {"sprite": "spell_ice", "at": [96, 108], "z": 10},
            ],
        },
        {
            "id": "taiga_tundra",
            "title": "TAIGA <-> TUNDRA",
            "tilesets": [
                "../../taiga/taiga_ground.json",
                "../../taiga/taiga_prop_spruce_tree.json",
                "../../taiga/taiga_prop_dead_snag.json",
                "../../tundra/tundra_ground.json",
                "../../tundra/tundra_prop_frost_boulder.json",
                "../../tundra/tundra_prop_frost_stone_low.json",
                "../../../ma1/ref_actors/wizard_idle_frame0.png",
                "../../../ma1/ref_actors/melee_fiend.png",
                "../../../ma1/ref_actors/spell_fire.png",
                "../../../ma1/ref_actors/spell_ice.png",
            ],
            "ground": [
                "TTBTTUUFLU",
                "TNTTTUUUUU",
                "TTTUUULUFU",
                "TTUUUUUUUU",
                "UUUUFLUUUU",
                "UUUUFUUUUU",
            ],
            "legend": {
                "T": "taiga_ground_base",
                "N": "taiga_ground_var_pine_needles",
                "B": "taiga_ground_var_boreal_lichen",
                "U": "tundra_ground_base",
                "F": "tundra_ground_var_frost",
                "L": "tundra_ground_var_lichen",
            },
            "trans": [
                "..........",
                "..........",
                "..........",
                "..........",
                "..........",
                "..........",
            ],
            "tlegend": {},
            "objects": [
                {"sprite": "taiga_spruce_tree", "tile": [1, 2], "shadow": True, "seat": -2},
                {"sprite": "taiga_dead_snag", "tile": [2, 4], "shadow": True, "seat": -2},
                {"sprite": "tundra_frost_monolith", "tile": [8, 2], "shadow": True, "seat": -2},
                {"sprite": "tundra_frost_stone_low", "tile": [7, 4], "shadow": True, "seat": -2},
                {"sprite": "wizard_idle_frame0", "tile": [4, 3], "shadow": True, "seat": -3},
                {"sprite": "melee_fiend", "tile": [6, 3], "shadow": True, "seat": -3, "flip": "x"},
                {"sprite": "spell_fire", "at": [156, 102], "z": 10},
                {"sprite": "spell_ice", "at": [96, 108], "z": 10},
            ],
        },
        {
            "id": "plains_desert",
            "title": "PLAINS <-> DESERT",
            "tilesets": [
                "../../plains/plains_ground.json",
                "../../plains/plains_prop_field_stone.json",
                "../../plains/plains_prop_tall_grass_tuft.json",
                "../../desert/desert_ground.json",
                "../../desert/desert_prop_sandstone_spire.json",
                "../../desert/desert_prop_dry_scrub.json",
                "../../../ma1/ref_actors/wizard_idle_frame0.png",
                "../../../ma1/ref_actors/melee_fiend.png",
                "../../../ma1/ref_actors/spell_fire.png",
                "../../../ma1/ref_actors/spell_ice.png",
            ],
            "ground": [
                "PPWPPDDKDD",
                "PCPPPDDDAD",
                "PPPDDDDDDD",
                "PPDDDDKDDD",
                "DDDDADDDDD",
                "DDDKDDDDDD",
            ],
            "legend": {
                "P": "plains_ground_base",
                "W": "plains_ground_var_wildflowers",
                "C": "plains_ground_var_clover_tussock",
                "D": "desert_ground_base",
                "K": "desert_ground_var_cracked_clay",
                "A": "desert_ground_var_pebble_drift",
            },
            "trans": [
                "..........",
                "..........",
                "..........",
                "..........",
                "..........",
                "..........",
            ],
            "tlegend": {},
            "objects": [
                {"sprite": "plains_field_stone", "tile": [1, 2], "shadow": True, "seat": -2},
                {"sprite": "plains_tall_grass_tuft", "tile": [2, 4], "shadow": False, "seat": -1},
                {"sprite": "desert_sandstone_spire", "tile": [8, 2], "shadow": True, "seat": -2},
                {"sprite": "desert_dry_scrub", "tile": [7, 4], "shadow": True, "seat": -2},
                {"sprite": "wizard_idle_frame0", "tile": [4, 3], "shadow": True, "seat": -3},
                {"sprite": "melee_fiend", "tile": [6, 3], "shadow": True, "seat": -3, "flip": "x"},
                {"sprite": "spell_fire", "at": [156, 102], "z": 10},
                {"sprite": "spell_ice", "at": [96, 108], "z": 10},
            ],
        },
        {
            "id": "ruins_over_forest",
            "title": "RUINS ON FOREST CLEARING",
            "tilesets": [
                "../../forest/forest_ground.json",
                "../../forest/forest_transitions.json",
                "../../ruins/ruins_prop_broken_pillar.json",
                "../../ruins/ruins_prop_rune_slab.json",
                "../../ruins/ruins_prop_rubble_pile.json",
                "../../ruins/ruins_prop_weathered_cluster.json",
                "../../../ma1/ref_actors/wizard_idle_frame0.png",
                "../../../ma1/ref_actors/melee_fiend.png",
                "../../../ma1/ref_actors/spell_fire.png",
                "../../../ma1/ref_actors/spell_ice.png",
            ],
            "ground": [
                "FFMFFFFFFF",
                "FFLLLLLLFF",
                "FFLLLLLLFF",
                "FFLLLLLLFF",
                "FFLLLLLLMF",
                "MFFFFFFFFF",
            ],
            "legend": {
                "F": "forest_ground_base",
                "M": "forest_ground_var_moss_ferns",
                "L": "forest_loam_fill",
            },
            "trans": [
                "..........",
                "..ZNNNNY..",
                "..W....E..",
                "..W....E..",
                "..XSSSSQ..",
                "..........",
            ],
            "tlegend": {
                "N": "forest_over_loam_edge_n",
                "S": "forest_over_loam_edge_s",
                "W": "forest_over_loam_edge_w",
                "E": "forest_over_loam_edge_e",
                "Z": "forest_over_loam_corner_nw",
                "Y": "forest_over_loam_corner_ne",
                "X": "forest_over_loam_corner_sw",
                "Q": "forest_over_loam_corner_se",
            },
            "objects": [
                {"sprite": "ruins_broken_pillar", "tile": [2, 2], "shadow": True, "seat": -2},
                {"sprite": "ruins_weathered_cluster", "tile": [7, 2], "shadow": True, "seat": -2},
                {"sprite": "ruins_rune_slab", "tile": [3, 4], "shadow": True, "seat": -2},
                {"sprite": "ruins_rubble_pile", "tile": [7, 4], "shadow": True, "seat": -1},
                {"sprite": "wizard_idle_frame0", "tile": [4, 3], "shadow": True, "seat": -3},
                {"sprite": "melee_fiend", "tile": [6, 3], "shadow": True, "seat": -3, "flip": "x"},
                {"sprite": "spell_fire", "at": [156, 102], "z": 10},
                {"sprite": "spell_ice", "at": [96, 108], "z": 10},
            ],
        },
        {
            "id": "ruins_over_desert",
            "title": "RUINS ON DESERT HARDPAN",
            "tilesets": [
                "../../desert/desert_ground.json",
                "../../desert/desert_transitions.json",
                "../../ruins/ruins_prop_broken_pillar.json",
                "../../ruins/ruins_prop_rune_slab.json",
                "../../ruins/ruins_prop_rubble_pile.json",
                "../../ruins/ruins_prop_weathered_cluster.json",
                "../../../ma1/ref_actors/wizard_idle_frame0.png",
                "../../../ma1/ref_actors/melee_fiend.png",
                "../../../ma1/ref_actors/spell_fire.png",
                "../../../ma1/ref_actors/spell_ice.png",
            ],
            "ground": [
                "DDPDDCDDDD",
                "DDLLLLLLDD",
                "DDLLLLLLDD",
                "DDLLLLLLDD",
                "DDLLLLLLPD",
                "CDDDDCDDDD",
            ],
            "legend": {
                "D": "desert_ground_base",
                "C": "desert_ground_var_cracked_clay",
                "P": "desert_ground_var_pebble_drift",
                "L": "desert_hardpan_fill",
            },
            "trans": [
                "..........",
                "..ZNNNNY..",
                "..W....E..",
                "..W....E..",
                "..XSSSSQ..",
                "..........",
            ],
            "tlegend": {
                "N": "desert_over_hardpan_edge_n",
                "S": "desert_over_hardpan_edge_s",
                "W": "desert_over_hardpan_edge_w",
                "E": "desert_over_hardpan_edge_e",
                "Z": "desert_over_hardpan_corner_nw",
                "Y": "desert_over_hardpan_corner_ne",
                "X": "desert_over_hardpan_corner_sw",
                "Q": "desert_over_hardpan_corner_se",
            },
            "objects": [
                {"sprite": "ruins_broken_pillar", "tile": [2, 2], "shadow": True, "seat": -2},
                {"sprite": "ruins_weathered_cluster", "tile": [7, 2], "shadow": True, "seat": -2},
                {"sprite": "ruins_rune_slab", "tile": [3, 4], "shadow": True, "seat": -2},
                {"sprite": "ruins_rubble_pile", "tile": [7, 4], "shadow": True, "seat": -1},
                {"sprite": "wizard_idle_frame0", "tile": [4, 3], "shadow": True, "seat": -3},
                {"sprite": "melee_fiend", "tile": [6, 3], "shadow": True, "seat": -3, "flip": "x"},
                {"sprite": "spell_fire", "at": [156, 102], "z": 10},
                {"sprite": "spell_ice", "at": [96, 108], "z": 10},
            ],
        },
    ]

    out = []
    for sp in specs:
        recipe = {
            "tile_size": 32,
            "size": [10, 6],
            "tilesets": sp["tilesets"],
            "layers": [
                {"name": "ground", "rows": sp["ground"], "legend": sp["legend"]},
                {"name": "transitions", "rows": sp["trans"], "legend": sp["tlegend"]},
            ],
            "objects": sp["objects"],
        }
        rpath = junc_src / f"scene_{sp['id']}.json"
        rpath.write_text(json.dumps(recipe, indent=2) + "\n", encoding="utf-8")
        out_dir = MA2_PREV / "junction_scenes" / sp["id"]
        mc.render_and_check_scene(rpath, out_dir, sp["title"])
        out.append((sp["title"], out_dir / "scene.png"))
    return out


def render_global_composites(manifest: dict, junc_cards: list[tuple[str, Path]]) -> list[str]:
    MA2_PREV.mkdir(parents=True, exist_ok=True)
    generated = []

    # 1. All 149 native frames + 4 ref actors contact sheet
    frames_by_name: dict[str, Image.Image] = {}
    groups: list[tuple[str, list[str]]] = []
    for entry in manifest["assets"]:
        loaded = art_common.load_frames(ROOT / entry["source"])
        frames_by_name.update(loaded)
        tag = "REUSED" if entry["origin"] == "reused_from_ma1_rev4" else "NEW"
        groups.append((f"{entry['biome']}: {entry['id']} ({tag})", list(loaded.keys())))
    ref_keys = []
    for r in manifest["ref_actors"]:
        im = Image.open(ROOT / r["source"]).convert("RGBA")
        frames_by_name[r["id"]] = im
        ref_keys.append(r["id"])
    groups.append(("SHARED: canonical ref_actors", ref_keys))

    pad, cols, cw, ch = 14, 6, 198, 88
    total_w = pad * 2 + cols * cw + (cols - 1) * 5
    blocks = []
    cur_y = pad + 22
    for header, keys in groups:
        rows_n = (len(keys) + cols - 1) // cols
        blocks.append((cur_y, header, keys))
        cur_y += 13 + rows_n * ch + (rows_n - 1) * 5 + 8
    sheet = Image.new("RGBA", (total_w, cur_y + pad), mc.BG)
    draw = ImageDraw.Draw(sheet)
    art_common.put_text(sheet, "MA.2 COMPLETE BATCH CONTACT SHEET - 149 NATIVE FRAMES + 4 REF ACTORS", (pad, pad), mc.TEXT_ACCENT)
    for by, header, keys in blocks:
        art_common.put_text(sheet, header, (pad, by), mc.TEXT_SUB)
        for idx, key in enumerate(keys):
            r, c = idx // cols, idx % cols
            x0, y0 = pad + c * (cw + 5), by + 12 + r * (ch + 5)
            draw.rectangle((x0, y0, x0 + cw - 1, y0 + ch - 1), fill=mc.PANEL_BG, outline=(40, 46, 58, 255))
            im = frames_by_name[key]
            art_common.put_text(sheet, key, (x0 + cw // 2, y0 + ch - 10), mc.TEXT_FG, align="center")
            ix = x0 + (cw - im.width) // 2
            iy = y0 + max(2, (ch - 14 - im.height) // 2 + 1)
            sheet.alpha_composite(im, (ix, iy))
    p1 = MA2_PREV / "contact_sheet_ma2_all_1x.png"
    p3 = MA2_PREV / "contact_sheet_ma2_all_3x.png"
    sheet.save(p1)
    sheet.resize((sheet.width * 3, sheet.height * 3), Image.Resampling.NEAREST).save(p3)
    generated.extend([str(p1.relative_to(ROOT)), str(p3.relative_to(ROOT))])

    # 2. 4x Props + Ref Actors showcase (24 props + 4 ref actors = 28 -> 7x4 grid)
    prop_entries = [e for e in manifest["assets"] if e["category"] in ("prop", "landmark_prop")]
    cards: list[tuple[str, Image.Image]] = []
    for e in prop_entries:
        fname = e["frames"][0]
        tag = "REV4" if e["origin"] == "reused_from_ma1_rev4" else "NEW"
        cards.append((f"{e['biome']} [{tag}]: {fname}", frames_by_name[fname]))
    for r in manifest["ref_actors"]:
        cards.append((f"REF: {r['id']}", frames_by_name[r["id"]]))

    pw, ph, pcols = 232, 286, 7
    prows = (len(cards) + pcols - 1) // pcols
    psheet = Image.new("RGBA", (16 * 2 + pcols * pw + (pcols - 1) * 10, 44 + prows * ph + (prows - 1) * 10 + 16), mc.BG)
    pdraw = ImageDraw.Draw(psheet)
    art_common.put_text(psheet, "MA.2 24 PROPS (5 BIOMES + RUINS) & 4 CANONICAL ACTORS - 4X NEAREST", (16, 14), mc.TEXT_ACCENT, scale=2)
    for idx, (label, im) in enumerate(cards):
        r, c = idx // pcols, idx % pcols
        x0, y0 = 16 + c * (pw + 10), 44 + r * (ph + 10)
        pdraw.rectangle((x0, y0, x0 + pw - 1, y0 + ph - 1), fill=mc.PANEL_BG, outline=(44, 50, 62, 255))
        short = label if art_common.text_width(label) <= pw - 12 else label[:34]
        art_common.put_text(psheet, short, (x0 + pw // 2, y0 + 10), mc.TEXT_FG, align="center")
        up = im.resize((im.width * 4, im.height * 4), Image.Resampling.NEAREST)
        psheet.alpha_composite(up, (x0 + (pw - up.width) // 2, y0 + 26 + (ph - 36 - up.height) // 2))
    p4x = MA2_PREV / "contact_sheet_props_5biomes_ruins_4x.png"
    psheet.save(p4x)
    generated.append(str(p4x.relative_to(ROOT)))

    # 3. 5 Biomes + Ruins Scene Comparison (all at uniform 1:1 native pixel density -> 1x & 3x nearest)
    scene_cards = [
        ("FOREST (384x256)", MA2_PREV / "forest/scenes/forest_sample/scene.png"),
        ("PLAINS (384x256)", MA2_PREV / "plains/scenes/plains_sample/scene.png"),
        ("TAIGA (384x256)", MA2_PREV / "taiga/scenes/taiga_sample/scene.png"),
        ("TUNDRA (384x256)", MA2_PREV / "tundra/scenes/tundra_sample/scene.png"),
        ("DESERT (384x256)", MA2_PREV / "desert/scenes/desert_sample/scene.png"),
        ("RUINS CLUSTER (320x256)", MA2_PREV / "ruins/scenes/ruins_sample/scene.png"),
    ]
    sw, sh = 384, 256
    sc_pad, sc_cols = 14, 3
    sc_w = sc_pad * 2 + sc_cols * sw + (sc_cols - 1) * 14
    sc_h = sc_pad * 2 + 24 + 2 * (sh + 18) + 12
    sc_comp = Image.new("RGBA", (sc_w, sc_h), mc.BG)
    art_common.put_text(sc_comp, "MA.2 5 BIOMES + RUINS COMPARISON - SCENE PREVIEW (NON-RUNTIME)", (sc_pad, sc_pad), mc.TEXT_ACCENT)
    for idx, (label, spath) in enumerate(scene_cards):
        r, c = idx // sc_cols, idx % sc_cols
        x0 = sc_pad + c * (sw + 14)
        y0 = sc_pad + 22 + r * (sh + 28)
        im = Image.open(spath).convert("RGBA")
        art_common.put_text(sc_comp, label, (x0, y0), mc.TEXT_FG)
        sc_comp.alpha_composite(im, (x0 + (sw - im.width) // 2, y0 + 12))
    sc1 = MA2_PREV / "scene_5biomes_comparison_1x.png"
    sc3 = MA2_PREV / "scene_5biomes_comparison_3x.png"
    sc_comp.save(sc1)
    sc_comp.resize((sc_comp.width * 3, sc_comp.height * 3), Image.Resampling.NEAREST).save(sc3)
    generated.extend([str(sc1.relative_to(ROOT)), str(sc3.relative_to(ROOT))])

    # 4. Multi-Biome & Ruins Junctions Comparison (1x & 3x)
    jw, jh, jcols = 320, 192, 3
    jc_w = sc_pad * 2 + jcols * jw + (jcols - 1) * 14
    jc_h = sc_pad * 2 + 22 + 2 * (jh + 24)
    jc_comp = Image.new("RGBA", (jc_w, jc_h), mc.BG)
    art_common.put_text(jc_comp, "MA.2 MULTI-BIOME & RUINS JUNCTIONS - SCENE PREVIEW (NON-RUNTIME)", (sc_pad, sc_pad), mc.TEXT_ACCENT)
    for idx, (label, jpath) in enumerate(junc_cards):
        r, c = idx // jcols, idx % jcols
        x0 = sc_pad + c * (jw + 14)
        y0 = sc_pad + 22 + r * (jh + 24)
        im = Image.open(jpath).convert("RGBA")
        art_common.put_text(jc_comp, label, (x0, y0), mc.TEXT_FG)
        jc_comp.alpha_composite(im, (x0, y0 + 12))
    jc1 = MA2_PREV / "scene_multi_biome_junctions_1x.png"
    jc3 = MA2_PREV / "scene_multi_biome_junctions_3x.png"
    jc_comp.save(jc1)
    jc_comp.resize((jc_comp.width * 3, jc_comp.height * 3), Image.Resampling.NEAREST).save(jc3)
    generated.extend([str(jc1.relative_to(ROOT)), str(jc3.relative_to(ROOT))])

    return generated


def write_hash_inventory(out_path: Path, tag: str) -> dict:
    out_path = out_path.resolve()
    records = []
    for base in (MA2_SRC, MA2_PREV):
        for p in sorted(base.rglob("*")):
            if p.is_file():
                b = p.read_bytes()
                records.append({"path": str(p.relative_to(ROOT)), "bytes": len(b), "sha256": hashlib.sha256(b).hexdigest()})
    inv_hash = hashlib.sha256(json.dumps(records, sort_keys=True).encode("utf-8")).hexdigest()
    doc = {
        "version": 1,
        "tag": tag,
        "baseCommit": "1270a95660affc8ad5d76e30506d5fe1880cc361",
        "fileCount": len(records),
        "inventoryRecordsSha256": inv_hash,
        "files": records,
    }
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(doc, indent=2) + "\n", encoding="utf-8")
    return {"fileCount": len(records), "inventoryRecordsSha256": inv_hash, "path": str(out_path.relative_to(ROOT))}


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--freeze-out", type=Path, default=ROOT / "docs/reviews/map_art_ma2/BATCH_FREEZE_V1_SHA256.json")
    parser.add_argument("--tag", type=str, default="MA2_FREEZE_V1")
    args = parser.parse_args()

    rev4_count = verify_ma1_rev4_intact()
    manifest = mc.load_manifest()

    # Ensure no Java/assets runtime leakage
    diff_out = subprocess.run(
        ["git", "-C", str(ROOT), "diff", "1270a95660affc8ad5d76e30506d5fe1880cc361", "--", "src", "build.gradle", "settings.gradle", "assets/textures"],
        check=True, capture_output=True, text=True,
    )
    assert diff_out.stdout.strip() == "", f"Unexpected tracked code/texture diff: {diff_out.stdout}"
    untracked_tex = subprocess.run(
        ["git", "-C", str(ROOT), "status", "--short", "--", "assets/textures"],
        check=True, capture_output=True, text=True,
    )
    assert untracked_tex.stdout.strip() == "", f"Unexpected assets/textures status: {untracked_tex.stdout}"

    seen_frames: set[str] = set()
    total_frames = 0
    reused_frames = 0
    new_frames = 0
    cli_inspected = 0

    for entry in manifest["assets"]:
        src_path = ROOT / entry["source"]
        atlas_path = ROOT / entry["atlas"]
        assert src_path.exists() and atlas_path.exists(), f"Missing artifact for {entry['id']}"

        src_doc = pa.read_json(src_path)
        atlas_doc = pa.read_json(atlas_path)
        assert [f["name"] for f in atlas_doc["frames"]] == entry["frames"], f"Atlas frame mismatch for {entry['id']}"
        assert len(entry["frames"]) == len(set(entry["frames"]))

        # Verify reused baseline parity
        if entry["origin"] == "reused_from_ma1_rev4":
            mc.copy_rev4_verbatim(entry["reused_source"], src_path) if False else None
            rev4_inv = {r["path"]: r["sha256"] for r in json.loads(REV4_INV.read_text(encoding="utf-8"))["files"]}
            assert mc.sha256_bytes(src_path.read_bytes()) == rev4_inv[entry["reused_source"]], f"Reused source drifted: {entry['id']}"
            reused_frames += len(entry["frames"])
        else:
            new_frames += len(entry["frames"])

        # Verify clockwise transitions
        if entry["category"] == "terrain_transitions":
            expected_suffixes = manifest["transition_contract"]["frame_order"]
            actual_suffixes = ["_".join(f.split("_")[-2:]) for f in entry["frames"]]
            assert actual_suffixes == expected_suffixes, f"Transition order invalid in {entry['id']}: {actual_suffixes}"

        native_dir = atlas_path.parents[2] / "native"
        atlas_sheet = Image.open(atlas_path.parent / atlas_doc["image"]).convert("RGBA")
        records = []
        w, h = entry["canvas"]
        for idx, rec in enumerate(atlas_doc["frames"]):
            fname = rec["name"]
            assert fname not in seen_frames, f"Duplicate frame name across batch: {fname}"
            seen_frames.add(fname)
            total_frames += 1

            png_path = native_dir / f"{fname}.png"
            assert png_path.exists(), f"Missing native PNG: {png_path}"
            proc = subprocess.run(
                ["python3", str(mc.PIXEL_ART_PY), "inspect", str(png_path), "--size", str(w), str(h), "--palette", str(src_path), "--binary-alpha"],
                check=True, capture_output=True, text=True,
            )
            chk = json.loads(proc.stdout)
            assert chk["passed"], f"CLI inspect failed for {png_path}: {chk}"
            cli_inspected += 1

            rx, ry, rw, rh = rec["rect"]
            crop = atlas_sheet.crop((rx, ry, rx + rw, ry + rh))
            nat = Image.open(png_path).convert("RGBA")
            assert mc.sha256_rgba(crop) == mc.sha256_rgba(nat), f"Atlas crop mismatch for {fname}"

            records.append({
                "index": idx,
                "name": fname,
                "rect": rec["rect"],
                "duration_ms": rec["duration_ms"],
                "pivot": rec["pivot"],
                "native_png": str(png_path.relative_to(ROOT)),
                "rgba_sha256": mc.sha256_rgba(nat),
            })

        entry["source_sha256"] = mc.sha256_bytes(src_path.read_bytes())
        entry["frame_records"] = records

    assert total_frames == 149 and reused_frames == 54 and new_frames == 95, (total_frames, reused_frames, new_frames)

    motif_checks = {}
    for biome, prefix in [("forest", "forest_motif"), ("plains", "plains_motif"), ("tundra", "tundra_motif"), ("taiga", "taiga_motif"), ("desert", "desert_motif")]:
        bname = f"{biome}_ground_base"
        motif_checks[biome] = verify_motif_biome(
            MA2_SRC / biome / f"{biome}_ground.json",
            MA2_SRC / biome / f"{biome}_motif_3x3.json",
            bname,
            prefix,
        )

    # Write synchronized manifest BEFORE freeze hash
    manifest["motif_verification"] = motif_checks
    (SHARED_DIR / "batch_manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")

    junc_cards = build_global_junction_recipes()
    global_previews = render_global_composites(manifest, junc_cards)
    freeze_info = write_hash_inventory(args.freeze_out, args.tag)

    print(json.dumps({
        "rev4_intact_files": rev4_count,
        "total_native_frames": total_frames,
        "reused_frames": reused_frames,
        "new_frames": new_frames,
        "cli_inspected_passed": cli_inspected,
        "motif_checks": motif_checks,
        "global_previews": global_previews,
        "freeze": freeze_info,
    }, indent=2))


if __name__ == "__main__":
    main()
