package com.spellstorm.world;

import com.spellstorm.assets.BiomeArtRegistry;

/**
 * Pure, stateless, deterministic resolver mapping {@link InfiniteWorld} global tiles
 * to packed MA.2 biome ground variants, coherent {@code 3x3} macro motifs, and
 * 12-frame transition overlays without altering terrain semantics, collision, or chunk ownership.
 *
 * <p>All coordinate folding uses {@link Math#floorDiv(int, int)} and
 * {@link Math#floorMod(int, int)} so negative coordinates behave identically to positive ones.
 * Neighbor inspection is strictly non-allocating and uses {@link WorldGrid#peekLoadedChunk(int, int)}
 * so evaluating a tile never triggers unloaded chunk generation.
 */
public final class BiomeTerrainAppearance {

    public static final byte CANONICAL_FALLBACK = -1;

    private static final int CARD_N = 1;
    private static final int CARD_E = 1 << 1;
    private static final int CARD_S = 1 << 2;
    private static final int CARD_W = 1 << 3;

    private static final int DIAG_NW = 1;
    private static final int DIAG_NE = 1 << 1;
    private static final int DIAG_SW = 1 << 2;
    private static final int DIAG_SE = 1 << 3;

    private static final long MOTIF_DOMAIN_SALT = 0x4D4F544946335833L; // "MOTIF3X3"
    private static final long GROUND_VAR_SALT = 0x47524E4456415253L;   // "GRNDVARS"
    private static final int MOTIF_SPAWN_THRESHOLD_PERCENT = 30;

    private static final int BIOME_COUNT = BiomeType.values().length;

    /**
     * Draw-order priority across biomes when two distinct primary biome surfaces meet directly
     * (higher priority overhangs lower priority without dark-fill mismatches):
     * {@code DESERT(0) < TUNDRA(1) < PLAINS(2) < TAIGA(3) < FOREST(4)}.
     */
    private static final int[] OVERHANG_PRIORITY_BY_ORDINAL = new int[BIOME_COUNT];
    private static final BiomeType[] BIOMES_BY_ASCENDING_PRIORITY = {
            BiomeType.DESERT,
            BiomeType.TUNDRA,
            BiomeType.PLAINS,
            BiomeType.TAIGA,
            BiomeType.FOREST
    };

    static {
        for (int p = 0; p < BIOMES_BY_ASCENDING_PRIORITY.length; p++) {
            OVERHANG_PRIORITY_BY_ORDINAL[BIOMES_BY_ASCENDING_PRIORITY[p].ordinal()] = p;
        }
    }

    private BiomeTerrainAppearance() {
    }

    /**
     * Mutable scratch carrier used by {@link ChunkImpl#prepareRenderCache} for zero-allocation caching.
     */
    public static final class TransitionScratch {
        final int[] cardMasks = new int[BIOME_COUNT];
        final int[] diagMasks = new int[BIOME_COUNT];
        final int[] outBiomes = new int[32];
        final int[] outFrames = new int[32];
        int count = 0;

        void clear() {
            for (int i = 0; i < BIOME_COUNT; i++) {
                cardMasks[i] = 0;
                diagMasks[i] = 0;
            }
            count = 0;
        }

        void add(int biomeOrd, int frameIdx) {
            if (count < outBiomes.length) {
                outBiomes[count] = biomeOrd;
                outFrames[count] = frameIdx;
                count++;
            }
        }
    }

    public static int getOverhangPriority(BiomeType biome) {
        return biome != null ? OVERHANG_PRIORITY_BY_ORDINAL[biome.ordinal()] : -1;
    }

