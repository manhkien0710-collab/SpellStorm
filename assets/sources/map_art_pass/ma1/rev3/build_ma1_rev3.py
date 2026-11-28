#!/usr/bin/env python3
"""
Hand-directed native-resolution MA.1 rev3 asset author & grid exporter for SpellStorm.

Design priorities:
1. Ground tiles keep ~80%+ calm continuous midtone bed with subtle, close-value horizontal/organic
   clusters (zero 32x32 repeating sine blobs or polka dots) and exact shared perimeter pixels across
   all variants of a biome so 3x3 and 12x8 seams disappear completely.
2. Tundra uses plum-taupe permafrost + ragged feathered periwinkle frost wisps + pale lichen/dry grass
   so Wizard, Melee Fiend, Firebolt, and Ice Bolt stay crisp and dominant in combat.
3. Hero props scale cleanly against 32x32 Wizard/Fiend (Tree 48x64, Stump 32x32, Monolith 48x44, Scrub 36x32)
   with layered scalloped leaf clusters, hollow mossy stump + fungi, stratified slate + snow caps,
   and airy wind-bent arctic branches.
"""

from __future__ import annotations

import json
import math
from pathlib import Path

ROOT = Path(__file__).resolve().parents[5]
REV3_SRC = ROOT / "assets/sources/map_art_pass/ma1/rev3"
BRIEF = json.loads((REV3_SRC / "style_brief.json").read_text(encoding="utf-8"))
PALETTES = BRIEF["palettes"]


def save_grid(
    filename: str,
    name: str,
    canvas: list[int],
    pivot: list[int],
    palette_key: str,
    frames: list[tuple[str, list[str]]],
) -> None:
    pal = PALETTES[palette_key]
    w, h = canvas
    used_keys: set[str] = set()
    for fname, rows in frames:
        assert len(rows) == h, f"{filename}/{fname}: expected {h} rows, got {len(rows)}"
        for ry, row in enumerate(rows):
            assert len(row) == w, f"{filename}/{fname} row {ry}: expected {w} cols, got {len(row)}"
            for ch in row:
                if ch != ".":
                    assert ch in pal, f"{filename}/{fname} row {ry}: unknown key {ch!r}"
                    used_keys.add(ch)
    used_pal = {k: pal[k] for k in pal if k in used_keys}
    doc = {
        "version": 1,
        "name": name,
        "canvas": canvas,
        "pivot": pivot,
        "palette": used_pal,
        "frames": [
            {"name": fname, "duration_ms": 100, "rows": rows}
            for fname, rows in frames
        ],
    }
    (REV3_SRC / filename).write_text(json.dumps(doc, indent=2) + "\n", encoding="utf-8")


def new_canvas(w: int, h: int, fill: str = ".") -> list[list[str]]:
    return [[fill for _ in range(w)] for _ in range(h)]


def to_rows(grid: list[list[str]]) -> list[str]:
    return ["".join(r) for r in grid]


def outline_silhouette(grid: list[list[str]], ink: str = "o") -> None:
    h, w = len(grid), len(grid[0])
    to_ink: list[tuple[int, int]] = []
    for y in range(h):
        for x in range(w):
            if grid[y][x] != ".":
                continue
            for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
                nx, ny = x + dx, y + dy
                if 0 <= nx < w and 0 <= ny < h and grid[ny][nx] not in (".", ink):
                    to_ink.append((x, y))
                    break
    for x, y in to_ink:
        grid[y][x] = ink


def stamp_pattern(grid: list[list[str]], ox: int, oy: int, rows: list[str], overwrite: bool = True, wrap: bool = False) -> None:
    h, w = len(grid), len(grid[0])
    for ry, r in enumerate(rows):
        for rx, ch in enumerate(r):
            if ch == ".":
                continue
            x, y = ox + rx, oy + ry
            if wrap:
                x %= w
                y %= h
                if overwrite or grid[y][x] == ".":
                    grid[y][x] = ch
            elif 0 <= x < w and 0 <= y < h:
                if overwrite or grid[y][x] == ".":
                    grid[y][x] = ch


