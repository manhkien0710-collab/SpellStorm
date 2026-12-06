package com.spellstorm.assets;

import com.badlogic.gdx.graphics.g2d.TextureRegion;

import java.util.Objects;

/**
 * Runtime registry and metadata contract for packed MA.2 biome map art atlases
 * stored under {@code assets/textures/biomes/}.
 *
 * <p>Kept strictly isolated from {@link AssetRegistry.TextureId} (36) and
 * {@link TextureManager.SpriteSheetId} (31) so canonical asset inventories and
 * legacy {@code TileMap} rendering invariants remain unchanged.
 */
public final class BiomeArtRegistry {

    private BiomeArtRegistry() {
    }

    public static final String BIOMES_SUBDIR = "biomes/";
    public static final String MANIFEST_SUBPATH = BIOMES_SUBDIR + "biome_atlases_manifest.json";

    public static final int BIOME_GROUND_FRAME_COUNT = 4;
    public static final int GROUND_BASE = 0;
    public static final int GROUND_VAR1 = 1;
    public static final int GROUND_VAR2 = 2;
    public static final int GROUND_FILL = 3;

    public static final int BIOME_MOTIF_FRAME_COUNT = 9;
    public static final int BIOME_TRANSITION_FRAME_COUNT = 12;

    public static final int TRANS_EDGE_N = 0;
    public static final int TRANS_EDGE_E = 1;
    public static final int TRANS_EDGE_S = 2;
    public static final int TRANS_EDGE_W = 3;
    public static final int TRANS_CORNER_NW = 4;
    public static final int TRANS_CORNER_NE = 5;
    public static final int TRANS_CORNER_SW = 6;
    public static final int TRANS_CORNER_SE = 7;
    public static final int TRANS_INNER_NW = 8;
    public static final int TRANS_INNER_NE = 9;
    public static final int TRANS_INNER_SW = 10;
    public static final int TRANS_INNER_SE = 11;

    private static final String[] TRANSITION_SUFFIXES = {
            "_edge_n", "_edge_e", "_edge_s", "_edge_w",
            "_corner_nw", "_corner_ne", "_corner_sw", "_corner_se",
            "_inner_nw", "_inner_ne", "_inner_sw", "_inner_se"
    };

    /**
     * Runtime biome texture atlases under {@code assets/textures/biomes/}.
     */
    public enum BiomeAtlasId {
        FOREST("FOREST", BIOMES_SUBDIR + "forest_biome_atlas.png"),
        PLAINS("PLAINS", BIOMES_SUBDIR + "plains_biome_atlas.png"),
        TAIGA("TAIGA", BIOMES_SUBDIR + "taiga_biome_atlas.png"),
        TUNDRA("TUNDRA", BIOMES_SUBDIR + "tundra_biome_atlas.png"),
        DESERT("DESERT", BIOMES_SUBDIR + "desert_biome_atlas.png"),
        RUINS("RUINS", BIOMES_SUBDIR + "ruins_biome_atlas.png");

        private final String manifestId;
        private final String subPath;

        BiomeAtlasId(String manifestId, String subPath) {
            this.manifestId = manifestId;
            this.subPath = subPath;
        }

        public String getManifestId() {
            return manifestId;
        }

        public String getSubPath() {
            return subPath;
        }
    }

    /**
     * All 24 MA.2 runtime prop sprites across the 5 biomes and Ruins landmark set.
     * Pivots are relative to top-left of the native frame (`pivotY == height`, bottom-center anchor).
     * {@code groundingOffsetY} is a visual-only Y shift applied when drawing so sprites with a
     * known transparent bottom margin (such as {@link #TUNDRA_FROST_SCRUB}'s 2px gap) sit flush on
     * ground without mutating {@code Obstacle} position or collider geometry.
     */
    public enum BiomePropId {
        FOREST_CANOPY_TREE("forest_canopy_tree", BiomeAtlasId.FOREST, 48, 64, 24, 64, 0),
        FOREST_MOSS_STUMP("forest_moss_stump", BiomeAtlasId.FOREST, 32, 32, 16, 32, 0),
        FOREST_FALLEN_LOG("forest_fallen_log", BiomeAtlasId.FOREST, 40, 24, 20, 24, 0),
        FOREST_MOSSY_BOULDER("forest_mossy_boulder", BiomeAtlasId.FOREST, 32, 28, 16, 28, 0),

