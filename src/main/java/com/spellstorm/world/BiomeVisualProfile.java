package com.spellstorm.world;

/**
 * Deterministic biome visual styling, smooth continuous boundary blending,
 * packed RGBA8888 tinting, and biome-weighted terrain variant selection.
 *
 * <p>All ground tints follow {@code docs/ART_STYLE_GUIDE.md} mid-low saturation
 * discipline so combat spells and silhouettes remain crisp and readable across
 * every biome. {@link TileType#WATER}, {@link TileType#BRIDGE_H}, and
 * {@link TileType#BRIDGE_V} always resolve to canonical {@code (1.0f, 1.0f, 1.0f)}
 * ({@code 0xFFFFFFFF}) so water animation and bridge geometry remain invariant.
 */
public final class BiomeVisualProfile {

    public static final int BIOME_COUNT = BiomeType.values().length;
    public static final int WHITE_RGBA8888 = 0xFFFFFFFF;

    // Smoothstep transition half-width around Whittaker classification boundaries
    public static final float BOUNDARY_HALF_WIDTH = 0.08f;

    private static final float TEMP_COOL_LOW = 0.35f - BOUNDARY_HALF_WIDTH;   // 0.27f
    private static final float TEMP_COOL_HIGH = 0.35f + BOUNDARY_HALF_WIDTH;  // 0.43f
    private static final float TEMP_WARM_LOW = 0.65f - BOUNDARY_HALF_WIDTH;   // 0.57f
    private static final float TEMP_WARM_HIGH = 0.65f + BOUNDARY_HALF_WIDTH;  // 0.73f
    private static final float MOIST_45_LOW = 0.45f - BOUNDARY_HALF_WIDTH;    // 0.37f
    private static final float MOIST_45_HIGH = 0.45f + BOUNDARY_HALF_WIDTH;   // 0.53f
    private static final float MOIST_40_LOW = 0.40f - BOUNDARY_HALF_WIDTH;    // 0.32f
    private static final float MOIST_40_HIGH = 0.40f + BOUNDARY_HALF_WIDTH;   // 0.48f

    private static final long VARIANT_DOMAIN_SALT = 0x56415249414E5453L; // "VARIANTS"

    // Fixed 5-element per-thread scratch buffer so computePacked*Tint remains zero-allocation & thread-safe.
    private static final ThreadLocal<float[]> WEIGHT_SCRATCH =
            ThreadLocal.withInitial(() -> new float[BIOME_COUNT]);

    private static final BiomeVisualProfile[] BY_ORDINAL = new BiomeVisualProfile[BIOME_COUNT];

