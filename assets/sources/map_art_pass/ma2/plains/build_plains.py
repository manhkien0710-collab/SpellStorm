#!/usr/bin/env python3
"""
MA.2 Worker A — Plains family builder & verifier.

- Authors 29 original native pixel frames for Plains:
  - plains_ground.json (4)
  - plains_motif_3x3.json (9)
  - plains_transitions.json (12)
  - plains_prop_meadow_shrub.json (32x28, [16,28])
  - plains_prop_tall_grass_tuft.json (24x24, [12,24])
  - plains_prop_wildflower_patch.json (28x20, [14,20])
  - plains_prop_field_stone.json (32x24, [16,24])
- Verifies >=2 colors on all 4 borders of ground tiles, and outer 96x96 perimeter parity
  of plains_motif_3x3 against 3x3 plains_ground_base.
- Renders atlases, native PNGs, pixel_art.py inspect, ground study, seam sheet, contact sheet,
  and scene_plains_sample.json (12x8 = 384x256).
"""

from __future__ import annotations

import argparse
import json
import math
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[5]
SHARED_DIR = ROOT / "assets/sources/map_art_pass/ma2/shared"
sys.path.insert(0, str(SHARED_DIR))

import ma2_common as mc  # noqa: E402

PLAINS_SRC = ROOT / "assets/sources/map_art_pass/ma2/plains"
PLAINS_PREV = ROOT / "docs/previews/map_art_pass/ma2/plains"


def _plains_substrate() -> list[list[str]]:
    """
    Calm sunlit golden-sage meadow wash with balanced oblique multi-octave swells
    (zero vertical/horizontal columnar streaks) and >=2 colors on all 4 borders.
    """
    return mc.paint_organic_wash_field(
        32,
        32,
        lambda v, x, y: "d" if v < -0.14 else ("l" if v > 0.14 else "m"),
        seed=681,
        aspect_x=1.2,
    )


def _paint_feathered_patch(
    grid: list[list[str]],
    cx: float,
    cy: float,
    rx: float,
    ry: float,
    tilt: float,
    inner_ch: str,
    feather_ch: str,
    seed: float = 0.0,
    wrap: bool = False,
) -> None:
    """Organic irregular patch with feathered ragged boundary (no stamped oval circles)."""
    h, w = len(grid), len(grid[0])
    ca, sa = math.cos(tilt), math.sin(tilt)
    tau = 2.0 * math.pi
    for y in range(h):
        ay = tau * y / h
        for x in range(w):
            ax = tau * x / w
            dx, dy = x - cx, y - cy
            if wrap:
                if dx > w / 2:
                    dx -= w
                elif dx < -w / 2:
                    dx += w
                if dy > h / 2:
                    dy -= h
                elif dy < -h / 2:
                    dy += h
            ux = (dx * ca + dy * sa) / rx
            uy = (-dx * sa + dy * ca) / ry
            dist = math.hypot(ux, uy)
            wobble = (
                0.20 * math.sin(2.0 * ax + 3.0 * ay + seed)
                + 0.14 * math.cos(3.0 * ax - 2.0 * ay + seed * 1.7)
                + 0.09 * math.sin(6.0 * ax + 5.0 * ay - seed * 0.8)
            )
            tooth = 0.08 * mc._hash2(x, y, int(seed * 100) + 13)
            eff = dist - wobble - tooth
            if eff < 0.56:
                grid[y][x] = inner_ch
            elif eff < 0.88:
                grid[y][x] = feather_ch


