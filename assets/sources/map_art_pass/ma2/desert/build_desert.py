#!/usr/bin/env python3
"""
Author and build MA.2 Desert terrain (ground, 3x3 motif, 12 clockwise transitions).
Uses ma2_common shared helpers for seamless toroidal washes, clockwise transitions,
ground study, seam verification, atlas rendering, and native PNG export.
"""

from __future__ import annotations

import argparse
import math
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[5]
SHARED_DIR = ROOT / "assets/sources/map_art_pass/ma2/shared"
sys.path.insert(0, str(SHARED_DIR))

import ma2_common as mc  # noqa: E402

DESERT_SRC = ROOT / "assets/sources/map_art_pass/ma2/desert"
DESERT_PREV = ROOT / "docs/previews/map_art_pass/ma2/desert"


def _torus_periodic_wash(
    w: int,
    h: int,
    val_fn,
    seed: int = 409,
    gx1: int = 2,
    gy1: int = 2,
    gx2: int = 4,
    gy2: int = 4,
    gx3: int = 7,
    gy3: int = 7,
) -> list[list[str]]:
    """
    100% periodic toroidal wash on [0,1)^2 (zero non-integer shear so tile borders
    wrap seamlessly with C1/C-inf continuity across x=31->0 and y=31->0).
    """
    g = mc.new_canvas(w, h, ".")
    for y in range(h):
        vc = y / h
        for x in range(w):
            uc = x / w
            wu = (uc + 0.16 * mc._torus_noise(uc, vc, gx1, gy1, seed + 7)) % 1.0
            wv = (vc + 0.16 * mc._torus_noise(uc, vc, gx1, gy1, seed + 19)) % 1.0
            n1 = mc._torus_noise(wu, wv, gx1, gy1, seed)
            n2 = mc._torus_noise(wu, wv, gx2, gy2, seed + 31)
            n3 = mc._torus_noise((uc + 0.37) % 1.0, (vc + 0.61) % 1.0, gx3, gy3, seed + 53)
            grain = 0.05 * mc._hash2(x % w, y % h, seed + 97)
            val = 0.52 * n1 + 0.32 * n2 + 0.16 * n3 + grain
            g[y][x] = val_fn(val, x, y, uc, vc)
    return g


def _diagonal_dune_ripple(uc: float, vc: float) -> float:
    """Periodic curved oblique wind-ripple field on [0,1)^2 (smooth long dunes, zero horizontal stripes)."""
    ax = 2.0 * math.pi * uc
    ay = 2.0 * math.pi * vc
    warp = 0.70 * math.sin(ax - ay + 0.5) + 0.30 * math.cos(ax + ay - 0.8)
    phase = 2.0 * ax + 1.0 * ay + warp
    return 0.65 * math.sin(phase) + 0.25 * math.cos(ax - 2.0 * ay + 0.4)


def build_desert_substrate() -> list[list[str]]:
    """
    Muted mid-value warm ochre desert sand ('m' dominant ~49%, soft 'd' troughs,
    'l' swells, curved oblique ripples). Zero horizontal stripes, zero tile seams,
    >= 2 colors on all 4 borders, and zero white/cream glare so spells pop.
    """
    sub = _torus_periodic_wash(
        32,
        32,
        lambda v, x, y, uc, vc: (
            "d"
            if (v + 0.22 * _diagonal_dune_ripple(uc, vc)) < -0.15
            else ("l" if (v + 0.22 * _diagonal_dune_ripple(uc, vc)) > 0.17 else "m")
        ),
        seed=409,
    )
    # Apply subtle micro-grain directly on substrate so base, vars, and 3x3 motif share 0 perimeter diffs
    for bx, by, pat in [
        (5, 7, ["Ll"]),
        (21, 13, ["lL"]),
        (12, 24, ["md"]),
        (27, 31, ["dl"]),
    ]:
        mc.stamp_pattern(sub, bx, by, pat, wrap=True)
    return sub


