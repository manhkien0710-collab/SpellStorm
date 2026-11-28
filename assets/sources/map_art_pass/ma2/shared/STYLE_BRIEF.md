# MA.2 / SS-044 — Shared Map Asset Style Brief & Technical Contract

- **Base commit (Java/Gradle)**: `1270a95660affc8ad5d76e30506d5fe1880cc361`
- **Accepted baseline**: `assets/sources/map_art_pass/ma1/rev4/` (`docs/reviews/MA1_REV4_ACCEPTED_SHA256.json`, 168 files, user accepted **SS-043** on 2026-11-25). Keep `ma1/rev1..rev4/` untouched.
- **Scope**: Produce finite **149-native-frame** batch across **Forest, Plains, Tundra, Taiga, Desert, and Ruins** via `/teamwork`, verify per-family + global batch, freeze, then run 3-angle read-only `/swarm` review. Stop before MA.3 (no Java/Gradle edits, no `assets/textures/` edits, no JAR/OpenGL/F.2, no merge/push).

---

## 1. Visual & Pixel Rules

1. **Projection & Scale**: 3/4 Top-Down RPG (~70% elevation, ~30% top surface), `32×32` terrain tile grid, pixel density unified to `wizard_idle_frame0.png` (`32×32`), `melee_fiend.png` (`32×32`), `spell_fire.png` (`24×24`), and `spell_ice.png` (`24×24`).
2. **Lighting & Outlines**:
   - Global top-left illumination (`135°`), cool violet-indigo shadow shifts.
   - Props use `1px` crisp selective outer ink `#14101a` (`outline`), bottom-center pivot `[width // 2, height]`, and base pixels contacting `y = height - 2 .. height - 1`.
   - Ground tiles, motifs, and transitions have **no outer outline** so they tile seamlessly.
3. **Alpha & Export**: Strict binary alpha (`0` or `255`) on all native sprites/tiles/props; zero mixels; integer nearest scaling (`1×`, `3×`, `4×`) on all previews; all palettes explicitly declared in `palettes.json` and grid JSONs.
4. **Reducing Horizontal Banding (Codex rev4 Note)**:
   - Keep **Forest** and **Tundra** `ground`, `motif_3x3`, `transitions`, and their 2 rev3/rev4 props **byte-identical** to `ma1/rev4` (`54` reused frames).
   - For **new biomes (`Plains`, `Taiga`, `Desert`)**, use softer multi-directional curved value swells (aspect ~1.3–1.6:1 rather than stark horizontal stripes) so broad meadows, boreal needle duff, and wind-rippled desert sand read organically across wide views without striped banding.
5. **Combat Readability Guardrails**:
   - Ground tones stay in muted mid-low luminance/saturation so bright `#fffbe6` Firebolt, `#8ff5ff` Ice Bolt, sapphire Wizard, and crimson Fiend stay crisp at `1×` and `3×`.
   - **Desert** sand uses muted ochre/taupe (`#87663b .. #c4a068`, zero white-hot highlights on sand) so spells stay readable.
   - **Ruins** uses weathered runic slate (`#2e3445 .. #8391ad`) with muted cyan-teal glyph accents (`#3d8699 .. #5fb2c4`) compatible with `DecoType.RUINS` and E.1 `AncientRuinsLandmarkPlanner` without outshining projectiles.

---

## 2. Finite Batch Budget & Ownership (`149` Native Frames)

| Owner | Family | Ground | Motif 3×3 | Transitions | Props | Total Frames | Reuse vs New |
|---|---|---:|---:|---:|---:|---:|---|
| Worker A | `forest` | 4 | 9 | 12 | 4 (2 rev4 + 2 new) | 29 | 27 reused, 2 new |
| Worker A | `plains` | 4 | 9 | 12 | 4 | 29 | 0 reused, 29 new |
| Worker B | `tundra` | 4 | 9 | 12 | 4 (2 rev4 + 2 new) | 29 | 27 reused, 2 new |
| Worker B | `taiga` | 4 | 9 | 12 | 4 | 29 | 0 reused, 29 new |
| Worker C | `desert` | 4 | 9 | 12 | 4 | 29 | 0 reused, 29 new |
| Worker C | `ruins` | 0 | 0 | 0 | 4 | 4 | 0 reused, 4 new |
| **Total** | **6 families** | **20** | **45** | **60** | **24** | **149** | **54 reused, 95 new, 0 recolor** |

*(Excludes `4` canonical ref actors and all composite/preview PNGs.)*

---

## 3. Motif `3×3` & Transition Mask Contracts (For MA.3 Assessment)

1. **`3×3` Macro Motif Contract**:
   - Each biome exports `9` indexed `32×32` tiles (`r0c0`..`r2c2`, row-major).
   - **Invariant**: Outer `96×96` perimeter pixels (`x=0`, `x=95`, `y=0`, `y=95`) match `ground_base` tiled `3×3` pixel-for-pixel so placing a `3×3` motif adjacent to `ground_base` / `var` produces zero rectangular seams, while interior seams (`x=31->32`, `x=63->64`, `y=31->32`, `y=63->64`) carry continuous multi-tile material features.
   - **MA.3 Integration Rule**: Must be placed as an intact `3×3` group indexed deterministically by world tile coordinates (`floorMod(gx, 3)`, `floorMod(gy, 3)` gated by stable world seed), NEVER scattered randomly per single tile.
2. **12-Frame Representative Transition Contract**:
   - Strict clockwise order in source JSON, `atlas.json`, and `batch_manifest.json`:
     `[0] edge_n, [1] edge_e, [2] edge_s, [3] edge_w, [4] corner_nw, [5] corner_ne, [6] corner_sw, [7] corner_se, [8] inner_nw, [9] inner_ne, [10] inner_sw, [11] inner_se`.
   - **Supported Masks**: Single-side cardinal edges (`N/E/S/W`), clean `90°` outer convex corners (`NW/NE/SW/SE`), and single inner concave corners (`inner_nw..se`) overlapping clearing/path fill (`forest_loam_fill`, `plains_trail_fill`, `tundra_frost_path_fill`, `taiga_peat_fill`, `desert_hardpan_fill`).
   - **Unsupported Masks (Explicit Gap for MA.3)**: Opposite two-edge corridors (`N+S`, `E+W`), U-caps (3-side peninsulas), 4-side isolated island tiles, diagonal opposing-corner saddles, and multi-biome direct grass-to-sand/snow transitions beyond single overlay composition. MA.3 must either compose cardinal/corner overlays cleanly, reuse runtime `Autotiler` masking, or request a bounded transition expansion.