        PLAINS_MEADOW_SHRUB("plains_meadow_shrub", BiomeAtlasId.PLAINS, 32, 28, 16, 28, 0),
        PLAINS_TALL_GRASS_TUFT("plains_tall_grass_tuft", BiomeAtlasId.PLAINS, 24, 24, 12, 24, 0),
        PLAINS_WILDFLOWER_PATCH("plains_wildflower_patch", BiomeAtlasId.PLAINS, 28, 20, 14, 20, 0),
        PLAINS_FIELD_STONE("plains_field_stone", BiomeAtlasId.PLAINS, 32, 24, 16, 24, 0),

        TAIGA_SPRUCE_TREE("taiga_spruce_tree", BiomeAtlasId.TAIGA, 40, 64, 20, 64, 0),
        TAIGA_DEAD_SNAG("taiga_dead_snag", BiomeAtlasId.TAIGA, 28, 48, 14, 48, 0),
        TAIGA_FALLEN_PINE_LOG("taiga_fallen_pine_log", BiomeAtlasId.TAIGA, 40, 22, 20, 22, 0),
        TAIGA_LICHEN_ROCK("taiga_lichen_rock", BiomeAtlasId.TAIGA, 32, 26, 16, 26, 0),

        TUNDRA_FROST_MONOLITH("tundra_frost_monolith", BiomeAtlasId.TUNDRA, 48, 44, 24, 44, 0),
        TUNDRA_FROST_SCRUB("tundra_frost_scrub", BiomeAtlasId.TUNDRA, 36, 32, 18, 32, 2),
        TUNDRA_FROST_STONE_LOW("tundra_frost_stone_low", BiomeAtlasId.TUNDRA, 30, 22, 15, 22, 0),
        TUNDRA_DRY_SEDGE_TUFT("tundra_dry_sedge_tuft", BiomeAtlasId.TUNDRA, 24, 22, 12, 22, 0),

        DESERT_SANDSTONE_SPIRE("desert_sandstone_spire", BiomeAtlasId.DESERT, 44, 48, 22, 48, 0),
        DESERT_DRY_SCRUB("desert_dry_scrub", BiomeAtlasId.DESERT, 32, 26, 16, 26, 0),
        DESERT_BLEACHED_DRIFTWOOD("desert_bleached_driftwood", BiomeAtlasId.DESERT, 38, 22, 19, 22, 0),
        DESERT_ARID_TUFT("desert_arid_tuft", BiomeAtlasId.DESERT, 24, 20, 12, 20, 0),

        RUINS_BROKEN_PILLAR("ruins_broken_pillar", BiomeAtlasId.RUINS, 32, 48, 16, 48, 0),
        RUINS_RUNE_SLAB("ruins_rune_slab", BiomeAtlasId.RUINS, 32, 28, 16, 28, 0),
        RUINS_RUBBLE_PILE("ruins_rubble_pile", BiomeAtlasId.RUINS, 32, 22, 16, 22, 0),
        RUINS_WEATHERED_CLUSTER("ruins_weathered_cluster", BiomeAtlasId.RUINS, 40, 32, 20, 32, 0);

        private final String frameName;
        private final BiomeAtlasId atlasId;
        private final int width;
        private final int height;
        private final int pivotX;
        private final int pivotY;
        private final int groundingOffsetY;

        BiomePropId(String frameName, BiomeAtlasId atlasId,
                    int width, int height, int pivotX, int pivotY, int groundingOffsetY) {
            this.frameName = frameName;
            this.atlasId = atlasId;
            this.width = width;
            this.height = height;
            this.pivotX = pivotX;
            this.pivotY = pivotY;
            this.groundingOffsetY = groundingOffsetY;
        }

        public String getFrameName() { return frameName; }
        public BiomeAtlasId getAtlasId() { return atlasId; }
        public int getWidth() { return width; }
        public int getHeight() { return height; }
        public int getPivotX() { return pivotX; }
        public int getPivotY() { return pivotY; }
        public int getGroundingOffsetY() { return groundingOffsetY; }

        public static BiomePropId fromFrameName(String name) {
            if (name == null) {
                return null;
            }
            for (BiomePropId id : values()) {
                if (id.frameName.equals(name)) {
                    return id;
                }
            }
            return null;
        }
    }