def build_desert_ground() -> list[tuple[str, list[str]]]:
    W, H = 32, 32

    # 1. desert_ground_base: calm muted ochre wind-rippled sand with subtle micro-grain
    base = build_desert_substrate()

    # 2. desert_ground_var_cracked_clay: dry cracked terracotta/clay basin feathered into sand
    clay = build_desert_substrate()
    mc.paint_curved_patch(
        clay,
        14.5,
        14.5,
        9.6,
        6.8,
        -0.32,
        lambda eff, ux, uy, x, y: (
            "u" if eff < 0.38 else ("w" if eff < 0.60 else ("e" if eff < 0.85 else None))
        ),
        seed=1.7,
        wrap=True,
    )
    mc.paint_curved_patch(
        clay,
        21.0,
        18.5,
        6.8,
        5.0,
        0.24,
        lambda eff, ux, uy, x, y: "k" if eff < 0.28 else ("u" if eff < 0.60 else ("e" if eff < 0.86 else None)),
        seed=4.2,
        wrap=True,
    )
    # Softened mud-crack fissures + warm terracotta flakes inside basin (no harsh K pit dots)
    mc.stamp_pattern(
        clay,
        10,
        12,
        [
            "..k..R..",
            ".kukw...",
            "k.u..k.r",
            "..kww.k.",
            ".k..k...",
        ],
        wrap=True,
    )
    mc.stamp_pattern(
        clay,
        18,
        16,
        [
            ".rk.k.",
            "kukw..",
            "..k.w.",
        ],
        wrap=True,
    )

    # 3. desert_ground_var_pebble_drift: curved wind-blown sand drift + sandstone pebbles & arid grass
    pebble = build_desert_substrate()
    mc.paint_curved_patch(
        pebble,
        15.0,
        15.0,
        9.8,
        6.6,
        0.28,
        lambda eff, ux, uy, x, y: "L" if eff < 0.42 else ("l" if eff < 0.80 else None),
        seed=3.1,
        wrap=True,
    )
    # Clustered desert sandstone pebbles & tiny dry grass wisps
    mc.stamp_pattern(
        pebble,
        9,
        12,
        [
            ".RS.",
            "rSsK",
            ".K..",
        ],
        wrap=True,
    )
    mc.stamp_pattern(
        pebble,
        19,
        18,
        [
            ".Ss.",
            "sK.r",
            "..sK",
        ],
        wrap=True,
    )
    mc.stamp_pattern(
        pebble,
        20,
        9,
        [
            ".Y.",
            "yYy",
            ".K.",
        ],
        wrap=True,
    )
    mc.stamp_pattern(
        pebble,
        13,
        21,
        [
            "Y.y",
            ".yK",
        ],
        wrap=True,
    )

    # 4. desert_hardpan_fill: calm compacted arid hardpan earth for combat arena clarity (>=2 border colors)
    hardpan = _torus_periodic_wash(
        W,
        H,
        lambda v, x, y, uc, vc: "k" if v < -0.18 else ("w" if v > 0.22 else "u"),
        seed=523,
        gx1=3,
        gy1=3,
        gx2=5,
        gy2=5,
        gx3=8,
        gy3=8,
    )
    for hx, hy, pat in [
        (6, 11, [".r", "uk"]),
        (21, 14, ["er", ".k"]),
        (14, 24, [".e", "k."]),
        (25, 25, ["r.", ".k"]),
    ]:
        mc.stamp_pattern(hardpan, hx, hy, pat, wrap=True)

    return [
        ("desert_ground_base", mc.to_rows(base)),
        ("desert_ground_var_cracked_clay", mc.to_rows(clay)),
        ("desert_ground_var_pebble_drift", mc.to_rows(pebble)),
        ("desert_hardpan_fill", mc.to_rows(hardpan)),
    ]


