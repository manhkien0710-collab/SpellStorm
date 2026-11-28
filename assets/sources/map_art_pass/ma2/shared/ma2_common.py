#!/usr/bin/env python3
"""
Shared helpers for MA.2 teamwork production and verification.
Read-only relative to ma1/rev4 and Pixel Art Studio scripts.
"""

from __future__ import annotations

from collections import Counter
import hashlib
import json
import math
from pathlib import Path
import shutil
import subprocess
import sys

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[5]
SKILL_DIR = Path("/home/re4ler/Projects/SpellStorm/.agents/skills/pixel-art-studio/scripts")
PIXEL_ART_PY = SKILL_DIR / "pixel_art.py"
TILEMAP_PY = SKILL_DIR / "tilemap.py"
sys.path.insert(0, str(SKILL_DIR))

import art_common  # noqa: E402
import pixel_art as pa  # noqa: E402
import tilemap as tm  # noqa: E402

SHARED_DIR = ROOT / "assets/sources/map_art_pass/ma2/shared"
REV4_ACCEPTED_INV = ROOT / "docs/reviews/MA1_REV4_ACCEPTED_SHA256.json"
REF_ACTORS_DIR = ROOT / "assets/sources/map_art_pass/ma1/ref_actors"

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


def load_palettes() -> dict[str, dict[str, str]]:
    return json.loads((SHARED_DIR / "palettes.json").read_text(encoding="utf-8"))["palettes"]


def load_manifest() -> dict:
    return json.loads((SHARED_DIR / "batch_manifest.json").read_text(encoding="utf-8"))


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def sha256_rgba(im: Image.Image) -> str:
    return hashlib.sha256(im.convert("RGBA").tobytes()).hexdigest()


def new_canvas(w: int, h: int, fill: str = ".") -> list[list[str]]:
    return [[fill for _ in range(w)] for _ in range(h)]


def to_rows(grid: list[list[str]]) -> list[str]:
    return ["".join(r) for r in grid]


def tile_3x3(sub_tile: list[list[str]]) -> list[list[str]]:
    w, h = len(sub_tile[0]), len(sub_tile)
    return [[sub_tile[y % h][x % w] for x in range(w * 3)] for y in range(h * 3)]


def stamp_pattern(
    grid: list[list[str]],
    ox: int,
    oy: int,
    rows: list[str],
    overwrite: bool = True,
    wrap: bool = False,
) -> None:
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


def outline_silhouette(grid: list[list[str]], ink: str = "o") -> None:
    """Adds 1px 4-connected outline around opaque non-ink pixels."""
    h, w = len(grid), len(grid[0])
    src = [row[:] for row in grid]
    for y in range(h):
        for x in range(w):
            if src[y][x] != ".":
                continue
            for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
                nx, ny = x + dx, y + dy
                if 0 <= nx < w and 0 <= ny < h and src[ny][nx] not in (".", ink):
                    grid[y][x] = ink
                    break


def _hash2(ix: int, iy: int, seed: int) -> float:
    n = (ix * 374761393 + iy * 668265263 + seed * 1442695041) & 0xFFFFFFFF
    n = ((n ^ (n >> 13)) * 1274126177) & 0xFFFFFFFF
    return ((n ^ (n >> 16)) & 0xFFFF) / 32767.5 - 1.0


def _torus_noise(u: float, v: float, gx: int, gy: int, seed: int) -> float:
    x, y = u * gx, v * gy
    x0, y0 = int(math.floor(x)) % gx, int(math.floor(y)) % gy
    x1, y1 = (x0 + 1) % gx, (y0 + 1) % gy
    fx, fy = x - math.floor(x), y - math.floor(y)
    sx, sy = fx * fx * (3.0 - 2.0 * fx), fy * fy * (3.0 - 2.0 * fy)
    n00 = _hash2(x0, y0, seed)
    n10 = _hash2(x1, y0, seed)
    n01 = _hash2(x0, y1, seed)
    n11 = _hash2(x1, y1, seed)
    nx0 = n00 + sx * (n10 - n00)
    nx1 = n01 + sx * (n11 - n01)
    return nx0 + sy * (nx1 - nx0)


