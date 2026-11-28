#!/usr/bin/env python3
"""
Render and verify MA.1 rev4 ground studies, atlases, native PNGs, contact sheets,
3x3 seam & L-junction checks, comparison scenes, rev3-vs-rev4 comparison, and manifest.

Usage:
  python3 assets/sources/map_art_pass/ma1/rev4/render_ma1_rev4.py --study-only
  python3 assets/sources/map_art_pass/ma1/rev4/render_ma1_rev4.py
"""

from __future__ import annotations

import argparse
from collections import Counter
import hashlib
import json
from pathlib import Path
import sys

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[5]
SKILL_SCRIPTS = Path("/home/re4ler/Projects/SpellStorm/.agents/skills/pixel-art-studio/scripts")
sys.path.insert(0, str(SKILL_SCRIPTS))

import art_common  # noqa: E402
import pixel_art as pa  # noqa: E402
import tilemap as tm  # noqa: E402

REV3_SRC = ROOT / "assets/sources/map_art_pass/ma1/rev3"
REV3_PREV = ROOT / "docs/previews/map_art_pass/ma1/rev3"
REV4_SRC = ROOT / "assets/sources/map_art_pass/ma1/rev4"
REV4_PREV = ROOT / "docs/previews/map_art_pass/ma1/rev4"
REF_DIR = ROOT / "assets/sources/map_art_pass/ma1/ref_actors"

BG = (17, 19, 24, 255)
PANEL_BG = (24, 27, 34, 255)
TEXT_FG = "#edf1df"
TEXT_SUB = "#9aa7b8"
TEXT_ACCENT = "#d6c37a"

CLOCKWISE_SUFFIXES = [
    "edge_n", "edge_e", "edge_s", "edge_w",
    "corner_nw", "corner_ne", "corner_sw", "corner_se",
    "inner_nw", "inner_ne", "inner_sw", "inner_se",
]

ASSET_SPECS = [
    {
        "id": "forest_ground",
        "biome": "FOREST",
        "material": "horizontal_3_4_woodland_moss_loam_and_amber_oak_leaves",
        "role": "ground_base_variants_and_path",
        "origin": "original_native_pixel_authoring_rev4",
        "source": "forest_ground.json",
    },
    {
        "id": "forest_motif_3x3",
        "biome": "FOREST",
        "material": "toroidal_96x96_woodland_moss_and_loam_macro_motif_9_tiles",
        "role": "ground_macro_motif_3x3",
        "origin": "original_native_pixel_authoring_rev4",
        "source": "forest_motif_3x3.json",
    },
    {
        "id": "forest_transitions",
        "biome": "FOREST",
        "material": "woodland_moss_over_loam_clockwise_12_transitions",
        "role": "ground_transitions_12_clockwise",
        "origin": "original_native_pixel_authoring_rev4",
        "source": "forest_transitions.json",
    },
    {
        "id": "forest_canopy_tree",
        "biome": "FOREST",
        "material": "multi_tiered_broadleaf_canopy_furrowed_bark_moss_roots",
        "role": "prop_large_identifying",
        "origin": "reused_from_rev3",
        "reused_source": "assets/sources/map_art_pass/ma1/rev3/forest_prop_canopy_tree.json",
        "source": "forest_prop_canopy_tree.json",
    },
    {
        "id": "forest_moss_stump",
        "biome": "FOREST",
        "material": "hollow_broken_stump_moss_drape_shelf_fungi_and_ferns",
        "role": "prop_small",
        "origin": "reused_from_rev3",
        "reused_source": "assets/sources/map_art_pass/ma1/rev3/forest_prop_moss_stump.json",
        "source": "forest_prop_moss_stump.json",
    },
    {
        "id": "tundra_ground",
        "biome": "TUNDRA",
        "material": "horizontal_3_4_plum_permafrost_wind_veiled_frost_and_lichen",
        "role": "ground_base_variants_and_path",
        "origin": "original_native_pixel_authoring_rev4",
        "source": "tundra_ground.json",
    },
    {
        "id": "tundra_motif_3x3",
        "biome": "TUNDRA",
        "material": "toroidal_96x96_permafrost_frost_drift_and_lichen_macro_motif_9_tiles",
        "role": "ground_macro_motif_3x3",
        "origin": "original_native_pixel_authoring_rev4",
        "source": "tundra_motif_3x3.json",
    },
    {
        "id": "tundra_transitions",
        "biome": "TUNDRA",
        "material": "permafrost_over_packed_earth_clockwise_12_transitions",
        "role": "ground_transitions_12_clockwise",
        "origin": "original_native_pixel_authoring_rev4",
        "source": "tundra_transitions.json",
    },
    {
        "id": "tundra_frost_monolith",
        "biome": "TUNDRA",
        "material": "stratified_slate_cliff_snow_cap_amber_lichen_and_tundra_tufts",
        "role": "prop_large_identifying",
        "origin": "reused_from_rev3",
        "reused_source": "assets/sources/map_art_pass/ma1/rev3/tundra_prop_frost_boulder.json",
        "source": "tundra_prop_frost_boulder.json",
    },
    {
        "id": "tundra_frost_scrub",
        "biome": "TUNDRA",
        "material": "wind_twisted_burgundy_twigs_frost_buds_and_dry_grass",
        "role": "prop_small",
        "origin": "reused_from_rev3",
        "reused_source": "assets/sources/map_art_pass/ma1/rev3/tundra_prop_frost_scrub.json",
        "source": "tundra_prop_frost_scrub.json",
    },
]


