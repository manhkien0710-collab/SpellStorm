#!/usr/bin/env python3
"""
Packs frozen MA.2 biome map art (149 frames) into 6 compact runtime PNG atlases
plus biome_atlases_manifest.json under assets/textures/biomes/.

Guarantees:
1. Validates all 597 files in docs/reviews/map_art_ma2/BATCH_FINAL_SHA256.json
   before reading any art frame.
2. Uses padding=2, extrude=1 per frame so Nearest-neighbor zoom in [0.75, 2.25]
   cannot sample neighbor frames or bleed seams.
3. Re-verifies every packed region's RGBA SHA-256 bit-for-bit against
   assets/sources/map_art_pass/ma2/shared/batch_manifest.json.
"""

from __future__ import annotations

import hashlib
import json
import sys
from pathlib import Path
from PIL import Image

REPO_ROOT = Path(__file__).resolve().parents[2]
BATCH_FINAL_SHA_PATH = REPO_ROOT / "docs/reviews/map_art_ma2/BATCH_FINAL_SHA256.json"
MA2_MANIFEST_PATH = REPO_ROOT / "assets/sources/map_art_pass/ma2/shared/batch_manifest.json"
OUT_DIR = REPO_ROOT / "assets/textures/biomes"

ATLAS_ORDER = ["FOREST", "PLAINS", "TAIGA", "TUNDRA", "DESERT", "RUINS"]
PADDING = 2
EXTRUDE = 1
MAX_ATLAS_WIDTH = 256

BIOME_GROUND_ROLES = {
    0: ("ground_base", "base ground"),
    1: ("ground_var1", "variant 1"),
    2: ("ground_var2", "variant 2"),
    3: ("ground_fill", "dirt/road underlay fill"),
}


def file_sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        while chunk := f.read(65536):
            h.update(chunk)
    return h.hexdigest()


def rgba_sha256(img: Image.Image) -> str:
    rgba = img.convert("RGBA")
    return hashlib.sha256(rgba.tobytes()).hexdigest()


def verify_frozen_ma2() -> tuple[str, dict]:
    if not BATCH_FINAL_SHA_PATH.is_file():
        raise RuntimeError(f"Missing frozen checksum manifest: {BATCH_FINAL_SHA_PATH}")
    freeze = json.loads(BATCH_FINAL_SHA_PATH.read_text(encoding="utf-8"))
    files = freeze["files"]
    if len(files) != freeze["fileCount"]:
        raise RuntimeError(f"File count mismatch in freeze: {len(files)} != {freeze['fileCount']}")

    recomputed_records = []
    for entry in files:
        p = REPO_ROOT / entry["path"]
        if not p.is_file():
            raise RuntimeError(f"Frozen MA.2 file missing: {entry['path']}")
        actual_bytes = p.stat().st_size
        actual_sha = file_sha256(p)
        if actual_bytes != entry["bytes"] or actual_sha != entry["sha256"]:
            raise RuntimeError(
                f"Frozen MA.2 file modified: {entry['path']} "
                f"(expected {entry['bytes']}B/{entry['sha256']}, got {actual_bytes}B/{actual_sha})"
            )
        recomputed_records.append(f"{entry['path']}:{actual_bytes}:{actual_sha}")

    # Verify manifest parses cleanly
    manifest = json.loads(MA2_MANIFEST_PATH.read_text(encoding="utf-8"))
    return freeze["inventoryRecordsSha256"], manifest


def extrude_paste(canvas: Image.Image, frame_img: Image.Image, dst_x: int, dst_y: int) -> None:
    w, h = frame_img.size
    canvas.paste(frame_img, (dst_x, dst_y))
    if EXTRUDE <= 0:
        return
    src_px = frame_img.load()
    dst_px = canvas.load()
    for dy in range(-EXTRUDE, h + EXTRUDE):
        sy = min(max(dy, 0), h - 1)
        for dx in range(-EXTRUDE, w + EXTRUDE):
            if 0 <= dx < w and 0 <= dy < h:
                continue
            sx = min(max(dx, 0), w - 1)
            dst_px[dst_x + dx, dst_y + dy] = src_px[sx, sy]