    static {
        register(new BiomeVisualProfile(
                BiomeType.PLAINS,
                1.00f, 1.00f, 0.80f, // GRASS: warm sunlit meadow green
                1.00f, 0.96f, 0.86f, // DIRT: warm sunlit earth
                1.00f, 0.98f, 0.86f, // SAND: warm bright riverbank sand
                0.98f, 0.96f, 0.86f, // STONE: warm sunlit stone
                1.00f, 1.00f, 0.80f, // OVERHANG (matches GRASS)
                1.00f, 0.98f, 0.86f, // SHORE (matches SAND)
                50, 24, 18, 8,       // GRASS variants: favors 0 (clovers/wildflowers) & 1 (ferns)
                55, 15, 15, 15,      // DIRT variants: balanced 3/4/5
                70,                  // STONE base % (30% weathered stone 6)
                65                   // SAND base % (35% dune ripple 7)
        ));
        register(new BiomeVisualProfile(
                BiomeType.FOREST,
                0.56f, 0.80f, 0.56f, // GRASS: deeper lush woodland green
                0.74f, 0.70f, 0.62f, // DIRT: richer dark loamy earth
                0.84f, 0.84f, 0.72f, // SAND: shaded woodland riverbank
                0.76f, 0.88f, 0.64f, // STONE: mossy woodland stone
                0.56f, 0.80f, 0.56f, // OVERHANG
                0.84f, 0.84f, 0.72f, // SHORE
                45, 8, 22, 25,       // GRASS variants: favors 2 (moss) & 1 (ferns)
                50, 18, 22, 10,      // DIRT variants: favors 4 (tufts) & 3 (pebbles)
                60,                  // STONE base % (40% weathered mossy stone 6)
                65                   // SAND base % (35% dune ripple 7)
        ));
        register(new BiomeVisualProfile(
                BiomeType.TAIGA,
                0.42f, 0.72f, 1.00f, // GRASS: cool deep boreal blue-teal spruce
                0.68f, 0.78f, 0.90f, // DIRT: cool boreal slate earth
                0.76f, 0.86f, 0.94f, // SAND: cool boreal sand
                0.68f, 0.80f, 0.96f, // STONE: cool boreal slate
                0.42f, 0.72f, 1.00f, // OVERHANG
                0.76f, 0.86f, 0.94f, // SHORE
                68, 4, 6, 22,        // GRASS variants: favors base -1 & calm moss 2
                60, 16, 14, 10,      // DIRT variants
                60,                  // STONE base % (40% weathered stone 6)
                75                   // SAND base % (25% dune ripple 7)
        ));
        register(new BiomeVisualProfile(
                BiomeType.TUNDRA,
                0.94f, 0.62f, 1.00f, // GRASS: pale frosted lichen/permafrost sage
                0.88f, 0.90f, 0.98f, // DIRT: pale frosted ash dirt
                0.88f, 0.92f, 1.00f, // SAND: pale frost sand
                0.90f, 0.96f, 1.00f, // STONE: pale frost-slate
                0.94f, 0.62f, 1.00f, // OVERHANG
                0.88f, 0.92f, 1.00f, // SHORE
                75, 0, 7, 18,        // GRASS variants: sparse frost moss 2 & base -1
                55, 23, 5, 17,       // DIRT variants: rocky 3 & slate-speckle 5
                45,                  // STONE base % (55% weathered stone 6)
                75                   // SAND base % (25% dune ripple 7)
        ));
        register(new BiomeVisualProfile(
                BiomeType.DESERT,
                1.00f, 0.74f, 0.36f, // GRASS: warm sun-baked dry olive-ochre
                1.00f, 0.84f, 0.58f, // DIRT: warm terracotta-ochre dirt
                1.00f, 0.90f, 0.68f, // SAND: warm golden dune sand
                1.00f, 0.88f, 0.66f, // STONE: warm sandstone
                1.00f, 0.74f, 0.36f, // OVERHANG
                1.00f, 0.90f, 0.68f, // SHORE
                74, 0, 8, 18,        // GRASS variants: dry moss/scrub 2 & base -1
                45, 27, 0, 28,       // DIRT variants: favors dry dirt 3 (pebbles) & 5 (sandy speckle)
                70,                  // STONE base % (30% weathered stone 6)
                45                   // SAND base % (55% dune ripple 7)
        ));
    }

    private static void register(BiomeVisualProfile profile) {
        BY_ORDINAL[profile.biomeType.ordinal()] = profile;
    }

    private final BiomeType biomeType;
    private final float grassR, grassG, grassB;
    private final float dirtR, dirtG, dirtB;
    private final float sandR, sandG, sandB;
    private final float stoneR, stoneG, stoneB;
    private final float overhangR, overhangG, overhangB;
    private final float shoreR, shoreG, shoreB;

    private final int grassBasePct, grass0Pct, grass1Pct, grass2Pct;
    private final int dirtBasePct, dirt3Pct, dirt4Pct, dirt5Pct;
    private final int stoneBasePct;
    private final int sandBasePct;