def build_plains_ground() -> list[tuple[str, list[str]]]:
    W, H = 32, 32

    # 1. Base: calm sunlit sage-green meadow + sparse micro grass-blade wisps
    base = _plains_substrate()
    for bx, by, pat in [
        (5, 6, [".L", "ld"]),
        (22, 10, ["L.", "dm"]),
        (12, 22, [".L", "md"]),
        (26, 25, ["lL", ".d"]),
    ]:
        mc.stamp_pattern(base, bx, by, pat)

    # 2. Variant 1: plains_ground_var_wildflowers — subtle curved swells + small muted meadow petals (low stdL/maxL)
    wildflowers = _plains_substrate()
    _paint_feathered_patch(wildflowers, 14.0, 14.5, 9.2, 6.4, -0.35, "l", "m", seed=1.7, wrap=True)
    _paint_feathered_patch(wildflowers, 21.0, 18.5, 6.4, 4.6, 0.42, "e", "m", seed=3.9, wrap=True)
    mc.stamp_pattern(wildflowers, 8, 12, [
        "y.",
        "yd",
    ])
    mc.stamp_pattern(wildflowers, 17, 14, [
        ".V",
        "vd",
    ])
    mc.stamp_pattern(wildflowers, 22, 19, [
        "y.",
        "ed",
    ])
    mc.stamp_pattern(wildflowers, 12, 20, [
        ".v",
        "Vd",
    ])
    mc.stamp_pattern(wildflowers, 19, 9, [
        "L.",
        "yl",
    ])

    # 3. Variant 2: plains_ground_var_clover_tussock — feathered olive-clover hollow + 3-leaf clovers & tussock + pebble
    clover = _plains_substrate()
    _paint_feathered_patch(clover, 15.0, 15.5, 9.2, 6.2, 0.28, "e", "d", seed=2.8, wrap=True)
    _paint_feathered_patch(clover, 20.0, 12.0, 6.2, 4.4, -0.30, "l", "m", seed=5.1, wrap=True)
    mc.stamp_pattern(clover, 8, 12, [
        ".lL..",
        "LlmL.",
        ".dDd.",
    ])
    mc.stamp_pattern(clover, 18, 16, [
        "..L..",
        ".Llm.",
        "lmdmL",
        ".dDd.",
    ])
    mc.stamp_pattern(clover, 11, 21, [
        ".Ll.",
        "lmd.",
    ])
    mc.stamp_pattern(clover, 22, 10, [
        ".S.",
        "ssk",
    ])

    # 4. Trail fill: calm sunlit warm dirt trail for combat readability (balanced isotropic wash)
    trail = mc.paint_organic_wash_field(
        W,
        H,
        lambda v, x, y: "k" if v < -0.25 else ("w" if v > 0.25 else "u"),
        seed=22,
        aspect_x=1.2,
    )
    mc.stamp_pattern(trail, 9, 12, [".p", "uk"])
    mc.stamp_pattern(trail, 22, 18, ["Ss", ".k"])
    mc.stamp_pattern(trail, 14, 24, [".w", "ku"])

    # Assert >= 2 colors on all 4 borders of every ground tile
    tiles = [
        ("plains_ground_base", base),
        ("plains_ground_var_wildflowers", wildflowers),
        ("plains_ground_var_clover_tussock", clover),
        ("plains_trail_fill", trail),
    ]
    for name, grid in tiles:
        top_c = len(set(grid[0]))
        bot_c = len(set(grid[H - 1]))
        left_c = len({grid[y][0] for y in range(H)})
        right_c = len({grid[y][W - 1] for y in range(H)})
        assert min(top_c, bot_c, left_c, right_c) >= 2, (
            f"{name} border color count < 2: top={top_c}, bot={bot_c}, left={left_c}, right={right_c}"
        )

    return [(name, mc.to_rows(grid)) for name, grid in tiles]