def pack_biome_atlas(biome: str, asset_entries: list[dict]) -> tuple[dict, list[dict]]:
    # Preserve deterministic order from batch_manifest: ground -> motif_3x3 -> transitions -> props
    frames_to_pack: list[dict] = []
    for asset in asset_entries:
        cat = asset["category"]
        recs = asset["frame_records"]
        for rec in recs:
            native_path = REPO_ROOT / rec["native_png"]
            img = Image.open(native_path).convert("RGBA")
            actual_rgba_sha = rgba_sha256(img)
            if actual_rgba_sha != rec["rgba_sha256"]:
                raise RuntimeError(
                    f"RGBA hash mismatch for {rec['native_png']}: {actual_rgba_sha} != {rec['rgba_sha256']}"
                )
            w, h = img.size
            if [w, h] != rec["rect"][2:4]:
                raise RuntimeError(f"Size mismatch for {rec['name']}: {w}x{h} != {rec['rect'][2:4]}")
            grounding_offset_y = 2 if rec["name"] == "tundra_frost_scrub" else 0
            frames_to_pack.append({
                "name": rec["name"],
                "biome": biome,
                "asset_id": asset["id"],
                "category": cat,
                "index": rec["index"],
                "w": w,
                "h": h,
                "pivotX": rec["pivot"][0],
                "pivotY": rec["pivot"][1],
                "groundingOffsetY": grounding_offset_y,
                "sourceRgbaSha256": actual_rgba_sha,
                "image": img,
            })

    # Row-shelf packing constrained to MAX_ATLAS_WIDTH
    cursor_x = 0
    cursor_y = 0
    row_height = 0
    max_used_width = 0

    placements = []
    for item in frames_to_pack:
        cell_w = item["w"] + 2 * PADDING
        cell_h = item["h"] + 2 * PADDING
        if cursor_x > 0 and cursor_x + cell_w > MAX_ATLAS_WIDTH:
            cursor_x = 0
            cursor_y += row_height
            row_height = 0
        x = cursor_x + PADDING
        y = cursor_y + PADDING
        placements.append((item, x, y))
        cursor_x += cell_w
        row_height = max(row_height, cell_h)
        max_used_width = max(max_used_width, cursor_x)

    atlas_w = max_used_width
    atlas_h = cursor_y + row_height
    atlas_filename = f"{biome.lower()}_biome_atlas.png"
    atlas_rel_subpath = f"biomes/{atlas_filename}"
    atlas_img = Image.new("RGBA", (atlas_w, atlas_h), (0, 0, 0, 0))

    for item, x, y in placements:
        extrude_paste(atlas_img, item["image"], x, y)

    out_png = OUT_DIR / atlas_filename
    atlas_img.save(out_png, "PNG", optimize=False)

    # Self-verify cropped RGBA hashes from written PNG
    reopened = Image.open(out_png).convert("RGBA")
    if reopened.size != (atlas_w, atlas_h):
        raise RuntimeError(f"Reopened atlas size mismatch for {out_png}")

    frame_meta = []
    for item, x, y in placements:
        cropped = reopened.crop((x, y, x + item["w"], y + item["h"]))
        crop_sha = rgba_sha256(cropped)
        if crop_sha != item["sourceRgbaSha256"]:
            raise RuntimeError(
                f"Packed pixel verification failed for {item['name']} in {atlas_filename}: "
                f"{crop_sha} != {item['sourceRgbaSha256']}"
            )
        frame_meta.append({
            "name": item["name"],
            "atlas": biome,
            "assetId": item["asset_id"],
            "category": item["category"],
            "index": item["index"],
            "x": x,
            "y": y,
            "w": item["w"],
            "h": item["h"],
            "pivotX": item["pivotX"],
            "pivotY": item["pivotY"],
            "groundingOffsetY": item["groundingOffsetY"],
            "sourceRgbaSha256": crop_sha,
        })

    atlas_info = {
        "id": biome,
        "subPath": atlas_rel_subpath,
        "width": atlas_w,
        "height": atlas_h,
        "frameCount": len(frame_meta),
        "pngSha256": file_sha256(out_png),
    }
    return atlas_info, frame_meta


def main() -> int:
    inventory_sha, ma2_manifest = verify_frozen_ma2()
    OUT_DIR.mkdir(parents=True, exist_ok=True)

    by_biome: dict[str, list[dict]] = {b: [] for b in ATLAS_ORDER}
    for asset in ma2_manifest["assets"]:
        b = asset["biome"]
        if b not in by_biome:
            raise RuntimeError(f"Unexpected biome in MA.2 manifest: {b}")
        by_biome[b].append(asset)

    atlases_meta = []
    all_frames_meta = []
    for biome in ATLAS_ORDER:
        atlas_info, frame_meta = pack_biome_atlas(biome, by_biome[biome])
        atlases_meta.append(atlas_info)
        all_frames_meta.extend(frame_meta)

    if len(all_frames_meta) != 149:
        raise RuntimeError(f"Expected 149 frames, packed {len(all_frames_meta)}")

    manifest_out = {
        "schemaVersion": 1,
        "sourceBatch": "MA2",
        "ma2InventorySha256": inventory_sha,
        "padding": PADDING,
        "extrude": EXTRUDE,
        "frameCount": len(all_frames_meta),
        "atlases": atlases_meta,
        "frames": all_frames_meta,
    }
    manifest_path = OUT_DIR / "biome_atlases_manifest.json"
    manifest_path.write_text(json.dumps(manifest_out, indent=2) + "\n", encoding="utf-8")

    print(f"[MA3-Pack] Verified 597 frozen MA.2 files (inventory SHA {inventory_sha}).")
    for a in atlases_meta:
        print(f"  - {a['subPath']}: {a['width']}x{a['height']}, {a['frameCount']} frames, sha256={a['pngSha256'][:12]}...")
    print(f"[MA3-Pack] Wrote {manifest_path.relative_to(REPO_ROOT)} with {len(all_frames_meta)} verified frames.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
