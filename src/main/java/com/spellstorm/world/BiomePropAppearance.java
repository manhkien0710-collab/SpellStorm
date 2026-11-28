package com.spellstorm.world;

import com.spellstorm.assets.BiomeArtRegistry.BiomePropId;

/**
 * Pure deterministic visual-only appearance mapper binding {@link BiomeType} and
 * {@link DecoType} placements to the 24 MA.2 biome/ruins prop sprites.
 *
 * <p><b>Strict Physics Separation:</b> Selecting a {@link BiomePropId} never modifies
 * {@link DecoType}, solidness, collision radius/offset, world anchor position, or
 * procedural {@code stableId}. The 8 MA.2 props whose art-manifest footprint metadata
 * differs from canonical {@link DecoType} defaults remain visual skins only; effective
 * runtime collision stays 100% controlled by {@link Obstacle} / {@link DecoType}.
 */
public final class BiomePropAppearance {

    private static final long PROP_VARIANT_SALT = 0x50524F5056415253L; // "PROPVARS"

    private BiomePropAppearance() {
    }

    /**
     * Resolves the MA.2 visual prop sprite for an obstacle, or {@code null} for
     * legacy-only types ({@link DecoType#TENT}, {@link DecoType#CAMPFIRE}).
     */
    public static BiomePropId resolve(BiomeType biome, DecoType type, long stableId, boolean isLandmark) {
        if (type == null || type == DecoType.TENT || type == DecoType.CAMPFIRE) {
            return null;
        }
        BiomeType safeBiome = (biome != null) ? biome : BiomeType.PLAINS;
        long mixed = ChunkSeeder.splitMix64(stableId ^ PROP_VARIANT_SALT);
        int bucket = (int) ((mixed >>> 33) % 100L);

        if (isLandmark) {
            return switch (type) {
                case RUINS -> BiomePropId.RUINS_BROKEN_PILLAR;
                case ROCK_LARGE -> BiomePropId.RUINS_WEATHERED_CLUSTER;
                case ROCK -> BiomePropId.RUINS_RUNE_SLAB;
                case LOG -> (safeBiome == BiomeType.FOREST && bucket < 50)
                        ? BiomePropId.FOREST_FALLEN_LOG
                        : BiomePropId.RUINS_RUBBLE_PILE;
                case BUSH -> resolvePlainsBush(bucket);
                default -> resolveNatural(safeBiome, type, bucket);
            };
        }
        return resolveNatural(safeBiome, type, bucket);
    }

    private static BiomePropId resolveNatural(BiomeType biome, DecoType type, int bucket) {
        return switch (biome) {
            case FOREST -> switch (type) {
                case TREE_OAK -> BiomePropId.FOREST_CANOPY_TREE;
                case TREE_PINE -> BiomePropId.TAIGA_SPRUCE_TREE;
                case ROCK -> (bucket < 50) ? BiomePropId.FOREST_MOSSY_BOULDER : BiomePropId.FOREST_MOSS_STUMP;
                case ROCK_LARGE -> BiomePropId.FOREST_MOSSY_BOULDER;
                case LOG -> BiomePropId.FOREST_FALLEN_LOG;
                case BUSH -> BiomePropId.PLAINS_MEADOW_SHRUB;
                case RUINS -> BiomePropId.RUINS_BROKEN_PILLAR;
                default -> null;
            };
            case PLAINS -> switch (type) {
                case TREE_OAK -> BiomePropId.FOREST_CANOPY_TREE;
                case TREE_PINE -> BiomePropId.TAIGA_SPRUCE_TREE;
                case ROCK, ROCK_LARGE -> BiomePropId.PLAINS_FIELD_STONE;
                case BUSH -> resolvePlainsBush(bucket);
                case LOG -> BiomePropId.FOREST_FALLEN_LOG;
                case RUINS -> BiomePropId.RUINS_BROKEN_PILLAR;
                default -> null;
            };
            case TAIGA -> switch (type) {
                case TREE_PINE -> (bucket < 75) ? BiomePropId.TAIGA_SPRUCE_TREE : BiomePropId.TAIGA_DEAD_SNAG;
                case TREE_OAK -> BiomePropId.TAIGA_SPRUCE_TREE;
                case ROCK, ROCK_LARGE -> BiomePropId.TAIGA_LICHEN_ROCK;
                case LOG -> BiomePropId.TAIGA_FALLEN_PINE_LOG;
                case BUSH -> BiomePropId.TUNDRA_DRY_SEDGE_TUFT;
                case RUINS -> BiomePropId.RUINS_BROKEN_PILLAR;
                default -> null;
            };
            case TUNDRA -> switch (type) {
                case TREE_PINE -> (bucket < 70) ? BiomePropId.TAIGA_DEAD_SNAG : BiomePropId.TAIGA_SPRUCE_TREE;
                case TREE_OAK -> BiomePropId.TAIGA_DEAD_SNAG;
                case ROCK -> BiomePropId.TUNDRA_FROST_STONE_LOW;
                case ROCK_LARGE -> BiomePropId.TUNDRA_FROST_MONOLITH;
                case BUSH -> (bucket < 50) ? BiomePropId.TUNDRA_FROST_SCRUB : BiomePropId.TUNDRA_DRY_SEDGE_TUFT;
                case LOG -> BiomePropId.TAIGA_FALLEN_PINE_LOG;
                case RUINS -> BiomePropId.RUINS_BROKEN_PILLAR;
                default -> null;
            };
            case DESERT -> switch (type) {
                case ROCK -> BiomePropId.PLAINS_FIELD_STONE;
                case ROCK_LARGE -> BiomePropId.DESERT_SANDSTONE_SPIRE;
                case BUSH -> (bucket < 50) ? BiomePropId.DESERT_DRY_SCRUB : BiomePropId.DESERT_ARID_TUFT;
                case LOG -> BiomePropId.DESERT_BLEACHED_DRIFTWOOD;
                case TREE_OAK, TREE_PINE -> BiomePropId.DESERT_SANDSTONE_SPIRE;
                case RUINS -> BiomePropId.RUINS_BROKEN_PILLAR;
                default -> null;
            };
        };
    }

    private static BiomePropId resolvePlainsBush(int bucket) {
        if (bucket < 34) {
            return BiomePropId.PLAINS_MEADOW_SHRUB;
        }
        return (bucket < 67) ? BiomePropId.PLAINS_TALL_GRASS_TUFT : BiomePropId.PLAINS_WILDFLOWER_PATCH;
    }
}