def build_plains_motif_3x3(base_rows: list[str]) -> list[tuple[str, list[str]]]:
    """
    96x96 meadow macro tapestry rooted in exact 3x3 tiled plains_ground_base
    so outer perimeter pixels match 3x3 plains_ground_base pixel-for-pixel,
    while feathered curved meadow clover, worn path-earth & wildflower drifts
    sweep organically across internal seams x/y=32,64.
    """
    base_grid = [list(r) for r in base_rows]
    g = mc.tile_3x3(base_grid)

    # Broad feathered meadow swales & shaded dips crossing x=32,64 and y=32,64 (inside [5..90])
    for cx, cy, rx, ry, tilt, inner, outer, seed in [
        (33.0, 29.0, 19.0, 12.5, -0.36, "l", "m", 1.1),
        (64.0, 62.0, 20.0, 13.0, 0.30, "l", "m", 2.4),
        (62.0, 30.0, 16.5, 11.0, 0.24, "d", "m", 3.5),
        (30.0, 64.0, 17.5, 11.5, -0.28, "d", "m", 4.6),
    ]:
        _paint_feathered_patch(g, cx, cy, rx, ry, tilt, inner, outer, seed=seed, wrap=False)

    # Meandering warm olive-duff & sunlit earth pockets crossing internal seams (calm, subdued contrast)
    for cx, cy, rx, ry, tilt, seed in [
        (32.5, 34.0, 14.5, 9.5, -0.32, 1.8),
        (64.5, 64.5, 14.0, 9.0, 0.26, 3.2),
        (48.0, 62.0, 11.5, 7.6, -0.18, 5.1),
    ]:
        _paint_feathered_patch(g, cx, cy, rx, ry, tilt, "e", "d", seed=seed, wrap=False)
        _paint_feathered_patch(g, cx - 1.0, cy + 0.5, rx * 0.45, ry * 0.45, tilt, "u", "e", seed=seed + 0.9, wrap=False)

    # Soft feathered sunlit-sage clover rises flanking the worn earth pockets (subtle, not bright blotches)
    for cx, cy, rx, ry, tilt, seed in [
        (52.0, 24.0, 12.0, 7.2, 0.22, 2.7),
        (26.0, 52.0, 11.5, 7.0, -0.25, 4.4),
        (68.0, 44.0, 10.5, 6.5, 0.18, 6.0),
    ]:
        _paint_feathered_patch(g, cx, cy, rx, ry, tilt, "l", "m", seed=seed, wrap=False)

    # Clover rosettes & subtle muted wildflower flecks straddling internal seams x=31->32, x=63->64, y=31->32, y=63->64
    for fx, fy, pat in [
        (30, 30, [".y.", "Lld", ".m."]),
        (62, 62, [".V.", "vd.", ".L."]),
        (62, 31, [".v.", "Vd.", ".l."]),
        (31, 63, [".lL.", "Lmd.", ".y.."]),
        (47, 30, [".V.", "vld"]),
        (46, 62, [".y.", "ye."]),
        (30, 46, [".lL", "Lmd", ".d."]),
        (63, 47, [".v.", "Vl."]),
        (25, 36, [".S.", "ssk"]),
        (67, 59, ["Ss.", ".k."]),
    ]:
        mc.stamp_pattern(g, fx, fy, pat, wrap=False)

    # Assert exact 96x96 outer perimeter parity with 3x3 tiled plains_ground_base
    ref = mc.tile_3x3(base_grid)
    for x in range(96):
        assert g[0][x] == ref[0][x], f"Top perimeter mismatch at x={x}"
        assert g[95][x] == ref[95][x], f"Bottom perimeter mismatch at x={x}"
    for y in range(96):
        assert g[y][0] == ref[y][0], f"Left perimeter mismatch at y={y}"
        assert g[y][95] == ref[y][95], f"Right perimeter mismatch at y={y}"

    return mc.slice_motif_3x3(g, "plains_motif")


