#!/usr/bin/env python3
"""
Targeted MA.1 rev4 ground/transition/metadata author for SpellStorm.

Design:
- Preserves all 4 rev3 props verbatim (no pixel/palette changes).
- Replaces rev3's 95%-flat tiles with horizontally foreshortened (3/4 top-down) painterly
  terrain washes with feathered intermediate tones (mossy soil 'e' #475230; frosted earth 'd' #585569).
- Authors:
  1) forest_ground.json (base + 2 variants + loam_fill, multi-tone cross-border continuity)
  2) tundra_ground.json (base + 2 variants + frost_path_fill, multi-tone cross-border continuity)
  3) forest_motif_3x3.json & tundra_motif_3x3.json (96x96 toroidal multi-tile macro motifs
     sliced into 9 indexed 32x32 tiles r0c0..r2c2 for meandering 30-55px sweeps across seams)
  4) forest_transitions.json & tundra_transitions.json (12 clockwise frames N,E,S,W,NW..SE,inner)
"""

from __future__ import annotations

import json
import math
from pathlib import Path

ROOT = Path(__file__).resolve().parents[5]
REV3_SRC = ROOT / "assets/sources/map_art_pass/ma1/rev3"
REV4_SRC = ROOT / "assets/sources/map_art_pass/ma1/rev4"
BRIEF = json.loads((REV4_SRC / "style_brief.json").read_text(encoding="utf-8"))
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
    (REV4_SRC / filename).write_text(json.dumps(doc, indent=2) + "\n", encoding="utf-8")


def new_canvas(w: int, h: int, fill: str = ".") -> list[list[str]]:
    return [[fill for _ in range(w)] for _ in range(h)]


def to_rows(grid: list[list[str]]) -> list[str]:
    return ["".join(r) for r in grid]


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


def paint_horizontal_strata(
    grid: list[list[str]],
    cx: float,
    cy: float,
    rx: float,
    ry: float,
    tilt: float,
    band_fn,
    seed: float = 0.0,
    wrap: bool = True,
) -> None:
    """
    Paints a horizontally foreshortened (3/4 top-down) terrain wash with ragged horizontal
    pixel-fiber edges and exact toroidal periodicity when wrap=True (zero seam cuts).
    """
    h, w = len(grid), len(grid[0])
    ca, sa = math.cos(tilt), math.sin(tilt)
    tau = 2.0 * math.pi
    ky1 = max(2, round(h * 0.22))
    ky2 = max(3, round(h * 0.41))
    kx_f = max(2, round(w * 0.09))
    ky_f = max(2, round(h * 0.09))
    for y in range(h):
        ay = tau * y / h
        # Exact periodic raggedness along y when wrap=True
        row_rag = 0.14 * math.sin(ky1 * ay + seed) + 0.09 * math.cos(ky2 * ay - seed * 0.7)
        for x in range(w):
            ax = tau * x / w
            dx = x - cx
            dy = y - cy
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
            feather = row_rag + 0.10 * math.sin(kx_f * ax + ky_f * ay + seed * 1.9)
            eff = dist - feather
            ch = band_fn(eff, ux, uy, x, y)
            if ch is not None:
                grid[y][x] = ch


def _hash2(ix: int, iy: int, seed: int) -> float:
    n = (ix * 374761393 + iy * 668265263 + seed * 1442695041) & 0xFFFFFFFF
    n = ((n ^ (n >> 13)) * 1274126177) & 0xFFFFFFFF
    return ((n ^ (n >> 16)) & 0xFFFF) / 32767.5 - 1.0  # [-1, 1]