def draw_bezier_thick(
    grid: list[list[str]],
    pts: list[tuple[float, float]],
    r0: float,
    r1: float,
    color_fn,
    steps: int = 80,
) -> None:
    h, w = len(grid), len(grid[0])
    p0, p1, p2 = pts
    for s in range(steps + 1):
        t = s / steps
        mt = 1.0 - t
        cx = mt * mt * p0[0] + 2 * mt * t * p1[0] + t * t * p2[0]
        cy = mt * mt * p0[1] + 2 * mt * t * p1[1] + t * t * p2[1]
        rad = r0 + (r1 - r0) * t
        ri = int(math.ceil(rad + 1))
        for yy in range(int(cy) - ri, int(cy) + ri + 1):
            for xx in range(int(cx) - ri, int(cx) + ri + 1):
                if 0 <= xx < w and 0 <= yy < h:
                    dist = math.hypot(xx - cx, yy - cy)
                    if dist <= rad:
                        grid[yy][xx] = color_fn(xx, yy, cx, cy, dist, rad, t)


# ===========================================================================
# 1. FOREST GROUND TILES (32x32 — calm seamless moss bed, 0 repeating sine lakes!)
# ===========================================================================
def build_forest_ground() -> list[tuple[str, list[str]]]:
    W, H = 32, 32

    def shared_moss_bed() -> list[list[str]]:
        # 80%+ calm moss midtone 'm' with scattered small horizontal organic shade/lift tufts
        # placed asymmetrically (including gentle border-wrapping tufts so 0 grid box ever appears).
        g = new_canvas(W, H, "m")
        subtle_clusters = [
            (2, 3, ["ddd..", ".dd.."]),
            (14, 1, ["ll...", "lll.."]),
            (27, 6, ["dd.", "ddd"]),      # wraps across right->left edge softly!
            (8, 11, ["..ll.", ".lll."]),
            (20, 14, [".ddd.", "dd..."]),
            (4, 19, ["lll.", ".ll."]),
            (15, 22, [".ddd.", "..dd."]),
            (25, 26, [".ll.", "lll."]),
            (10, 29, ["ddd..", ".d..."]),  # wraps across bottom->top gently!
        ]
        for cx, cy, pat in subtle_clusters:
            stamp_pattern(g, cx, cy, pat, wrap=True)
        return g

    # Base: calm deep woodland moss + 3 whisper micro grass sprigs
    base = shared_moss_bed()
    for (bx, by, pat) in [
        (5, 7, [".L", "ld"]),
        (19, 9, ["Ll", ".d"]),
        (12, 24, [".L", "dl"]),
    ]:
        stamp_pattern(base, bx, by, pat)

    # Variant 1: forest_ground_var_leaves — subtle ragged soil wisps & warm amber oak leaf clusters (borders untouched!)
    leaves = shared_moss_bed()
    stamp_pattern(leaves, 7, 7, [
        "..u..",
        ".uuk.",
        "uwuk.",
        ".kk..",
    ])
    stamp_pattern(leaves, 18, 17, [
        ".uk..",
        "uwuu.",
        ".dk..",
    ])
    for (lx, ly, pat) in [
        (8, 8, ["gA.", ".a."]),
        (12, 13, [".Ag", "ka."]),
        (19, 18, ["aA.", ".g."]),
        (22, 8, [".Ag", ".d."]),
        (7, 22, ["Aa", "k."]),
    ]:
        stamp_pattern(leaves, lx, ly, pat)

    # Variant 2: forest_ground_var_moss_ferns — identical borders + 2 feathery woodland ferns & tiny moss stone
    ferns = shared_moss_bed()
    stamp_pattern(ferns, 6, 7, [
        "..hL...",
        ".LlmLh.",
        "dDdlLmd",
        ".lLmDdv",
        ".L.dvL.",
    ])
    stamp_pattern(ferns, 18, 19, [
        "..Lh..",
        ".LlmL.",
        "dDmDdv",
        "..lL..",
    ])
    stamp_pattern(ferns, 22, 7, [".p.", "wu.", "dD."])

    # Loam clearing fill: ultra-calm woodland earth ('u' ~82%) with subtle flat horizontal soil scuffs
    loam = new_canvas(W, H, "u")
    soil_scuffs = [
        (3, 4, ["kkk.", ".kk."]),
        (16, 2, ["ww..", "www."]),
        (27, 9, ["kk.", ".kk"]),
        (9, 13, [".ww.", "ww.."]),
        (21, 16, ["kkk.", ".k.."]),
        (5, 22, [".ww.", "www."]),
        (15, 25, ["kkk.", ".kk."]),
        (26, 28, ["ww.", ".w."]),
    ]
    for sx, sy, pat in soil_scuffs:
        stamp_pattern(loam, sx, sy, pat, wrap=True)
    for (lx, ly, pat) in [
        (7, 9, ["aA", "k."]),
        (21, 20, ["Aa", ".k"]),
        (14, 24, [".a", "k."]),
    ]:
        stamp_pattern(loam, lx, ly, pat)

    return [
        ("forest_ground_base", to_rows(base)),
        ("forest_ground_var_leaves", to_rows(leaves)),
        ("forest_ground_var_moss_ferns", to_rows(ferns)),
        ("forest_loam_fill", to_rows(loam)),
    ]