def build_plains_meadow_shrub() -> list[str]:
    """
    32x28 low billowing sunlit meadow shrub with layered sage-leaf clusters,
    woody base twigs, and scattered meadow blossoms. Pivot: [16, 28].
    """
    W, H = 32, 28
    g = mc.new_canvas(W, H, ".")

    mc.stamp_pattern(g, 13, 21, [
        ".KkbK.",
        "kbwwbk",
        ".bKKb.",
        "..KK..",
    ])

    clusters = [
        (22.0, 17.5, 6.2, 5.2, -1),
        (10.0, 18.0, 6.0, 5.0, 0),
        (16.5, 19.0, 7.5, 5.0, -1),
        (19.5, 13.0, 6.5, 5.5, 0),
        (11.5, 12.5, 6.8, 5.6, 1),
        (16.0, 10.5, 6.4, 5.2, 1),
        (15.5, 15.5, 6.6, 5.0, 0),
    ]
    for cx, cy, rx, ry, tier in clusters:
        y0, y1 = max(2, int(cy - ry - 2)), min(H - 3, int(cy + ry + 2))
        x0, x1 = max(2, int(cx - rx - 2)), min(W - 2, int(cx + rx + 2))
        for y in range(y0, y1):
            for x in range(x0, x1):
                ang = math.atan2(y - cy, x - cx)
                scallop = 0.14 * math.cos(6.0 * ang + cx) + 0.08 * math.sin(11.0 * ang + cy)
                nx, ny = (x - cx) / rx, (y - cy) / ry
                d = math.hypot(nx, ny)
                if d <= 1.0 + scallop:
                    light = -(nx * 0.65 + ny * 0.72) + 0.25 * tier
                    tex = 0.14 if ((x + y) % 3 == 0 and (x * 5 + y * 3) % 4 < 2) else 0.0
                    val = light + tex
                    rim_shade = d > 0.78 + scallop and (nx > 0.15 or ny > 0.25)
                    if rim_shade and tier <= 0:
                        g[y][x] = "D"
                    elif val > 0.60:
                        g[y][x] = "h"
                    elif val > 0.28:
                        g[y][x] = "L"
                    elif val > -0.02:
                        g[y][x] = "l"
                    elif val > -0.34:
                        g[y][x] = "m"
                    elif val > -0.62:
                        g[y][x] = "d"
                    else:
                        g[y][x] = "D"

    mc.stamp_pattern(g, 9, 23, ["dD", "kK"])
    mc.stamp_pattern(g, 21, 23, ["dD", "Kk"])
    mc.stamp_pattern(g, 14, 24, ["kbbk", "KKKK"])

    mc.stamp_pattern(g, 9, 10, [".Y.", "yYy"])
    mc.stamp_pattern(g, 16, 8, [".W.", "WYW"])
    mc.stamp_pattern(g, 20, 14, [".V", "vV"])
    mc.stamp_pattern(g, 12, 16, ["W.", "y."])

    mc.outline_silhouette(g, "o")
    return mc.to_rows(g)


def build_plains_tall_grass_tuft() -> list[str]:
    """
    24x24 airy splayed clump of tall golden-sage meadow grass blades with wheat seed plumes.
    Pivot: [12, 24].
    """
    W, H = 24, 24
    g = mc.new_canvas(W, H, ".")

    blades = [
        ([(11.5, 20.5), (10.5, 13.0), (8.0, 5.5)], 1.2, 0.55, ("L", "l", "d")),
        ([(12.5, 20.5), (13.5, 12.5), (15.5, 5.0)], 1.2, 0.55, ("l", "m", "d")),
        ([(10.0, 21.0), (7.5, 15.5), (4.5, 10.5)], 1.1, 0.50, ("h", "L", "m")),
        ([(14.0, 21.0), (16.5, 15.5), (19.5, 11.0)], 1.1, 0.50, ("m", "d", "D")),
        ([(12.0, 21.5), (11.5, 14.5), (11.8, 7.5)], 1.3, 0.55, ("h", "L", "m")),
        ([(13.0, 21.5), (15.0, 16.5), (17.5, 13.5)], 1.0, 0.45, ("l", "d", "D")),
        ([(9.0, 21.5), (6.5, 18.0), (4.0, 16.0)], 1.0, 0.45, ("L", "m", "d")),
    ]
    for pts, r0, r1, (c_tip, c_mid, c_base) in blades:
        p0, p1, p2 = pts
        for s in range(41):
            t = s / 40.0
            mt = 1.0 - t
            cx = mt * mt * p0[0] + 2 * mt * t * p1[0] + t * t * p2[0]
            cy = mt * mt * p0[1] + 2 * mt * t * p1[1] + t * t * p2[1]
            rad = r0 + (r1 - r0) * t
            ri = int(math.ceil(rad + 0.5))
            for yy in range(int(cy) - ri, int(cy) + ri + 1):
                for xx in range(int(cx) - ri, int(cx) + ri + 1):
                    if 1 <= xx < W - 1 and 1 <= yy < H - 1:
                        if math.hypot(xx - cx, yy - cy) <= rad:
                            g[yy][xx] = c_base if t < 0.30 else (c_mid if t < 0.68 else c_tip)

    mc.stamp_pattern(g, 7, 4, ["Y", "y", "c"])
    mc.stamp_pattern(g, 11, 5, ["Y.", "yc"])
    mc.stamp_pattern(g, 15, 4, ["c", "y"])
    mc.stamp_pattern(g, 4, 9, ["Y", "c"])

    mc.stamp_pattern(g, 8, 20, [
        ".dDmDd.",
        "kKbdDbk",
        ".KKKKK.",
    ])

    mc.outline_silhouette(g, "o")
    return mc.to_rows(g)