def _torus_value_noise(u: float, v: float, gx: int, gy: int, seed: int) -> float:
    """Smooth periodic 2D value noise on [0,1)^2 with period (gx, gy)."""
    x = u * gx
    y = v * gy
    x0 = int(math.floor(x)) % gx
    y0 = int(math.floor(y)) % gy
    x1 = (x0 + 1) % gx
    y1 = (y0 + 1) % gy
    fx = x - math.floor(x)
    fy = y - math.floor(y)
    sx = fx * fx * (3.0 - 2.0 * fx)
    sy = fy * fy * (3.0 - 2.0 * fy)
    n00 = _hash2(x0, y0, seed)
    n10 = _hash2(x1, y0, seed)
    n01 = _hash2(x0, y1, seed)
    n11 = _hash2(x1, y1, seed)
    nx0 = n00 + sx * (n10 - n00)
    nx1 = n01 + sx * (n11 - n01)
    return nx0 + sy * (nx1 - nx0)


def paint_sheared_wash_field(w: int, h: int, val_fn, seed: int = 11) -> list[list[str]]:
    """
    Generate a C-infinity seamless 3/4 top-down painterly wash field using sheared,
    domain-warped periodic toroidal value noise (organic wide horizontal terrain strata
    with crisp 2px horizontal pixel-brush feathering, zero lattice spots or modulo hatch lines).
    """
    g = new_canvas(w, h, ".")
    scale_x = max(1, round(w / 32))
    scale_y = max(1, round(h / 32))
    for y in range(h):
        v_coord = y / h
        for x in range(w):
            u_coord = x / w
            # Diagonal horizontal shear breaks vertical/horizontal tile grid alignment
            su = (u_coord + 0.38 * v_coord) % 1.0
            wu = (su + 0.13 * _torus_value_noise(su, v_coord, 2 * scale_x, 3 * scale_y, seed + 7)) % 1.0
            wv = (v_coord + 0.05 * _torus_value_noise(su, v_coord, 2 * scale_x, 3 * scale_y, seed + 19)) % 1.0
            n1 = _torus_value_noise(wu, wv, 2 * scale_x, 5 * scale_y, seed)
            n2 = _torus_value_noise(wu, wv, 3 * scale_x, 7 * scale_y, seed + 31)
            n3 = _torus_value_noise((su + 0.25) % 1.0, (v_coord + 0.5) % 1.0, 6 * scale_x, 12 * scale_y, seed + 53)
            # 2px horizontal brush grain (non-periodic pseudorandom hash, zero diagonal stripes)
            tooth = 0.07 * _hash2((x // 2) % max(1, w // 2), y % h, seed + 97)
            val = 0.56 * n1 + 0.30 * n2 + 0.14 * n3 + tooth
            g[y][x] = val_fn(val, x, y)
    return g


# ===========================================================================
# 1. FOREST GROUND SYSTEM (32x32 — horizontal feathery moss & loam pools)
# ===========================================================================
def build_forest_ground() -> list[tuple[str, list[str]]]:
    W, H = 32, 32

    def forest_substrate() -> list[list[str]]:
        """
        Natural domain-warped woodland moss substrate (~50-56% 'm', soft 'd' & 'l' swells)
        with multi-tone borders (>= 2 colors on every perimeter) and zero waffle alignment.
        """
        return paint_sheared_wash_field(
            W,
            H,
            lambda v, x, y: "d" if v < -0.15 else ("l" if v > 0.17 else "m"),
            seed=117,
        )

    # Base: calm continuous woodland moss + delicate staggered micro-blade wisps
    base = forest_substrate()
    for (bx, by, pat) in [
        (4, 6, [".L", "md"]),
        (20, 12, ["lL", ".d"]),
        (11, 25, [".l", "d."]),
        (26, 21, ["L.", ".m"]),
    ]:
        stamp_pattern(base, bx, by, pat)

    # Variant 1: forest_ground_var_leaves — irregular split mossy-humus pockets feathered through 'e' + oak leaves
    leaves = forest_substrate()
    paint_horizontal_strata(
        leaves, 14.0, 14.0, 10.5, 4.4, -0.18,
        lambda eff, ux, uy, x, y: (
            "u" if eff < 0.36 else ("e" if eff < 0.78 else None)
        ),
        seed=2.3, wrap=True,
    )
    # Asymmetric secondary lobe breaks oval symmetry cleanly
    paint_horizontal_strata(
        leaves, 21.0, 18.0, 7.5, 3.4, 0.14,
        lambda eff, ux, uy, x, y: "k" if eff < 0.30 else ("u" if eff < 0.56 else ("e" if eff < 0.86 else None)),
        seed=4.7, wrap=True,
    )
    stamp_pattern(leaves, 11, 12, [".wA.", "gAuk", ".a.."])
    stamp_pattern(leaves, 19, 16, [".aAg", "wuA."])
    stamp_pattern(leaves, 8, 16, [".Ag", "ea."])
    stamp_pattern(leaves, 22, 10, ["gA.", ".e."])

    # Variant 2: forest_ground_var_moss_ferns — gentle sunlit moss rise + compact fern cluster & mossy stone
    ferns = forest_substrate()
    paint_horizontal_strata(
        ferns, 14.0, 15.0, 11.0, 4.6, 0.10,
        lambda eff, ux, uy, x, y: "L" if eff < 0.34 else ("l" if eff < 0.78 else None),
        seed=3.6, wrap=True,
    )
    paint_horizontal_strata(
        ferns, 22.0, 19.0, 7.2, 3.2, -0.14,
        lambda eff, ux, uy, x, y: "l" if eff < 0.75 else None,
        seed=1.4, wrap=True,
    )
    stamp_pattern(ferns, 8, 11, [
        "..hL...",
        ".LlmLh.",
        "dDdlLmd",
        ".lLmDdv",
        ".L.dvL.",
    ])
    stamp_pattern(ferns, 19, 19, [
        "..Lh..",
        ".LlmL.",
        "dDmDdv",
        "..lL..",
    ])
    stamp_pattern(ferns, 20, 10, [".pw", "wuk", "dD."])

    # Loam clearing fill: calm warped warm woodland earth for clean combat arena (~60% 'u', soft 'k'/'w')
    loam = paint_sheared_wash_field(
        W,
        H,
        lambda v, x, y: "k" if v < -0.26 else ("w" if v > 0.28 else "u"),
        seed=209,
    )
    stamp_pattern(loam, 9, 14, [".Aa", "uk."])
    stamp_pattern(loam, 21, 11, ["aA.", ".k."])
    stamp_pattern(loam, 16, 25, [".a.", "kw."])

    return [
        ("forest_ground_base", to_rows(base)),
        ("forest_ground_var_leaves", to_rows(leaves)),
        ("forest_ground_var_moss_ferns", to_rows(ferns)),
        ("forest_loam_fill", to_rows(loam)),
    ]


# ===========================================================================
# 2. TUNDRA GROUND SYSTEM (32x32 — horizontal plum permafrost + feathered snow/frost)
# ===========================================================================
def build_tundra_ground() -> list[tuple[str, list[str]]]:
    W, H = 32, 32

    def tundra_substrate() -> list[list[str]]:
        """
        Calm domain-warped plum-taupe permafrost (~54-60% 'u', soft 'k' & 'w' strata)
        with multi-tone borders and zero bluish outline rings or waffle spots.
        """
        return paint_sheared_wash_field(
            W,
            H,
            lambda v, x, y: "k" if v < -0.16 else ("w" if v > 0.18 else "u"),
            seed=319,
        )

    # Base: calm permafrost earth + sparse subtle cool wisps
    base = tundra_substrate()
    stamp_pattern(base, 7, 9, [".dS", "uk."])
    stamp_pattern(base, 21, 22, ["dS.", ".k."])

    # Variant 1: tundra_ground_var_frost — irregular two-lobe wind-swept frost veil (soft 'd'->'S'->'s' & sparse 'r')
    frost = tundra_substrate()
    paint_horizontal_strata(
        frost, 13.5, 14.5, 10.5, 4.2, -0.14,
        lambda eff, ux, uy, x, y: (
            "s" if eff < 0.42 else ("S" if eff < 0.72 else ("d" if eff < 0.94 else None))
        ),
        seed=2.4, wrap=True,
    )
    paint_horizontal_strata(
        frost, 21.0, 17.5, 7.8, 3.2, 0.08,
        lambda eff, ux, uy, x, y: (
            "s" if eff < 0.38 else ("S" if eff < 0.70 else ("d" if eff < 0.92 else None))
        ),
        seed=5.8, wrap=True,
    )
    # Crisp 1-2px wind-carved frost crest glint on upper rim only
    stamp_pattern(frost, 11, 13, ["rRr..", "..rR."])

    # Variant 2: tundra_ground_var_lichen — pale frosted gravel rise + seafoam cushion lichen & golden grass
    lichen = tundra_substrate()
    paint_horizontal_strata(
        lichen, 14.5, 15.0, 10.2, 4.4, -0.08,
        lambda eff, ux, uy, x, y: "p" if eff < 0.34 else ("w" if eff < 0.76 else None),
        seed=1.6, wrap=True,
    )
    stamp_pattern(lichen, 8, 15, [
        "..TTt..",
        ".tTTTv.",
        "vtttKv.",
        ".vvvv..",
    ])
    stamp_pattern(lichen, 19, 9, [
        ".G..Y.",
        "yY.Gy.",
        "kYyKk.",
    ])
    stamp_pattern(lichen, 18, 20, [
        ".Tt.",
        "tTv.",
        ".Y.G",
        "kYy.",
    ])

    # Frost path clearing fill: calm compacted permafrost earth (matching forest_loam_fill rhythm)
    path = paint_sheared_wash_field(
        W,
        H,
        lambda v, x, y: "K" if v < -0.26 else ("u" if v > 0.28 else "k"),
        seed=209,
    )
    stamp_pattern(path, 10, 14, ["uS", "K."])
    stamp_pattern(path, 22, 23, ["K.", ".u"])

    return [
        ("tundra_ground_base", to_rows(base)),
        ("tundra_ground_var_frost", to_rows(frost)),
        ("tundra_ground_var_lichen", to_rows(lichen)),
        ("tundra_frost_path_fill", to_rows(path)),
    ]


# ===========================================================================
# 3. CONTINUOUS 96x96 (3x3) MULTI-TILE MACRO MOTIFS (sliced into 9 indexed 32x32 tiles!)
# ===========================================================================
def _tile_3x3(sub_tile: list[list[str]]) -> list[list[str]]:
    w = len(sub_tile[0])
    h = len(sub_tile)
    return [[sub_tile[y % h][x % w] for x in range(w * 3)] for y in range(h * 3)]


def build_forest_motif_3x3() -> list[tuple[str, list[str]]]:
    """
    Paints a 96x96 woodland ground tapestry rooted in the exact 3x3 tiled forest_ground_base
    so its outer 96x96 perimeter matches forest_ground_base pixel-for-pixel (zero cut seams next
    to standard tiles), while sweeping 30-55px washes cross internal 31->32 and 63->64 seams.
    """
    W, H = 96, 96
    sub = paint_sheared_wash_field(
        32,
        32,
        lambda v, x, y: "d" if v < -0.15 else ("l" if v > 0.17 else "m"),
        seed=117,
    )
    g = _tile_3x3(sub)

    # Broad interior moss & olive swells crossing internal seams 31->32 & 63->64 (staying inside [5..90])
    for (cx, cy, rx, ry, tilt, ch, seed) in [
        (34.0, 26.0, 22.0, 10.5, -0.16, "d", 0.5),
        (64.0, 62.0, 22.0, 11.0, 0.14, "d", 1.9),
        (54.0, 22.0, 19.0, 9.5, 0.08, "l", 2.7),
        (28.0, 66.0, 20.0, 9.5, -0.12, "l", 3.8),
    ]:
        paint_horizontal_strata(g, cx, cy, rx, ry, tilt, lambda eff, u, v, x, y, c=ch: c if eff < 0.84 else None, seed=seed, wrap=False)

    # Meandering woodland loam & mossy-humus hollows crossing internal tile boundaries cleanly
    for (cx, cy, rx, ry, tilt, seed) in [
        (33.0, 34.0, 18.0, 8.5, -0.22, 1.3),
        (65.0, 66.0, 17.0, 8.0, 0.18, 3.1),
        (64.0, 30.0, 14.0, 6.8, -0.10, 5.2),
    ]:
        paint_horizontal_strata(
            g, cx, cy, rx, ry, tilt,
            lambda eff, ux, uy, x, y: (
                "k" if eff < 0.28 else (
                    "u" if eff < 0.60 else (
                        "e" if eff < 0.88 else None
                    )
                )
            ),
            seed=seed, wrap=False,
        )

    # Sunlit moss accent pockets near edges of loam
    for (cx, cy, rx, ry, tilt, seed) in [
        (48.0, 48.0, 12.0, 5.5, 0.12, 2.2),
        (22.0, 48.0, 10.5, 4.8, -0.15, 4.7),
    ]:
        paint_horizontal_strata(g, cx, cy, rx, ry, tilt, lambda eff, u, v, x, y: "L" if eff < 0.72 else None, seed=seed, wrap=False)

    # Clustered fallen amber oak leaves along loam edges (crossing internal seams cleanly)
    for (lx, ly, pat) in [
        (28, 31, [".wA.", "gAuk", ".a.."]),
        (35, 36, [".aAg", "wuA."]),
        (61, 63, [".gA.", "uaA.", ".k.."]),
        (68, 67, ["wAg.", ".aa."]),
        (63, 29, [".Ag.", "eaA."]),
        (42, 28, ["gA.", ".e."]),
    ]:
        stamp_pattern(g, lx, ly, pat, wrap=False)

    # Sculpted ferns & small mossy stones tucked around moss/earth edges
    for (fx, fy, pat) in [
        (26, 65, ["..hL...", ".LlmLh.", "dDdlLmd", ".lLmDdv"]),
        (51, 15, ["..Lh..", ".LlmL.", "dDmDdv"]),
        (72, 52, ["..hL.", ".Llm.", "dDd.."]),
        (24, 46, [".pw", "wuk", "dD."]),
    ]:
        stamp_pattern(g, fx, fy, pat, wrap=False)

    frames: list[tuple[str, list[str]]] = []
    for r in range(3):
        for c in range(3):
            sub_rows = ["".join(g[r * 32 + yy][c * 32 : (c + 1) * 32]) for yy in range(32)]
            frames.append((f"forest_motif_r{r}c{c}", sub_rows))
    return frames


def build_tundra_motif_3x3() -> list[tuple[str, list[str]]]:
    """
    Paints a 96x96 Tundra permafrost tapestry rooted in tiled tundra_ground_base so
    its outer 96x96 perimeter matches tundra_ground_base pixel-for-pixel (zero cut seams),
    while interior wind-veiled frost drifts & basins span across internal 31->32 & 63->64 seams.
    """
    W, H = 96, 96
    sub = paint_sheared_wash_field(
        32,
        32,
        lambda v, x, y: "k" if v < -0.16 else ("w" if v > 0.18 else "u"),
        seed=319,
    )
    g = _tile_3x3(sub)

    # Interior compacted plum-earth basins & raised sunlit permafrost swells crossing internal seams
    for (cx, cy, rx, ry, tilt, ch, seed) in [
        (32.0, 28.0, 21.0, 10.0, 0.14, "k", 0.9),
        (66.0, 68.0, 22.0, 10.5, -0.12, "k", 2.4),
        (58.0, 32.0, 20.0, 9.5, -0.08, "w", 3.3),
        (28.0, 68.0, 18.0, 9.0, 0.10, "w", 4.6),
    ]:
        paint_horizontal_strata(g, cx, cy, rx, ry, tilt, lambda eff, u, v, x, y, c=ch: c if eff < 0.84 else None, seed=seed, wrap=False)

    # Balanced cool wind-blown frost drifts spanning internal 31->32 and 63->64 seams
    for (cx, cy, rx, ry, tilt, seed) in [
        (32.0, 26.0, 20.0, 7.8, -0.14, 1.5),
        (65.0, 62.0, 19.0, 7.6, -0.10, 3.7),
        (24.0, 56.0, 14.0, 5.5, -0.16, 5.4),
        (66.0, 24.0, 14.0, 5.5, -0.08, 2.9),
    ]:
        paint_horizontal_strata(
            g, cx, cy, rx, ry, tilt,
            lambda eff, ux, uy, x, y: (
                ("r" if uy < -0.25 else "s") if eff < 0.28 else (
                    "s" if eff < 0.56 else (
                        "S" if eff < 0.80 else (
                            "d" if eff < 0.98 else None
                        )
                    )
                )
            ),
            seed=seed, wrap=False,
        )
    # Crisp thin wind-crest glints near center ridges of the larger drifts
    stamp_pattern(g, 28, 23, ["rRr..", "..rR."], wrap=False)
    stamp_pattern(g, 62, 59, ["..rR.", "rRr.."], wrap=False)

    # Pale frosted gravel shelves near frost drift borders
    for (cx, cy, rx, ry, tilt, seed) in [
        (46.0, 50.0, 13.0, 5.0, 0.08, 1.1),
        (72.0, 42.0, 11.5, 4.6, -0.12, 4.2),
    ]:
        paint_horizontal_strata(g, cx, cy, rx, ry, tilt, lambda eff, u, v, x, y: "p" if eff < 0.36 else ("w" if eff < 0.78 else None), seed=seed, wrap=False)

    # Clustered seafoam cushion lichen & wind-tilted golden dry grass wisps
    for (lx, ly, pat) in [
        (29, 34, ["..TTt..", ".tTTTv.", "vtttKv."]),
        (64, 67, [".TTt.", "tTTtv", ".vvv."]),
        (25, 48, [".G..Y.", "yY.Gy.", "kYyKk."]),
        (52, 24, ["G..Y.", "yYYy."]),
        (68, 48, [".Tt.", "tTv.", ".Y.G", "kYy."]),
        (74, 72, [".G.Y", "yYYk"]),
    ]:
        stamp_pattern(g, lx, ly, pat, wrap=False)

    frames: list[tuple[str, list[str]]] = []
    for r in range(3):
        for c in range(3):
            sub_rows = ["".join(g[r * 32 + yy][c * 32 : (c + 1) * 32]) for yy in range(32)]
            frames.append((f"tundra_motif_r{r}c{c}", sub_rows))
    return frames


# ===========================================================================
# 4. CLOCKWISE TRANSITIONS (12 frames: N, E, S, W, NW, NE, SW, SE, inner NW..SE)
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
                            if (x + y) % 2 == 0:
                                out[y][x] = rim_fn("sun_rim")
                        else:
                            out[y][x] = rim_fn("dark_rim")
        return out

    dn = [edge_depth(x, 0.2) for x in range(W)]
    de = [edge_depth(y, 2.6) for y in range(H)]
    ds = [edge_depth(x, 1.9) for x in range(W)]
    dw = [edge_depth(y, 0.8) for y in range(H)]

    return [
        (f"{prefix}_edge_n", to_rows(fill_mask(lambda x, y: y < dn[x], (0, 1)))),
        (f"{prefix}_edge_e", to_rows(fill_mask(lambda x, y: x >= W - de[y], (-1, 0)))),
        (f"{prefix}_edge_s", to_rows(fill_mask(lambda x, y: y >= H - ds[x], (0, -1)))),
        (f"{prefix}_edge_w", to_rows(fill_mask(lambda x, y: x < dw[y], (1, 0)))),
        (f"{prefix}_corner_nw", to_rows(fill_mask(lambda x, y: y < dn[x] or x < dw[y] or (x < 12 and y < 12 and x + y < 15), (1, 1)))),
        (f"{prefix}_corner_ne", to_rows(fill_mask(lambda x, y: y < dn[x] or x >= W - de[y] or (x >= W - 12 and y < 12 and (W - 1 - x) + y < 15), (-1, 1)))),
        (f"{prefix}_corner_sw", to_rows(fill_mask(lambda x, y: y >= H - ds[x] or x < dw[y] or (x < 12 and y >= H - 12 and x + (H - 1 - y) < 15), (1, -1)))),
        (f"{prefix}_corner_se", to_rows(fill_mask(lambda x, y: y >= H - ds[x] or x >= W - de[y] or (x >= W - 12 and y >= H - 12 and (W - 1 - x) + (H - 1 - y) < 15), (-1, -1)))),
        (f"{prefix}_inner_nw", to_rows(fill_mask(lambda x, y: x * x + y * y <= 42 and x < 7 and y < 7, (1, 1)))),
        (f"{prefix}_inner_ne", to_rows(fill_mask(lambda x, y: (W - 1 - x) ** 2 + y * y <= 42 and x >= W - 7 and y < 7, (-1, 1)))),
        (f"{prefix}_inner_sw", to_rows(fill_mask(lambda x, y: x * x + (H - 1 - y) ** 2 <= 42 and x < 7 and y >= H - 7, (1, -1)))),
        (f"{prefix}_inner_se", to_rows(fill_mask(lambda x, y: (W - 1 - x) ** 2 + (H - 1 - y) ** 2 <= 42 and x >= W - 7 and y >= H - 7, (-1, -1)))),
    ]


def copy_rev3_prop_verbatim(filename: str) -> None:
    doc = json.loads((REV3_SRC / filename).read_text(encoding="utf-8"))
    (REV4_SRC / filename).write_text(json.dumps(doc, indent=2) + "\n", encoding="utf-8")


def main() -> None:
    forest_tiles = build_forest_ground()
    save_grid("forest_ground.json", "forest_ground", [32, 32], [16, 16], "forest_terrain", forest_tiles)

    forest_motif = build_forest_motif_3x3()
    save_grid("forest_motif_3x3.json", "forest_motif_3x3", [32, 32], [16, 16], "forest_terrain", forest_motif)

    forest_base_grid = [list(r) for r in forest_tiles[0][1]]
    f_trans = build_transitions(
        forest_base_grid,
        lambda kind: {"shadow": "K", "dark_rim": "D", "sun_rim": "l"}[kind],
        "forest_over_loam",
    )
    save_grid("forest_transitions.json", "forest_transitions", [32, 32], [16, 16], "forest_terrain", f_trans)

    tundra_tiles = build_tundra_ground()
    save_grid("tundra_ground.json", "tundra_ground", [32, 32], [16, 16], "tundra_terrain", tundra_tiles)

    tundra_motif = build_tundra_motif_3x3()
    save_grid("tundra_motif_3x3.json", "tundra_motif_3x3", [32, 32], [16, 16], "tundra_terrain", tundra_motif)

    tundra_base_grid = [list(r) for r in tundra_tiles[0][1]]
    t_trans = build_transitions(
        tundra_base_grid,
        lambda kind: {"shadow": "K", "dark_rim": "k", "sun_rim": "w"}[kind],
        "tundra_over_path",
    )
    save_grid("tundra_transitions.json", "tundra_transitions", [32, 32], [16, 16], "tundra_terrain", t_trans)

    for prop_file in [
        "forest_prop_canopy_tree.json",
        "forest_prop_moss_stump.json",
        "tundra_prop_frost_boulder.json",
        "tundra_prop_frost_scrub.json",
    ]:
        copy_rev3_prop_verbatim(prop_file)

    print("Built all rev4 horizontal strata ground tiles, 3x3 motifs, transitions, and verbatim rev3 props in", REV4_SRC)


if __name__ == "__main__":
    main()