def sha256_rgba(im: Image.Image) -> str:
    return hashlib.sha256(im.convert("RGBA").tobytes()).hexdigest()


def load_frame_map(json_path: Path) -> dict[str, Image.Image]:
    return art_common.load_frames(json_path)


def frame_stats(name: str, im: Image.Image) -> dict:
    px = im.load()
    w, h = im.size
    data = list(im.get_flattened_data() if hasattr(im, "get_flattened_data") else im.getdata())
    counts = Counter(data)
    total = w * h
    top_hex, top_cnt = max(counts.items(), key=lambda kv: kv[1])
    top_border = {px[x, 0] for x in range(w)}
    bot_border = {px[x, h - 1] for x in range(w)}
    left_border = {px[0, y] for y in range(h)}
    right_border = {px[w - 1, y] for y in range(h)}
    row0 = [px[x, 0] for x in range(w)]
    row_last = [px[x, h - 1] for x in range(w)]
    col0 = [px[0, y] for y in range(h)]
    col_last = [px[w - 1, y] for y in range(h)]
    return {
        "name": name,
        "dominant_pct": round(100.0 * top_cnt / total, 2),
        "dominant_rgba": "#{:02x}{:02x}{:02x}".format(*top_hex[:3]),
        "unique_colors": len(counts),
        "border_colors": {
            "top": len(top_border),
            "bottom": len(bot_border),
            "left": len(left_border),
            "right": len(right_border),
        },
        "v_wrap_exact": row0 == row_last,
        "h_wrap_exact": col0 == col_last,
    }


def make_grid_canvas(tiles: list[list[Image.Image]], tile_size: int = 32) -> Image.Image:
    rows = len(tiles)
    cols = len(tiles[0])
    out = Image.new("RGBA", (cols * tile_size, rows * tile_size))
    for gy, row in enumerate(tiles):
        for gx, im in enumerate(row):
            if im is not None:
                out.alpha_composite(im, (gx * tile_size, gy * tile_size))
    return out


def render_ground_study() -> dict:
    REV4_PREV.mkdir(parents=True, exist_ok=True)
    f_ground = load_frame_map(REV4_SRC / "forest_ground.json")
    f_motif = load_frame_map(REV4_SRC / "forest_motif_3x3.json")
    t_ground = load_frame_map(REV4_SRC / "tundra_ground.json")
    t_motif = load_frame_map(REV4_SRC / "tundra_motif_3x3.json")

    stats = []
    for k, im in [*f_ground.items(), *t_ground.items()]:
        stats.append(frame_stats(k, im))

    def mix_3x3(g: dict[str, Image.Image], base: str, v1: str, v2: str) -> Image.Image:
        layout = [
            [base, v1, base],
            [v2, base, v1],
            [base, v2, base],
        ]
        return make_grid_canvas([[g[name] for name in row] for row in layout])

    def motif_3x3(m: dict[str, Image.Image], prefix: str) -> Image.Image:
        layout = [[f"{prefix}_r{r}c{c}" for c in range(3)] for r in range(3)]
        return make_grid_canvas([[m[name] for name in row] for row in layout])

    def base_3x3(im: Image.Image) -> Image.Image:
        return make_grid_canvas([[im] * 3 for _ in range(3)])

    def seam_2x2_crop(im_3x3: Image.Image) -> Image.Image:
        crop = im_3x3.crop((40, 40, 88, 88))
        return crop.resize((96, 96), Image.Resampling.NEAREST)

    f_mix = mix_3x3(f_ground, "forest_ground_base", "forest_ground_var_leaves", "forest_ground_var_moss_ferns")
    f_mot = motif_3x3(f_motif, "forest_motif")
    f_base = base_3x3(f_ground["forest_ground_base"])
    f_seam = seam_2x2_crop(f_mix)

    t_mix = mix_3x3(t_ground, "tundra_ground_base", "tundra_ground_var_frost", "tundra_ground_var_lichen")
    t_mot = motif_3x3(t_motif, "tundra_motif")
    t_base = base_3x3(t_ground["tundra_ground_base"])
    t_seam = seam_2x2_crop(t_mix)

    panels = [
        [
            ("F: MIXED 3x3 (BASE+VARS)", f_mix),
            ("F: MOTIF 3x3 (R0C0..R2C2)", f_mot),
            ("F: BASE 3x3 ONLY", f_base),
            ("F: SEAM 48PX AT 2X", f_seam),
        ],
        [
            ("T: MIXED 3x3 (BASE+VARS)", t_mix),
            ("T: MOTIF 3x3 (R0C0..R2C2)", t_mot),
            ("T: BASE 3x3 ONLY", t_base),
            ("T: SEAM 48PX AT 2X", t_seam),
        ],
    ]

    pad_x, pad_y, header_h, label_h = 16, 16, 26, 16
    cell_w, cell_h = 172, 96 + label_h + 10
    w = pad_x * 2 + 4 * cell_w + 3 * 12
    h = pad_y * 2 + header_h + 2 * cell_h + 14

    sheet = Image.new("RGBA", (w, h), BG)
    draw = ImageDraw.Draw(sheet)
    art_common.put_text(
        sheet,
        "MA.1 REV4 GROUND STUDY - HORIZONTAL STRATA 3x3 AND MACRO MOTIFS",
        (pad_x, pad_y),
        TEXT_ACCENT,
    )

    for row_idx, row in enumerate(panels):
        y0 = pad_y + header_h + row_idx * (cell_h + 14)
        for col_idx, (title, img) in enumerate(row):
            x0 = pad_x + col_idx * (cell_w + 12)
            draw.rectangle((x0, y0, x0 + cell_w - 1, y0 + cell_h - 1), fill=PANEL_BG, outline=(42, 48, 60, 255))
            art_common.put_text(sheet, title, (x0 + 6, y0 + 5), TEXT_FG)
            ix = x0 + (cell_w - img.width) // 2
            iy = y0 + label_h + 4
            sheet.alpha_composite(img, (ix, iy))
            if "SEAM" in title:
                mid_x, mid_y = ix + img.width // 2, iy + img.height // 2
                draw.line((mid_x, iy - 3, mid_x, iy - 1), fill=(214, 195, 122, 255))
                draw.line((mid_x, iy + img.height + 1, mid_x, iy + img.height + 3), fill=(214, 195, 122, 255))
                draw.line((ix - 3, mid_y, ix - 1, mid_y), fill=(214, 195, 122, 255))
                draw.line((ix + img.width + 1, mid_y, ix + img.width + 3, mid_y), fill=(214, 195, 122, 255))

    out_1x = REV4_PREV / "ground_study_3x3_1x.png"
    out_3x = REV4_PREV / "ground_study_3x3_3x.png"
    sheet.save(out_1x)
    sheet.resize((sheet.width * 3, sheet.height * 3), Image.Resampling.NEAREST).save(out_3x)
    return {"ground_stats": stats, "study_1x": str(out_1x), "study_3x": str(out_3x)}