def build_plains_wildflower_patch() -> list[str]:
    """
    28x20 low lush clover/leaf cushion bursting with golden buttercups,
    white daisies, and lavender meadow blooms. Pivot: [14, 20].
    """
    W, H = 28, 20
    g = mc.new_canvas(W, H, ".")

    lobes = [
        (8.5, 14.5, 4.8, 3.2, 0),
        (14.0, 14.0, 5.8, 3.5, 1),
        (19.5, 14.5, 4.6, 3.2, -1),
        (12.0, 12.0, 4.5, 3.0, 1),
        (17.0, 12.5, 4.2, 2.8, 0),
    ]
    for cx, cy, rx, ry, tier in lobes:
        for y in range(7, 17):
            for x in range(3, 25):
                ang = math.atan2(y - cy, x - cx)
                scallop = 0.14 * math.cos(5.0 * ang + cx)
                nx, ny = (x - cx) / rx, (y - cy) / ry
                d = math.hypot(nx, ny)
                if d <= 1.0 + scallop:
                    light = -(nx * 0.6 + ny * 0.7) + 0.22 * tier
                    if ny > 0.68 or (d > 0.84 + scallop and (nx > 0.1 or ny > 0.2)):
                        g[y][x] = "D"
                    elif light > 0.45:
                        g[y][x] = "h"
                    elif light > 0.18:
                        g[y][x] = "L"
                    elif light > -0.10:
                        g[y][x] = "l"
                    elif light > -0.40:
                        g[y][x] = "m"
                    else:
                        g[y][x] = "d"

    mc.stamp_pattern(g, 6, 15, ["dDmmdDd.", ".KKbKK.."])
    mc.stamp_pattern(g, 14, 15, [".dDdmDdD", "..KKKKK."])
    mc.stamp_pattern(g, 11, 17, ["dD.dD"])

    mc.stamp_pattern(g, 6, 6, [
        ".WW.",
        "WYWW",
        ".WW.",
        "..d.",
    ])
    mc.stamp_pattern(g, 12, 4, [
        ".Y.",
        "yYy",
        ".l.",
    ])
    mc.stamp_pattern(g, 16, 7, [
        ".Y.",
        "Yyc",
        ".d.",
    ])
    mc.stamp_pattern(g, 19, 8, [
        ".VV.",
        "vVVv",
        ".vv.",
    ])
    mc.stamp_pattern(g, 10, 12, [
        ".W.",
        "WYW",
        ".W.",
    ])
    mc.stamp_pattern(g, 15, 13, [
        ".Y.",
        "yYy",
    ])

    mc.outline_silhouette(g, "o")
    return mc.to_rows(g)


def build_plains_field_stone() -> list[str]:
    """
    32x24 low weathered warm-grey pasture boulder with golden-olive lichen
    and meadow grass sprigs tucked at its grounded base. Pivot: [16, 24].
    """
    W, H = 32, 24
    g = mc.new_canvas(W, H, ".")

    # Shifted +2px down so bottom #14101a outline sits on y=22..23 (<=1px gap)
    for y in range(8, 24):
        for x in range(3, 29):
            d1 = math.hypot((x - 14.0) / 10.5, (y - 16.8) / 7.0)
            d2 = math.hypot((x - 21.0) / 5.5, (y - 18.5) / 4.8)
            facet = 0.09 * math.sin(x * 0.42 + y * 0.25) + 0.05 * math.cos(x * 0.75 - y * 0.45)
            d = min(d1, d2) + facet
            if y >= 23:
                continue
            if y >= 21 and d > 0.96:
                continue
            if d <= 1.0:
                nx = (x - 14.0) / 10.5
                ny = (y - 16.0) / 7.0
                light = -(nx * 0.62 + ny * 0.68)
                bevel = 0.09 * math.sin(x * 0.35 + 1.1 * math.sin(y * 0.55))
                val = light + bevel
                if ny > 0.78 or (nx > 0.68 and ny > 0.28):
                    g[y][x] = "K" if ny > 0.88 else "s"
                elif val > 0.40:
                    g[y][x] = "R"
                elif val > 0.06:
                    g[y][x] = "r"
                elif val > -0.34:
                    g[y][x] = "S"
                else:
                    g[y][x] = "s"

    mc.stamp_pattern(g, 19, 14, [
        "s.",
        ".s",
        ".s",
        "..s",
    ])
    mc.stamp_pattern(g, 8, 10, [
        "..cyy..",
        ".cyYcm.",
        ".mmlmd.",
    ])
    mc.stamp_pattern(g, 16, 12, [
        ".cy.",
        "mld.",
    ])
    mc.stamp_pattern(g, 4, 18, [
        ".h.",
        "Llm",
        "dDk",
    ])
    mc.stamp_pattern(g, 24, 18, [
        ".L.",
        "lmd",
        "Dk.",
    ])
    mc.stamp_pattern(g, 10, 20, [
        ".Y.hL",
        "yydDd",
    ])
    mc.stamp_pattern(g, 20, 21, ["Sr", "sk"])

    mc.outline_silhouette(g, "o")
    return mc.to_rows(g)


