# Spell Storm — Map Asset Pass MA.1 Style Brief (Forest & Tundra)

- **Scope:** Representative sample packs for **Forest** and **Tundra** (`SS-042 -> SS-043`), stopping before 5-biome batch (`MA.2`) and game code integration (`MA.3`).
- **Base Anchor:** `feature/infinite-world` @ `1270a95660affc8ad5d76e30506d5fe1880cc361` (candidate `858c82fcc33e`, `SS-039` accepted).
- **Art References Consulted:**
  - `docs/ART_STYLE_GUIDE.md`
  - `assets/sources/palette/arcane_storm_palette.json`
  - `/home/re4ler/Projects/SpellStorm/.agents/skills/pixel-art-studio/SKILL.md`
  - `/home/re4ler/Projects/SpellStorm/.agents/skills/pixel-art-studio/references/hand-authoring.md`
  - `/home/re4ler/Projects/SpellStorm/.agents/skills/pixel-art-studio/references/environments.md`
  - `/home/re4ler/Projects/SpellStorm/.agents/skills/pixel-art-studio/references/tools-and-export.md`
  - `/home/re4ler/Projects/SpellStorm/.agents/skills/pixel-art-studio/references/sprites.md`
  - `/home/re4ler/Projects/SpellStorm/.agents/skills/pixel-art-studio/references/style-and-quality.md`
  - `/home/re4ler/Projects/SpellStorm/.agents/skills/pixelbolt-pixel-art/SKILL.md`

## Visual Direction & Readability Contract
1. **Perspective & Grid:** 3/4 Top-Down RPG (~70% front elevation, ~30% top plane), native `32×32` px world tile grid, 1× pixel density (`Nearest`), zero mixels.
2. **Global Lighting:** Top-Left (`135°`). Top-left crests catch cool/warm rim highlights; bottom-right surfaces step into hue-shifted cool indigo/plum shadows.
3. **Outlines & Alpha:**
   - **Terrain & Transitions:** No outer outline; strict binary alpha (`0` or `255`); seamless toroidal edges for base/variants and cohesive inner edge overhang transitions.
   - **Props:** Continuous `1px` dark violet-black outer silhouette ink (`#14101a`), internal creases shaded with dark ramp tones rather than outline ink, strict binary alpha (`0` or `255`), bottom-center anchors `[w // 2, h]` with row `h - 1` clear (contact base at `h - 2`) to sit solidly on ground drop shadows.
4. **Combat Readability Guardrails:**
   - Ground planes remain **mid-low luminance and low-mid saturation** with calm interiors and clustered micro-details so Wizard (`#3662b8`/`#8fd3ff`), Firebolt (`#ffe054`/`#fffbe6`), and Ice Bolt (`#8ff5ff`/`#ffffff`) pop unmistakably.
   - Tundra specifically avoids blazing snow-white floors (`#ffffff`); frost highlights remain muted cool-slate (`#738094`–`#92a2b5`) on terrain, reserving pale snow-rime caps (`#a9bacd`–`#cfdbe8`) strictly for small top-left prop ledges.

## Sample Packs (`rev1`)

| Biome | Ground & Variants (`32×32`, outline-free) | Transitions (`32×32`) | Props (1px `#14101a` ink, bottom-center pivot) |
|---|---|---|---|
| **Forest** | `forest_ground_base` (deep woodland moss), `forest_ground_var_leaves` (russet leaf litter & fern tufts), `forest_ground_var_moss_roots` (gnarled roots & damp moss), `forest_loam_fill` (shaded forest soil clearing) | `forest_over_loam_{edge_n/e/s/w, corner_ne/nw/se/sw, inner_ne/nw/se/sw}` + `forest_over_tundra_{edge_e/s, corner_se, inner_nw}` | Large: `forest_canopy_tree` (`32×48`, pivot `[16, 48]`) — asymmetric split woodland canopy, gnarled moss-wrapped trunk & roots.<br>Small: `forest_moss_stump` (`24×24`, pivot `[12, 24]`) — sawed mossy stump with wood rings & shelf fungi. |
| **Tundra** | `tundra_ground_base` (cracked permafrost earth), `tundra_ground_var_lichen` (frost-lichen cushions), `tundra_ground_var_frost_crust` (rime-edged scree & frost veins), `tundra_slate_fill` (packed frozen gravel clearing) | `tundra_over_slate_{edge_n/e/s/w, corner_ne/nw/se/sw, inner_ne/nw/se/sw}` | Large: `tundra_frost_monolith` (`32×36`, pivot `[16, 36]`) — cragged frost-split slate outcrop with windward rime shelves & lichen.<br>Small: `tundra_frost_scrub` (`24×20`, pivot `[12, 20]`) — wind-bent dwarf arctic scrub gripping frosted stone. |