def build_desert_motif_3x3(base_tile: list[list[str]]) -> list[tuple[str, list[str]]]:
    """
    96x96 desert macro motif rooted in exact 3x3 tiled desert_ground_base so outer perimeter
    matches base pixel-for-pixel, while internal seams (x/y=32,64) carry sweeping wind-carved
    sand ridges, cracked terracotta basins, and sandstone pebble clusters across borders.
    Uses organic domain-warped noise + irregular curved strokes (no sharp oval cutouts).
    """
    g = mc.tile_3x3(base_tile)

    def _ragged_ellipse(
        cx: float,
        cy: float,
        rx: float,
        ry: float,
        tilt: float,
        band_fn,
        seed: float,
    ) -> None:
        ca, sa = math.cos(tilt), math.sin(tilt)
        s_int = int(round(seed * 100))
        for y in range(6, 90):
            for x in range(6, 90):
                dx, dy = x - cx, y - cy
                ux = (dx * ca + dy * sa) / rx
                uy = (-dx * sa + dy * ca) / ry
                dist = math.hypot(ux, uy)
                n_warp = 0.28 * mc._torus_noise((x / 96.0), (y / 96.0), 8, 8, s_int) + 0.14 * mc._torus_noise(
                    (x / 96.0), (y / 96.0), 14, 14, s_int + 17
                )
                eff = dist - n_warp
                ch = band_fn(eff, ux, uy, x, y)
                if ch is not None:
                    g[y][x] = ch

    # Sweeping curved dune troughs & sand ridges crossing internal seams x=32,64 & y=32,64
    for cx, cy, rx, ry, tilt, ch, seed in [
        (33.0, 27.0, 21.0, 11.5, -0.42, "d", 0.8),
        (63.0, 62.0, 22.0, 12.0, -0.35, "d", 2.1),
        (55.0, 27.0, 19.5, 10.5, -0.40, "l", 3.4),
        (29.0, 64.0, 19.0, 10.5, -0.30, "l", 4.5),
    ]:
        _ragged_ellipse(cx, cy, rx, ry, tilt, lambda eff, ux, uy, x, y, c=ch: c if eff < 0.82 else None, seed)

    # Cracked terracotta hardpan basins spanning internal tile seams cleanly (feathered irregular edges)
    for cx, cy, rx, ry, tilt, seed in [
        (33.0, 34.0, 15.5, 8.8, -0.34, 1.4),
        (65.0, 65.0, 14.5, 8.4, 0.26, 3.2),
        (63.0, 31.0, 12.0, 7.0, -0.22, 5.1),
    ]:
        _ragged_ellipse(
            cx,
            cy,
            rx,
            ry,
            tilt,
            lambda eff, ux, uy, x, y: (
                "k" if eff < 0.26 else ("u" if eff < 0.56 else ("w" if eff < 0.72 else ("e" if eff < 0.88 else None)))
            ),
            seed,
        )

    # Wind-carved light ochre sand crests near dune lips (subtle 'L' feathered with 'l', tiny 2px 'h' crest accent)
    for cx, cy, rx, ry, tilt, seed in [
        (46.0, 48.0, 15.0, 5.8, -0.44, 2.3),
        (26.0, 48.0, 11.5, 4.8, -0.38, 4.9),
        (67.0, 48.0, 12.0, 5.0, -0.34, 1.9),
    ]:
        _ragged_ellipse(
            cx,
            cy,
            rx,
            ry,
            tilt,
            lambda eff, ux, uy, x, y: "L" if eff < 0.48 else ("l" if eff < 0.82 else None),
            seed,
        )

    # Tiny crisp wind-crest glints & softened clay cracks crossing seams x=32,64 / y=32,64
    for px, py, pat in [
        (43, 45, ["hL.", ".L."]),
        (66, 46, [".Lh", ".L."]),
        (29, 31, [".k..R.", "kukw..", "..k.r.", ".k..w."]),
        (62, 63, [".rk.k.", "kukw..", ".k..w."]),
        (61, 29, [".k.R.", "kukw.", "..k.."]),
    ]:
        mc.stamp_pattern(g, px, py, pat, wrap=False)

    # Sandstone pebbles & arid grass tufts tucked along basin edges across seams
    for px, py, pat in [
        (28, 63, [".RS.", "rSsK", ".K.."]),
        (63, 36, [".Ss.", "sK.r", ".Y.y"]),
        (48, 30, [".Y.", "yYy", ".K."]),
        (36, 66, ["Y.y", ".yK"]),
        (54, 62, [".rS.", "RSsK"]),
    ]:
        mc.stamp_pattern(g, px, py, pat, wrap=False)

    return mc.slice_motif_3x3(g, "desert_motif")