    /**
     * Immutable runtime visual descriptor bound to a packed {@link TextureRegion}.
     */
    public static final class BiomePropVisual {
        private final BiomePropId id;
        private final TextureRegion region;
        private final int width;
        private final int height;
        private final int pivotX;
        private final int pivotY;
        private final int groundingOffsetY;

        public BiomePropVisual(BiomePropId id, TextureRegion region,
                               int width, int height, int pivotX, int pivotY, int groundingOffsetY) {
            this.id = Objects.requireNonNull(id, "id cannot be null");
            this.region = Objects.requireNonNull(region, "region cannot be null");
            this.width = width;
            this.height = height;
            this.pivotX = pivotX;
            this.pivotY = pivotY;
            this.groundingOffsetY = groundingOffsetY;
        }

        public BiomePropId getId() { return id; }
        public TextureRegion getRegion() { return region; }
        public int getWidth() { return width; }
        public int getHeight() { return height; }
        public int getPivotX() { return pivotX; }
        public int getPivotY() { return pivotY; }
        public int getGroundingOffsetY() { return groundingOffsetY; }
    }

    public static String getGroundFrameName(BiomeAtlasId atlas, int index) {
        if (atlas == null || atlas == BiomeAtlasId.RUINS || index < 0 || index >= BIOME_GROUND_FRAME_COUNT) {
            return null;
        }
        return switch (atlas) {
            case FOREST -> switch (index) {
                case GROUND_BASE -> "forest_ground_base";
                case GROUND_VAR1 -> "forest_ground_var_leaves";
                case GROUND_VAR2 -> "forest_ground_var_moss_ferns";
                case GROUND_FILL -> "forest_loam_fill";
                default -> null;
            };
            case PLAINS -> switch (index) {
                case GROUND_BASE -> "plains_ground_base";
                case GROUND_VAR1 -> "plains_ground_var_wildflowers";
                case GROUND_VAR2 -> "plains_ground_var_clover_tussock";
                case GROUND_FILL -> "plains_trail_fill";
                default -> null;
            };
            case TAIGA -> switch (index) {
                case GROUND_BASE -> "taiga_ground_base";
                case GROUND_VAR1 -> "taiga_ground_var_pine_needles";
                case GROUND_VAR2 -> "taiga_ground_var_boreal_lichen";
                case GROUND_FILL -> "taiga_peat_fill";
                default -> null;
            };
            case TUNDRA -> switch (index) {
                case GROUND_BASE -> "tundra_ground_base";
                case GROUND_VAR1 -> "tundra_ground_var_frost";
                case GROUND_VAR2 -> "tundra_ground_var_lichen";
                case GROUND_FILL -> "tundra_frost_path_fill";
                default -> null;
            };
            case DESERT -> switch (index) {
                case GROUND_BASE -> "desert_ground_base";
                case GROUND_VAR1 -> "desert_ground_var_cracked_clay";
                case GROUND_VAR2 -> "desert_ground_var_pebble_drift";
                case GROUND_FILL -> "desert_hardpan_fill";
                default -> null;
            };
            case RUINS -> null;
        };
    }

    public static String getMotifFrameName(BiomeAtlasId atlas, int cellIndex) {
        if (atlas == null || atlas == BiomeAtlasId.RUINS || cellIndex < 0 || cellIndex >= BIOME_MOTIF_FRAME_COUNT) {
            return null;
        }
        int r = cellIndex / 3;
        int c = cellIndex % 3;
        return atlas.name().toLowerCase(java.util.Locale.ROOT) + "_motif_r" + r + "c" + c;
    }

    public static String getTransitionFrameName(BiomeAtlasId atlas, int transIndex) {
        if (atlas == null || atlas == BiomeAtlasId.RUINS || transIndex < 0 || transIndex >= BIOME_TRANSITION_FRAME_COUNT) {
            return null;
        }
        String prefix = switch (atlas) {
            case FOREST -> "forest_over_loam";
            case PLAINS -> "plains_over_trail";
            case TAIGA -> "taiga_over_peat";
            case TUNDRA -> "tundra_over_path";
            case DESERT -> "desert_over_hardpan";
            case RUINS -> null;
        };
        return prefix != null ? (prefix + TRANSITION_SUFFIXES[transIndex]) : null;
    }
}