    private BiomeVisualProfile(
            BiomeType biomeType,
            float grassR, float grassG, float grassB,
            float dirtR, float dirtG, float dirtB,
            float sandR, float sandG, float sandB,
            float stoneR, float stoneG, float stoneB,
            float overhangR, float overhangG, float overhangB,
            float shoreR, float shoreG, float shoreB,
            int grassBasePct, int grass0Pct, int grass1Pct, int grass2Pct,
            int dirtBasePct, int dirt3Pct, int dirt4Pct, int dirt5Pct,
            int stoneBasePct, int sandBasePct) {
        this.biomeType = biomeType;
        this.grassR = grassR;
        this.grassG = grassG;
        this.grassB = grassB;
        this.dirtR = dirtR;
        this.dirtG = dirtG;
        this.dirtB = dirtB;
        this.sandR = sandR;
        this.sandG = sandG;
        this.sandB = sandB;
        this.stoneR = stoneR;
        this.stoneG = stoneG;
        this.stoneB = stoneB;
        this.overhangR = overhangR;
        this.overhangG = overhangG;
        this.overhangB = overhangB;
        this.shoreR = shoreR;
        this.shoreG = shoreG;
        this.shoreB = shoreB;
        this.grassBasePct = grassBasePct;
        this.grass0Pct = grass0Pct;
        this.grass1Pct = grass1Pct;
        this.grass2Pct = grass2Pct;
        this.dirtBasePct = dirtBasePct;
        this.dirt3Pct = dirt3Pct;
        this.dirt4Pct = dirt4Pct;
        this.dirt5Pct = dirt5Pct;
        this.stoneBasePct = stoneBasePct;
        this.sandBasePct = sandBasePct;
    }

    /**
     * Returns the immutable visual profile for {@code biome} (or {@link BiomeType#PLAINS} if null).
     */
    public static BiomeVisualProfile forBiome(BiomeType biome) {
        BiomeType resolved = (biome != null) ? biome : BiomeType.PLAINS;
        return BY_ORDINAL[resolved.ordinal()];
    }

    public BiomeType getBiomeType() {
        return biomeType;
    }

    public float getGroundTintR(TileType tileType) {
        if (tileType == null) {
            return 1.0f;
        }
        return switch (tileType) {
            case GRASS -> grassR;
            case DIRT -> dirtR;
            case STONE -> stoneR;
            case SAND -> sandR;
            case WATER, BRIDGE_H, BRIDGE_V -> 1.0f;
        };
    }

    public float getGroundTintG(TileType tileType) {
        if (tileType == null) {
            return 1.0f;
        }
        return switch (tileType) {
            case GRASS -> grassG;
            case DIRT -> dirtG;
            case STONE -> stoneG;
            case SAND -> sandG;
            case WATER, BRIDGE_H, BRIDGE_V -> 1.0f;
        };
    }

    public float getGroundTintB(TileType tileType) {
        if (tileType == null) {
            return 1.0f;
        }
        return switch (tileType) {
            case GRASS -> grassB;
            case DIRT -> dirtB;
            case STONE -> stoneB;
            case SAND -> sandB;
            case WATER, BRIDGE_H, BRIDGE_V -> 1.0f;
        };
    }

    public float getOverhangTintR() {
        return overhangR;
    }

    public float getOverhangTintG() {
        return overhangG;
    }

    public float getOverhangTintB() {
        return overhangB;
    }

    public float getShoreTintR() {
        return shoreR;
    }

    public float getShoreTintG() {
        return shoreG;
    }

    public float getShoreTintB() {
        return shoreB;
    }