def paint_organic_wash_field(
    w: int,
    h: int,
    val_fn,
    seed: int = 11,
    aspect_x: float = 1.3,
) -> list[list[str]]:
    """
    C-infinity toroidal organic multi-directional terrain wash field.
    Uses softer curved isotropic/oblique domain warping (aspect ~1.3:1) instead of
    harsh horizontal banding while keeping 100% seamless 32x32 periodicity.
    """
    g = new_canvas(w, h, ".")
    sx = max(1, round(w / 32))
    sy = max(1, round(h / 32))
    gx1, gy1 = max(2, round(2 * sx)), max(2, round(2 * sy * aspect_x))
    gx2, gy2 = max(3, round(4 * sx)), max(3, round(4 * sy * aspect_x))
    gx3, gy3 = max(5, round(7 * sx)), max(5, round(7 * sy * aspect_x))
    for y in range(h):
        vc = y / h
        for x in range(w):
            uc = x / w
            # Gentle oblique domain warp breaks cardinal grid lines
            su = (uc + 0.22 * vc) % 1.0
            sv = (vc - 0.14 * uc) % 1.0
            wu = (su + 0.14 * _torus_noise(su, sv, gx1, gy1, seed + 7)) % 1.0
            wv = (sv + 0.14 * _torus_noise(su, sv, gx1, gy1, seed + 19)) % 1.0
            n1 = _torus_noise(wu, wv, gx1, gy1, seed)
            n2 = _torus_noise(wu, wv, gx2, gy2, seed + 31)
            n3 = _torus_noise((su + 0.37) % 1.0, (sv + 0.61) % 1.0, gx3, gy3, seed + 53)
            grain = 0.06 * _hash2(x % w, y % h, seed + 97)
            val = 0.56 * n1 + 0.30 * n2 + 0.14 * n3 + grain
            g[y][x] = val_fn(val, x, y)
    return g


def paint_curved_patch(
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
    """Paints an irregular organic curved patch with exact toroidal wrapping when wrap=True."""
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
            # Periodic multi-harmonic boundary modulation (never fixed horizontal stripes)
            wobble = (
                0.14 * math.sin(2.0 * ax + 3.0 * ay + seed)
                + 0.10 * math.cos(3.0 * ax - 2.0 * ay + seed * 1.6)
                + 0.06 * math.sin(5.0 * ax + 5.0 * ay - seed * 0.9)
            )
            eff = dist - wobble
            ch = band_fn(eff, ux, uy, x, y)
            if ch is not None:
                grid[y][x] = ch


def build_clockwise_transitions(
    base_tile: list[list[str]],
    rim_fn,
    prefix: str,
    phase_offset: float = 0.0,
) -> list[tuple[str, list[str]]]:
    """Builds 12 representative transition tiles in strict clockwise N,E,S,W order."""
    W, H = 32, 32

    def edge_depth(i: int, phase: float) -> int:
        if i <= 1 or i >= 30:
            return 6
        wave = 6.2 + 1.9 * math.sin(2.0 * math.pi * i / 32.0 + phase + phase_offset) + 1.1 * math.cos(5.0 * math.pi * i / 32.0 + phase * 1.4)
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


def slice_motif_3x3(grid_96: list[list[str]], prefix: str) -> list[tuple[str, list[str]]]:
    frames: list[tuple[str, list[str]]] = []
    for r in range(3):
        for c in range(3):
            rows = ["".join(grid_96[r * 32 + yy][c * 32 : (c + 1) * 32]) for yy in range(32)]
            frames.append((f"{prefix}_r{r}c{c}", rows))
    return frames


def save_grid(
    out_dir: Path,
    filename: str,
    name: str,
    canvas: list[int],
    pivot: list[int],
    palette_key: str,
    frames: list[tuple[str, list[str]]],
) -> Path:
    pal = load_palettes()[palette_key]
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
        "frames": [{"name": fname, "duration_ms": 100, "rows": rows} for fname, rows in frames],
    }
    out_path = out_dir / filename
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(doc, indent=2) + "\n", encoding="utf-8")
    return out_path


def copy_rev4_verbatim(reused_rel: str, dst_path: Path) -> str:
    """Copies an accepted MA.1 rev4 file verbatim and checks MA1_REV4_ACCEPTED_SHA256.json."""
    src_path = ROOT / reused_rel
    inv = json.loads(REV4_ACCEPTED_INV.read_text(encoding="utf-8"))
    expected = {rec["path"]: rec["sha256"] for rec in inv["files"]}
    assert reused_rel in expected, f"Missing accepted hash record for {reused_rel}"
    raw = src_path.read_bytes()
    actual_sha = sha256_bytes(raw)
    assert actual_sha == expected[reused_rel], f"Accepted baseline drift on {reused_rel}: {actual_sha}"
    dst_path.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(src_path, dst_path)
    assert sha256_bytes(dst_path.read_bytes()) == actual_sha
    return actual_sha