    /**
     * Resolves the base tile appearance at global coordinates {@code (gx, gy)}.
     * Packs `(biomeAtlasOrdinal << 8) | frameCode`, or `-1` (`CANONICAL_FALLBACK`) when canonical
     * `WATER` animation, `BRIDGE_H`/`BRIDGE_V`, elevated mountain `STONE`, or non-Desert `SAND` should render.
     *
     * <p>Returned {@code frameCode} in {@code 0..3} indexes biome ground/fill (`0=base, 1=var1, 2=var2, 3=fill`);
     * {@code 4..12} indexes coherent {@code 3x3} motif cells (`4 + row * 3 + col`).
     */
    public static int resolveGroundAppearance(TerrainGenerator gen, Chunk currentChunk, WorldGrid world,
                                              int gx, int gy, TileType actualTile) {
        if (gen == null || actualTile == null
                || actualTile == TileType.WATER || actualTile.isBridge()) {
            return -1;
        }
        BiomeType biome = gen.getBiome(gx, gy);
        int biomeOrd = biome.ordinal();

        if (actualTile == TileType.DIRT) {
            return (biomeOrd << 8) | BiomeArtRegistry.GROUND_FILL;
        }

        TileType primary = biome.getPrimaryTile();
        if (actualTile != primary) {
            // Elevated mountain STONE (outside Tundra) & riverbank SAND (outside Desert) keep canonical tiles
            return -1;
        }

        if (biome == BiomeType.DESERT && gen.isRiverSand(gx, gy)) {
            return (biomeOrd << 8) | BiomeArtRegistry.GROUND_BASE;
        }

        int motifFrame = selectEligibleMotifFrame(gen, currentChunk, world, biome, gx, gy);
        if (motifFrame >= 0) {
            return (biomeOrd << 8) | (BiomeArtRegistry.BIOME_GROUND_FRAME_COUNT + motifFrame);
        }

        int varFrame = selectSingleTileGroundVariant(gen.getWorldSeed(), gx, gy);
        return (biomeOrd << 8) | varFrame;
    }

    /**
     * Evaluates whether global tile {@code (gx, gy)} belongs to an intact, world-seed-enabled
     * {@code 3x3} macro motif in {@code biome}. Returns {@code 0..8} (`r0c0..r2c2`) or {@code -1}.
     */
    public static int selectEligibleMotifFrame(TerrainGenerator gen, Chunk currentChunk, WorldGrid world,
                                               BiomeType biome, int gx, int gy) {
        if (gen == null || biome == null) {
            return -1;
        }
        int mx = Math.floorDiv(gx, 3);
        int my = Math.floorDiv(gy, 3);

        long macroHash = ChunkSeeder.splitMix64(
                ChunkSeeder.hashChunkSeed(gen.getWorldSeed() ^ MOTIF_DOMAIN_SALT, mx, my));
        int bucket = (int) ((macroHash >>> 33) % 100L);
        if (bucket >= MOTIF_SPAWN_THRESHOLD_PERCENT) {
            return -1;
        }

        int baseGx = mx * 3;
        int baseGy = my * 3;
        TileType expectedPrimary = biome.getPrimaryTile();

        for (int dy = 0; dy < 3; dy++) {
            int ty = baseGy + dy;
            for (int dx = 0; dx < 3; dx++) {
                int tx = baseGx + dx;
                if (gen.getBiome(tx, ty) != biome) {
                    return -1;
                }
                if (gen.isRoad(tx, ty) || gen.isRiverWater(tx, ty) || gen.isRiverSand(tx, ty)) {
                    return -1;
                }
                TileType t = resolveActualTileWithoutLoading(currentChunk, world, gen, tx, ty);
                if (t != expectedPrimary) {
                    return -1;
                }
            }
        }

        int cx = Math.floorMod(gx, 3);
        int cy = Math.floorMod(gy, 3);
        return cy * 3 + cx;
    }

    /**
     * Deterministic single-tile ground variant (`0=base 76%, 1=var1 12%, 2=var2 12%`).
     */
    public static int selectSingleTileGroundVariant(long worldSeed, int gx, int gy) {
        long h = ChunkSeeder.splitMix64(ChunkSeeder.hashChunkSeed(worldSeed ^ GROUND_VAR_SALT, gx, gy));
        int bucket = (int) ((h >>> 33) % 100L);
        if (bucket < 76) {
            return BiomeArtRegistry.GROUND_BASE;
        }
        return (bucket < 88) ? BiomeArtRegistry.GROUND_VAR1 : BiomeArtRegistry.GROUND_VAR2;
    }