    /**
     * Computes C^1-continuous smoothstep biome weights across the Whittaker classification boundaries
     * ({@code T=0.35}, {@code T=0.65}, {@code M=0.45}, {@code M=0.40} with half-width {@code 0.06f}).
     * Writes 5 non-negative weights indexed by {@link BiomeType#ordinal()} summing to {@code 1.0f}.
     */
    public static void computeBiomeWeights(float temperature, float moisture, float[] weightsOut) {
        if (weightsOut == null || weightsOut.length < BIOME_COUNT) {
            throw new IllegalArgumentException("weightsOut must be non-null with length >= " + BIOME_COUNT);
        }

        float alphaCool = smoothstep(TEMP_COOL_LOW, TEMP_COOL_HIGH, temperature);
        float alphaWarm = smoothstep(TEMP_WARM_LOW, TEMP_WARM_HIGH, temperature);

        float coolBand = 1.0f - alphaCool;
        float warmBand = alphaWarm;
        float temperateBand = Math.max(0.0f, alphaCool - alphaWarm);

        float moist45 = smoothstep(MOIST_45_LOW, MOIST_45_HIGH, moisture);
        float moist40 = smoothstep(MOIST_40_LOW, MOIST_40_HIGH, moisture);

        float wPlains = temperateBand * (1.0f - moist45);
        float wForest = temperateBand * moist45 + warmBand * moist40;
        float wTaiga = coolBand * moist45;
        float wTundra = coolBand * (1.0f - moist45);
        float wDesert = warmBand * (1.0f - moist40);

        weightsOut[BiomeType.PLAINS.ordinal()] = wPlains;
        weightsOut[BiomeType.FOREST.ordinal()] = wForest;
        weightsOut[BiomeType.TAIGA.ordinal()] = wTaiga;
        weightsOut[BiomeType.TUNDRA.ordinal()] = wTundra;
        weightsOut[BiomeType.DESERT.ordinal()] = wDesert;

        float sum = wPlains + wForest + wTaiga + wTundra + wDesert;
        if (sum > 0.0f && sum != 1.0f) {
            float inv = 1.0f / sum;
            for (int i = 0; i < BIOME_COUNT; i++) {
                weightsOut[i] = Math.max(0.0f, weightsOut[i] * inv);
            }
        }

        float postSum = weightsOut[0] + weightsOut[1] + weightsOut[2] + weightsOut[3] + weightsOut[4];
        if (postSum != 1.0f) {
            int maxIdx = 0;
            for (int i = 1; i < BIOME_COUNT; i++) {
                if (weightsOut[i] > weightsOut[maxIdx]) {
                    maxIdx = i;
                }
            }
            float adjusted = weightsOut[maxIdx] + (1.0f - postSum);
            if (adjusted >= 0.0f) {
                weightsOut[maxIdx] = adjusted;
            }
        }
    }

    private static final int TINT_LAYER_GROUND = 0;
    private static final int TINT_LAYER_OVERHANG = 1;
    private static final int TINT_LAYER_SHORE = 2;

    /**
     * Zero-allocation packed RGBA8888 ground tile tint blended smoothly across biome boundaries.
     * Returns {@code 0xFFFFFFFF} when {@code classifier} or {@code tileType} is null, or for
     * {@link TileType#WATER}, {@link TileType#BRIDGE_H}, and {@link TileType#BRIDGE_V}.
     */
    public static int computePackedTileTint(BiomeClassifier classifier, int gx, int gy, TileType tileType) {
        if (classifier == null || tileType == null || tileType == TileType.WATER || tileType.isBridge()) {
            return WHITE_RGBA8888;
        }
        return computePackedBlendedTint(classifier, gx, gy, tileType, TINT_LAYER_GROUND);
    }

    /**
     * Zero-allocation packed RGBA8888 tint for a grass overhang fringe matching the adjacent grass tile at
     * {@code (neighborGrassGx, neighborGrassGy)}. Returns {@code 0xFFFFFFFF} if {@code classifier} is null.
     */
    public static int computePackedOverhangTint(BiomeClassifier classifier, int neighborGrassGx, int neighborGrassGy) {
        return computePackedBlendedTint(classifier, neighborGrassGx, neighborGrassGy, null, TINT_LAYER_OVERHANG);
    }

    /**
     * Zero-allocation packed RGBA8888 tint for a shoreline fringe matching the adjacent land tile at
     * {@code (neighborLandGx, neighborLandGy)}. Returns {@code 0xFFFFFFFF} if {@code classifier} is null.
     */
    public static int computePackedShoreTint(BiomeClassifier classifier, int neighborLandGx, int neighborLandGy) {
        return computePackedBlendedTint(classifier, neighborLandGx, neighborLandGy, null, TINT_LAYER_SHORE);
    }