def verify_motif_perimeter(base_rows: list[str], motif_frames: list[tuple[str, list[str]]]) -> None:
    """Asserts 96x96 motif outer perimeter matches 3x3 tiled base_rows pixel-for-pixel."""
    base_grid = [list(r) for r in base_rows]
    tiled = mc.tile_3x3(base_grid)
    full = [[None for _ in range(96)] for _ in range(96)]
    for idx, (_fname, rows) in enumerate(motif_frames):
        r, c = idx // 3, idx % 3
        for yy in range(32):
            for xx in range(32):
                full[r * 32 + yy][c * 32 + xx] = rows[yy][xx]

    for x in range(96):
        assert full[0][x] == tiled[0][x], f"Top perimeter mismatch at x={x}"
        assert full[95][x] == tiled[95][x], f"Bottom perimeter mismatch at x={x}"
    for y in range(96):
        assert full[y][0] == tiled[y][0], f"Left perimeter mismatch at y={y}"
        assert full[y][95] == tiled[y][95], f"Right perimeter mismatch at y={y}"


def build_and_render_terrain(study_only: bool = False) -> None:
    DESERT_SRC.mkdir(parents=True, exist_ok=True)
    DESERT_PREV.mkdir(parents=True, exist_ok=True)

    ground_frames = build_desert_ground()
    ground_path = mc.save_grid(
        DESERT_SRC,
        "desert_ground.json",
        "desert_ground",
        [32, 32],
        [16, 16],
        "desert_terrain",
        ground_frames,
    )

    base_grid = [list(r) for r in ground_frames[0][1]]
    motif_frames = build_desert_motif_3x3(base_grid)
    verify_motif_perimeter(ground_frames[0][1], motif_frames)
    motif_path = mc.save_grid(
        DESERT_SRC,
        "desert_motif_3x3.json",
        "desert_motif_3x3",
        [32, 32],
        [16, 16],
        "desert_terrain",
        motif_frames,
    )

    trans_frames = mc.build_clockwise_transitions(
        base_grid,
        lambda kind: {"shadow": "K", "dark_rim": "d", "sun_rim": "L"}[kind],
        "desert_over_hardpan",
        phase_offset=0.7,
    )
    trans_path = mc.save_grid(
        DESERT_SRC,
        "desert_transitions.json",
        "desert_transitions",
        [32, 32],
        [16, 16],
        "desert_terrain",
        trans_frames,
    )

    stats = mc.render_ground_study_sheet(
        "DESERT",
        ground_path,
        motif_path,
        "desert_ground_base",
        "desert_ground_var_cracked_clay",
        "desert_ground_var_pebble_drift",
        "desert_motif",
        DESERT_PREV,
    )
    mc.render_seam_sheet(
        "DESERT",
        ground_path,
        motif_path,
        trans_path,
        "desert_ground_base",
        "desert_ground_var_cracked_clay",
        "desert_ground_var_pebble_drift",
        "desert_hardpan_fill",
        "desert_motif",
        "desert_over_hardpan",
        DESERT_PREV,
    )
    print("Desert terrain stats:", stats)
    if study_only:
        return

    manifest = mc.load_manifest()
    desert_entries = [a for a in manifest["assets"] if a["biome"] == "DESERT"]
    all_checks = []
    for entry in desert_entries:
        all_checks.extend(mc.render_asset_to_atlas_and_native(entry))
    assert len(all_checks) == 29, f"Expected 29 Desert frames, got {len(all_checks)}"

    # Verify strict clockwise order on desert_transitions
    trans_doc = mc.pa.read_json(ROOT / desert_entries[2]["atlas"])
    expected_trans = [f"desert_over_hardpan_{s}" for s in mc.CLOCKWISE_SUFFIXES]
    actual_trans = [f["name"] for f in trans_doc["frames"]]
    assert actual_trans == expected_trans, f"Transition order mismatch: {actual_trans}"

    mc.render_family_contact_sheet("DESERT (29 FRAMES)", desert_entries, DESERT_PREV)
    scene_res = mc.render_and_check_scene(
        DESERT_SRC / "scene_desert_sample.json",
        DESERT_PREV / "scenes/desert_sample",
        "MA.2 DESERT SAMPLE (384x256)",
    )
    print(f"Desert full build OK: {len(all_checks)} frames verified, scene={scene_res}")


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--study-only", action="store_true")
    args = parser.parse_args()
    build_and_render_terrain(study_only=args.study_only)


if __name__ == "__main__":
    main()