def make_grid_canvas(tiles: list[list[Image.Image | None]], tile_size: int = 32) -> Image.Image:
    rows, cols = len(tiles), len(tiles[0])
    out = Image.new("RGBA", (cols * tile_size, rows * tile_size))
    for gy, row in enumerate(tiles):
        for gx, im in enumerate(row):
            if im is not None:
                out.alpha_composite(im, (gx * tile_size, gy * tile_size))
    return out


def frame_stats(name: str, im: Image.Image) -> dict:
    px = im.load()
    w, h = im.size
    data = list(im.get_flattened_data() if hasattr(im, "get_flattened_data") else im.getdata())
    counts = Counter(data)
    top_hex, top_cnt = max(counts.items(), key=lambda kv: kv[1])
    return {
        "name": name,
        "dominant_pct": round(100.0 * top_cnt / (w * h), 2),
        "dominant_rgba": "#{:02x}{:02x}{:02x}".format(*top_hex[:3]),
        "unique_colors": len(counts),
        "border_colors": {
            "top": len({px[x, 0] for x in range(w)}),
            "bottom": len({px[x, h - 1] for x in range(w)}),
            "left": len({px[0, y] for y in range(h)}),
            "right": len({px[w - 1, y] for y in range(h)}),
        },
    }


def render_asset_to_atlas_and_native(asset_entry: dict) -> list[dict]:
    """Runs pixel_art.py render + exports native/*.png + runs CLI pixel_art.py inspect."""
    src_path = ROOT / asset_entry["source"]
    atlas_json_path = ROOT / asset_entry["atlas"]
    atlas_dir = atlas_json_path.parent
    native_dir = atlas_dir.parents[1] / "native"
    atlas_dir.mkdir(parents=True, exist_ok=True)
    native_dir.mkdir(parents=True, exist_ok=True)

    subprocess.run(
        ["python3", str(PIXEL_ART_PY), "render", str(src_path), "--out", str(atlas_dir), "--scale", "4", "--columns", "4", "--padding", "1"],
        check=True, capture_output=True, text=True,
    )

    frames = art_common.load_frames(src_path)
    w, h = asset_entry["canvas"]
    results = []
    for fname, im in frames.items():
        png_path = native_dir / f"{fname}.png"
        im.save(png_path)
        proc = subprocess.run(
            ["python3", str(PIXEL_ART_PY), "inspect", str(png_path), "--size", str(w), str(h), "--palette", str(src_path), "--binary-alpha"],
            check=True, capture_output=True, text=True,
        )
        chk = json.loads(proc.stdout)
        assert chk["passed"], f"Inspect failed for {png_path}: {chk}"
        results.append({
            "frame": fname,
            "png": str(png_path.relative_to(ROOT)),
            "size": chk["size"],
            "visible_rgba_colors": chk["visible_rgba_colors"],
            "rgba_sha256": sha256_rgba(im),
            "passed": True,
        })
    return results