def build_scene_plains_sample() -> dict:
    return {
        "tile_size": 32,
        "size": [12, 8],
        "tilesets": [
            "plains_ground.json",
            "plains_motif_3x3.json",
            "plains_transitions.json",
            "plains_prop_meadow_shrub.json",
            "plains_prop_tall_grass_tuft.json",
            "plains_prop_wildflower_patch.json",
            "plains_prop_field_stone.json",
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
                    "G": "plains_ground_base",
                    "V": "plains_ground_var_wildflowers",
                    "R": "plains_ground_var_clover_tussock",
                    "B": "plains_ground_base",
                    "L": "plains_trail_fill",
                    "1": "plains_motif_r0c0",
                    "2": "plains_motif_r0c1",
                    "3": "plains_motif_r0c2",
                    "4": "plains_motif_r1c0",
                    "5": "plains_motif_r1c1",
                    "6": "plains_motif_r1c2",
                    "7": "plains_motif_r2c0",
                    "8": "plains_motif_r2c1",
                    "9": "plains_motif_r2c2",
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
                    "N": "plains_over_trail_edge_n",
                    "S": "plains_over_trail_edge_s",
                    "W": "plains_over_trail_edge_w",
                    "E": "plains_over_trail_edge_e",
                    "Z": "plains_over_trail_corner_nw",
                    "Y": "plains_over_trail_corner_ne",
                    "X": "plains_over_trail_corner_sw",
                    "Q": "plains_over_trail_corner_se",
                    "i": "plains_over_trail_inner_nw",
                    "j": "plains_over_trail_inner_ne",
                    "k": "plains_over_trail_inner_sw",
                    "l": "plains_over_trail_inner_se",
                },
            },
        ],
        "objects": [
            {"sprite": "plains_meadow_shrub", "tile": [2, 2], "shadow": True, "seat": -2},
            {"sprite": "plains_meadow_shrub", "tile": [9, 2], "shadow": True, "seat": -2},
            {"sprite": "plains_field_stone", "tile": [1, 6], "shadow": True, "seat": -2},
            {"sprite": "plains_field_stone", "tile": [9, 5], "shadow": True, "seat": -2},
            {"sprite": "plains_tall_grass_tuft", "tile": [3, 5], "shadow": True, "seat": -2},
            {"sprite": "plains_tall_grass_tuft", "tile": [10, 4], "shadow": True, "seat": -2},
            {"sprite": "plains_tall_grass_tuft", "tile": [8, 1], "shadow": True, "seat": -2},
            {"sprite": "plains_wildflower_patch", "tile": [3, 6], "shadow": True, "seat": -2},
            {"sprite": "plains_wildflower_patch", "tile": [10, 6], "shadow": True, "seat": -2},
            {"sprite": "plains_wildflower_patch", "tile": [2, 4], "shadow": True, "seat": -2},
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
    parser = argparse.ArgumentParser()
    parser.add_argument("--ground-only", action="store_true", help="Build and inspect ground/motif/transitions and ground_study_3x3 only")
    args = parser.parse_args()

    PLAINS_SRC.mkdir(parents=True, exist_ok=True)
    PLAINS_PREV.mkdir(parents=True, exist_ok=True)

    manifest = mc.load_manifest()
    plains_entries = [a for a in manifest["assets"] if a["biome"] == "PLAINS"]

    g_frames = build_plains_ground()
    mc.save_grid(
        PLAINS_SRC, "plains_ground.json", "plains_ground",
        [32, 32], [16, 16], "plains_terrain", g_frames,
    )

    m_frames = build_plains_motif_3x3(g_frames[0][1])
    mc.save_grid(
        PLAINS_SRC, "plains_motif_3x3.json", "plains_motif_3x3",
        [32, 32], [16, 16], "plains_terrain", m_frames,
    )

    base_grid = [list(r) for r in g_frames[0][1]]
    t_frames = mc.build_clockwise_transitions(
        base_grid,
        lambda kind: {"shadow": "K", "dark_rim": "D", "sun_rim": "l"}[kind],
        "plains_over_trail",
        phase_offset=0.45,
    )
    mc.save_grid(
        PLAINS_SRC, "plains_transitions.json", "plains_transitions",
        [32, 32], [16, 16], "plains_terrain", t_frames,
    )

    stats = mc.render_ground_study_sheet(
        "PLAINS",
        PLAINS_SRC / "plains_ground.json",
        PLAINS_SRC / "plains_motif_3x3.json",
        "plains_ground_base",
        "plains_ground_var_wildflowers",
        "plains_ground_var_clover_tussock",
        "plains_motif",
        PLAINS_PREV,
    )
    mc.render_seam_sheet(
        "PLAINS",
        PLAINS_SRC / "plains_ground.json",
        PLAINS_SRC / "plains_motif_3x3.json",
        PLAINS_SRC / "plains_transitions.json",
        "plains_ground_base",
        "plains_ground_var_wildflowers",
        "plains_ground_var_clover_tussock",
        "plains_trail_fill",
        "plains_motif",
        "plains_over_trail",
        PLAINS_PREV,
    )

    if args.ground_only:
        print(json.dumps({"biome": "PLAINS", "stage": "ground_only", "ground_stats": stats}, indent=2))
        return

    mc.save_grid(
        PLAINS_SRC, "plains_prop_meadow_shrub.json", "plains_meadow_shrub",
        [32, 28], [16, 28], "plains_props", [("plains_meadow_shrub", build_plains_meadow_shrub())],
    )
    mc.save_grid(
        PLAINS_SRC, "plains_prop_tall_grass_tuft.json", "plains_tall_grass_tuft",
        [24, 24], [12, 24], "plains_props", [("plains_tall_grass_tuft", build_plains_tall_grass_tuft())],
    )
    mc.save_grid(
        PLAINS_SRC, "plains_prop_wildflower_patch.json", "plains_wildflower_patch",
        [28, 20], [14, 20], "plains_props", [("plains_wildflower_patch", build_plains_wildflower_patch())],
    )
    mc.save_grid(
        PLAINS_SRC, "plains_prop_field_stone.json", "plains_field_stone",
        [32, 24], [16, 24], "plains_props", [("plains_field_stone", build_plains_field_stone())],
    )

    inspect_results = []
    for entry in plains_entries:
        inspect_results.extend(mc.render_asset_to_atlas_and_native(entry))
    assert len(inspect_results) == 29, f"Expected 29 plains frames, got {len(inspect_results)}"

    mc.render_family_contact_sheet("PLAINS", plains_entries, PLAINS_PREV)

    scene_path = PLAINS_SRC / "scene_plains_sample.json"
    scene_path.write_text(json.dumps(build_scene_plains_sample(), indent=2) + "\n", encoding="utf-8")
    scene_chk = mc.render_and_check_scene(scene_path, PLAINS_PREV / "scenes/plains_sample", "PLAINS")

    print(json.dumps({
        "biome": "PLAINS",
        "frame_count": len(inspect_results),
        "ground_stats": stats,
        "frames": inspect_results,
        "scene": scene_chk,
    }, indent=2))


if __name__ == "__main__":
    main()