# ===========================================================================
# 2. TUNDRA GROUND TILES (32x32 — calm plum-taupe permafrost + feathered frost wisps)
# ===========================================================================
def build_tundra_ground() -> list[tuple[str, list[str]]]:
    W, H = 32, 32

    def shared_permafrost() -> list[list[str]]:
        # Calm 80%+ plum-taupe permafrost 'u' with subtle irregular horizontal gravel swells (0 repeating puddles!)
        g = new_canvas(W, H, "u")
        drifts = [
            (2, 4, ["kkk.", ".kk."]),
            (15, 2, ["ww..", "www."]),
            (28, 8, ["kk.", "kkk"]),
            (7, 13, [".ww.", "ww.."]),
            (20, 15, ["kkk.", ".kk."]),
            (4, 21, ["ww..", ".ww."]),
            (16, 24, [".kk.", "kkk."]),
            (25, 28, ["ww.", ".w."]),
        ]
        for dx, dy, pat in drifts:
            stamp_pattern(g, dx, dy, pat, wrap=True)
        return g

    # Base: calm plum-taupe frozen earth + 2 subtle tiny hairline cracks (zero giant blue puddles!)
    base = shared_permafrost()
    stamp_pattern(base, 8, 11, [".pS", "Kk."])
    stamp_pattern(base, 22, 22, ["Sp.", ".Kk"])

    # Variant 1: tundra_ground_var_frost — irregular wispy jagged snow/frost streaks melting cleanly into permafrost
    frost = shared_permafrost()
    stamp_pattern(frost, 5, 6, [
        "....Sss.......",
        "..srrrrs.S....",
        ".srRRRrrrs....",
        "sRrRffRrrSs...",
        ".srrRrrrss....",
        "...Sssrs......",
        ".....S........",
    ])
    stamp_pattern(frost, 15, 18, [
        "...Srs....",
        ".srRrrsS..",
        "sRfRRrrs..",
        ".SssrrS...",
        "....S.....",
    ])
    stamp_pattern(frost, 6, 24, [
        ".Srs.",
        "srRrs",
        ".SSs.",
    ])

    # Variant 2: tundra_ground_var_lichen — seafoam cushion lichen & crisp dried golden winter grass tufts
    lichen = shared_permafrost()
    stamp_pattern(lichen, 7, 16, [
        "..TTt..",
        ".tTTtv.",
        "vtttKv.",
        ".vvvv..",
    ])
    stamp_pattern(lichen, 19, 8, [
        ".Y..Y.",
        "yY.Yy.",
        "kYyKk.",
    ])
    stamp_pattern(lichen, 19, 22, [
        ".Tt.",
        "tTv.",
        ".Y.y",
        "kYk.",
    ])

    # Frozen compacted path fill: ultra-calm dark plum-slate soil
    path = new_canvas(W, H, "k")
    for sx, sy, pat in [
        (3, 5, ["KK..", ".KK."]),
        (16, 3, ["uu..", "uuu."]),
        (27, 11, ["KK.", "KK."]),
        (8, 16, ["uu.", ".uu"]),
        (21, 19, ["KK.", ".K."]),
        (12, 25, ["uu.", "uu."]),
    ]:
        stamp_pattern(path, sx, sy, pat, wrap=True)
    stamp_pattern(path, 11, 13, ["wS", "k."])
    stamp_pattern(path, 22, 23, [".w", "k."])

    return [
        ("tundra_ground_base", to_rows(base)),
        ("tundra_ground_var_frost", to_rows(frost)),
        ("tundra_ground_var_lichen", to_rows(lichen)),
        ("tundra_frost_path_fill", to_rows(path)),
    ]