def render_atlases_and_native() -> tuple[dict[str, dict], list[dict]]:
    atlases_dir = REV4_PREV / "atlases"
    native_dir = REV4_PREV / "native"
    atlases_dir.mkdir(parents=True, exist_ok=True)
    native_dir.mkdir(parents=True, exist_ok=True)

    atlas_docs: dict[str, dict] = {}
    native_checks: list[dict] = []

    for spec in ASSET_SPECS:
        src_path = REV4_SRC / spec["source"]
        out_dir = atlases_dir / spec["id"]
        pa.render(src_path, out_dir, scale=4, columns=4, padding=1)
        atlas_doc = pa.read_json(out_dir / "atlas.json")
        atlas_docs[spec["id"]] = atlas_doc

        src_doc = pa.read_json(src_path)
        expected_size = src_doc["canvas"]
        frames = load_frame_map(src_path)
        for fname, im in frames.items():
            png_path = native_dir / f"{fname}.png"
            im.save(png_path)
            res = pa.inspect(png_path, size=expected_size, palette=src_path, binary_alpha=True)
            assert res["passed"], f"Native inspect failed for {png_path}: {res}"
            native_checks.append({"name": fname, "size": res["size"], "colors": res["visible_rgba_colors"], "passed": True})

    # Verify clockwise transition order explicitly
    for tid, prefix in [("forest_transitions", "forest_over_loam"), ("tundra_transitions", "tundra_over_path")]:
        actual = [f["name"] for f in atlas_docs[tid]["frames"]]
        expected = [f"{prefix}_{s}" for s in CLOCKWISE_SUFFIXES]
        assert actual == expected, f"Transition order mismatch for {tid}: {actual} vs {expected}"

    # Verify verbatim pixel equality for reused rev3 props across source JSON, exported native PNG, and atlas crop
    prop_checks = []
    for spec in ASSET_SPECS:
        if spec["origin"] != "reused_from_rev3":
            continue
        aid = spec["id"]
        rev3_atlas_dir = REV3_PREV / "atlases" / aid
        rev4_atlas_dir = REV4_PREV / "atlases" / aid
        doc3 = pa.read_json(rev3_atlas_dir / "atlas.json")
        doc4 = pa.read_json(rev4_atlas_dir / "atlas.json")
        sheet3 = Image.open(rev3_atlas_dir / doc3["image"]).convert("RGBA")
        sheet4 = Image.open(rev4_atlas_dir / doc4["image"]).convert("RGBA")
        assert len(doc3["frames"]) == 1 and len(doc4["frames"]) == 1
        f3, f4 = doc3["frames"][0], doc4["frames"][0]
        r3, r4 = f3["rect"], f4["rect"]
        crop3 = sheet3.crop((r3[0], r3[1], r3[0] + r3[2], r3[1] + r3[3]))
        crop4 = sheet4.crop((r4[0], r4[1], r4[0] + r4[2], r4[1] + r4[3]))
        hash3 = sha256_rgba(crop3)
        hash4 = sha256_rgba(crop4)
        assert hash3 == hash4, f"Prop pixel drift on {aid}: {hash3} vs {hash4}"
        native3 = Image.open(REV3_PREV / "native" / f"{f3['name']}.png").convert("RGBA")
        native4 = Image.open(REV4_PREV / "native" / f"{f4['name']}.png").convert("RGBA")
        assert sha256_rgba(native3) == sha256_rgba(native4) == hash4
        assert f3["pivot"] == f4["pivot"]
        prop_checks.append({
            "id": aid,
            "frame": f4["name"],
            "size": [r4[2], r4[3]],
            "pivot": f4["pivot"],
            "rgba_sha256": hash4,
            "matches_rev3_verbatim": True,
        })

    return atlas_docs, {"native_checks": native_checks, "prop_reuse_checks": prop_checks}