    private static int computePackedBlendedTint(BiomeClassifier classifier, int gx, int gy,
                                                TileType tileType, int tintLayer) {
        if (classifier == null) {
            return WHITE_RGBA8888;
        }
        float[] weights = WEIGHT_SCRATCH.get();
        classifier.getBiomeWeights(gx, gy, weights);
        float r = 0.0f;
        float g = 0.0f;
        float b = 0.0f;
        for (int i = 0; i < BIOME_COUNT; i++) {
            float w = weights[i];
            if (w <= 0.0f) {
                continue;
            }
            BiomeVisualProfile p = BY_ORDINAL[i];
            switch (tintLayer) {
                case TINT_LAYER_OVERHANG -> {
                    r += w * p.overhangR;
                    g += w * p.overhangG;
                    b += w * p.overhangB;
                }
                case TINT_LAYER_SHORE -> {
                    r += w * p.shoreR;
                    g += w * p.shoreG;
                    b += w * p.shoreB;
                }
                default -> {
                    r += w * p.getGroundTintR(tileType);
                    g += w * p.getGroundTintG(tileType);
                    b += w * p.getGroundTintB(tileType);
                }
            }
        }
        return packRgb(r, g, b);
    }

    public static float unpackRed(int rgba8888) {
        return ((rgba8888 >>> 24) & 0xFF) / 255.0f;
    }

    public static float unpackGreen(int rgba8888) {
        return ((rgba8888 >>> 16) & 0xFF) / 255.0f;
    }

    public static float unpackBlue(int rgba8888) {
        return ((rgba8888 >>> 8) & 0xFF) / 255.0f;
    }

    /**
     * Pure deterministic 64-bit SplitMix variant selection into {@code TERRAIN_VARIANTS}
     * ({@code 0..7}) or {@code -1} for the canonical base tile. Completely independent of
     * {@link java.util.Random}, elapsed time, and chunk load order across all signed global coordinates.
     */
    public static int selectVariantFrame(long worldSeed, BiomeType biome, TileType tileType, int gx, int gy) {
        if (tileType == null || tileType == TileType.WATER || tileType.isBridge()) {
            return -1;
        }
        BiomeVisualProfile profile = forBiome(biome);
        long mixed = ChunkSeeder.splitMix64(ChunkSeeder.hashChunkSeed(worldSeed ^ VARIANT_DOMAIN_SALT, gx, gy));
        int bucket = (int) ((mixed >>> 33) % 100L);

        return switch (tileType) {
            case GRASS -> {
                if (bucket < profile.grassBasePct) yield -1;
                int rem = bucket - profile.grassBasePct;
                if (rem < profile.grass0Pct) yield 0;
                rem -= profile.grass0Pct;
                if (rem < profile.grass1Pct) yield 1;
                yield 2;
            }
            case DIRT -> {
                if (bucket < profile.dirtBasePct) yield -1;
                int rem = bucket - profile.dirtBasePct;
                if (rem < profile.dirt3Pct) yield 3;
                rem -= profile.dirt3Pct;
                if (rem < profile.dirt4Pct) yield 4;
                yield 5;
            }
            case STONE -> (bucket < profile.stoneBasePct) ? -1 : 6;
            case SAND -> (bucket < profile.sandBasePct) ? -1 : 7;
            case WATER, BRIDGE_H, BRIDGE_V -> -1;
        };
    }

    private static float smoothstep(float edge0, float edge1, float x) {
        if (Float.isNaN(x)) {
            return 0.0f;
        }
        float t = (x - edge0) / (edge1 - edge0);
        if (t <= 0.0f) return 0.0f;
        if (t >= 1.0f) return 1.0f;
        return t * t * (3.0f - 2.0f * t);
    }

    private static int packRgb(float r, float g, float b) {
        int rByte = clampToByte(r);
        int gByte = clampToByte(g);
        int bByte = clampToByte(b);
        return (rByte << 24) | (gByte << 16) | (bByte << 8) | 0xFF;
    }

    private static int clampToByte(float channel) {
        if (Float.isNaN(channel) || channel <= 0.0f) {
            return 0;
        }
        if (channel >= 1.0f) {
            return 255;
        }
        return Math.round(channel * 255.0f);
    }
}