    /**
     * Computes all ordered 12-frame biome transition overlays for tile {@code (gx, gy)} into {@code scratch}.
     * Supports all 16 cardinal bitmasks (edges, 90° corners, corridors, U-caps, 4-sided islands),
     * diagonal inner corners / saddles, and cross-biome overhang priority without altering water/bridges.
     */
    public static void resolveTileTransitions(TerrainGenerator gen, Chunk currentChunk, WorldGrid world,
                                              int gx, int gy, TileType centerTile, TransitionScratch scratch) {
        scratch.clear();
        if (gen == null || centerTile == null
                || centerTile == TileType.WATER || centerTile.isBridge()) {
            return;
        }

        BiomeType centerBiome = gen.getBiome(gx, gy);
        boolean centerIsPrimaryGround = (centerTile == centerBiome.getPrimaryTile())
                && !(centerBiome == BiomeType.DESERT && gen.isRiverSand(gx, gy));
        int targetPriority = centerIsPrimaryGround ? getOverhangPriority(centerBiome) : -1;

        BiomeType nB = resolveOverhangSourceBiome(currentChunk, world, gen, gx, gy - 1);
        BiomeType eB = resolveOverhangSourceBiome(currentChunk, world, gen, gx + 1, gy);
        BiomeType sB = resolveOverhangSourceBiome(currentChunk, world, gen, gx, gy + 1);
        BiomeType wB = resolveOverhangSourceBiome(currentChunk, world, gen, gx - 1, gy);

        BiomeType nwB = resolveOverhangSourceBiome(currentChunk, world, gen, gx - 1, gy - 1);
        BiomeType neB = resolveOverhangSourceBiome(currentChunk, world, gen, gx + 1, gy - 1);
        BiomeType swB = resolveOverhangSourceBiome(currentChunk, world, gen, gx - 1, gy + 1);
        BiomeType seB = resolveOverhangSourceBiome(currentChunk, world, gen, gx + 1, gy + 1);

        if (canOverhang(nB, targetPriority)) scratch.cardMasks[nB.ordinal()] |= CARD_N;
        if (canOverhang(eB, targetPriority)) scratch.cardMasks[eB.ordinal()] |= CARD_E;
        if (canOverhang(sB, targetPriority)) scratch.cardMasks[sB.ordinal()] |= CARD_S;
        if (canOverhang(wB, targetPriority)) scratch.cardMasks[wB.ordinal()] |= CARD_W;

        if (canOverhang(nwB, targetPriority)) scratch.diagMasks[nwB.ordinal()] |= DIAG_NW;
        if (canOverhang(neB, targetPriority)) scratch.diagMasks[neB.ordinal()] |= DIAG_NE;
        if (canOverhang(swB, targetPriority)) scratch.diagMasks[swB.ordinal()] |= DIAG_SW;
        if (canOverhang(seB, targetPriority)) scratch.diagMasks[seB.ordinal()] |= DIAG_SE;

        for (int p = 0; p < BIOMES_BY_ASCENDING_PRIORITY.length; p++) {
            int ord = BIOMES_BY_ASCENDING_PRIORITY[p].ordinal();
            int cardMask = scratch.cardMasks[ord];
            int diagMask = scratch.diagMasks[ord];
            if (cardMask == 0 && diagMask == 0) {
                continue;
            }
            emitFramesForMask(ord, cardMask, diagMask, scratch);
        }
    }