def render_contact_sheets() -> None:
    frames_by_name: dict[str, Image.Image] = {}
    ordered_groups: list[tuple[str, list[str]]] = []
    for spec in ASSET_SPECS:
        loaded = load_frame_map(REV4_SRC / spec["source"])
        frames_by_name.update(loaded)
        tag = "REUSED REV3" if spec["origin"] == "reused_from_rev3" else "REV4 NEW"
        ordered_groups.append((f"{spec['biome']}: {spec['id']} ({tag})", list(loaded.keys())))

    # Add ref actors
    ref_names = []
    for fn in ["wizard_idle_frame0.png", "melee_fiend.png", "spell_fire.png", "spell_ice.png"]:
        im = Image.open(REF_DIR / fn).convert("RGBA")
        key = f"ref_{Path(fn).stem}"
        frames_by_name[key] = im
        ref_names.append(key)
    ordered_groups.append(("REF ACTORS (CANONICAL RUNTIME SCALE)", ref_names))

    # Build organized contact_sheet_ma1_1x.png (with clear section rows, zero clipped text)
    pad = 14
    col_count = 6
    cell_w, cell_h = 142, 72
    total_w = pad * 2 + col_count * cell_w + (col_count - 1) * 6
    row_blocks = []
    cur_y = pad + 20
    for header, keys in ordered_groups:
        rows_needed = (len(keys) + col_count - 1) // col_count
        block_h = 14 + rows_needed * cell_h + (rows_needed - 1) * 6
        row_blocks.append((cur_y, header, keys))
        cur_y += block_h + 10
    total_h = cur_y + pad - 6

    sheet = Image.new("RGBA", (total_w, total_h), BG)
    draw = ImageDraw.Draw(sheet)
    art_common.put_text(
        sheet,
        "MA.1 REV4 FULL CONTACT SHEET - CLOCKWISE N,E,S,W + 3x3 MOTIFS + REUSED REV3 PROPS",
        (pad, pad),
        TEXT_ACCENT,
    )

    for by, header, keys in row_blocks:
        art_common.put_text(sheet, header, (pad, by), TEXT_SUB)
        for idx, key in enumerate(keys):
            r = idx // col_count
            c = idx % col_count
            x0 = pad + c * (cell_w + 6)
            y0 = by + 13 + r * (cell_h + 6)
            draw.rectangle((x0, y0, x0 + cell_w - 1, y0 + cell_h - 1), fill=PANEL_BG, outline=(40, 46, 58, 255))
            im = frames_by_name[key]
            # Clip display label concisely to fit cleanly in 104px
            short = key.replace("forest_over_loam_", "f_").replace("tundra_over_path_", "t_").replace("forest_", "f_").replace("tundra_", "t_")
            art_common.put_text(sheet, short, (x0 + cell_w // 2, y0 + cell_h - 10), TEXT_FG, align="center")
            ix = x0 + (cell_w - im.width) // 2
            iy = y0 + (cell_h - 14 - im.height) // 2 + 2
            sheet.alpha_composite(im, (ix, max(y0 + 2, iy)))

    sheet.save(REV4_PREV / "contact_sheet_ma1_1x.png")
    sheet.resize((sheet.width * 3, sheet.height * 3), Image.Resampling.NEAREST).save(REV4_PREV / "contact_sheet_ma1_3x.png")

    # 4x core props + ref actors sheet
    props = [
        ("FOREST CANOPY TREE (REUSED REV3)", frames_by_name["forest_canopy_tree"]),
        ("FOREST MOSS STUMP (REUSED REV3)", frames_by_name["forest_moss_stump"]),
        ("TUNDRA MONOLITH (REUSED REV3)", frames_by_name["tundra_frost_monolith"]),
        ("TUNDRA FROST SCRUB (REUSED REV3)", frames_by_name["tundra_frost_scrub"]),
        ("REF WIZARD (32x32)", frames_by_name["ref_wizard_idle_frame0"]),
        ("REF MELEE FIEND (32x32)", frames_by_name["ref_melee_fiend"]),
        ("REF SPELL FIRE (24x24)", frames_by_name["ref_spell_fire"]),
        ("REF SPELL ICE (24x24)", frames_by_name["ref_spell_ice"]),
    ]
    pw, ph = 240, 290
    psheet = Image.new("RGBA", (16 * 2 + 4 * pw + 3 * 12, 16 * 2 + 24 + 2 * ph + 12), BG)
    pdraw = ImageDraw.Draw(psheet)
    art_common.put_text(psheet, "MA.1 REV4 CORE PROPS (VERBATIM FROM REV3) AND CANONICAL REF ACTORS - 4X NEAREST", (16, 14), TEXT_ACCENT, scale=2)
    for idx, (label, im) in enumerate(props):
        r, c = idx // 4, idx % 4
        x0 = 16 + c * (pw + 12)
        y0 = 40 + r * (ph + 12)
        pdraw.rectangle((x0, y0, x0 + pw - 1, y0 + ph - 1), fill=PANEL_BG, outline=(44, 50, 62, 255))
        art_common.put_text(psheet, label, (x0 + pw // 2, y0 + 10), TEXT_FG, align="center")
        up = im.resize((im.width * 4, im.height * 4), Image.Resampling.NEAREST)
        psheet.alpha_composite(up, (x0 + (pw - up.width) // 2, y0 + 30 + (ph - 44 - up.height) // 2))
    psheet.save(REV4_PREV / "contact_sheet_props_core_4x.png")


def render_repetition_3x3_seams() -> None:
    fg = load_frame_map(REV4_SRC / "forest_ground.json")
    fm = load_frame_map(REV4_SRC / "forest_motif_3x3.json")
    ft = load_frame_map(REV4_SRC / "forest_transitions.json")
    tg = load_frame_map(REV4_SRC / "tundra_ground.json")
    tm_set = load_frame_map(REV4_SRC / "tundra_motif_3x3.json")
    tt = load_frame_map(REV4_SRC / "tundra_transitions.json")

    def composite_3x3(base_rows: list[list[Image.Image]], over_rows: list[list[Image.Image]] | None = None) -> Image.Image:
        out = make_grid_canvas(base_rows)
        if over_rows:
            out.alpha_composite(make_grid_canvas(over_rows))
        return out

    # Forest sub-panels
    f_mixed = composite_3x3([
        [fg["forest_ground_base"], fg["forest_ground_var_leaves"], fg["forest_ground_base"]],
        [fg["forest_ground_var_moss_ferns"], fg["forest_ground_base"], fg["forest_ground_var_leaves"]],
        [fg["forest_ground_base"], fg["forest_ground_var_moss_ferns"], fg["forest_ground_base"]],
    ])
    f_motif = composite_3x3([[fm[f"forest_motif_r{r}c{c}"] for c in range(3)] for r in range(3)])
    f_clear = composite_3x3(
        [[fg["forest_loam_fill"] for _ in range(3)] for _ in range(3)],
        [
            [ft["forest_over_loam_corner_nw"], ft["forest_over_loam_edge_n"], ft["forest_over_loam_corner_ne"]],
            [ft["forest_over_loam_edge_w"], None, ft["forest_over_loam_edge_e"]],
            [ft["forest_over_loam_corner_sw"], ft["forest_over_loam_edge_s"], ft["forest_over_loam_corner_se"]],
        ],
    )
    f_ljunc = composite_3x3(
        [
            [fg["forest_loam_fill"], fg["forest_loam_fill"], fg["forest_ground_base"]],
            [fg["forest_loam_fill"], fg["forest_loam_fill"], fg["forest_loam_fill"]],
            [fg["forest_ground_var_leaves"], fg["forest_loam_fill"], fg["forest_loam_fill"]],
        ],
        [
            [ft["forest_over_loam_edge_n"], ft["forest_over_loam_inner_ne"], None],
            [None, ft["forest_over_loam_inner_sw"], ft["forest_over_loam_edge_n"]],
            [None, ft["forest_over_loam_edge_w"], None],
        ],
    )

    # Tundra sub-panels
    t_mixed = composite_3x3([
        [tg["tundra_ground_base"], tg["tundra_ground_var_frost"], tg["tundra_ground_base"]],
        [tg["tundra_ground_var_lichen"], tg["tundra_ground_base"], tg["tundra_ground_var_frost"]],
        [tg["tundra_ground_base"], tg["tundra_ground_var_lichen"], tg["tundra_ground_base"]],
    ])
    t_motif = composite_3x3([[tm_set[f"tundra_motif_r{r}c{c}"] for c in range(3)] for r in range(3)])
    t_clear = composite_3x3(
        [[tg["tundra_frost_path_fill"] for _ in range(3)] for _ in range(3)],
        [
            [tt["tundra_over_path_corner_nw"], tt["tundra_over_path_edge_n"], tt["tundra_over_path_corner_ne"]],
            [tt["tundra_over_path_edge_w"], None, tt["tundra_over_path_edge_e"]],
            [tt["tundra_over_path_corner_sw"], tt["tundra_over_path_edge_s"], tt["tundra_over_path_corner_se"]],
        ],
    )
    t_ljunc = composite_3x3(
        [
            [tg["tundra_frost_path_fill"], tg["tundra_frost_path_fill"], tg["tundra_ground_base"]],
            [tg["tundra_frost_path_fill"], tg["tundra_frost_path_fill"], tg["tundra_frost_path_fill"]],
            [tg["tundra_ground_var_frost"], tg["tundra_frost_path_fill"], tg["tundra_frost_path_fill"]],
        ],
        [
            [tt["tundra_over_path_edge_n"], tt["tundra_over_path_inner_ne"], None],
            [None, tt["tundra_over_path_inner_sw"], tt["tundra_over_path_edge_n"]],
            [None, tt["tundra_over_path_edge_w"], None],
        ],
    )

    # Forest <-> Tundra Biome Junction 3x3
    ft_junc = composite_3x3(
        [
            [tg["tundra_ground_base"], tg["tundra_ground_var_frost"], fg["forest_ground_base"]],
            [tg["tundra_ground_var_lichen"], fg["forest_ground_var_leaves"], fg["forest_ground_var_moss_ferns"]],
            [fg["forest_ground_base"], fg["forest_ground_var_moss_ferns"], fg["forest_ground_base"]],
        ],
        [
            [None, ft["forest_over_loam_edge_e"], None],
            [ft["forest_over_loam_edge_s"], ft["forest_over_loam_corner_se"], None],
            [None, None, None],
        ],
    )

    grid = [
        [
            ("F: MIXED 3x3", f_mixed),
            ("F: MOTIF 3x3", f_motif),
            ("F: CLEARING + CORNERS", f_clear),
            ("F: L-JUNCTION SEAM", f_ljunc),
            ("BIOME: TUNDRA/FOREST", ft_junc),
        ],
        [
            ("T: MIXED 3x3", t_mixed),
            ("T: MOTIF 3x3", t_motif),
            ("T: CLEARING + CORNERS", t_clear),
            ("T: L-JUNCTION SEAM", t_ljunc),
            ("SCENE NOTE", None),
        ],
    ]

    pad, header_h, label_h = 16, 26, 15
    cw, ch = 152, 96 + label_h + 10
    w = pad * 2 + 5 * cw + 4 * 10
    h = pad * 2 + header_h + 2 * ch + 12
    sheet = Image.new("RGBA", (w, h), BG)
    draw = ImageDraw.Draw(sheet)
    art_common.put_text(
        sheet,
        "MA.1 REV4 3x3 REPETITION, CLOCKWISE CORNERS, L-JUNCTION, AND BIOME SEAMS",
        (pad, pad),
        TEXT_ACCENT,
    )
    for r_i, row in enumerate(grid):
        y0 = pad + header_h + r_i * (ch + 12)
        for c_i, (label, img) in enumerate(row):
            x0 = pad + c_i * (cw + 10)
            draw.rectangle((x0, y0, x0 + cw - 1, y0 + ch - 1), fill=PANEL_BG, outline=(42, 48, 60, 255))
            art_common.put_text(sheet, label, (x0 + 6, y0 + 5), TEXT_FG)
            if img is not None:
                sheet.alpha_composite(img, (x0 + (cw - img.width) // 2, y0 + label_h + 4))
            else:
                art_common.put_text(sheet, "3x3 BASE/VAR SEAMS", (x0 + 8, y0 + 30), TEXT_SUB)
                art_common.put_text(sheet, "3x3 MOTIF R0C0..R2C2", (x0 + 8, y0 + 44), TEXT_SUB)
                art_common.put_text(sheet, "12 CLOCKWISE FRAMES", (x0 + 8, y0 + 58), TEXT_SUB)
                art_common.put_text(sheet, "VERIFIED N,E,S,W", (x0 + 8, y0 + 72), TEXT_ACCENT)

    sheet.save(REV4_PREV / "repetition_3x3_seams_1x.png")
    sheet.resize((sheet.width * 3, sheet.height * 3), Image.Resampling.NEAREST).save(REV4_PREV / "repetition_3x3_seams_3x.png")


def render_scenes_and_comparisons() -> list[dict]:
    scenes_dir = REV4_PREV / "scenes"
    specs = [
        ("scene_forest_sample.json", scenes_dir / "forest_sample"),
        ("scene_tundra_sample.json", scenes_dir / "tundra_sample"),
        ("scene_biome_junction_sample.json", scenes_dir / "biome_junction_sample"),
    ]
    scene_checks = []
    for recipe_name, out_dir in specs:
        res = tm.generate(REV4_SRC / recipe_name, out_dir, scale=3)
        chk = pa.inspect(out_dir / "preview.png", scale=3)
        assert chk["passed"], f"Scene preview scale=3 check failed for {out_dir}: {chk}"
        scene_checks.append({"scene": recipe_name, "size": res["size"], "preview_scale3_passed": True})

    # Scene Preview: Forest vs Tundra side-by-side
    f_sc = Image.open(scenes_dir / "forest_sample/scene.png").convert("RGBA")
    t_sc = Image.open(scenes_dir / "tundra_sample/scene.png").convert("RGBA")
    pad = 16
    w = pad * 3 + f_sc.width + t_sc.width
    h = pad * 2 + 34 + f_sc.height
    comp = Image.new("RGBA", (w, h), BG)
    art_common.put_text(comp, "MA.1 REV4 FOREST VS TUNDRA - SCENE PREVIEW (NON-RUNTIME)", (pad, pad), TEXT_ACCENT)
    art_common.put_text(comp, "FOREST (384x256): HORIZONTAL MOSS + 3x3 MOTIF + REUSED REV3 PROPS", (pad, pad + 16), TEXT_FG)
    art_common.put_text(comp, "TUNDRA (384x256): PERMAFROST STRATA + VEILED FROST + REUSED REV3 PROPS", (pad * 2 + f_sc.width, pad + 16), TEXT_FG)
    comp.alpha_composite(f_sc, (pad, pad + 28))
    comp.alpha_composite(t_sc, (pad * 2 + f_sc.width, pad + 28))
    comp.save(REV4_PREV / "scene_comparison_forest_vs_tundra_1x.png")
    comp.resize((comp.width * 3, comp.height * 3), Image.Resampling.NEAREST).save(REV4_PREV / "scene_comparison_forest_vs_tundra_3x.png")

    # Biome Junction preview
    j_sc = Image.open(scenes_dir / "biome_junction_sample/scene.png").convert("RGBA")
    jw = j_sc.width + pad * 2
    jh = j_sc.height + pad * 2 + 26
    jc = Image.new("RGBA", (jw, jh), BG)
    art_common.put_text(jc, "MA.1 REV4 BIOME JUNCTION (320x192) - SCENE PREVIEW (NON-RUNTIME)", (pad, pad), TEXT_ACCENT)
    jc.alpha_composite(j_sc, (pad, pad + 20))
    jc.save(REV4_PREV / "scene_biome_junction_1x.png")
    jc.resize((jc.width * 3, jc.height * 3), Image.Resampling.NEAREST).save(REV4_PREV / "scene_biome_junction_3x.png")

    # Same-size REV3 vs REV4 side-by-side comparison at 3x (exact 1:1 layout scale!)
    r3_f = Image.open(REV3_PREV / "scenes/forest_sample/scene.png").convert("RGBA")
    r3_t = Image.open(REV3_PREV / "scenes/tundra_sample/scene.png").convert("RGBA")
    r3_j = Image.open(REV3_PREV / "scenes/biome_junction_sample/scene.png").convert("RGBA")
    assert r3_f.size == f_sc.size and r3_t.size == t_sc.size and r3_j.size == j_sc.size, "rev3 vs rev4 scene sizes must match!"

    cw = pad * 3 + f_sc.width * 2
    ch = pad * 2 + 28 + (f_sc.height + 22) + (t_sc.height + 22) + (j_sc.height + 22)
    cmp_1x = Image.new("RGBA", (cw, ch), BG)
    art_common.put_text(cmp_1x, "REV3 VS REV4 SAME-SIZE SCENE COMPARISON (SCENE PREVIEW, NON-RUNTIME)", (pad, pad), TEXT_ACCENT)
    rows = [
        ("FOREST SCENE (384x256)", r3_f, f_sc),
        ("TUNDRA SCENE (384x256)", r3_t, t_sc),
        ("BIOME JUNCTION (320x192)", r3_j, j_sc),
    ]
    ry = pad + 24
    for title, left_im, right_im in rows:
        art_common.put_text(cmp_1x, f"REV3 - {title}", (pad, ry), TEXT_SUB)
        art_common.put_text(cmp_1x, f"REV4 - {title}", (pad * 2 + f_sc.width, ry), TEXT_ACCENT)
        cmp_1x.alpha_composite(left_im, (pad, ry + 12))
        cmp_1x.alpha_composite(right_im, (pad * 2 + f_sc.width, ry + 12))
        ry += left_im.height + 22
    cmp_1x.resize((cmp_1x.width * 3, cmp_1x.height * 3), Image.Resampling.NEAREST).save(REV4_PREV / "rev3_vs_rev4_comparison_3x.png")

    return scene_checks


def write_synchronized_manifest(atlas_docs: dict[str, dict]) -> dict:
    assets_list = []
    for spec in ASSET_SPECS:
        aid = spec["id"]
        src_path = REV4_SRC / spec["source"]
        atlas_doc = atlas_docs[aid]
        frame_records = []
        frame_names = []
        for idx, rec in enumerate(atlas_doc["frames"]):
            frame_names.append(rec["name"])
            frame_records.append({
                "index": idx,
                "name": rec["name"],
                "rect": rec["rect"],
                "duration_ms": rec["duration_ms"],
                "pivot": rec["pivot"],
            })
        entry = {
            "id": aid,
            "biome": spec["biome"],
            "material": spec["material"],
            "role": spec["role"],
            "origin": spec["origin"],
            "source": f"assets/sources/map_art_pass/ma1/rev4/{spec['source']}",
            "atlas": f"docs/previews/map_art_pass/ma1/rev4/atlases/{aid}/atlas.json",
            "canvas": pa.read_json(src_path)["canvas"],
            "pivot": pa.read_json(src_path)["pivot"],
            "frames": frame_names,
            "frame_records": frame_records,
        }
        if spec["origin"] == "reused_from_rev3":
            entry["reused_from"] = spec["reused_source"]
        if aid in ("forest_ground", "tundra_ground"):
            entry["generator_helper"] = "assets/sources/map_art_pass/ma1/rev4/build_ma1_rev4.py"
        if aid in ("forest_transitions", "tundra_transitions"):
            entry["frame_order_convention"] = "clockwise_n_e_s_w_then_outer_corners_then_inner_corners"
            entry["frame_count"] = 12
        assets_list.append(entry)

    # Canonical shared ref actors
    for aid, fn, mat, role, origin, canvas, pivot in [
        ("ref_wizard_idle_frame0", "wizard_idle_frame0.png", "original_game_wizard", "scale_and_combat_readability_actor", "reused_from_assets/textures/characters/wizard.png_frame0", [32, 32], [16, 29]),
        ("ref_melee_fiend", "melee_fiend.png", "original_game_enemy", "scale_and_combat_readability_enemy", "reused_from_assets/textures/enemies/melee_fiend.png", [32, 32], [16, 29]),
        ("ref_spell_fire", "spell_fire.png", "original_game_firebolt", "combat_readability_projectile", "reused_from_assets/textures/projectiles/spell_fire.png", [24, 24], [12, 12]),
        ("ref_spell_ice", "spell_ice.png", "original_game_ice_bolt", "combat_readability_projectile", "reused_from_assets/textures/projectiles/spell_ice.png", [24, 24], [12, 12]),
    ]:
        assets_list.append({
            "id": aid,
            "biome": "SHARED",
            "material": mat,
            "role": role,
            "origin": origin,
            "source": f"assets/sources/map_art_pass/ma1/ref_actors/{fn}",
            "canvas": canvas,
            "pivot": pivot,
        })

    manifest = {
        "version": 1,
        "pass": "MA.1",
        "revision": "rev4",
        "previous_revisions": ["rev1", "rev2", "rev3 (all retained intact)"],
        "task": "SS-042",
        "errata_fixed": {
            "rev3_brief_transition_count": "Corrected rev3/STYLE_BRIEF.md statement of 10 frames/biome to actual 12 clockwise frames/biome.",
            "rev3_manifest_frame_order": "Synchronized source JSON, atlas.json, and manifest.json to strict clockwise N,E,S,W order with index/rect/pivot records.",
        },
        "scope": "Targeted MA.1 rev4 ground/motif/metadata rework keeping all 4 rev3 props verbatim, pending Codex review & SS-043",
        "source_root": "assets/sources/map_art_pass/ma1/rev4",
        "preview_root": "docs/previews/map_art_pass/ma1/rev4",
        "assets": assets_list,
    }
    manifest_path = REV4_SRC / "manifest.json"
    pa.write_json(manifest_path, manifest)

    # Cross-check manifest matches atlas.json 100%
    written = pa.read_json(manifest_path)
    for entry in written["assets"]:
        if "atlas" not in entry:
            continue
        adoc = pa.read_json(ROOT / entry["atlas"])
        assert entry["frames"] == [f["name"] for f in adoc["frames"]], f"Frame name list mismatch in {entry['id']}"
        for idx, (mr, ar) in enumerate(zip(entry["frame_records"], adoc["frames"])):
            assert mr["index"] == idx
            assert mr["name"] == ar["name"]
            assert mr["rect"] == ar["rect"]
            assert mr["pivot"] == ar["pivot"]
            assert mr["duration_ms"] == ar["duration_ms"]
    return written


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--study-only", action="store_true")
    args = parser.parse_args()

    study_report = render_ground_study()
    if args.study_only:
        print(json.dumps(study_report, indent=2))
        return

    atlas_docs, checks = render_atlases_and_native()
    render_contact_sheets()
    render_repetition_3x3_seams()
    scene_checks = render_scenes_and_comparisons()
    manifest = write_synchronized_manifest(atlas_docs)

    summary = {
        "ground_stats": study_report["ground_stats"],
        "native_count": len(checks["native_checks"]),
        "native_all_passed": all(c["passed"] for c in checks["native_checks"]),
        "prop_reuse_checks": checks["prop_reuse_checks"],
        "scene_checks": scene_checks,
        "manifest_assets_with_atlases": sum(1 for a in manifest["assets"] if "atlas" in a),
        "manifest_synced_with_atlases": True,
    }
    print(json.dumps(summary, indent=2))


if __name__ == "__main__":
    main()