def render_ground_study_sheet(
    biome_label: str,
    ground_path: Path,
    motif_path: Path,
    base_name: str,
    v1_name: str,
    v2_name: str,
    motif_prefix: str,
    out_dir: Path,
) -> list[dict]:
    g = art_common.load_frames(ground_path)
    m = art_common.load_frames(motif_path)
    stats = [frame_stats(k, im) for k, im in g.items()]

    mix = make_grid_canvas([
        [g[base_name], g[v1_name], g[base_name]],
        [g[v2_name], g[base_name], g[v1_name]],
        [g[base_name], g[v2_name], g[base_name]],
    ])
    mot = make_grid_canvas([[m[f"{motif_prefix}_r{r}c{c}"] for c in range(3)] for r in range(3)])
    base = make_grid_canvas([[g[base_name]] * 3 for _ in range(3)])
    seam = mix.crop((40, 40, 88, 88)).resize((96, 96), Image.Resampling.NEAREST)

    panels = [
        ("MIXED 3x3 (BASE+VARS)", mix),
        ("MOTIF 3x3 (R0C0..R2C2)", mot),
        ("BASE 3x3 ONLY", base),
        ("SEAM 48PX AT 2X", seam),
    ]
    pad_x, pad_y, header_h, label_h = 16, 16, 24, 16
    cell_w, cell_h = 172, 96 + label_h + 10
    sheet = Image.new("RGBA", (pad_x * 2 + 4 * cell_w + 3 * 12, pad_y * 2 + header_h + cell_h), BG)
    draw = ImageDraw.Draw(sheet)
    art_common.put_text(sheet, f"MA.2 {biome_label} GROUND STUDY - 3x3 AND MACRO MOTIF", (pad_x, pad_y), TEXT_ACCENT)
    for idx, (title, img) in enumerate(panels):
        x0 = pad_x + idx * (cell_w + 12)
        y0 = pad_y + header_h
        draw.rectangle((x0, y0, x0 + cell_w - 1, y0 + cell_h - 1), fill=PANEL_BG, outline=(42, 48, 60, 255))
        art_common.put_text(sheet, title, (x0 + 6, y0 + 5), TEXT_FG)
        ix = x0 + (cell_w - img.width) // 2
        iy = y0 + label_h + 4
        sheet.alpha_composite(img, (ix, iy))

    out_dir.mkdir(parents=True, exist_ok=True)
    sheet.save(out_dir / "ground_study_3x3_1x.png")
    sheet.resize((sheet.width * 3, sheet.height * 3), Image.Resampling.NEAREST).save(out_dir / "ground_study_3x3_3x.png")
    return stats


