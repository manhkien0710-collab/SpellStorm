package com.spellstorm.world;

import com.spellstorm.assets.AssetRegistry;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Stateless, deterministic procedural planner for E.1 static ancient ruins clusters
 * in {@link InfiniteWorld} / {@link TerrainGenerator}.
 *
 * <p>Architectural guarantees:
 * <ul>
 *   <li><b>Pure Global Macrocell Evaluation</b>: Every candidate landmark is computed strictly from
 *       {@code worldSeed}, global macrocell {@code (lmx, lmy)}, and {@link #TEMPLATE_VERSION},
 *       independent of chunk load order, mutable PRNG state, camera position, or frame time.</li>
 *   <li><b>No Cross-Chunk Generation Dependencies</b>: Evaluating terrain and protected zones uses
 *       {@link TerrainGenerator#sampleTileType(int, int)} and biome/noise math directly, never
 *       triggering neighbor {@link Chunk} loads during {@code generateChunk}.</li>
 *   <li><b>Exact Multi-Chunk Seam Partitioning</b>: Macrocells are {@value #MACROCELL_SIZE_PX} px
 *       (40 tiles, staggered against 32-tile chunks) with props stored in exact 64-bit integer global
 *       pixel coordinates. Each prop belongs to a single unique chunk via {@code Math.floorDiv},
 *       preventing duplication, clipping, or float-precision drift at seams and extreme coordinates.</li>
 *   <li><b>Protected Corridor & Zone Margins</b>: Avoids origin safe zone, {@link TileType#WATER},
 *       {@link TileType#SAND} riverbanks, {@link TileType#DIRT} roads, and bridge approaches across the
 *       full padded footprint without altering underlying {@code sampleTileType}.</li>
 * </ul>
 */
public final class AncientRuinsLandmarkPlanner {

    public static final int TEMPLATE_VERSION = 1;
    public static final int LANDMARK_DOMAIN_SALT = 0x416E6352; // "AncR"

    public static final int MACROCELL_TILES = 40;
    public static final int MACROCELL_SIZE_PX = MACROCELL_TILES * (int) TileMap.TILE_SIZE; // 1280 px
    public static final int MACROCELL_MARGIN_TILES = 8;                              // 256 px margin -> >= 512 px spacing
    public static final int MACROCELL_PLACEMENT_SPAN_TILES = MACROCELL_TILES - 2 * MACROCELL_MARGIN_TILES; // 24 tiles

    public static final int SPAWN_THRESHOLD_PERCENT = 65;

    /**
     * Maximum extent from anchor center to any prop visual/collider edge plus safety margin,
     * used to bound O(1) macrocell neighborhood queries per chunk or frustum.
     */
    public static final int LANDMARK_QUERY_PADDING_PX = 208;

    /** Minimum clearing radius around anchor where natural random decorations are suppressed. */
    public static final float CLEARING_RADIUS_PX = 156.0f;

    /** Extra prop buffer exceeding MIN_OBSTACLE_SPACING (44 px) for Poisson invariant safety across all props. */
    public static final float PROP_SOLID_EXCLUSION_RADIUS_PX = 52.0f;

    /** Half-width of unobstructed cardinal N/S/E/W approach channels extending out to approach length. */
    public static final float APPROACH_CHANNEL_HALF_WIDTH_PX = 48.0f;
    public static final float APPROACH_CHANNEL_REACH_PX = 184.0f;

    /** Keep the entire ruins cluster well clear of the origin spawn safe zone (384 px). */
    public static final double SAFE_ZONE_CLEARANCE_RADIUS_PX = TerrainGenerator.SAFE_ZONE_RADIUS + 192.0;

    /** Protected terrain check radius in tiles ([-5..+5] around anchor tile handles +-160 px footprint). */
    public static final int TERRAIN_CHECK_HALF_TILES = 5;

    /** Extended bridge-approach clearance radius in tiles ([-8..+8] -> chebyshev > 4 beyond props). */
    public static final int BRIDGE_CHECK_HALF_TILES = 8;

    public static final float DAIS_SIZE_PX = 64.0f;
    public static final int DAIS_HALF_PX = 32;

    private AncientRuinsLandmarkPlanner() {
    }

    /**
     * Immutable specification for a single vertical/surface prop belonging to an ancient ruins cluster.
     */
    public static final class LandmarkProp {
        private final long globalPxX;
        private final long globalPxY;
        private final DecoType type;
        private final boolean solid;
        private final String slotKey;
        private final long stableId;

        public LandmarkProp(long globalPxX, long globalPxY, DecoType type, boolean solid) {
            this(globalPxX, globalPxY, type, solid, "", Obstacle.NO_STABLE_ID);
        }

        public LandmarkProp(long globalPxX, long globalPxY, DecoType type, boolean solid,
                            String slotKey, long stableId) {
            this.globalPxX = globalPxX;
            this.globalPxY = globalPxY;
            this.type = Objects.requireNonNull(type, "DecoType cannot be null");
            this.solid = solid;
            this.slotKey = slotKey != null ? slotKey : "";
            this.stableId = stableId;
        }

        public long getGlobalPxX() {
            return globalPxX;
        }

        public long getGlobalPxY() {
            return globalPxY;
        }

        public DecoType getType() {
            return type;
        }

        public boolean isSolid() {
            return solid;
        }

        public String getSlotKey() {
            return slotKey;
        }

        public long getStableId() {
            return stableId;
        }

        public int getOwnerChunkX() {
            return (int) Math.floorDiv(globalPxX, (long) Chunk.CHUNK_SIZE_PX);
        }

        public int getOwnerChunkY() {
            return (int) Math.floorDiv(globalPxY, (long) Chunk.CHUNK_SIZE_PX);
        }

        public boolean belongsToChunk(int cx, int cy) {
            return getOwnerChunkX() == cx && getOwnerChunkY() == cy;
        }

        public Obstacle toLocalObstacle(int cx, int cy) {
            return toLocalObstacle(cx, cy, BiomeType.PLAINS);
        }

        public Obstacle toLocalObstacle(int cx, int cy, BiomeType biome) {
            float localX = (float) (globalPxX - (long) cx * (long) Chunk.CHUNK_SIZE_PX);
            float localY = (float) (globalPxY - (long) cy * (long) Chunk.CHUNK_SIZE_PX);
            return new Obstacle(type, localX, localY, solid, stableId, true,
                    BiomePropAppearance.resolve(biome, type, stableId, true));
        }
    }

    /**
     * Non-solid horizontal surface plaque (runic sanctuary dais) rendered below shadows and actors.
     */
    public static final class LandmarkFloorDecal {
        private final long landmarkId;
        private final AssetRegistry.TextureId textureId;
        private final long globalLeftPx;
        private final long globalTopPx;
        private final long centerGlobalPxX;
        private final long centerGlobalPxY;
        private final float width;
        private final float height;
        private final BiomeType biome;

        public LandmarkFloorDecal(long landmarkId, AssetRegistry.TextureId textureId,
                                  long globalLeftPx, long globalTopPx,
                                  long centerGlobalPxX, long centerGlobalPxY,
                                  float width, float height, BiomeType biome) {
            this.landmarkId = landmarkId;
            this.textureId = Objects.requireNonNull(textureId, "TextureId cannot be null");
            this.globalLeftPx = globalLeftPx;
            this.globalTopPx = globalTopPx;
            this.centerGlobalPxX = centerGlobalPxX;
            this.centerGlobalPxY = centerGlobalPxY;
            this.width = width;
            this.height = height;
            this.biome = biome != null ? biome : BiomeType.PLAINS;
        }

        public long getLandmarkId() {
            return landmarkId;
        }

        public AssetRegistry.TextureId getTextureId() {
            return textureId;
        }

        public long getGlobalLeftPx() {
            return globalLeftPx;
        }

        public long getGlobalTopPx() {
            return globalTopPx;
        }

        public long getCenterGlobalPxX() {
            return centerGlobalPxX;
        }

        public long getCenterGlobalPxY() {
            return centerGlobalPxY;
        }

        public float getWidth() {
            return width;
        }

        public float getHeight() {
            return height;
        }

        public BiomeType getBiome() {
            return biome;
        }

        public int getOwnerChunkX() {
            return (int) Math.floorDiv(centerGlobalPxX, (long) Chunk.CHUNK_SIZE_PX);
        }

        public int getOwnerChunkY() {
            return (int) Math.floorDiv(centerGlobalPxY, (long) Chunk.CHUNK_SIZE_PX);
        }

        public boolean isOwnedByChunk(int cx, int cy) {
            return getOwnerChunkX() == cx && getOwnerChunkY() == cy;
        }
    }

    /**
     * Mutable world-space view of a {@link LandmarkFloorDecal} populated into zero-allocation render caches.
     */
    public static final class VisibleFloorDecal {
        public long landmarkId;
        public AssetRegistry.TextureId textureId;
        public float worldX;
        public float worldY;
        public float width;
        public float height;
        public BiomeType biome;
    }

    /**
     * Immutable deterministic ancient ruins courtyard placed at global anchor coordinates.
     */
    public static final class LandmarkInstance {
        private final long landmarkId;
        private final int macrocellX;
        private final int macrocellY;
        private final long anchorGlobalPxX;
        private final long anchorGlobalPxY;
        private final int variant;
        private final BiomeType biome;
        private final LandmarkFloorDecal floorDecal;
        private final List<LandmarkProp> props;

        public LandmarkInstance(long landmarkId, int macrocellX, int macrocellY,
                                long anchorGlobalPxX, long anchorGlobalPxY,
                                int variant, BiomeType biome,
                                LandmarkFloorDecal floorDecal, List<LandmarkProp> props) {
            this.landmarkId = landmarkId;
            this.macrocellX = macrocellX;
            this.macrocellY = macrocellY;
            this.anchorGlobalPxX = anchorGlobalPxX;
            this.anchorGlobalPxY = anchorGlobalPxY;
            this.variant = variant;
            this.biome = biome;
            this.floorDecal = floorDecal;
            this.props = Collections.unmodifiableList(props);
        }

        public long getLandmarkId() {
            return landmarkId;
        }

        public int getMacrocellX() {
            return macrocellX;
        }

        public int getMacrocellY() {
            return macrocellY;
        }

        public long getAnchorGlobalPxX() {
            return anchorGlobalPxX;
        }

        public long getAnchorGlobalPxY() {
            return anchorGlobalPxY;
        }

        public int getVariant() {
            return variant;
        }

        public BiomeType getBiome() {
            return biome;
        }

        public LandmarkFloorDecal getFloorDecal() {
            return floorDecal;
        }

        public List<LandmarkProp> getProps() {
            return props;
        }
    }

    /**
     * Evaluates macrocell {@code (lmx, lmy)} purely from seed, macrocell coordinates, and template version.
     * Returns {@code null} if this macrocell rolls empty or violates any biome, safe-zone, water, road,
     * riverbank, or bridge clearance check over its full padded footprint.
     */
    public static LandmarkInstance evaluateMacrocell(TerrainGenerator generator, int lmx, int lmy) {
        if (generator == null) {
            return null;
        }

        long cellSeed = ChunkSeeder.hashChunkSeed(generator.getWorldSeed(), lmx, lmy);
        long baseSeed = ChunkSeeder.hashSalt(cellSeed, LANDMARK_DOMAIN_SALT ^ TEMPLATE_VERSION);

        long spawnPercent = (ChunkSeeder.hashSalt(baseSeed, 1) >>> 1) % 100L;
        if (spawnPercent >= SPAWN_THRESHOLD_PERCENT) {
            return null;
        }

        int offTileX = MACROCELL_MARGIN_TILES + (int) ((ChunkSeeder.hashSalt(baseSeed, 2) >>> 1) % MACROCELL_PLACEMENT_SPAN_TILES);
        int offTileY = MACROCELL_MARGIN_TILES + (int) ((ChunkSeeder.hashSalt(baseSeed, 3) >>> 1) % MACROCELL_PLACEMENT_SPAN_TILES);

        long anchorTileX = (long) lmx * (long) MACROCELL_TILES + (long) offTileX;
        long anchorTileY = (long) lmy * (long) MACROCELL_TILES + (long) offTileY;
        long ax = anchorTileX * (long) TileMap.TILE_SIZE;
        long ay = anchorTileY * (long) TileMap.TILE_SIZE;

        // 1. Spawn safe-zone exclusion (must sit well outside SAFE_ZONE_RADIUS = 384 px)
        double distSq = (double) ax * (double) ax + (double) ay * (double) ay;
        if (distSq < SAFE_ZONE_CLEARANCE_RADIUS_PX * SAFE_ZONE_CLEARANCE_RADIUS_PX) {
            return null;
        }

        // 2. Temperate grassy/forest biome suitability check (matches runic stone + moss palette)
        int anchorGx = (int) anchorTileX;
        int anchorGy = (int) anchorTileY;
        BiomeType centerBiome = generator.getBiome(anchorGx, anchorGy);
        if (centerBiome != BiomeType.PLAINS && centerBiome != BiomeType.FOREST) {
            return null;
        }

        // 3. Protected zone validation across the full padded landmark footprint (+-5 tiles = +-160 px)
        for (int dy = -TERRAIN_CHECK_HALF_TILES; dy <= TERRAIN_CHECK_HALF_TILES; dy++) {
            int gy = anchorGy + dy;
            for (int dx = -TERRAIN_CHECK_HALF_TILES; dx <= TERRAIN_CHECK_HALF_TILES; dx++) {
                int gx = anchorGx + dx;
                TileType tile = generator.sampleTileType(gx, gy);
                if (tile != TileType.GRASS
                        || generator.isRoad(gx, gy)
                        || generator.isRiverWater(gx, gy)
                        || generator.isRiverSand(gx, gy)) {
                    return null;
                }
            }
        }

        // 4. Extended bridge-approach clearance check (+-8 tiles ensures chebyshev > 4 beyond outermost props)
        for (int dy = -BRIDGE_CHECK_HALF_TILES; dy <= BRIDGE_CHECK_HALF_TILES; dy++) {
            int gy = anchorGy + dy;
            for (int dx = -BRIDGE_CHECK_HALF_TILES; dx <= BRIDGE_CHECK_HALF_TILES; dx++) {
                if (Math.abs(dx) <= TERRAIN_CHECK_HALF_TILES && Math.abs(dy) <= TERRAIN_CHECK_HALF_TILES) {
                    continue;
                }
                if (generator.sampleTileType(anchorGx + dx, gy).isBridge()) {
                    return null;
                }
            }
        }

        long landmarkId = ChunkSeeder.hashSalt(baseSeed, 4);
        int variant = (int) ((ChunkSeeder.hashSalt(baseSeed, 5) >>> 1) & 3L);

        LandmarkFloorDecal floorDecal = new LandmarkFloorDecal(
                landmarkId,
                AssetRegistry.TextureId.ARENA_FLOOR,
                ax - DAIS_HALF_PX,
                ay - DAIS_HALF_PX,
                ax,
                ay,
                DAIS_SIZE_PX,
                DAIS_SIZE_PX,
                centerBiome
        );

        List<LandmarkProp> props = buildClusterProps(generator.getWorldSeed(), landmarkId, ax, ay, variant);
        return new LandmarkInstance(landmarkId, lmx, lmy, ax, ay, variant, centerBiome, floorDecal, props);
    }

    private static LandmarkProp createLandmarkProp(long worldSeed, long landmarkId, String slotKey,
                                                   long globalPxX, long globalPxY, DecoType type, boolean solid) {
        long stableId = ChunkSeeder.computeLandmarkPropId(worldSeed, TEMPLATE_VERSION, landmarkId, slotKey, type.getId());
        return new LandmarkProp(globalPxX, globalPxY, type, solid, slotKey, stableId);
    }

    private static List<LandmarkProp> buildClusterProps(long worldSeed, long landmarkId, long ax, long ay, int variant) {
        List<LandmarkProp> props = new ArrayList<>(12);
        long sx = ((variant & 1) == 0) ? 1L : -1L;
        boolean altFoliage = ((variant >> 1) & 1) != 0;

        // Four corner ruined rune pillars (DecoType.RUINS: r=14, offY=-10), leaving clear N/S (84 px) & E/W (92 px) corridors
        props.add(createLandmarkProp(worldSeed, landmarkId, "pillar_nw", ax - 56L, ay - 46L, DecoType.RUINS, true));
        props.add(createLandmarkProp(worldSeed, landmarkId, "pillar_ne", ax + 56L, ay - 46L, DecoType.RUINS, true));
        props.add(createLandmarkProp(worldSeed, landmarkId, "pillar_sw", ax - 56L, ay + 74L, DecoType.RUINS, true));
        props.add(createLandmarkProp(worldSeed, landmarkId, "pillar_se", ax + 56L, ay + 74L, DecoType.RUINS, true));

        // Flanking collapsed mossy rune boulders (DecoType.ROCK_LARGE: r=14, offY=-6), diagonally mirrored by variant
        props.add(createLandmarkProp(worldSeed, landmarkId, "rock_large_nw", ax - sx * 108L, ay - 62L, DecoType.ROCK_LARGE, true));
        props.add(createLandmarkProp(worldSeed, landmarkId, "rock_large_se", ax + sx * 108L, ay + 82L, DecoType.ROCK_LARGE, true));

        // Flanking outer weathered rocks (DecoType.ROCK: r=9, offY=-4)
        props.add(createLandmarkProp(worldSeed, landmarkId, "rock_outer_ne", ax + sx * 98L, ay - 82L, DecoType.ROCK, true));
        props.add(createLandmarkProp(worldSeed, landmarkId, "rock_outer_sw", ax - sx * 102L, ay + 98L, DecoType.ROCK, true));

        // Overgrown non-solid courtyard flora hugging masonry edges without narrowing gates (>= 50 px apart)
        props.add(createLandmarkProp(worldSeed, landmarkId, "bush_north", ax - sx * 64L, ay - 96L, DecoType.BUSH, false));
        props.add(createLandmarkProp(worldSeed, landmarkId, "bush_south", ax + sx * 64L, ay + 124L, DecoType.BUSH, false));
        if (!altFoliage) {
            props.add(createLandmarkProp(worldSeed, landmarkId, "foliage_east", ax + sx * 128L, ay - 42L, DecoType.BUSH, false));
            props.add(createLandmarkProp(worldSeed, landmarkId, "foliage_west", ax - sx * 120L, ay + 48L, DecoType.LOG, false));
        } else {
            props.add(createLandmarkProp(worldSeed, landmarkId, "foliage_west", ax - sx * 120L, ay + 48L, DecoType.BUSH, false));
            props.add(createLandmarkProp(worldSeed, landmarkId, "foliage_east", ax + sx * 128L, ay - 42L, DecoType.LOG, false));
        }

        props.sort(Comparator.comparingLong(LandmarkProp::getGlobalPxY)
                .thenComparingLong(LandmarkProp::getGlobalPxX)
                .thenComparingInt(p -> p.getType().getId()));
        return props;
    }

    /**
     * Returns all landmarks whose padded bounding envelope can intersect chunk {@code (cx, cy)}.
     * Query range is bounded O(1) (at most 2x2 macrocells per chunk) using 64-bit integer coordinates.
     */
    public static List<LandmarkInstance> getLandmarksForChunk(TerrainGenerator generator, int cx, int cy) {
        List<LandmarkInstance> out = new ArrayList<>(4);
        collectLandmarksForChunk(generator, cx, cy, out);
        return out;
    }

    public static void collectLandmarksForChunk(TerrainGenerator generator, int cx, int cy, List<LandmarkInstance> out) {
        out.clear();
        if (generator == null) {
            return;
        }
        long chunkMinPxX = (long) cx * (long) Chunk.CHUNK_SIZE_PX;
        long chunkMaxPxX = chunkMinPxX + (long) Chunk.CHUNK_SIZE_PX - 1L;
        long chunkMinPxY = (long) cy * (long) Chunk.CHUNK_SIZE_PX;
        long chunkMaxPxY = chunkMinPxY + (long) Chunk.CHUNK_SIZE_PX - 1L;

        int minLmx = (int) Math.floorDiv(chunkMinPxX - LANDMARK_QUERY_PADDING_PX, (long) MACROCELL_SIZE_PX);
        int maxLmx = (int) Math.floorDiv(chunkMaxPxX + LANDMARK_QUERY_PADDING_PX, (long) MACROCELL_SIZE_PX);
        int minLmy = (int) Math.floorDiv(chunkMinPxY - LANDMARK_QUERY_PADDING_PX, (long) MACROCELL_SIZE_PX);
        int maxLmy = (int) Math.floorDiv(chunkMaxPxY + LANDMARK_QUERY_PADDING_PX, (long) MACROCELL_SIZE_PX);

        for (int lmy = minLmy; lmy <= maxLmy; lmy++) {
            for (int lmx = minLmx; lmx <= maxLmx; lmx++) {
                LandmarkInstance instance = evaluateMacrocell(generator, lmx, lmy);
                if (instance != null) {
                    out.add(instance);
                }
            }
        }
    }

    /**
     * Collects landmark floor decals whose center belongs uniquely to chunk {@code (cx, cy)}.
     */
    public static List<LandmarkFloorDecal> getOwnedFloorDecalsForChunk(TerrainGenerator generator, int cx, int cy) {
        if (generator == null) {
            return Collections.emptyList();
        }
        long chunkMinPxX = (long) cx * (long) Chunk.CHUNK_SIZE_PX;
        long chunkMaxPxX = chunkMinPxX + (long) Chunk.CHUNK_SIZE_PX - 1L;
        long chunkMinPxY = (long) cy * (long) Chunk.CHUNK_SIZE_PX;
        long chunkMaxPxY = chunkMinPxY + (long) Chunk.CHUNK_SIZE_PX - 1L;

        int minLmx = (int) Math.floorDiv(chunkMinPxX, (long) MACROCELL_SIZE_PX);
        int maxLmx = (int) Math.floorDiv(chunkMaxPxX, (long) MACROCELL_SIZE_PX);
        int minLmy = (int) Math.floorDiv(chunkMinPxY, (long) MACROCELL_SIZE_PX);
        int maxLmy = (int) Math.floorDiv(chunkMaxPxY, (long) MACROCELL_SIZE_PX);

        List<LandmarkFloorDecal> decals = null;
        for (int lmy = minLmy; lmy <= maxLmy; lmy++) {
            for (int lmx = minLmx; lmx <= maxLmx; lmx++) {
                LandmarkInstance instance = evaluateMacrocell(generator, lmx, lmy);
                if (instance != null && instance.getFloorDecal().isOwnedByChunk(cx, cy)) {
                    if (decals == null) {
                        decals = new ArrayList<>(2);
                    }
                    decals.add(instance.getFloorDecal());
                }
            }
        }
        return (decals != null) ? decals : Collections.emptyList();
    }

    /**
     * Suppresses random background decorations inside any landmark's courtyard clearing,
     * cardinal entrance approaches, or solid-prop Poisson exclusion radii.
     */
    public static boolean shouldSuppressNaturalDecoration(List<LandmarkInstance> nearbyLandmarks,
                                                          double globalPxX, double globalPxY) {
        if (nearbyLandmarks == null || nearbyLandmarks.isEmpty()) {
            return false;
        }
        final double clearingSq = (double) CLEARING_RADIUS_PX * (double) CLEARING_RADIUS_PX;
        final double propExclSq = (double) PROP_SOLID_EXCLUSION_RADIUS_PX * (double) PROP_SOLID_EXCLUSION_RADIUS_PX;

        for (int i = 0; i < nearbyLandmarks.size(); i++) {
            LandmarkInstance lm = nearbyLandmarks.get(i);
            double dx = globalPxX - (double) lm.anchorGlobalPxX;
            double dy = globalPxY - (double) lm.anchorGlobalPxY;

            if (dx * dx + dy * dy < clearingSq) {
                return true;
            }
            if ((Math.abs(dx) < APPROACH_CHANNEL_HALF_WIDTH_PX && Math.abs(dy) < APPROACH_CHANNEL_REACH_PX)
                    || (Math.abs(dy) < APPROACH_CHANNEL_HALF_WIDTH_PX && Math.abs(dx) < APPROACH_CHANNEL_REACH_PX)) {
                return true;
            }
            List<LandmarkProp> props = lm.props;
            for (int j = 0; j < props.size(); j++) {
                LandmarkProp prop = props.get(j);
                double pdx = globalPxX - (double) prop.globalPxX;
                double pdy = globalPxY - (double) prop.globalPxY;
                if (pdx * pdx + pdy * pdy < propExclSq) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Deterministic spiral search for the nearest placed ruins landmark around {@code (startLmx, startLmy)}.
     * Returns {@code null} if none exists within {@code maxMacrocellRadius}.
     */
    public static LandmarkInstance findNearestLandmark(TerrainGenerator generator, int startLmx, int startLmy,
                                                         int maxMacrocellRadius) {
        if (generator == null || maxMacrocellRadius < 0) {
            return null;
        }
        for (int ring = 0; ring <= maxMacrocellRadius; ring++) {
            for (int dy = -ring; dy <= ring; dy++) {
                for (int dx = -ring; dx <= ring; dx++) {
                    if (Math.abs(dx) != ring && Math.abs(dy) != ring) {
                        continue;
                    }
                    LandmarkInstance instance = evaluateMacrocell(generator, startLmx + dx, startLmy + dy);
                    if (instance != null) {
                        return instance;
                    }
                }
            }
        }
        return null;
    }

    /**
     * Returns {@code true} when at least one prop or floor decal of {@code landmark} sits across
     * more than one chunk boundary (either X seam, Y seam, or 4-way corner).
     */
    public static boolean spansMultipleChunks(LandmarkInstance landmark) {
        if (landmark == null) {
            return false;
        }
        int baseCx = (int) Math.floorDiv(landmark.anchorGlobalPxX, (long) Chunk.CHUNK_SIZE_PX);
        int baseCy = (int) Math.floorDiv(landmark.anchorGlobalPxY, (long) Chunk.CHUNK_SIZE_PX);
        for (LandmarkProp p : landmark.props) {
            if (p.getOwnerChunkX() != baseCx || p.getOwnerChunkY() != baseCy) {
                return true;
            }
        }
        return false;
    }
}
