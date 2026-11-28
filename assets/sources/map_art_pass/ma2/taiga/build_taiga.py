#!/usr/bin/env python3
"""
Build and verify MA.2 Taiga deliverables (29 new native frames + scene preview):
- taiga_ground.json (4): base, var_pine_needles, var_boreal_lichen, peat_fill
- taiga_motif_3x3.json (9): 96x96 toroidal boreal duff/lichen tapestry (exact perimeter parity with base)
- taiga_transitions.json (12): clockwise taiga_over_peat_{edge_n..inner_se}
- 4 new angular/conical boreal props:
  - taiga_spruce_tree (40x64, [20,64])
  - taiga_dead_snag (28x48, [14,48])
  - taiga_fallen_pine_log (40x22, [20,22])
  - taiga_lichen_rock (32x26, [16,26])
- scene_taiga_sample.json (12x8 = 384x256)

Usage:
  python3 build_taiga.py --study-only   # builds ground + motif + ground_study_3x3 first for visual review
  python3 build_taiga.py                # builds all 29 frames, atlases, seams, contact sheet, and scene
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

TAIGA_SRC = ROOT / "assets/sources/map_art_pass/ma2/taiga"
TAIGA_PREV = ROOT / "docs/previews/map_art_pass/ma2/taiga"


# ===========================================================================
# 1. TAIGA GROUND & 3x3 MOTIF (strictly periodic C-infinity organic washes)
# ===========================================================================
def _periodic_wash_field(
    w: int,
    h: int,
    val_fn,
    seed: int = 409,
) -> list[list[str]]:
    """
    Truly C-infinity periodic 2D domain-warped organic wash field.
    Uses integer-frequency periodic torus noise and diagonal trig modulation so
    opposite borders (x=0/w-1, y=0/h-1) match seamlessly with zero horizontal/vertical cuts.
    """
    g = mc.new_canvas(w, h, ".")
    sx = max(1, round(w / 32))
    sy = max(1, round(h / 32))
    tau = 2.0 * math.pi
    for y in range(h):
        vc = y / h
        for x in range(w):
            uc = x / w
            # Periodic domain warp (integer grid periods -> 100% continuous at borders)
            wu = (uc + 0.16 * mc._torus_noise(uc, vc, 2 * sx, 2 * sy, seed + 7)) % 1.0
            wv = (vc + 0.16 * mc._torus_noise(uc, vc, 2 * sx, 2 * sy, seed + 19)) % 1.0
            n1 = mc._torus_noise(wu, wv, 2 * sx, 2 * sy, seed)
            n2 = mc._torus_noise(wu, wv, 4 * sx, 4 * sy, seed + 31)
            n3 = mc._torus_noise((uc + 0.37) % 1.0, (vc + 0.61) % 1.0, 7 * sx, 7 * sy, seed + 53)
            # Subtle diagonal swell (integer torus frequencies) avoids horizontal or square grid alignment
            diag = 0.14 * math.sin(tau * (sx * uc - sy * vc) + seed * 0.3)
            grain = 0.07 * mc._hash2(x % w, y % h, seed + 97)
            val = 0.50 * n1 + 0.28 * n2 + 0.14 * n3 + diag + grain
            g[y][x] = val_fn(val, x, y)
    return g


def _taiga_base_substrate() -> list[list[str]]:
    # Cool deep blue-spruce mossy floor: 'd' (#274742), 'm' (#32594d), subtle 'l' (#416e59), deep 'D' (#1e3636)
    return _periodic_wash_field(
        32,
        32,
        lambda v, x, y: "D" if v < -0.22 else ("d" if v < -0.02 else ("l" if v > 0.22 else "m")),
        seed=409,
    )


def _paint_feathered_organic_patch(
    grid: list[list[str]],
    cx: float,
    cy: float,
    rx: float,
    ry: float,
    tilt: float,
    band_fn,
    seed: int = 17,
    wrap: bool = True,
) -> None:
    """
    Irregular multi-lobed organic patch modulated by periodic torus noise (no bullseye rings).
    """
    h, w = len(grid), len(grid[0])
    ca, sa = math.cos(tilt), math.sin(tilt)
    for y in range(h):
        vc = y / h
        for x in range(w):
            uc = x / w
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
            # Irregular noise breakup along boundary & interior
            n_edge = 0.34 * mc._torus_noise(uc, vc, max(3, round(w / 8)), max(3, round(h / 8)), seed)
            n_fine = 0.14 * mc._hash2(x % w, y % h, seed + 41)
            eff = dist - n_edge + 0.18 * n_fine
            ch = band_fn(eff, n_fine, x, y)
            if ch is not None:
                grid[y][x] = ch


def build_taiga_ground() -> list[tuple[str, list[str]]]:
    W, H = 32, 32

    base = _taiga_base_substrate()
    # Delicate boreal moss/needle micro-clusters (keep >= 2 colors on all 4 borders)
    for bx, by, pat in [
        (5, 7, [".l", "mD"]),
        (21, 13, ["l.", "dD"]),
        (13, 24, [".a", "eD"]),
        (26, 4, [".l", "d."]),
    ]:
        mc.stamp_pattern(base, bx, by, pat, wrap=True)

    # Variant 1: taiga_ground_var_pine_needles — feathery russet needle drift & humus
    needles = _taiga_base_substrate()
    _paint_feathered_organic_patch(
        needles,
        14.0,
        14.5,
        10.2,
        7.0,
        -0.42,
        lambda eff, nf, x, y: (
            ("A" if nf > 0.02 else "a") if eff < 0.42 else (
                ("a" if nf > -0.03 else "e") if eff < 0.72 else (
                    "e" if eff < 0.94 else None
                )
            )
        ),
        seed=211,
        wrap=True,
    )
    _paint_feathered_organic_patch(
        needles,
        21.0,
        19.0,
        6.8,
        4.8,
        0.38,
        lambda eff, nf, x, y: (
            "a" if eff < 0.50 else ("e" if eff < 0.84 else None)
        ),
        seed=317,
        wrap=True,
    )
    mc.stamp_pattern(needles, 10, 11, [".gA.", "aAek", ".ka."], wrap=True)
    mc.stamp_pattern(needles, 19, 17, [".Ag", "eaA"], wrap=True)
    mc.stamp_pattern(needles, 15, 14, ["kwa", ".e."], wrap=True)

    # Variant 2: taiga_ground_var_boreal_lichen — feathery pale sage-mint caribou moss & granite pebbles
    lichen = _taiga_base_substrate()
    _paint_feathered_organic_patch(
        lichen,
        14.0,
        14.5,
        9.6,
        6.8,
        0.34,
        lambda eff, nf, x, y: (
            ("T" if nf > 0.01 else "t") if eff < 0.38 else (
                ("t" if nf > -0.02 else "l") if eff < 0.68 else (
                    "l" if eff < 0.90 else None
                )
            )
        ),
        seed=419,
        wrap=True,
    )
    _paint_feathered_organic_patch(
        lichen,
        22.0,
        18.0,
        6.0,
        4.4,
        -0.30,
        lambda eff, nf, x, y: "t" if eff < 0.58 else ("l" if eff < 0.88 else None),
        seed=521,
        wrap=True,
    )
    mc.stamp_pattern(lichen, 9, 12, [".TT.", "tTTl", ".tDv"], wrap=True)
    mc.stamp_pattern(lichen, 20, 17, [".TS", "tsK", ".K."], wrap=True)
    mc.stamp_pattern(lichen, 15, 20, [".S.", "sSK"], wrap=True)

    # Peat clearing fill: calm dark boreal peat (~72% 'k', soft 'K' & sparse 'u' swells) with >= 2 colors on all 4 borders
    peat = _periodic_wash_field(
        W,
        H,
        lambda v, x, y: "K" if v < -0.22 else ("u" if v > 0.24 else "k"),
        seed=613,
    )
    mc.stamp_pattern(peat, 8, 11, [".wu", "kK."], wrap=True)
    mc.stamp_pattern(peat, 21, 22, ["a.", "kK"], wrap=True)
    mc.stamp_pattern(peat, 16, 6, [".t", "Kk"], wrap=True)
    mc.stamp_pattern(peat, 0, 14, ["KK", "k."], wrap=True)
    mc.stamp_pattern(peat, 14, 31, ["uK", "k."], wrap=True)
    mc.stamp_pattern(peat, 31, 8, ["Ku", ".k"], wrap=True)

    return [
        ("taiga_ground_base", mc.to_rows(base)),
        ("taiga_ground_var_pine_needles", mc.to_rows(needles)),
        ("taiga_ground_var_boreal_lichen", mc.to_rows(lichen)),
        ("taiga_peat_fill", mc.to_rows(peat)),
    ]


def build_taiga_motif_3x3(base_grid: list[list[str]]) -> list[tuple[str, list[str]]]:
    """
    96x96 boreal macro motif rooted in 3x3 tiled taiga_ground_base.
    Outer perimeter (x=0, x=95, y=0, y=95) matches 3x3 tiled base pixel-for-pixel,
    while sweeping russet pine-needle & caribou-lichen washes cross internal seams x/y=32,64.
    """
    g = mc.tile_3x3(base_grid)

    # Broad interior deep spruce hollows & mossy swells crossing seams x/y=32,64 (inside [7..88])
    for cx, cy, rx, ry, tilt, ch, seed in [
        (33.0, 31.0, 17.5, 11.5, -0.42, "D", 701),
        (65.0, 64.0, 17.5, 11.5, 0.36, "D", 709),
        (62.0, 29.0, 14.5, 10.0, 0.28, "l", 719),
        (30.0, 66.0, 14.5, 10.0, -0.30, "l", 727),
    ]:
        _paint_feathered_organic_patch(
            g, cx, cy, rx, ry, tilt,
            lambda eff, nf, x, y, c=ch: c if eff < 0.78 else None,
            seed=seed, wrap=False,
        )

    # Sweeping feathery russet pine-needle duff beds crossing internal 31->32 and 63->64 seams
    for cx, cy, rx, ry, tilt, seed in [
        (32.0, 33.0, 15.5, 9.2, -0.45, 733),
        (64.0, 62.0, 14.5, 8.8, 0.40, 739),
        (63.0, 33.0, 11.5, 7.2, -0.28, 743),
    ]:
        _paint_feathered_organic_patch(
            g, cx, cy, rx, ry, tilt,
            lambda eff, nf, x, y: (
                ("A" if nf > 0.02 else "a") if eff < 0.36 else (
                    ("a" if nf > -0.02 else "e") if eff < 0.66 else (
                        "e" if eff < 0.90 else None
                    )
                )
            ),
            seed=seed, wrap=False,
        )

    # Caribou-lichen & granite stone clusters crossing seams
    for cx, cy, rx, ry, tilt, seed in [
        (46.0, 48.0, 10.5, 6.8, 0.32, 751),
        (28.0, 63.0, 9.8, 6.4, -0.35, 757),
        (67.0, 46.0, 9.0, 6.0, 0.22, 761),
    ]:
        _paint_feathered_organic_patch(
            g, cx, cy, rx, ry, tilt,
            lambda eff, nf, x, y: (
                ("T" if nf > 0.01 else "t") if eff < 0.34 else (
                    ("t" if nf > -0.02 else "l") if eff < 0.66 else (
                        "l" if eff < 0.88 else None
                    )
                )
            ),
            seed=seed, wrap=False,
        )

    # Crisp pine needle flecks, fallen twigs, and granite pebbles near seams
    for sx, sy, pat in [
        (29, 30, [".gA.", "aAek", ".ka."]),
        (35, 36, [".Ag", "kwa", ".e."]),
        (61, 61, [".gA.", "eaAk"]),
        (65, 65, ["aAg", ".ek"]),
        (61, 31, [".Ag", "ea."]),
        (44, 46, [".TT.", "tTSs", ".tDK"]),
        (26, 62, [".TTt", "sSK."]),
        (65, 45, [".Tt.", "tTSK"]),
    ]:
        mc.stamp_pattern(g, sx, sy, pat, wrap=False)

    # Hard invariant: outer 96x96 perimeter MUST match 3x3 tiled base_grid pixel-for-pixel
    ref = mc.tile_3x3(base_grid)
    for x in range(96):
        assert g[0][x] == ref[0][x], f"Top perimeter mismatch at x={x}"
        assert g[95][x] == ref[95][x], f"Bottom perimeter mismatch at x={x}"
    for y in range(96):
        assert g[y][0] == ref[y][0], f"Left perimeter mismatch at y={y}"
        assert g[y][95] == ref[y][95], f"Right perimeter mismatch at y={y}"

    return mc.slice_motif_3x3(g, "taiga_motif")


# ===========================================================================
# 2. TAIGA PROPS (angular/conical boreal silhouettes, 135 deg light, #14101a outline)
# ===========================================================================
def _spruce_tree_rows() -> list[str]:
    # 40x64, pivot [20, 64]
    # Full conical 4-tiered boreal spruce: balanced left+right drooping needle boughs tapering to a sharp spire,
    # deep blue-spruce palette, 135 deg top-left highlight (L/l/m) & cool underside shadow (d/D/v/i).
    rows = [
        "...................oo...................",
        "..................oLlo..................",
        "..................oLmo..................",
        ".................oLmmdo.................",
        ".................oLmdDo.................",
        "................oLlmdDvo................",
        "................oLmmdDvo................",
        "...............oLlmdDDvio...............",
        "..............oLlmmdDDvdio..............",
        "..............oLmmdDDDvdio..............",
        ".............oLlmmddDDvddio.............",
        "............oLlmmdmDDDvdDDio............",
        "...........oLllmmddDDDddDDvio...........",
        "...........oLmmDDddDDvovDDvio...........",
        "..........oLlLmmDvvioo.oovviio..........",
        ".........oLllmmdDvio.....oovvio.........",
        "........oLlmmddDvioo.oooooooooo.........",
        "........oLmmDDvioo..oLlmmdo.............",
        ".......oLLmDDvio...oLlmmddDo............",
        "......oLlmmdDvio..oLlmmdmDDvo...........",
        ".....oLlmmdDDvio.oLlmmddmDDDvo..........",
        "....oLlmmddDDviooLllmmddmDDDvio.........",
        "...oLllmmddDDvvioLmmdmDDDDDvdvio........",
        "...oLmmdmDDvvvvvoLmddDDvvDDvvddio.......",
        "..oLlmddDDvioooo.oDDvviioovvDDvioo......",
        "..oLmddDDvio....oLlmdDvo..oovviiio......",
        ".oLmmDDvvio....oLlmmddDvo...oovvioo.....",
        ".oLmDDvvio....oLllmmddDDvo....oovio.....",
        "..oDvvioo....oLllmmmdmDDDvo.....oo......",
        "..ooooo.....oLllmmmdmDDDDvio............",
        "...........oLllmmdmdmDDDDvvio...........",
        "..........oLllmmddmdDDDDDvvvioo.........",
        ".........oLllmmdddmDDDDDDvvvviio........",
        "........oLllmmdddmmDDDDDDvvvviiio.......",
        ".......oLlmmddddmDDDDDDDvvvvviiiio......",
        "......oLlmmdmDDvvovvDDDvvviiovviioo.....",
        ".....oLlmmddDvviooovvvviiooooovvioo.....",
        "....oLmmddDDvioo.oLlmmddDvo...ooovio....",
        "...oLmmDDvvioo..oLllmmddDDvoo...ooo.....",
        "..oLmmDDvioo...oLllmmmdmDDDvio..........",
        "..oLmDDvioo...oLllmmmdmDDDDDvio.........",
        ".oLmDDvioo...oLllmmmdmmDDDDDvvio........",
        ".oDvvioo....oLllmmddmmDDDDDDvvvio.......",
        "..oooo.....oLllmmdddmmDDDDDDDvvvio......",
        "..........oLlmmddddmmDDDDDDDDDvvvio.....",
        ".........oLlmmdmdddmmDDDDDDDDDvvviio....",
        "........oLlmmdmDDDDmmDDDDDDDDDvvviiio...",
        ".......oLmmddDDDDDDDDDDDDDDDDDvvvviiio..",
        "......oLmmddDDvvvovvvDDDDDvvvvvviiivvio.",
        ".....oLmmDDvviooooovKkbuiiiiooovviiioo..",
        "....oLmmDDvioo.....oKbwuUkooo..ooovvio..",
        "....oLmDDvio.......oKbwuuUko......oio...",
        ".....oDDvio........oKbwuuUko.......o....",
        "......ovio.........oKbwuUUko............",
        ".......oo..........oKbwuUuko.o..........",
        "..................oKbbwuUukkoo..........",
        "..................oKbbwuwuUukko.........",
        ".................oKbbwuwuUukkko.........",
        ".................oKbwuKbwuuUkkko........",
        "................oKbuUkoKbwuUukKbo.......",
        "................oKbuUkoKbwuUukKbo.......",
        "................oTtuKooovKbuKktTo.......",
        ".................ootoo..oovvttvo........",
        "...................o.....oooooo.........",
    ]
    assert len(rows) == 64
    for i, r in enumerate(rows):
        assert len(r) == 40, f"spruce_tree row {i} len={len(r)}"
    return rows


def _dead_snag_rows() -> list[str]:
    # 28x48, pivot [14, 48]
    # Bleached wind-split dead pine trunk with jagged branch stubs, split silvered top & moss base.
    rows = [
        "............................",
        "............................",
        "............................",
        ".............o..............",
        "............oUo.............",
        "...........oUco.............",
        "..........oUuco.............",
        "..........oUuwbo............",
        ".........oUUwbko.....oo.....",
        ".........oUuwcko....oUco....",
        "........oUUwbbko...oUubo....",
        "..oo....oUuwckKo..oUubko....",
        ".oUco...oUUwbkKo.oUubko.....",
        ".oUubo..oUuwbbkoooUbko......",
        "..oUubo.oUuwwbkuUubko.......",
        "...oUubooUuwwbkUUbko........",
        "....oUubUUuwwbkbkKo.........",
        ".....oUUUuwbbbkKko..........",
        "......oUuuwbbbkkKo..........",
        ".......oUuwbbkkKo...........",
        ".......oUuwbbkKko...........",
        ".......oUuwbbkKko...oo......",
        ".......oUuwbbkkKo..oUco.....",
        ".......oUuwbbkkKo.oUubo.....",
        ".......oUuwbbkKko.oUbko.....",
        "......oUUuwbbkKkooUbko......",
        "......oUuwwbbkKkUubko.......",
        "......oUuwwbbbKUubko........",
        "......oUuwbbbbkkKko.........",
        "......oUuwbbbbkKko..........",
        "......oUuwbbbkkKko..........",
        "......oUuwbbbkkKko..........",
        "......oUuwbbbkkKko..........",
        "......oUuwbbbkkKko..........",
        "......oUuwbbbkkKko..........",
        ".....oUUuwbbbbkKko..........",
        ".....oUuwwbbbbkKkbo.........",
        "....oUUuwwbbbbkKkbbo........",
        "....oUuwwbbbbbkkKkbo........",
        "...oUUuwbbttbbbkkKkbo.......",
        "...oUuwbTtttbbkbkKkbbo......",
        "..oUuwbbtTTtbbbbkKkkbbo.....",
        "..oUubbtTTtvbbKkbkKkkbo.....",
        "..oKbbbtTtvvKkbKbbkKkKbo....",
        "...oKKbvvvDKkkbKKKkbKKo.....",
        "....oTttvDDKkkKoovKttTo.....",
        ".....ootTtvvvKooooovtvo.....",
        ".......ooooooo.....ooo......",
    ]
    assert len(rows) == 48
    for i, r in enumerate(rows):
        assert len(r) == 28, f"dead_snag row {i} len={len(r)}"
    return rows


def _fallen_pine_log_rows() -> list[str]:
    # 40x22, pivot [20, 22]
    # Long horizontal fallen conifer trunk with cut end grain on left, peeled reddish bark (a/A),
    # broken upper branch stub, caribou moss patch, and russet pine needle pile along base.
    rows = [
        "........................................",
        "........................................",
        "........................................",
        "........................................",
        ".........................oo.............",
        "........................oUco............",
        ".......................oUubo............",
        "......................oUbko.............",
        ".....ooooooooooooooooooUbkooooooooo.....",
        "....oUcUuuwuuuuuwwwwwwwbbkbbkkkbbkbo....",
        "...oUccUbuwwwwwaAaaawwTTtwwbbbbkbkKbo...",
        "..oUcUbKbuwwaaAAaaAAatTTTtwwbkbkKKuuco..",
        "..oUcwbKbbwAAaaaAAaawtTTtwwbbkKKKbuUco..",
        "..oUwwbKbbwwaaawwwwbbttTtvbbbKKKbubkKo..",
        "...oUbbKKbbbwwwbbbbbbvvtvbbbbKKKbbkKo...",
        "....oKKKbbbbbbbbbbbbbbbbbbbbKKKKKkKo....",
        ".....oaaAKKKKKbbbKKKKKKKbbbbKKKKaako....",
        "....oaAAaAKKKKKKKKKKKKKKKKKKKKKaAAAao...",
        "...oaAaAAaaKtTtvKKKKKKKKKtTtvKaaAAaAao..",
        "...oKaaAaAAvtTtvKaaAAaaKKtTtvKaAaKKaKo..",
        "....oKKKaaKvvvvvKaaAAaKKKvvvvKKaaKKKKo..",
        ".....oooooooooooooooooooooooooooooooo...",
    ]
    assert len(rows) == 22
    for i, r in enumerate(rows):
        assert len(r) == 40, f"fallen_pine_log row {i} len={len(r)}"
    return rows


def _lichen_rock_rows() -> list[str]:
    # 32x26, pivot [16, 26]
    # Chiseled angular granite boulder with sharp facets, pale sage-mint caribou moss (t/T), & dark crevices.
    rows = [
        "................................",
        "................................",
        "................................",
        "................................",
        ".............oooooo.............",
        "...........ooRRRRRSoo...........",
        ".........ooRRrrrrRRRSoo.........",
        "........oRRrTTTtrrrRRSso........",
        ".......oRrTTTTTTttrrRSSso.......",
        "......oRRrTTtTTtTtrrrSSSso......",
        ".....oRrrrrTTTtTtrrrSSSSsio.....",
        "....oRrrSSrrrsrrrSSssssssio.....",
        "...oRrSSSSSSssSSssssssiiisio....",
        "..oRrSSSsssssSSsssssiiiissiio...",
        "..oRrrSSssTttsssssiiiiisssiio...",
        "..orSSssTTTTttsssiiiiissssiio...",
        "..oSSssTTTtttssiiiiiiissssiio...",
        "..oSsssTtttvvviiiiiiiissssiio...",
        "...osssvvvDvviiiiiiiiisssiio....",
        "...oissvDDDviiiiiiiiiisssio.....",
        "....oiovvvTtiKiiiiiiiissio......",
        "...oissvDDDvTtiKiiiiiiissio.....",
        "....oiovvvTTTtKKiiiiiiKioo......",
        ".....o.ootTTtKKKKiiiiKKo........",
        ".........ovvvvKKKKKKKKo.........",
        "..........oooooooooooo..........",
    ]
    assert len(rows) == 26
    for i, r in enumerate(rows):
        assert len(r) == 32, f"lichen_rock row {i} len={len(r)}"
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
            "taiga_ground.json",
            "taiga_motif_3x3.json",
            "taiga_transitions.json",
            "taiga_prop_spruce_tree.json",
            "taiga_prop_dead_snag.json",
            "taiga_prop_fallen_pine_log.json",
            "taiga_prop_lichen_rock.json",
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
                    "G": "taiga_ground_base",
                    "V": "taiga_ground_var_pine_needles",
                    "R": "taiga_ground_var_boreal_lichen",
                    "B": "taiga_ground_base",
                    "L": "taiga_peat_fill",
                    "1": "taiga_motif_r0c0",
                    "2": "taiga_motif_r0c1",
                    "3": "taiga_motif_r0c2",
                    "4": "taiga_motif_r1c0",
                    "5": "taiga_motif_r1c1",
                    "6": "taiga_motif_r1c2",
                    "7": "taiga_motif_r2c0",
                    "8": "taiga_motif_r2c1",
                    "9": "taiga_motif_r2c2",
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
                    "N": "taiga_over_peat_edge_n",
                    "S": "taiga_over_peat_edge_s",
                    "W": "taiga_over_peat_edge_w",
                    "E": "taiga_over_peat_edge_e",
                    "Z": "taiga_over_peat_corner_nw",
                    "Y": "taiga_over_peat_corner_ne",
                    "X": "taiga_over_peat_corner_sw",
                    "Q": "taiga_over_peat_corner_se",
                    "i": "taiga_over_peat_inner_nw",
                    "j": "taiga_over_peat_inner_ne",
                    "k": "taiga_over_peat_inner_sw",
                    "l": "taiga_over_peat_inner_se",
                },
            },
        ],
        "objects": [
            {"sprite": "taiga_spruce_tree", "tile": [2, 2], "shadow": True, "seat": -2},
            {"sprite": "taiga_spruce_tree", "tile": [9, 2], "shadow": True, "seat": -2},
            {"sprite": "taiga_spruce_tree", "tile": [1, 6], "shadow": True, "seat": -2},
            {"sprite": "taiga_dead_snag", "tile": [8, 1], "shadow": True, "seat": -2},
            {"sprite": "taiga_fallen_pine_log", "tile": [4, 5], "shadow": True, "seat": -2},
            {"sprite": "taiga_lichen_rock", "tile": [9, 5], "shadow": True, "seat": -2},
            {"sprite": "taiga_lichen_rock", "tile": [3, 6], "shadow": True, "seat": -2},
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
    out_path = TAIGA_SRC / "scene_taiga_sample.json"
    out_path.write_text(json.dumps(scene, indent=2) + "\n", encoding="utf-8")
    return out_path


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--study-only", action="store_true", help="Only build ground + motif_3x3 + ground_study_3x3 sheets")
    args = parser.parse_args()

    TAIGA_SRC.mkdir(parents=True, exist_ok=True)
    TAIGA_PREV.mkdir(parents=True, exist_ok=True)

    # 1. Ground & 3x3 motif
    taiga_tiles = build_taiga_ground()
    mc.save_grid(
        TAIGA_SRC,
        "taiga_ground.json",
        "taiga_ground",
        [32, 32],
        [16, 16],
        "taiga_terrain",
        taiga_tiles,
    )
    base_grid = [list(r) for r in taiga_tiles[0][1]]
    taiga_motif = build_taiga_motif_3x3(base_grid)
    mc.save_grid(
        TAIGA_SRC,
        "taiga_motif_3x3.json",
        "taiga_motif_3x3",
        [32, 32],
        [16, 16],
        "taiga_terrain",
        taiga_motif,
    )

    stats = mc.render_ground_study_sheet(
        "TAIGA",
        TAIGA_SRC / "taiga_ground.json",
        TAIGA_SRC / "taiga_motif_3x3.json",
        "taiga_ground_base",
        "taiga_ground_var_pine_needles",
        "taiga_ground_var_boreal_lichen",
        "taiga_motif",
        TAIGA_PREV,
    )

    if args.study_only:
        print(json.dumps({"biome": "TAIGA", "study_only": True, "ground_stats": stats}, indent=2))
        return

    # 2. Transitions (12 clockwise frames)
    t_trans = mc.build_clockwise_transitions(
        base_grid,
        lambda kind: {"shadow": "K", "dark_rim": "v", "sun_rim": "l"}[kind],
        "taiga_over_peat",
        phase_offset=0.9,
    )
    mc.save_grid(
        TAIGA_SRC,
        "taiga_transitions.json",
        "taiga_transitions",
        [32, 32],
        [16, 16],
        "taiga_terrain",
        t_trans,
    )

    # 3. 4 new Taiga props
    spruce_rows = _spruce_tree_rows()
    snag_rows = _dead_snag_rows()
    log_rows = _fallen_pine_log_rows()
    rock_rows = _lichen_rock_rows()
    _assert_sealed_outline(spruce_rows, "taiga_spruce_tree")
    _assert_sealed_outline(snag_rows, "taiga_dead_snag")
    _assert_sealed_outline(log_rows, "taiga_fallen_pine_log")
    _assert_sealed_outline(rock_rows, "taiga_lichen_rock")
    mc.save_grid(
        TAIGA_SRC,
        "taiga_prop_spruce_tree.json",
        "taiga_spruce_tree",
        [40, 64],
        [20, 64],
        "taiga_props",
        [("taiga_spruce_tree", spruce_rows)],
    )
    mc.save_grid(
        TAIGA_SRC,
        "taiga_prop_dead_snag.json",
        "taiga_dead_snag",
        [28, 48],
        [14, 48],
        "taiga_props",
        [("taiga_dead_snag", snag_rows)],
    )
    mc.save_grid(
        TAIGA_SRC,
        "taiga_prop_fallen_pine_log.json",
        "taiga_fallen_pine_log",
        [40, 22],
        [20, 22],
        "taiga_props",
        [("taiga_fallen_pine_log", log_rows)],
    )
    mc.save_grid(
        TAIGA_SRC,
        "taiga_prop_lichen_rock.json",
        "taiga_lichen_rock",
        [32, 26],
        [16, 26],
        "taiga_props",
        [("taiga_lichen_rock", rock_rows)],
    )

    # 4. Render atlases + native PNGs + CLI pixel_art.py inspect for all 29 frames
    manifest = mc.load_manifest()
    taiga_entries = [a for a in manifest["assets"] if a["biome"] == "TAIGA"]
    inspect_results = []
    for entry in taiga_entries:
        inspect_results.extend(mc.render_asset_to_atlas_and_native(entry))
    assert len(inspect_results) == 29, f"Expected 29 Taiga frames, got {len(inspect_results)}"

    # 5. Seam sheet + contact sheet + scene
    mc.render_seam_sheet(
        "TAIGA",
        TAIGA_SRC / "taiga_ground.json",
        TAIGA_SRC / "taiga_motif_3x3.json",
        TAIGA_SRC / "taiga_transitions.json",
        "taiga_ground_base",
        "taiga_ground_var_pine_needles",
        "taiga_ground_var_boreal_lichen",
        "taiga_peat_fill",
        "taiga_motif",
        "taiga_over_peat",
        TAIGA_PREV,
    )
    mc.render_family_contact_sheet("TAIGA", taiga_entries, TAIGA_PREV)

    scene_recipe = write_scene_recipe()
    scene_res = mc.render_and_check_scene(
        scene_recipe,
        TAIGA_PREV / "scenes/taiga_sample",
        "MA.2 TAIGA (384x256)",
    )

    report = {
        "biome": "TAIGA",
        "frame_count": len(inspect_results),
        "ground_stats": stats,
        "scene": scene_res,
        "frames": inspect_results,
    }
    (TAIGA_PREV / "taiga_verification.json").write_text(
        json.dumps(report, indent=2) + "\n", encoding="utf-8"
    )
    print(json.dumps({"biome": "TAIGA", "frames": len(inspect_results), "scene": scene_res}, indent=2))


if __name__ == "__main__":
    main()