    /**
     * Maps any 4-bit cardinal mask ({@code 0..15}) and 4-bit diagonal mask ({@code 0..15})
     * onto non-overlapping frames from the 12-frame biome transition contract.
     */
    public static void emitFramesForMask(int biomeOrd, int cardMask, int diagMask, TransitionScratch scratch) {
        switch (cardMask & 0x0F) {
            case 0 -> { /* Diagonal inner corners only */ }
            case CARD_N -> scratch.add(biomeOrd, BiomeArtRegistry.TRANS_EDGE_N);
            case CARD_E -> scratch.add(biomeOrd, BiomeArtRegistry.TRANS_EDGE_E);
            case CARD_S -> scratch.add(biomeOrd, BiomeArtRegistry.TRANS_EDGE_S);
            case CARD_W -> scratch.add(biomeOrd, BiomeArtRegistry.TRANS_EDGE_W);
            case CARD_N | CARD_W -> scratch.add(biomeOrd, BiomeArtRegistry.TRANS_CORNER_NW);
            case CARD_N | CARD_E -> scratch.add(biomeOrd, BiomeArtRegistry.TRANS_CORNER_NE);
            case CARD_S | CARD_W -> scratch.add(biomeOrd, BiomeArtRegistry.TRANS_CORNER_SW);
            case CARD_S | CARD_E -> scratch.add(biomeOrd, BiomeArtRegistry.TRANS_CORNER_SE);
            case CARD_N | CARD_S -> {
                scratch.add(biomeOrd, BiomeArtRegistry.TRANS_EDGE_N);
                scratch.add(biomeOrd, BiomeArtRegistry.TRANS_EDGE_S);
            }
            case CARD_E | CARD_W -> {
                scratch.add(biomeOrd, BiomeArtRegistry.TRANS_EDGE_E);
                scratch.add(biomeOrd, BiomeArtRegistry.TRANS_EDGE_W);
            }
            case CARD_N | CARD_E | CARD_W -> { // North U-cap: NW corner already covers N+W; E edge finishes right
                scratch.add(biomeOrd, BiomeArtRegistry.TRANS_CORNER_NW);
                scratch.add(biomeOrd, BiomeArtRegistry.TRANS_EDGE_E);
            }
            case CARD_N | CARD_E | CARD_S -> { // East U-cap
                scratch.add(biomeOrd, BiomeArtRegistry.TRANS_CORNER_NE);
                scratch.add(biomeOrd, BiomeArtRegistry.TRANS_EDGE_S);
            }
            case CARD_E | CARD_S | CARD_W -> { // South U-cap
                scratch.add(biomeOrd, BiomeArtRegistry.TRANS_CORNER_SE);
                scratch.add(biomeOrd, BiomeArtRegistry.TRANS_EDGE_W);
            }
            case CARD_N | CARD_S | CARD_W -> { // West U-cap
                scratch.add(biomeOrd, BiomeArtRegistry.TRANS_CORNER_SW);
                scratch.add(biomeOrd, BiomeArtRegistry.TRANS_EDGE_N);
            }
            case CARD_N | CARD_E | CARD_S | CARD_W -> { // 4-sided isolated island
                scratch.add(biomeOrd, BiomeArtRegistry.TRANS_CORNER_NW);
                scratch.add(biomeOrd, BiomeArtRegistry.TRANS_CORNER_SE);
            }
            default -> { }
        }

        // Suppress redundant inner diagonal nibs on corners where an orthogonal edge already covers that corner
        if ((diagMask & DIAG_NW) != 0 && (cardMask & (CARD_N | CARD_W)) == 0) {
            scratch.add(biomeOrd, BiomeArtRegistry.TRANS_INNER_NW);
        }
        if ((diagMask & DIAG_NE) != 0 && (cardMask & (CARD_N | CARD_E)) == 0) {
            scratch.add(biomeOrd, BiomeArtRegistry.TRANS_INNER_NE);
        }
        if ((diagMask & DIAG_SW) != 0 && (cardMask & (CARD_S | CARD_W)) == 0) {
            scratch.add(biomeOrd, BiomeArtRegistry.TRANS_INNER_SW);
        }
        if ((diagMask & DIAG_SE) != 0 && (cardMask & (CARD_S | CARD_E)) == 0) {
            scratch.add(biomeOrd, BiomeArtRegistry.TRANS_INNER_SE);
        }
    }

    private static boolean canOverhang(BiomeType neighborBiome, int targetPriority) {
        return neighborBiome != null && getOverhangPriority(neighborBiome) > targetPriority;
    }

    private static BiomeType resolveOverhangSourceBiome(Chunk currentChunk, WorldGrid world,
                                                        TerrainGenerator gen, int tx, int ty) {
        TileType tile = resolveActualTileWithoutLoading(currentChunk, world, gen, tx, ty);
        BiomeType biome = gen.getBiome(tx, ty);
        if (tile != biome.getPrimaryTile()) {
            return null;
        }
        if (biome == BiomeType.DESERT && gen.isRiverSand(tx, ty)) {
            return null;
        }
        return biome;
    }

    static TileType resolveActualTileWithoutLoading(Chunk currentChunk, WorldGrid world,
                                                    TerrainGenerator gen, int tx, int ty) {
        int targetCx = ChunkKey.tileToChunkX(tx);
        int targetCy = ChunkKey.tileToChunkY(ty);
        int lx = ChunkKey.localTileX(tx);
        int ly = ChunkKey.localTileY(ty);
        if (currentChunk != null && currentChunk.getChunkX() == targetCx && currentChunk.getChunkY() == targetCy) {
            return currentChunk.getLocalTile(lx, ly);
        }
        if (world != null) {
            Chunk peeked = world.peekLoadedChunk(targetCx, targetCy);
            if (peeked != null) {
                return peeked.getLocalTile(lx, ly);
            }
            TileType storedOverride = world.peekStoredTileOverride(targetCx, targetCy, lx, ly);
            if (storedOverride != null) {
                return storedOverride;
            }
        }
        return gen.sampleTileType(tx, ty);
    }
}