# ===========================================================================
# 3. FEATHERY NATURAL TRANSITIONS (12 pieces/biome, broken natural rim, 0 wireframe halo)
# ===========================================================================
def build_transitions(base_tile: list[list[str]], rim_fn, prefix: str) -> list[tuple[str, list[str]]]:
    W, H = 32, 32

    def edge_depth(i: int, phase: float) -> int:
        if i <= 1 or i >= 30:
            return 6
        wave = 6.2 + 2.0 * math.sin(2.0 * math.pi * i / 32.0 + phase) + 1.2 * math.cos(5.0 * math.pi * i / 32.0 + phase * 1.4)
        tooth = 1 if (i % 4 == 2) else (-1 if i % 7 == 4 else 0)
        return max(4, min(10, int(round(wave)) + tooth))

    def fill_mask(mask_fn, shadow_dir: tuple[int, int]) -> list[list[str]]:
        g = new_canvas(W, H, ".")
        for y in range(H):
            for x in range(W):
                if mask_fn(x, y):
                    g[y][x] = base_tile[y][x]
        dx_s, dy_s = shadow_dir
        out = [row[:] for row in g]
        for y in range(H):
            for x in range(W):
                if g[y][x] == ".":
                    for ox, oy in ((-1, 0), (0, -1)):
                        nx, ny = x + ox, y + oy
                        if 0 <= nx < W and 0 <= ny < H and g[ny][nx] != ".":
                            if (oy == -1 and dy_s >= 0) or (ox == -1 and dx_s >= 0):
                                out[y][x] = rim_fn("shadow")
                    continue
                for ox, oy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
                    nx, ny = x + ox, y + oy
                    if 0 <= nx < W and 0 <= ny < H and g[ny][nx] == ".":
                        if oy == -1 or ox == -1:
                            # Intermittent sunlit lip (every ~2-3px rather than hard continuous neon line)
                            if (x + y) % 2 == 0:
                                out[y][x] = rim_fn("sun_rim")
                        else:
                            out[y][x] = rim_fn("dark_rim")
        return out

    dn = [edge_depth(x, 0.2) for x in range(W)]
    ds = [edge_depth(x, 1.9) for x in range(W)]
    dw = [edge_depth(y, 0.8) for y in range(H)]
    de = [edge_depth(y, 2.6) for y in range(H)]

    return [
        (f"{prefix}_edge_n", to_rows(fill_mask(lambda x, y: y < dn[x], (0, 1)))),
        (f"{prefix}_edge_s", to_rows(fill_mask(lambda x, y: y >= H - ds[x], (0, -1)))),
        (f"{prefix}_edge_w", to_rows(fill_mask(lambda x, y: x < dw[y], (1, 0)))),
        (f"{prefix}_edge_e", to_rows(fill_mask(lambda x, y: x >= W - de[y], (-1, 0)))),
        (f"{prefix}_corner_nw", to_rows(fill_mask(lambda x, y: y < dn[x] or x < dw[y] or (x < 12 and y < 12 and x + y < 15), (1, 1)))),
        (f"{prefix}_corner_ne", to_rows(fill_mask(lambda x, y: y < dn[x] or x >= W - de[y] or (x >= W - 12 and y < 12 and (W - 1 - x) + y < 15), (-1, 1)))),
        (f"{prefix}_corner_sw", to_rows(fill_mask(lambda x, y: y >= H - ds[x] or x < dw[y] or (x < 12 and y >= H - 12 and x + (H - 1 - y) < 15), (1, -1)))),
        (f"{prefix}_corner_se", to_rows(fill_mask(lambda x, y: y >= H - ds[x] or x >= W - de[y] or (x >= W - 12 and y >= H - 12 and (W - 1 - x) + (H - 1 - y) < 15), (-1, -1)))),
        (f"{prefix}_inner_nw", to_rows(fill_mask(lambda x, y: x * x + y * y <= 42 and x < 7 and y < 7, (1, 1)))),
        (f"{prefix}_inner_ne", to_rows(fill_mask(lambda x, y: (W - 1 - x) ** 2 + y * y <= 42 and x >= W - 7 and y < 7, (-1, 1)))),
        (f"{prefix}_inner_sw", to_rows(fill_mask(lambda x, y: x * x + (H - 1 - y) ** 2 <= 42 and x < 7 and y >= H - 7, (1, -1)))),
        (f"{prefix}_inner_se", to_rows(fill_mask(lambda x, y: (W - 1 - x) ** 2 + (H - 1 - y) ** 2 <= 42 and x >= W - 7 and y >= H - 7, (-1, -1)))),
    ]