def render_seam_sheet(
    biome_label: str,
    ground_path: Path,
    motif_path: Path,
    trans_path: Path,
    base_name: str,
    v1_name: str,
    v2_name: str,
    fill_name: str,
    motif_prefix: str,
    trans_prefix: str,
    out_dir: Path,
) -> None:
    g = art_common.load_frames(ground_path)
    m = art_common.load_frames(motif_path)
    t = art_common.load_frames(trans_path)

    mixed = make_grid_canvas([
        [g[base_name], g[v1_name], g[base_name]],
        [g[v2_name], g[base_name], g[v1_name]],
        [g[base_name], g[v2_name], g[base_name]],
    ])
    motif = make_grid_canvas([[m[f"{motif_prefix}_r{r}c{c}"] for c in range(3)] for r in range(3)])
    clear = make_grid_canvas([[g[fill_name]] * 3 for _ in range(3)])
    clear.alpha_composite(make_grid_canvas([
        [t[f"{trans_prefix}_corner_nw"], t[f"{trans_prefix}_edge_n"], t[f"{trans_prefix}_corner_ne"]],
        [t[f"{trans_prefix}_edge_w"], None, t[f"{trans_prefix}_edge_e"]],
        [t[f"{trans_prefix}_corner_sw"], t[f"{trans_prefix}_edge_s"], t[f"{trans_prefix}_corner_se"]],
    ]))
    ljunc = make_grid_canvas([
        [g[fill_name], g[fill_name], g[base_name]],
        [g[fill_name], g[fill_name], g[fill_name]],
        [g[v1_name], g[fill_name], g[fill_name]],
    ])
    ljunc.alpha_composite(make_grid_canvas([
        [t[f"{trans_prefix}_edge_n"], t[f"{trans_prefix}_inner_ne"], None],
        [None, t[f"{trans_prefix}_inner_sw"], t[f"{trans_prefix}_edge_n"]],
        [None, t[f"{trans_prefix}_edge_w"], None],
    ]))

    panels = [
        ("MIXED 3x3", mixed),
        ("MOTIF 3x3", motif),
        ("CLEARING + CORNERS", clear),
        ("L-JUNCTION SEAM", ljunc),
    ]
    pad, header_h, label_h = 16, 24, 15
    cw, ch = 152, 96 + label_h + 10
    sheet = Image.new("RGBA", (pad * 2 + 4 * cw + 3 * 10, pad * 2 + header_h + ch), BG)
    draw = ImageDraw.Draw(sheet)
    art_common.put_text(sheet, f"MA.2 {biome_label} 3x3 REPETITION, CORNERS, AND L-JUNCTION", (pad, pad), TEXT_ACCENT)
    for idx, (label, img) in enumerate(panels):
        x0 = pad + idx * (cw + 10)
        y0 = pad + header_h
        draw.rectangle((x0, y0, x0 + cw - 1, y0 + ch - 1), fill=PANEL_BG, outline=(42, 48, 60, 255))
        art_common.put_text(sheet, label, (x0 + 6, y0 + 5), TEXT_FG)
        sheet.alpha_composite(img, (x0 + (cw - img.width) // 2, y0 + label_h + 4))
    out_dir.mkdir(parents=True, exist_ok=True)
    sheet.save(out_dir / "repetition_3x3_seams_1x.png")
    sheet.resize((sheet.width * 3, sheet.height * 3), Image.Resampling.NEAREST).save(out_dir / "repetition_3x3_seams_3x.png")


def render_family_contact_sheet(family_label: str, asset_entries: list[dict], out_dir: Path) -> None:
    frames_by_name: dict[str, Image.Image] = {}
    groups: list[tuple[str, list[str]]] = []
    for entry in asset_entries:
        loaded = art_common.load_frames(ROOT / entry["source"])
        frames_by_name.update(loaded)
        tag = "REUSED REV4" if entry["origin"] == "reused_from_ma1_rev4" else "MA2 NEW"
        groups.append((f"{entry['id']} ({tag})", list(loaded.keys())))

    pad, col_count, cell_w, cell_h = 14, 6, 198, 88
    total_w = pad * 2 + col_count * cell_w + (col_count - 1) * 6
    blocks = []
    cur_y = pad + 20
    for header, keys in groups:
        rows_needed = (len(keys) + col_count - 1) // col_count
        blocks.append((cur_y, header, keys))
        cur_y += 14 + rows_needed * cell_h + (rows_needed - 1) * 6 + 10
    sheet = Image.new("RGBA", (total_w, cur_y + pad - 6), BG)
    draw = ImageDraw.Draw(sheet)
    art_common.put_text(sheet, f"MA.2 {family_label} CONTACT SHEET", (pad, pad), TEXT_ACCENT)
    for by, header, keys in blocks:
        art_common.put_text(sheet, header, (pad, by), TEXT_SUB)
        for idx, key in enumerate(keys):
            r, c = idx // col_count, idx % col_count
            x0 = pad + c * (cell_w + 6)
            y0 = by + 13 + r * (cell_h + 6)
            draw.rectangle((x0, y0, x0 + cell_w - 1, y0 + cell_h - 1), fill=PANEL_BG, outline=(40, 46, 58, 255))
            im = frames_by_name[key]
            art_common.put_text(sheet, key, (x0 + cell_w // 2, y0 + cell_h - 10), TEXT_FG, align="center")
            ix = x0 + (cell_w - im.width) // 2
            iy = y0 + max(2, (cell_h - 14 - im.height) // 2 + 1)
            sheet.alpha_composite(im, (ix, iy))
    out_dir.mkdir(parents=True, exist_ok=True)
    sheet.save(out_dir / "contact_sheet_1x.png")
    sheet.resize((sheet.width * 3, sheet.height * 3), Image.Resampling.NEAREST).save(out_dir / "contact_sheet_3x.png")


def render_and_check_scene(recipe_path: Path, scene_out_dir: Path, banner_label: str) -> dict:
    subprocess.run(
        ["python3", str(TILEMAP_PY), str(recipe_path), "--out", str(scene_out_dir), "--scale", "3"],
        check=True, capture_output=True, text=True,
    )
    proc = subprocess.run(
        ["python3", str(PIXEL_ART_PY), "inspect", str(scene_out_dir / "preview.png"), "--scale", "3"],
        check=True, capture_output=True, text=True,
    )
    chk = json.loads(proc.stdout)
    assert chk["passed"] and chk["nonuniform_blocks"] == 0, f"Scene scale=3 check failed: {chk}"
    sc = Image.open(scene_out_dir / "scene.png").convert("RGBA")
    pad = 12
    card = Image.new("RGBA", (sc.width + pad * 2, sc.height + pad * 2 + 18), BG)
    art_common.put_text(card, f"{banner_label} - SCENE PREVIEW (NON-RUNTIME)", (pad, 8), TEXT_ACCENT)
    card.alpha_composite(sc, (pad, 22))
    card.save(scene_out_dir / "labeled_1x.png")
    card.resize((card.width * 3, card.height * 3), Image.Resampling.NEAREST).save(scene_out_dir / "labeled_3x.png")
    return {"scene": str(recipe_path.relative_to(ROOT)), "size": list(sc.size), "nonuniform_blocks": chk["nonuniform_blocks"]}