# ===========================================================================
# 4. FOREST LARGE PROP: ANCIENT CANOPY TREE (48x64, pivot [24,64])
# ===========================================================================
def build_forest_canopy_tree() -> list[str]:
    W, H = 48, 64
    g = new_canvas(W, H, ".")

    def bark_color(xx: int, yy: int, cx: float, cy: float, dist: float, rad: float, t: float) -> str:
        nx = (xx - cx) / max(0.8, rad)
        ridge = ((xx + (yy // 3)) % 3 == 0)
        if yy < 33:
            return "K" if nx > 0.1 else "k"
        if nx < -0.35:
            return "U" if ridge else "u"
        if nx < 0.05:
            return "u" if ridge else "w"
        if nx < 0.45:
            return "w" if not ridge else "b"
        return "b" if nx < 0.72 else "k"

    draw_bezier_thick(g, [(17.0, 22.0), (20.0, 31.0), (23.0, 41.0)], 2.6, 4.4, bark_color)
    draw_bezier_thick(g, [(30.0, 23.0), (27.0, 32.0), (24.5, 41.0)], 2.2, 4.2, bark_color)
    draw_bezier_thick(g, [(23.5, 34.0), (23.5, 45.0), (24.0, 56.0)], 4.8, 6.2, bark_color)

    # Tiny hollow bark knot on center trunk for extra hand-crafted character
    stamp_pattern(g, 22, 44, [".K.", "kKb", ".w."])

    roots = [
        [(20.0, 52.0), (14.5, 56.0), (9.5, 59.5)],
        [(21.5, 54.0), (18.0, 58.0), (14.5, 61.0)],
        [(24.0, 55.0), (23.5, 59.0), (23.0, 61.0)],
        [(26.0, 54.0), (29.5, 58.0), (32.5, 61.0)],
        [(27.5, 52.0), (33.5, 56.5), (38.0, 59.5)],
    ]
    for rpts in roots:
        draw_bezier_thick(g, rpts, 2.4, 1.0, bark_color, steps=50)

    for mx, my, mpat in [
        (18, 37, [".mL.", "dmD.", "dD.."]),
        (20, 42, [".Lm.", "mdD."]),
        (13, 55, ["Lm.", "md.", "d.."]),
        (28, 55, [".ml", ".dm"]),
        (23, 52, ["ml", "dD"]),
    ]:
        for ry, row in enumerate(mpat):
            for rx, ch in enumerate(row):
                if ch != "." and g[my + ry][mx + rx] != ".":
                    g[my + ry][mx + rx] = ch

    stamp_pattern(g, 8, 53, [".Lh.", "Llm.", ".dDv"], overwrite=False)
    stamp_pattern(g, 35, 53, [".hL", "mlL", "vDd"], overwrite=False)

    for cy, cx, rx, ry in [
        (24.0, 23.0, 16.5, 9.5),
        (27.0, 14.0, 9.0, 6.0),
        (27.0, 33.0, 9.5, 6.0),
    ]:
        for y in range(H):
            for x in range(W):
                dx = (x - cx) / rx
                dy = (y - cy) / ry
                if 27 <= y <= 35 and 20 <= x <= 27:
                    continue
                if dx * dx + dy * dy <= 1.0:
                    g[y][x] = "i" if dy > 0.25 else "v"

    clusters = [
        (34.5, 19.0, 9.5, 8.0, -1),
        (36.0, 27.5, 8.0, 6.8, -2),
        (13.0, 26.5, 8.5, 7.2, -1),
        (29.0, 12.5, 9.5, 7.5, 0),
        (17.5, 11.5, 9.2, 7.6, 0),
        (11.0, 19.0, 8.8, 7.8, 0),
        (23.5, 22.0, 10.5, 7.8, 0),
        (23.5, 9.5, 9.8, 7.8, 1),
        (16.0, 15.5, 8.0, 6.5, 1),
        (28.5, 17.0, 7.5, 6.0, 1),
        (21.5, 27.0, 7.8, 5.2, 0),
    ]
    for cx, cy, rx, ry, tier in clusters:
        y0 = max(1, int(cy - ry - 2))
        y1 = min(H - 6, int(cy + ry + 3))
        x0 = max(1, int(cx - rx - 2))
        x1 = min(W - 2, int(cx + rx + 3))
        for y in range(y0, y1):
            for x in range(x0, x1):
                ang = math.atan2(y - cy, x - cx)
                scallop = 0.13 * math.cos(7.0 * ang + cx) + 0.08 * math.sin(13.0 * ang + cy)
                nx = (x - cx) / rx
                ny = (y - cy) / ry
                d = math.hypot(nx, ny)
                if d <= 1.0 + scallop:
                    light = -(nx * 0.65 + ny * 0.75) + 0.28 * tier
                    tex = 0.15 if ((x + y) % 3 == 0 and (x * 3 + y * 5) % 4 < 2) else 0.0
                    rim_shade = d > 0.78 + scallop and (nx > 0.15 or ny > 0.25)
                    val = light + tex
                    if rim_shade and tier <= 0:
                        g[y][x] = "v" if val < -0.25 else "D"
                    elif val > 0.64:
                        g[y][x] = "h"
                    elif val > 0.33:
                        g[y][x] = "L"
                    elif val > 0.03:
                        g[y][x] = "l"
                    elif val > -0.28:
                        g[y][x] = "m"
                    elif val > -0.58:
                        g[y][x] = "d"
                    else:
                        g[y][x] = "D"

    # Break upper-left silhouette slightly with organic leafy tuft sprigs
    stamp_pattern(g, 19, 1, ["..hL", ".hLL"])
    stamp_pattern(g, 6, 12, [".hL", "Llm"])
    outline_silhouette(g, "o")
    return to_rows(g)


# ===========================================================================
# 5. FOREST SMALL PROP: HOLLOW MOSSY STUMP + BRACKET FUNGI (32x32, pivot [16,32])
# ===========================================================================
def build_forest_moss_stump() -> list[str]:
    W, H = 32, 32
    g = new_canvas(W, H, ".")

    for y in range(6, 26):
        hw = 6.2 + max(0.0, (y - 17) * 0.45)
        for x in range(int(16 - hw - 1), int(16 + hw + 2)):
            nx = (x - 16.0) / hw
            if abs(nx) <= 1.0:
                rim_y = 6 + int(round(1.6 * math.sin(nx * 3.8 + 0.5) + 1.0 * math.cos(nx * 7.2)))
                if y < rim_y:
                    continue
                if y <= 10 and abs(nx) < 0.62 and y >= rim_y + 1:
                    g[y][x] = "K" if nx < 0.2 else "i"
                else:
                    ridge = ((x + (y // 4)) % 3 == 0)
                    if nx < -0.45:
                        g[y][x] = "U" if ridge else "u"
                    elif nx < 0.0:
                        g[y][x] = "u" if ridge else "w"
                    elif nx < 0.48:
                        g[y][x] = "b" if ridge else "w"
                    else:
                        g[y][x] = "k" if nx < 0.8 else "K"

    def rcol(xx, yy, cx, cy, dist, rad, t):
        nx = (xx - cx) / max(0.7, rad)
        return "u" if nx < -0.25 else ("w" if nx < 0.25 else ("b" if nx < 0.6 else "k"))

    draw_bezier_thick(g, [(12.0, 21.0), (8.0, 25.0), (5.0, 28.5)], 2.3, 1.0, rcol, 40)
    draw_bezier_thick(g, [(14.5, 22.0), (13.0, 26.5), (11.5, 29.5)], 2.1, 1.0, rcol, 40)
    draw_bezier_thick(g, [(18.5, 22.0), (20.0, 26.5), (21.5, 29.5)], 2.1, 1.0, rcol, 40)
    draw_bezier_thick(g, [(20.5, 21.0), (24.5, 25.0), (27.5, 28.5)], 2.3, 1.0, rcol, 40)

    for mx, my, mpat in [
        (16, 8, [
            "..hLh..",
            ".hLLlm.",
            ".Lllmmd",
            ".llmmdD",
            "hLlmmdD",
            "Lllmdv.",
            ".lmmD..",
            ".mmd...",
            "..dD...",
        ]),
        (9, 22, ["hLl.", "Lmm.", ".dD."]),
        (21, 22, [".lL.", ".md."]),
    ]:
        for ry, row in enumerate(mpat):
            for rx, ch in enumerate(row):
                if ch != "." and 0 <= my + ry < H and 0 <= mx + rx < W:
                    g[my + ry][mx + rx] = ch

    stamp_pattern(g, 8, 12, [".ccc.", "cFFFf", ".fff."])
    stamp_pattern(g, 7, 15, ["cccc.", "FFFFf", ".fff."])
    stamp_pattern(g, 10, 18, [".cc.", "cFFf"])

    stamp_pattern(g, 3, 21, [".h..", "hL..", ".ml.", ".dDv"], overwrite=False)
    stamp_pattern(g, 24, 20, ["..Lh.", ".Llm.", "dDdv."], overwrite=False)

    outline_silhouette(g, "o")
    return to_rows(g)


# ===========================================================================
# 6. TUNDRA LARGE PROP: CRAGGED STRATIFIED SLATE CLIFF + SNOW CAP (48x44, [24,44])
# ===========================================================================
def build_tundra_frost_monolith() -> list[str]:
    W, H = 48, 44
    g = new_canvas(W, H, ".")

    def crag_jitter(x: int, seed: float) -> float:
        return (
            1.1 * math.sin(x * 0.55 + seed)
            + (1.0 if (x % 7 in (2, 3)) else (-0.8 if x % 5 == 0 else 0.0))
        )

    def draw_slab(x0: int, x1: int, top_fn, bot_fn, lit_bias: float, crack_x: int | None = None, seed: float = 0.0) -> None:
        for x in range(max(1, x0), min(W - 1, x1 + 1)):
            ty = int(round(top_fn(x) + crag_jitter(x, seed)))
            by = int(round(bot_fn(x)))
            if by <= ty:
                continue
            for y in range(max(1, ty), min(H - 2, by + 1)):
                rel_x = (x - x0) / max(1.0, (x1 - x0))
                rel_y = (y - ty) / max(1.0, (by - ty))
                snow_depth = 3.2 + 1.3 * math.sin(x * 0.45 + seed)
                if y - ty < snow_depth and rel_x < 0.88:
                    if y - ty < 1.2 and rel_x < 0.72:
                        g[y][x] = "S"
                    elif y - ty < snow_depth - 1.0:
                        g[y][x] = "R"
                    else:
                        g[y][x] = "r" if rel_x < 0.5 else "z"
                elif y - ty < snow_depth + 1.2 and rel_x < 0.90:
                    g[y][x] = "c" if rel_x > 0.35 else "z"
                else:
                    strata = ((y - ty + (x // 4)) % 5 == 0)
                    plane = (1.0 - rel_x) * 0.55 + (1.0 - rel_y) * 0.45 + lit_bias
                    if rel_x > 0.80 or rel_y > 0.84:
                        g[y][x] = "i" if rel_x > 0.90 or rel_y > 0.92 else "c"
                    elif plane > 0.75:
                        g[y][x] = "l" if not strata else "m"
                    elif plane > 0.52:
                        g[y][x] = "m" if not strata else "s"
                    elif plane > 0.30:
                        g[y][x] = "s" if not strata else "c"
                    else:
                        g[y][x] = "c"
            if crack_x is not None and abs(x - crack_x) <= 0:
                for cy in range(ty + 4, by - 2):
                    cxp = x + (cy - (ty + 4)) // 3
                    if x0 < cxp < x1:
                        g[cy][cxp] = "i"

    draw_slab(
        13, 33,
        lambda x: 5.0 + 0.38 * (x - 13) + (1.5 if x < 17 else 0.0),
        lambda x: 30.0 + 0.15 * (x - 13),
        lit_bias=0.10,
        crack_x=23,
        seed=0.4,
    )
    for x in range(12, 34):
        sy = int(round(17 + 0.25 * (x - 12)))
        if 0 <= sy < H and g[sy][x] != ".":
            g[sy][x] = "i"
            if sy + 1 < H and g[sy + 1][x] != ".":
                g[sy + 1][x] = "i"

    draw_slab(
        5, 31,
        lambda x: 16.5 + 0.32 * (x - 5) + (2.0 if x < 8 else 0.0),
        lambda x: 40.5 - (1.8 if x < 8 else 0.0),
        lit_bias=0.14,
        crack_x=16,
        seed=1.7,
    )
    draw_slab(
        26, 42,
        lambda x: 22.5 + 0.42 * (x - 26),
        lambda x: 41.0 - (2.0 if x > 39 else 0.0),
        lit_bias=-0.05,
        crack_x=34,
        seed=2.8,
    )

    stamp_pattern(g, 39, 36, [".rR..", "Rmlm.", "lmsc.", "ccic."])
    stamp_pattern(g, 19, 25, [".gA.", "gAAa", ".aa."])
    stamp_pattern(g, 28, 13, ["gA.", "Aa."])
    stamp_pattern(g, 11, 29, ["gA.", "aa."])
    stamp_pattern(g, 4, 34, ["..TT..", ".tTTt.", "vttttv", "vvvvvv"])
    stamp_pattern(g, 31, 35, [".G..G.", "yG.Gy.", "YyyYY.", "yyyyy."])

    outline_silhouette(g, "o")
    return to_rows(g)


# ===========================================================================
# 7. TUNDRA SMALL PROP: WIND-TWISTED ARCTIC SCRUB (36x32, pivot [18,32])
# ===========================================================================
def build_tundra_frost_scrub() -> list[str]:
    W, H = 36, 32
    g = new_canvas(W, H, ".")

    def twig_col(xx: int, yy: int, cx: float, cy: float, dist: float, rad: float, t: float) -> str:
        nx = (xx - cx) / max(0.6, rad)
        return "U" if nx < -0.25 else ("u" if nx < 0.25 else ("w" if nx < 0.65 else "b"))

    branches = [
        [(16.0, 27.0), (15.5, 20.0), (13.0, 12.0)],
        [(13.0, 12.0), (10.5, 8.5), (8.0, 5.5)],
        [(14.2, 16.5), (11.0, 14.5), (6.5, 13.0)],
        [(16.0, 24.0), (18.5, 16.0), (19.5, 7.0)],
        [(18.5, 14.0), (22.5, 10.5), (26.0, 7.5)],
        [(17.5, 24.5), (23.0, 20.5), (29.0, 16.5)],
        [(23.5, 20.0), (26.0, 16.0), (28.5, 12.5)],
        [(14.5, 24.5), (10.5, 21.0), (6.0, 18.5)],
    ]
    for idx, bpts in enumerate(branches):
        draw_bezier_thick(g, bpts, 1.8 if idx in (0, 3, 5) else 1.2, 0.75, twig_col, steps=45)

    for (fx, fy, pat) in [
        (7, 4, ["SR", "z."]),
        (5, 12, ["SR", "z."]),
        (18, 6, ["SR", "R."]),
        (25, 6, ["SR", "z."]),
        (28, 11, ["RS", ".z"]),
        (28, 15, ["SR", "z."]),
        (5, 17, ["R.", "z."]),
        (14, 11, ["R."]),
        (21, 13, ["R."]),
    ]:
        stamp_pattern(g, fx, fy, pat)

    stamp_pattern(g, 11, 24, [".rR..", "rmls.", "scic."])
    stamp_pattern(g, 5, 24, ["G...G.", ".Y.G..", "yYyy..", "byyb.."])
    stamp_pattern(g, 21, 23, [".G..G.", "G.Y.G.", "YyYYy.", ".yyy.."])
    stamp_pattern(g, 14, 26, [".TTt.", "tTTtv", "vvvv."])

    outline_silhouette(g, "o")
    return to_rows(g)


def main() -> None:
    forest_tiles = build_forest_ground()
    save_grid("forest_ground.json", "forest_ground", [32, 32], [16, 16], "forest_terrain", forest_tiles)

    forest_base_grid = [list(r) for r in forest_tiles[0][1]]
    f_trans = build_transitions(
        forest_base_grid,
        lambda kind: {"shadow": "K", "dark_rim": "D", "sun_rim": "l"}[kind],
        "forest_over_loam",
    )
    save_grid("forest_transitions.json", "forest_transitions", [32, 32], [16, 16], "forest_terrain", f_trans)

    save_grid(
        "forest_prop_canopy_tree.json", "forest_canopy_tree", [48, 64], [24, 64], "forest_props",
        [("forest_canopy_tree", build_forest_canopy_tree())],
    )
    save_grid(
        "forest_prop_moss_stump.json", "forest_moss_stump", [32, 32], [16, 32], "forest_props",
        [("forest_moss_stump", build_forest_moss_stump())],
    )

    tundra_tiles = build_tundra_ground()
    save_grid("tundra_ground.json", "tundra_ground", [32, 32], [16, 16], "tundra_terrain", tundra_tiles)

    tundra_base_grid = [list(r) for r in tundra_tiles[0][1]]
    t_trans = build_transitions(
        tundra_base_grid,
        lambda kind: {"shadow": "K", "dark_rim": "k", "sun_rim": "w"}[kind],
        "tundra_over_path",
    )
    save_grid("tundra_transitions.json", "tundra_transitions", [32, 32], [16, 16], "tundra_terrain", t_trans)

    save_grid(
        "tundra_prop_frost_boulder.json", "tundra_frost_monolith", [48, 44], [24, 44], "tundra_props",
        [("tundra_frost_monolith", build_tundra_frost_monolith())],
    )
    save_grid(
        "tundra_prop_frost_scrub.json", "tundra_frost_scrub", [36, 32], [18, 32], "tundra_props",
        [("tundra_frost_scrub", build_tundra_frost_scrub())],
    )
    print("Generated calm seamless rev3 JSON grid sources cleanly in", REV3_SRC)


if __name__ == "__main__":
    main()
