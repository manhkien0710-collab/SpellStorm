package com.spellstorm.world;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.spellstorm.assets.BiomeArtRegistry;
import com.spellstorm.assets.TextureManager;
import com.spellstorm.assets.TextureManager.CompleteSheetId;
import com.spellstorm.math.CollisionUtils;
import com.spellstorm.math.Vector2D;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * High-performance spatial chunk implementation representing a 32x32 tile unit (1024x1024 px).
 *
 * <p>Key architectural properties:
 * <ul>
 *   <li><b>Flat 1024-byte array</b>: O(1) cache-optimal tile access with minimal memory overhead (~1.25 KB total instance footprint).</li>
 *   <li><b>Chunk-local coordinate frame</b>: Terrain and natural obstacles are stored in chunk-local space [0, 1024) px, rendering chunks invariant under floating-origin rebasing.</li>
 *   <li><b>Continuous traversability</b>: Circle-AABB tests against solid tiles and circle-circle tests against solid obstacles matching {@link TileMap#isTraversable}.</li>
 *   <li><b>Sparse delta integration</b>: In-place tile mutation, reverse-order obstacle suppression, and persistent pickup restoration from {@link ChunkDelta}.</li>
 *   <li><b>Headless-safe rendering</b>: Safely no-ops when {@code Gdx.gl == null || batch == null}, matching LibGDX headless testing requirements.</li>
 * </ul>
 */
public class ChunkImpl implements Chunk {

    private static final float WATER_FRAME_DURATION = 0.16f;

    private final int chunkX;
    private final int chunkY;
    private final long chunkKey;
    private final byte[] tiles;
    private final List<Obstacle> obstacles;
    private final List<ChunkDelta.SavedPickup> persistentPickups;
    private final List<ChunkDelta.SavedEntityState> persistentEntities;

    private boolean proceduralProvenanceSet = false;
    private long proceduralWorldSeed = 0L;
    private int proceduralGenerationVersion = 0;
    private int proceduralTemplateVersion = 0;
    private boolean landmarkLayoutDiverged = false;
    private final Set<Long> appliedRemovedObstacleIds = new HashSet<>(4);
    private final BitSet appliedLegacyRemovedIndices = new BitSet();

    private List<Obstacle> cachedWorldObstacles;
    private long cachedOriginX = Long.MIN_VALUE;
    private long cachedOriginY = Long.MIN_VALUE;

    private static final AtomicLong BORDER_VERSION_SEQ = new AtomicLong(1L);

    // Per-edge monotonic version tokens for O(1) neighbor border cache invalidation
    private long northEdgeVersion = nextBorderVersion();
    private long eastEdgeVersion = nextBorderVersion();
    private long southEdgeVersion = nextBorderVersion();
    private long westEdgeVersion = nextBorderVersion();

    private static final BiomeType[] BIOME_VALUES = BiomeType.values();
    private static final ThreadLocal<BiomeTerrainAppearance.TransitionScratch> BIOME_TRANS_SCRATCH =
            ThreadLocal.withInitial(BiomeTerrainAppearance.TransitionScratch::new);

    // Lazy bounded per-chunk render cache (allocated ONLY on prepareRenderCache / tinted draw)
    private byte[] cachedVariantFrames;
    private int[] cachedTileTints;
    private byte[] cachedTransitionMasks;
    private int[] cachedTransitionTints;
    private boolean hasAnyCachedTransitions = false;
    private byte[] cachedBiomeGroundAtlas;
    private byte[] cachedBiomeGroundFrame;
    private byte[] cachedBiomeTransPerTileCounts;
    private short[] cachedBiomeTransTileIdx;
    private byte[] cachedBiomeTransPacked;
    private int cachedBiomeTransCount = 0;
    private Autotiler cachedAutotiler;
    private WorldGrid cachedWorld;
    private long cachedNeighborNorthVer;
    private long cachedNeighborEastVer;
    private long cachedNeighborSouthVer;
    private long cachedNeighborWestVer;
    private long cachedNeighborNWVer;
    private long cachedNeighborNEVer;
    private long cachedNeighborSWVer;
    private long cachedNeighborSEVer;
    private boolean renderCacheDirty = true;

    private static long nextBorderVersion() {
        return BORDER_VERSION_SEQ.getAndIncrement();
    }

    /**
     * Constructs a chunk initialized with all {@link TileType#GRASS} tiles.
     */
    public ChunkImpl(int chunkX, int chunkY) {
        this.chunkX = chunkX;
        this.chunkY = chunkY;
        this.chunkKey = ChunkKey.of(chunkX, chunkY);
        this.tiles = new byte[TILE_COUNT];
        // TileType.GRASS.getId() == 0, default byte[] initialization is already 0
        this.obstacles = new ArrayList<>(8);
        this.persistentPickups = new ArrayList<>(2);
        this.persistentEntities = new ArrayList<>(1);
    }

    /**
     * Constructs a chunk with initial tile data and obstacles.
     */
    public ChunkImpl(int chunkX, int chunkY, byte[] initialTiles, List<Obstacle> initialObstacles) {
        this.chunkX = chunkX;
        this.chunkY = chunkY;
        this.chunkKey = ChunkKey.of(chunkX, chunkY);
        this.tiles = new byte[TILE_COUNT];
        if (initialTiles != null) {
            System.arraycopy(initialTiles, 0, this.tiles, 0, Math.min(initialTiles.length, TILE_COUNT));
        }
        this.obstacles = initialObstacles != null ? new ArrayList<>(initialObstacles) : new ArrayList<>(8);
        this.persistentPickups = new ArrayList<>(2);
        this.persistentEntities = new ArrayList<>(1);
    }

    @Override
    public int getChunkX() {
        return chunkX;
    }

    @Override
    public int getChunkY() {
        return chunkY;
    }

    @Override
    public long getChunkKey() {
        return chunkKey;
    }

    @Override
    public TileType getLocalTile(int lx, int ly) {
        if (lx < 0 || lx >= CHUNK_TILES || ly < 0 || ly >= CHUNK_TILES) {
            return TileType.WATER; // Boundary containment fallback matching TileMap.tileAt
        }
        return TileType.fromId(tiles[(ly << 5) | lx] & 0xFF);
    }

    @Override
    public void setLocalTile(int lx, int ly, TileType type) {
        if (lx >= 0 && lx < CHUNK_TILES && ly >= 0 && ly < CHUNK_TILES) {
            tiles[(ly << 5) | lx] = (byte) (type != null ? type.getId() : TileType.GRASS.getId());
            bumpBorderVersionsForLocalTile(lx, ly);
            renderCacheDirty = true;
        }
    }

    @Override
    public byte[] getTileData() {
        return tiles;
    }

    @Override
    public List<Obstacle> getObstacles() {
        return Collections.unmodifiableList(obstacles);
    }

    @Override
    public List<Obstacle> getWorldObstacles(long originShiftX, long originShiftY) {
        if (cachedWorldObstacles != null && cachedOriginX == originShiftX && cachedOriginY == originShiftY) {
            return cachedWorldObstacles;
        }
        cachedOriginX = originShiftX;
        cachedOriginY = originShiftY;
        float chunkOriginX = (float) (((long) chunkX * (long) CHUNK_SIZE_PX) - originShiftX);
        float chunkOriginY = (float) (((long) chunkY * (long) CHUNK_SIZE_PX) - originShiftY);
        List<Obstacle> list = new ArrayList<>(obstacles.size());
        for (int i = 0; i < obstacles.size(); i++) {
            Obstacle o = obstacles.get(i);
            list.add(o.withPosition(chunkOriginX + o.getPosition().x, chunkOriginY + o.getPosition().y));
        }
        this.cachedWorldObstacles = Collections.unmodifiableList(list);
        return this.cachedWorldObstacles;
    }

    @Override
    public int getObstacleCount() {
        return obstacles.size();
    }

    @Override
    public Obstacle getObstacle(int index) {
        return obstacles.get(index);
    }

    @Override
    public void addObstacle(Obstacle obstacle) {
        if (obstacle != null) {
            obstacles.add(obstacle);
            cachedWorldObstacles = null;
        }
    }

    @Override
    public boolean collidesWithLocalObstacle(float localX, float localY, float radius) {
        if (radius < 0.0f) {
            return false;
        }

        for (int i = 0; i < obstacles.size(); i++) {
            Obstacle obs = obstacles.get(i);
            if (!obs.isSolid() || obs.getCollisionRadius() <= 0.0f) {
                continue;
            }
            Vector2D colCenter = obs.getCollisionCenter();
            float obsX = colCenter.x;
            float obsY = colCenter.y;

            float totalRadius = radius + obs.getCollisionRadius();
            float dx = localX - obsX;
            float dy = localY - obsY;

            // Strict inequality matching TileMap.java and C++ reference TileMap.cpp:176
            if ((dx * dx + dy * dy) < (totalRadius * totalRadius)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Evaluates whether an entity circle of given radius can legally occupy (localX, localY)
     * within this chunk's local spatial coordinate frame.
     *
     * <p>Two-phase validation:
     * <ol>
     *   <li>Circle-AABB test against local solid tiles (e.g. {@link TileType#WATER}).</li>
     *   <li>Circle-circle test against local solid environmental obstacles.</li>
     * </ol>
     */
    @Override
    public boolean isTraversableLocal(float localX, float localY, float radius) {
        if (radius < 0.0f) {
            return false;
        }

        // 1. Circle-AABB test against overlapping local tiles
        int minLx = Math.max(0, (int) Math.floor((localX - radius) / TileMap.TILE_SIZE));
        int maxLx = Math.min(CHUNK_TILES - 1, (int) Math.floor((localX + radius) / TileMap.TILE_SIZE));
        int minLy = Math.max(0, (int) Math.floor((localY - radius) / TileMap.TILE_SIZE));
        int maxLy = Math.min(CHUNK_TILES - 1, (int) Math.floor((localY + radius) / TileMap.TILE_SIZE));

        for (int ly = minLy; ly <= maxLy; ly++) {
            int rowOffset = ly << 5;
            for (int lx = minLx; lx <= maxLx; lx++) {
                TileType tile = TileType.fromId(tiles[rowOffset | lx] & 0xFF);
                if (tile.isSolid()) {
                    float tileLeft = lx * TileMap.TILE_SIZE;
                    float tileTop = ly * TileMap.TILE_SIZE;
                    if (CollisionUtils.checkCircleVsAABB(localX, localY, radius, tileLeft, tileTop,
                            TileMap.TILE_SIZE, TileMap.TILE_SIZE)) {
                        return false;
                    }
                }
            }
        }

        // 2. Circle-circle test against local solid obstacles
        return !collidesWithLocalObstacle(localX, localY, radius);
    }

    void setProceduralProvenance(long worldSeed, int generationVersion, int templateVersion, boolean landmarkLayoutDiverged) {
        this.proceduralProvenanceSet = true;
        this.proceduralWorldSeed = worldSeed;
        this.proceduralGenerationVersion = generationVersion;
        this.proceduralTemplateVersion = templateVersion;
        this.landmarkLayoutDiverged = landmarkLayoutDiverged;
        // Clean procedural edges match unloaded sampleTileType fallback (0L) until mutated by setLocalTile/applyDelta
        this.northEdgeVersion = 0L;
        this.eastEdgeVersion = 0L;
        this.southEdgeVersion = 0L;
        this.westEdgeVersion = 0L;
    }

    @Override
    public boolean hasProceduralProvenance() {
        return proceduralProvenanceSet;
    }

    public boolean hasLandmarkLayoutDivergence() {
        return landmarkLayoutDiverged;
    }

    public long getProceduralWorldSeed() {
        return proceduralWorldSeed;
    }

    public int getProceduralGenerationVersion() {
        return proceduralGenerationVersion;
    }

    public int getProceduralTemplateVersion() {
        return proceduralTemplateVersion;
    }

    public boolean removeObstacleByStableId(long stableId) {
        if (stableId == Obstacle.NO_STABLE_ID) {
            return false;
        }
        appliedRemovedObstacleIds.add(stableId);
        boolean anyRemoved = false;
        for (int i = obstacles.size() - 1; i >= 0; i--) {
            Obstacle obs = obstacles.get(i);
            if (obs != null && obs.getStableId() == stableId) {
                obstacles.remove(i);
                anyRemoved = true;
            }
        }
        if (anyRemoved) {
            cachedWorldObstacles = null;
        }
        return anyRemoved;
    }

    public Set<Long> getAppliedRemovedObstacleIds() {
        return Collections.unmodifiableSet(appliedRemovedObstacleIds);
    }

    /**
     * Creates an independent deep snapshot of this chunk for off-live atomic staging.
     */
    ChunkImpl copySnapshot() {
        ChunkImpl copy = new ChunkImpl(chunkX, chunkY);
        copy.restoreFrom(this);
        return copy;
    }

    /**
     * Atomically replaces this chunk's live state (tiles, obstacles, payloads, provenance,
     * and applied tombstone tracking) with {@code source} in place, invalidating resident
     * render caches, world-obstacle caches, and all 4 boundary edge versions (RT-005).
     */
    void restoreFrom(ChunkImpl source) {
        if (source == null || source == this) {
            return;
        }
        System.arraycopy(source.tiles, 0, this.tiles, 0, TILE_COUNT);
        this.northEdgeVersion = nextBorderVersion();
        this.eastEdgeVersion = nextBorderVersion();
        this.southEdgeVersion = nextBorderVersion();
        this.westEdgeVersion = nextBorderVersion();
        this.renderCacheDirty = true;

        this.obstacles.clear();
        this.obstacles.addAll(source.obstacles);
        this.cachedWorldObstacles = null;

        this.persistentPickups.clear();
        this.persistentPickups.addAll(source.persistentPickups);
        this.persistentEntities.clear();
        this.persistentEntities.addAll(source.persistentEntities);

        this.proceduralProvenanceSet = source.proceduralProvenanceSet;
        this.proceduralWorldSeed = source.proceduralWorldSeed;
        this.proceduralGenerationVersion = source.proceduralGenerationVersion;
        this.proceduralTemplateVersion = source.proceduralTemplateVersion;
        this.landmarkLayoutDiverged = source.landmarkLayoutDiverged;

        this.appliedRemovedObstacleIds.clear();
        this.appliedRemovedObstacleIds.addAll(source.appliedRemovedObstacleIds);
        this.appliedLegacyRemovedIndices.clear();
        this.appliedLegacyRemovedIndices.or(source.appliedLegacyRemovedIndices);
    }

    /**
     * Applies sparse mutable modifications from {@link ChunkDelta} to this chunk.
     * Enforces versioned identity & validation via {@link #applyDeltaWithResult(ChunkDelta)}.
     */
    @Override
    public void applyDelta(ChunkDelta delta) {
        applyDeltaWithResult(delta);
    }

    @Override
    public ChunkDeltaResult applyDeltaWithResult(ChunkDelta delta) {
        if (delta == null) {
            return new ChunkDeltaResult(ChunkDeltaResult.Status.NO_OP_EMPTY, null, "Null delta");
        }
        int schema = delta.getSchemaVersion();
        if (schema < ChunkDelta.LEGACY_SCHEMA_VERSION || schema > ChunkDelta.CURRENT_SCHEMA_VERSION) {
            return new ChunkDeltaResult(ChunkDeltaResult.Status.REJECTED_UNSUPPORTED_SCHEMA,
                    ChunkDelta.frozenCopyOf(delta),
                    "Unsupported ChunkDelta schemaVersion=" + schema);
        }
        if (delta.getChunkKey() != this.chunkKey) {
            return new ChunkDeltaResult(ChunkDeltaResult.Status.REJECTED_CHUNK_MISMATCH,
                    ChunkDelta.frozenCopyOf(delta),
                    "ChunkKey mismatch: delta=" + ChunkKey.toString(delta.getChunkKey())
                            + " target=" + ChunkKey.toString(this.chunkKey));
        }

        if (schema >= ChunkDelta.CURRENT_SCHEMA_VERSION) {
            if (!delta.isWorldIdentitySpecified() || delta.hasLegacyIndexRemovals()) {
                return new ChunkDeltaResult(ChunkDeltaResult.Status.REJECTED_INVALID_DELTA,
                        ChunkDelta.frozenCopyOf(delta),
                        "Versioned ChunkDelta requires world identity and forbids legacy index removals");
            }
            if (proceduralProvenanceSet) {
                if (delta.getWorldSeed() != proceduralWorldSeed) {
                    return new ChunkDeltaResult(ChunkDeltaResult.Status.REJECTED_SEED_MISMATCH,
                            ChunkDelta.frozenCopyOf(delta),
                            "WorldSeed mismatch: delta=" + delta.getWorldSeed() + " chunk=" + proceduralWorldSeed);
                }
                if (delta.getGenerationVersion() != proceduralGenerationVersion) {
                    return new ChunkDeltaResult(ChunkDeltaResult.Status.REJECTED_GENERATION_MISMATCH,
                            ChunkDelta.frozenCopyOf(delta),
                            "GenerationVersion mismatch: delta=" + delta.getGenerationVersion()
                                    + " chunk=" + proceduralGenerationVersion);
                }
                if (delta.getTemplateVersion() != proceduralTemplateVersion) {
                    return new ChunkDeltaResult(ChunkDeltaResult.Status.REJECTED_TEMPLATE_MISMATCH,
                            ChunkDelta.frozenCopyOf(delta),
                            "TemplateVersion mismatch: delta=" + delta.getTemplateVersion()
                                    + " chunk=" + proceduralTemplateVersion);
                }
            }
        } else {
            if (delta.hasObstacleIdRemovals()) {
                return new ChunkDeltaResult(ChunkDeltaResult.Status.REJECTED_INVALID_DELTA,
                        ChunkDelta.frozenCopyOf(delta),
                        "Legacy schema v1 cannot carry V2 stable-ID obstacle tombstones");
            }
            if (proceduralProvenanceSet) {
                if (!delta.isWorldIdentitySpecified()) {
                    if (delta.isEmpty()) {
                        return new ChunkDeltaResult(ChunkDeltaResult.Status.NO_OP_EMPTY, null, "Empty legacy no-op delta");
                    }
                    return new ChunkDeltaResult(ChunkDeltaResult.Status.QUARANTINED_UNKNOWN_LEGACY,
                            ChunkDelta.frozenCopyOf(delta),
                            "Legacy delta lacks worldSeed/generationVersion provenance on procedural chunk");
                }
                if (delta.getWorldSeed() != proceduralWorldSeed) {
                    return new ChunkDeltaResult(ChunkDeltaResult.Status.REJECTED_SEED_MISMATCH,
                            ChunkDelta.frozenCopyOf(delta),
                            "Legacy delta seed mismatch: delta=" + delta.getWorldSeed() + " chunk=" + proceduralWorldSeed);
                }
                if (delta.getGenerationVersion() == ChunkDelta.UNKNOWN_VERSION) {
                    return new ChunkDeltaResult(ChunkDeltaResult.Status.QUARANTINED_UNKNOWN_LEGACY,
                            ChunkDelta.frozenCopyOf(delta),
                            "Legacy delta has UNKNOWN_VERSION generation (0); cannot verify compatibility");
                }
                if (delta.getGenerationVersion() != proceduralGenerationVersion) {
                    return new ChunkDeltaResult(ChunkDeltaResult.Status.REJECTED_GENERATION_MISMATCH,
                            ChunkDelta.frozenCopyOf(delta),
                            "Legacy generationVersion mismatch: delta=" + delta.getGenerationVersion()
                                    + " chunk=" + proceduralGenerationVersion);
                }
                if (delta.getLegacyProvenance() != ChunkDelta.LegacyProvenance.PRE_LANDMARK_LAYOUT) {
                    return new ChunkDeltaResult(ChunkDeltaResult.Status.QUARANTINED_UNKNOWN_LEGACY,
                            ChunkDelta.frozenCopyOf(delta),
                            "Legacy delta lacks PRE_LANDMARK_LAYOUT provenance");
                }
                if (delta.hasLegacyIndexRemovals() && landmarkLayoutDiverged) {
                    return new ChunkDeltaResult(ChunkDeltaResult.Status.QUARANTINED_INCOMPATIBLE_LEGACY,
                            ChunkDelta.frozenCopyOf(delta),
                            "Legacy pre-landmark index removal incompatible with landmark-altered chunk");
                }
            }
        }

        if (delta.isEmpty()) {
            return new ChunkDeltaResult(ChunkDeltaResult.Status.NO_OP_EMPTY, null, "Empty delta");
        }

        // Pre-validate all tile IDs, indices, and legacy obstacle indices BEFORE mutating chunk state
        for (Map.Entry<Short, Byte> entry : delta.getTileModifications().entrySet()) {
            int idx = entry.getKey() & 0xFFFF;
            int rawId = entry.getValue() & 0xFF;
            if (idx < 0 || idx >= TILE_COUNT || rawId > TileType.BRIDGE_V.getId()) {
                return new ChunkDeltaResult(ChunkDeltaResult.Status.REJECTED_INVALID_TILE,
                        ChunkDelta.frozenCopyOf(delta),
                        "Invalid tile modification idx=" + idx + " tileId=" + rawId);
            }
        }

        BitSet legacyToRemove = null;
        if (schema == ChunkDelta.LEGACY_SCHEMA_VERSION && delta.hasLegacyIndexRemovals()) {
            legacyToRemove = delta.copyLegacyRemovedObstacleIndices();
            legacyToRemove.andNot(appliedLegacyRemovedIndices);
            for (int idx = legacyToRemove.nextSetBit(0); idx >= 0; idx = legacyToRemove.nextSetBit(idx + 1)) {
                if (idx >= obstacles.size()) {
                    return new ChunkDeltaResult(ChunkDeltaResult.Status.QUARANTINED_INCOMPATIBLE_LEGACY,
                            ChunkDelta.frozenCopyOf(delta),
                            "Legacy obstacle index " + idx + " out of bounds for chunk (size=" + obstacles.size() + ")");
                }
                if (proceduralProvenanceSet) {
                    Obstacle targetObs = obstacles.get(idx);
                    if (targetObs == null || !targetObs.hasStableId()) {
                        return new ChunkDeltaResult(ChunkDeltaResult.Status.QUARANTINED_INCOMPATIBLE_LEGACY,
                                ChunkDelta.frozenCopyOf(delta),
                                "Legacy obstacle at index " + idx + " lacks procedural stableId");
                    }
                }
            }
        }

        String attachErr = WorldSaveCodec.validateSnapshotAttachments(delta);
        if (attachErr != null) {
            return new ChunkDeltaResult(ChunkDeltaResult.Status.REJECTED_INVALID_DELTA,
                    ChunkDelta.frozenCopyOf(delta), attachErr);
        }

        // Apply tile edits via tracked setLocalTile path (maintains RT-005 edge versions & dirty flag)
        for (Map.Entry<Short, Byte> entry : delta.getTileModifications().entrySet()) {
            int idx = entry.getKey() & 0xFFFF;
            int lx = idx & (CHUNK_TILES - 1);
            int ly = idx >>> 5;
            setLocalTile(lx, ly, TileType.fromId(entry.getValue() & 0xFF));
        }

        boolean adaptedLegacy = false;
        if (schema >= ChunkDelta.CURRENT_SCHEMA_VERSION) {
            Set<Long> removedIds = delta.getRemovedObstacleIds();
            if (!removedIds.isEmpty()) {
                appliedRemovedObstacleIds.addAll(removedIds);
                boolean anyRemoved = false;
                for (int i = obstacles.size() - 1; i >= 0; i--) {
                    Obstacle obs = obstacles.get(i);
                    if (obs != null && obs.hasStableId() && removedIds.contains(obs.getStableId())) {
                        obstacles.remove(i);
                        anyRemoved = true;
                    }
                }
                if (anyRemoved) {
                    cachedWorldObstacles = null;
                }
            }
        } else if (legacyToRemove != null) {
            boolean anyRemoved = false;
            for (int i = obstacles.size() - 1; i >= 0; i--) {
                if (legacyToRemove.get(i)) {
                    Obstacle removed = obstacles.remove(i);
                    if (removed != null && removed.hasStableId()) {
                        appliedRemovedObstacleIds.add(removed.getStableId());
                    }
                    anyRemoved = true;
                }
            }
            appliedLegacyRemovedIndices.or(legacyToRemove);
            if (anyRemoved) {
                cachedWorldObstacles = null;
            }
            if (proceduralProvenanceSet) {
                adaptedLegacy = true;
            }
        }

        if (delta.hasPickupSnapshot()) {
            persistentPickups.clear();
            persistentPickups.addAll(delta.getPersistentPickups());
        }
        if (delta.hasEntitySnapshot()) {
            persistentEntities.clear();
            persistentEntities.addAll(delta.getPersistentEntities());
        }

        ChunkDeltaResult.Status okStatus = adaptedLegacy
                ? ChunkDeltaResult.Status.APPLIED_LEGACY_ADAPTED
                : ChunkDeltaResult.Status.APPLIED;
        return new ChunkDeltaResult(okStatus, ChunkDelta.frozenCopyOf(delta), "Applied chunk delta cleanly");
    }

    public List<ChunkDelta.SavedPickup> getPersistentPickups() {
        return Collections.unmodifiableList(persistentPickups);
    }

    public List<ChunkDelta.SavedEntityState> getPersistentEntities() {
        return Collections.unmodifiableList(persistentEntities);
    }

    /**
     * Lazily populates or refreshes this chunk's bounded per-chunk render cache using
     * {@code autotiler} and {@code world}. No-ops when {@code autotiler} is null or the cache
     * is already clean for the given autotiler and world reference.
     */
    private void bumpBorderVersionsForLocalTile(int lx, int ly) {
        if (ly <= 1) {
            northEdgeVersion = nextBorderVersion();
        }
        if (lx >= CHUNK_TILES - 2) {
            eastEdgeVersion = nextBorderVersion();
        }
        if (ly >= CHUNK_TILES - 2) {
            southEdgeVersion = nextBorderVersion();
        }
        if (lx <= 1) {
            westEdgeVersion = nextBorderVersion();
        }
    }

    @Override
    public long getBorderEdgeVersion(int edgeDir) {
        return switch (edgeDir) {
            case EDGE_N -> northEdgeVersion;
            case EDGE_E -> eastEdgeVersion;
            case EDGE_S -> southEdgeVersion;
            case EDGE_W -> westEdgeVersion;
            default -> 0L;
        };
    }

    private boolean areNeighborBordersCurrent(WorldGrid world) {
        return readNeighborBorderVersion(world, chunkX, chunkY - 1, EDGE_S) == cachedNeighborNorthVer
                && readNeighborBorderVersion(world, chunkX + 1, chunkY, EDGE_W) == cachedNeighborEastVer
                && readNeighborBorderVersion(world, chunkX, chunkY + 1, EDGE_N) == cachedNeighborSouthVer
                && readNeighborBorderVersion(world, chunkX - 1, chunkY, EDGE_E) == cachedNeighborWestVer
                && readDiagonalBorderVersion(world, chunkX - 1, chunkY - 1, EDGE_E, EDGE_S) == cachedNeighborNWVer
                && readDiagonalBorderVersion(world, chunkX + 1, chunkY - 1, EDGE_W, EDGE_S) == cachedNeighborNEVer
                && readDiagonalBorderVersion(world, chunkX - 1, chunkY + 1, EDGE_E, EDGE_N) == cachedNeighborSWVer
                && readDiagonalBorderVersion(world, chunkX + 1, chunkY + 1, EDGE_W, EDGE_N) == cachedNeighborSEVer;
    }

    private void captureNeighborBorderVersions(WorldGrid world) {
        this.cachedNeighborNorthVer = readNeighborBorderVersion(world, chunkX, chunkY - 1, EDGE_S);
        this.cachedNeighborEastVer = readNeighborBorderVersion(world, chunkX + 1, chunkY, EDGE_W);
        this.cachedNeighborSouthVer = readNeighborBorderVersion(world, chunkX, chunkY + 1, EDGE_N);
        this.cachedNeighborWestVer = readNeighborBorderVersion(world, chunkX - 1, chunkY, EDGE_E);
        this.cachedNeighborNWVer = readDiagonalBorderVersion(world, chunkX - 1, chunkY - 1, EDGE_E, EDGE_S);
        this.cachedNeighborNEVer = readDiagonalBorderVersion(world, chunkX + 1, chunkY - 1, EDGE_W, EDGE_S);
        this.cachedNeighborSWVer = readDiagonalBorderVersion(world, chunkX - 1, chunkY + 1, EDGE_E, EDGE_N);
        this.cachedNeighborSEVer = readDiagonalBorderVersion(world, chunkX + 1, chunkY + 1, EDGE_W, EDGE_N);
    }

    private static long readDiagonalBorderVersion(WorldGrid world, int nx, int ny, int edgeA, int edgeB) {
        if (world == null) {
            return 0L;
        }
        long verA = readNeighborBorderVersion(world, nx, ny, edgeA);
        long verB = readNeighborBorderVersion(world, nx, ny, edgeB);
        if (verA == 0L && verB == 0L) {
            return 0L;
        }
        return ChunkSeeder.splitMix64(verA ^ Long.rotateLeft(verB, 27)) | 1L;
    }

    private static long readNeighborBorderVersion(WorldGrid world, int nx, int ny, int neighborEdgeDir) {
        if (world == null) {
            return 0L;
        }
        Chunk neighbor = world.peekLoadedChunk(nx, ny);
        long loadedVer = neighbor != null ? neighbor.getBorderEdgeVersion(neighborEdgeDir) : 0L;
        long deltaVer = world.peekStoredDeltaBorderVersion(nx, ny, neighborEdgeDir);
        if (loadedVer == 0L && deltaVer == 0L) {
            return 0L;
        }
        return ChunkSeeder.splitMix64(loadedVer ^ Long.rotateLeft(deltaVer, 31)) | 1L;
    }

    public void prepareRenderCache(Autotiler autotiler, WorldGrid world) {
        if (autotiler == null) {
            return;
        }
        if (!renderCacheDirty && cachedAutotiler == autotiler && cachedWorld == world
                && areNeighborBordersCurrent(world)) {
            return;
        }

        if (cachedVariantFrames == null) {
            cachedVariantFrames = new byte[TILE_COUNT];
        }
        if (cachedTileTints == null) {
            cachedTileTints = new int[TILE_COUNT];
        }
        if (cachedTransitionMasks == null) {
            cachedTransitionMasks = new byte[TILE_COUNT];
        }
        if (cachedBiomeGroundAtlas == null) {
            cachedBiomeGroundAtlas = new byte[TILE_COUNT];
        }
        if (cachedBiomeGroundFrame == null) {
            cachedBiomeGroundFrame = new byte[TILE_COUNT];
        }
        if (cachedBiomeTransPerTileCounts == null) {
            cachedBiomeTransPerTileCounts = new byte[TILE_COUNT];
        }
        if (cachedBiomeTransTileIdx == null) {
            cachedBiomeTransTileIdx = new short[256];
            cachedBiomeTransPacked = new byte[256];
        }

        TerrainGenerator gen = autotiler.getTerrainGenerator();
        BiomeTerrainAppearance.TransitionScratch transScratch = BIOME_TRANS_SCRATCH.get();
        int transCursor = 0;

        boolean anyTransitions = false;
        for (int ly = 0; ly < CHUNK_TILES; ly++) {
            int rowOffset = ly << 5;
            int gy = (int) ChunkKey.chunkLocalToGlobalTileY(chunkY, ly);

            for (int lx = 0; lx < CHUNK_TILES; lx++) {
                int idx = rowOffset | lx;
                TileType type = TileType.fromId(tiles[idx] & 0xFF);
                int gx = (int) ChunkKey.chunkLocalToGlobalTileX(chunkX, lx);

                cachedVariantFrames[idx] = (byte) autotiler.selectVariantFrame(type, gx, gy);
                cachedTileTints[idx] = autotiler.computeTileTintRgba8888(type, gx, gy);

                int resolvedBiomeGround = BiomeTerrainAppearance.resolveGroundAppearance(
                        gen, this, world, gx, gy, type);
                if (resolvedBiomeGround < 0) {
                    cachedBiomeGroundAtlas[idx] = BiomeTerrainAppearance.CANONICAL_FALLBACK;
                    cachedBiomeGroundFrame[idx] = -1;
                } else {
                    cachedBiomeGroundAtlas[idx] = (byte) (resolvedBiomeGround >>> 8);
                    cachedBiomeGroundFrame[idx] = (byte) (resolvedBiomeGround & 0xFF);
                }

                BiomeTerrainAppearance.resolveTileTransitions(gen, this, world, gx, gy, type, transScratch);
                cachedBiomeTransPerTileCounts[idx] = (byte) transScratch.count;
                if (transScratch.count > 0) {
                    if (transCursor + transScratch.count > cachedBiomeTransTileIdx.length) {
                        int newCap = Math.max(cachedBiomeTransTileIdx.length * 2, transCursor + transScratch.count);
                        cachedBiomeTransTileIdx = java.util.Arrays.copyOf(cachedBiomeTransTileIdx, newCap);
                        cachedBiomeTransPacked = java.util.Arrays.copyOf(cachedBiomeTransPacked, newCap);
                    }
                    for (int t = 0; t < transScratch.count; t++) {
                        cachedBiomeTransTileIdx[transCursor] = (short) idx;
                        cachedBiomeTransPacked[transCursor] = (byte) ((transScratch.outBiomes[t] << 4) | (transScratch.outFrames[t] & 0x0F));
                        transCursor++;
                    }
                }

                int grassMask = 0;
                int shoreMask = 0;
                if (type == TileType.DIRT || type == TileType.STONE || type == TileType.SAND) {
                    grassMask = autotiler.getGrassOverhangMask(this, lx, ly, world);
                } else if (type == TileType.WATER) {
                    shoreMask = autotiler.getShoreTransitionMask(this, lx, ly, world);
                }
                cachedTransitionMasks[idx] = (byte) ((grassMask & 0x0F) | ((shoreMask & 0x0F) << 4));

                if (grassMask != 0 || shoreMask != 0) {
                    anyTransitions = true;
                    if (cachedTransitionTints == null) {
                        cachedTransitionTints = new int[TILE_COUNT * 4];
                    }
                    int baseTintIdx = idx << 2;
                    if (grassMask != 0) {
                        if ((grassMask & Autotiler.DIR_N) != 0) {
                            cachedTransitionTints[baseTintIdx] = autotiler.computeGrassOverhangTintRgba8888(gx, gy - 1);
                        }
                        if ((grassMask & Autotiler.DIR_E) != 0) {
                            cachedTransitionTints[baseTintIdx | 1] = autotiler.computeGrassOverhangTintRgba8888(gx + 1, gy);
                        }
                        if ((grassMask & Autotiler.DIR_S) != 0) {
                            cachedTransitionTints[baseTintIdx | 2] = autotiler.computeGrassOverhangTintRgba8888(gx, gy + 1);
                        }
                        if ((grassMask & Autotiler.DIR_W) != 0) {
                            cachedTransitionTints[baseTintIdx | 3] = autotiler.computeGrassOverhangTintRgba8888(gx - 1, gy);
                        }
                    } else {
                        if ((shoreMask & Autotiler.DIR_N) != 0) {
                            cachedTransitionTints[baseTintIdx] = autotiler.computeShoreTintRgba8888(gx, gy - 1);
                        }
                        if ((shoreMask & Autotiler.DIR_E) != 0) {
                            cachedTransitionTints[baseTintIdx | 1] = autotiler.computeShoreTintRgba8888(gx + 1, gy);
                        }
                        if ((shoreMask & Autotiler.DIR_S) != 0) {
                            cachedTransitionTints[baseTintIdx | 2] = autotiler.computeShoreTintRgba8888(gx, gy + 1);
                        }
                        if ((shoreMask & Autotiler.DIR_W) != 0) {
                            cachedTransitionTints[baseTintIdx | 3] = autotiler.computeShoreTintRgba8888(gx - 1, gy);
                        }
                    }
                }
            }
        }

        this.cachedBiomeTransCount = transCursor;
        this.hasAnyCachedTransitions = anyTransitions;
        this.cachedAutotiler = autotiler;
        this.cachedWorld = world;
        captureNeighborBorderVersions(world);
        this.renderCacheDirty = false;
    }

    public boolean isRenderCacheReady() {
        return !renderCacheDirty
                && cachedAutotiler != null
                && cachedVariantFrames != null
                && cachedTileTints != null
                && cachedTransitionMasks != null
                && cachedBiomeGroundAtlas != null
                && cachedBiomeGroundFrame != null
                && areNeighborBordersCurrent(cachedWorld);
    }

    public int getCachedBiomeGroundAtlas(int lx, int ly) {
        if (!isRenderCacheReady() || lx < 0 || lx >= CHUNK_TILES || ly < 0 || ly >= CHUNK_TILES) {
            return -1;
        }
        return cachedBiomeGroundAtlas[(ly << 5) | lx];
    }

    public int getCachedBiomeGroundFrame(int lx, int ly) {
        if (!isRenderCacheReady() || lx < 0 || lx >= CHUNK_TILES || ly < 0 || ly >= CHUNK_TILES) {
            return -1;
        }
        return cachedBiomeGroundFrame[(ly << 5) | lx];
    }

    public int getCachedBiomeTransitionCount() {
        return isRenderCacheReady() ? cachedBiomeTransCount : 0;
    }

    public int getCachedBiomeTransitionCountAt(int lx, int ly) {
        if (!isRenderCacheReady() || lx < 0 || lx >= CHUNK_TILES || ly < 0 || ly >= CHUNK_TILES) {
            return 0;
        }
        return cachedBiomeTransPerTileCounts[(ly << 5) | lx] & 0xFF;
    }

    public int getCachedVariantFrame(int lx, int ly) {
        if (!isRenderCacheReady() || lx < 0 || lx >= CHUNK_TILES || ly < 0 || ly >= CHUNK_TILES) {
            return -1;
        }
        return cachedVariantFrames[(ly << 5) | lx];
    }

    public int getCachedTileTintRgba8888(int lx, int ly) {
        if (!isRenderCacheReady() || lx < 0 || lx >= CHUNK_TILES || ly < 0 || ly >= CHUNK_TILES) {
            return BiomeVisualProfile.WHITE_RGBA8888;
        }
        return cachedTileTints[(ly << 5) | lx];
    }

    public int getCachedGrassOverhangMask(int lx, int ly) {
        if (!isRenderCacheReady() || lx < 0 || lx >= CHUNK_TILES || ly < 0 || ly >= CHUNK_TILES) {
            return 0;
        }
        return cachedTransitionMasks[(ly << 5) | lx] & 0x0F;
    }

    public int getCachedShoreTransitionMask(int lx, int ly) {
        if (!isRenderCacheReady() || lx < 0 || lx >= CHUNK_TILES || ly < 0 || ly >= CHUNK_TILES) {
            return 0;
        }
        return (cachedTransitionMasks[(ly << 5) | lx] & 0xFF) >>> 4;
    }

    /**
     * Renders ground terrain tiles at the specified world/screen draw origin.
     * Safely no-ops in headless test environments.
     */
    @Override
    public void draw(SpriteBatch batch, TextureManager textureManager,
                     float worldOriginX, float worldOriginY, float elapsed) {
        draw(batch, textureManager, worldOriginX, worldOriginY, elapsed, null, null);
    }

    /**
     * Renders biome-tinted ground terrain tiles, deterministic variants, animated water,
     * and seamless cross-chunk transitions using the chunk's lazy render cache.
     * Always restores {@link Color#WHITE} before returning when drawing occurs.
     */
    @Override
    public void draw(SpriteBatch batch, TextureManager textureManager,
                     float worldOriginX, float worldOriginY, float elapsed,
                     Autotiler autotiler, WorldGrid world) {
        if (autotiler != null) {
            prepareRenderCache(autotiler, world);
        }
        if (batch == null || textureManager == null || Gdx.gl == null) {
            return;
        }

        boolean hasWaterAnim = textureManager.hasExtendedSheet(CompleteSheetId.WATER_ANIM);
        boolean hasVariants = textureManager.hasExtendedSheet(CompleteSheetId.TERRAIN_VARIANTS);
        boolean useBiomeAtlases = autotiler != null && textureManager.hasBiomeAtlases();
        boolean hasTransitions = autotiler != null
                && textureManager.hasExtendedSheet(CompleteSheetId.TERRAIN_TRANSITIONS);

        float safeElapsed = Math.max(0.0f, elapsed);
        int waterFrame = ((int) (safeElapsed / WATER_FRAME_DURATION)) % 4;

        int activeTint = 0; // Low alpha byte 0 ensures the first drawn tile always sets batch color
        try {
            // Pass 1: MA.3 packed biome ground/motif/fill (untinted WHITE) or Phase D.1 canonical fallback
            for (int ly = 0; ly < CHUNK_TILES; ly++) {
                int rowOffset = ly << 5;
                float drawY = worldOriginY + ly * TileMap.TILE_SIZE;

                for (int lx = 0; lx < CHUNK_TILES; lx++) {
                    int idx = rowOffset | lx;
                    TextureRegion baseRegion = null;
                    int tileTint = BiomeVisualProfile.WHITE_RGBA8888;

                    if (useBiomeAtlases) {
                        int atlasOrd = cachedBiomeGroundAtlas[idx];
                        if (atlasOrd >= 0) {
                            BiomeType atlasBiome = BIOME_VALUES[atlasOrd];
                            int frameCode = cachedBiomeGroundFrame[idx] & 0xFF;
                            baseRegion = (frameCode < BiomeArtRegistry.BIOME_GROUND_FRAME_COUNT)
                                    ? textureManager.getBiomeGroundRegion(atlasBiome, frameCode)
                                    : textureManager.getBiomeMotifRegion(
                                            atlasBiome, frameCode - BiomeArtRegistry.BIOME_GROUND_FRAME_COUNT);
                        }
                    }

                    if (baseRegion == null) {
                        TileType type = TileType.fromId(tiles[idx] & 0xFF);
                        if (type == TileType.WATER && hasWaterAnim) {
                            baseRegion = textureManager.getExtendedFrame(CompleteSheetId.WATER_ANIM, waterFrame);
                        } else if (hasVariants) {
                            int variantIdx;
                            if (autotiler != null) {
                                variantIdx = cachedVariantFrames[idx];
                            } else {
                                long gx = ChunkKey.chunkLocalToGlobalTileX(chunkX, lx);
                                long gy = ChunkKey.chunkLocalToGlobalTileY(chunkY, ly);
                                variantIdx = TileMap.selectTerrainVariantFrame(type, (int) gx, (int) gy);
                            }
                            if (variantIdx >= 0) {
                                baseRegion = textureManager.getExtendedFrame(CompleteSheetId.TERRAIN_VARIANTS, variantIdx);
                            }
                        }
                        if (baseRegion == null) {
                            baseRegion = textureManager.getRegion(type.getTextureId());
                        }
                        tileTint = (autotiler != null)
                                ? cachedTileTints[idx]
                                : BiomeVisualProfile.WHITE_RGBA8888;
                    }

                    if (baseRegion != null && baseRegion.getTexture() != null) {
                        if (tileTint != activeTint) {
                            Autotiler.applyBatchTint(batch, tileTint);
                            activeTint = tileTint;
                        }
                        float drawX = worldOriginX + lx * TileMap.TILE_SIZE;
                        drawRegionYDown(batch, baseRegion, drawX, drawY, TileMap.TILE_SIZE, TileMap.TILE_SIZE);
                    }
                }
            }

            if (useBiomeAtlases) {
                // Pass 2a: MA.3 transparent 12-frame biome & edge transition overlays (untinted WHITE)
                if (cachedBiomeTransCount > 0) {
                    if (activeTint != BiomeVisualProfile.WHITE_RGBA8888) {
                        batch.setColor(Color.WHITE);
                        activeTint = BiomeVisualProfile.WHITE_RGBA8888;
                    }
                    for (int i = 0; i < cachedBiomeTransCount; i++) {
                        int idx = cachedBiomeTransTileIdx[i] & 0xFFFF;
                        int packed = cachedBiomeTransPacked[i] & 0xFF;
                        BiomeType transBiome = BIOME_VALUES[packed >>> 4];
                        int transFrame = packed & 0x0F;
                        TextureRegion overlay = textureManager.getBiomeTransitionRegion(transBiome, transFrame);
                        if (overlay != null && overlay.getTexture() != null) {
                            int lx = idx & (CHUNK_TILES - 1);
                            int ly = idx >>> 5;
                            float drawX = worldOriginX + lx * TileMap.TILE_SIZE;
                            float drawY = worldOriginY + ly * TileMap.TILE_SIZE;
                            drawRegionYDown(batch, overlay, drawX, drawY, TileMap.TILE_SIZE, TileMap.TILE_SIZE);
                        }
                    }
                }

                // Pass 2b: Water shoreline fringes (never overlapping bridges)
                if (hasTransitions && hasAnyCachedTransitions) {
                    for (int ly = 0; ly < CHUNK_TILES; ly++) {
                        int rowOffset = ly << 5;
                        float drawY = worldOriginY + ly * TileMap.TILE_SIZE;
                        for (int lx = 0; lx < CHUNK_TILES; lx++) {
                            int idx = rowOffset | lx;
                            int shoreMask = (cachedTransitionMasks[idx] & 0xFF) >>> 4;
                            if (shoreMask == 0) {
                                continue;
                            }
                            float drawX = worldOriginX + lx * TileMap.TILE_SIZE;
                            int baseTintIdx = idx << 2;
                            autotiler.drawTileTransitionsTinted(
                                    batch, textureManager,
                                    0, shoreMask,
                                    drawX, drawY,
                                    BiomeVisualProfile.WHITE_RGBA8888, BiomeVisualProfile.WHITE_RGBA8888,
                                    BiomeVisualProfile.WHITE_RGBA8888, BiomeVisualProfile.WHITE_RGBA8888,
                                    cachedTransitionTints[baseTintIdx],
                                    cachedTransitionTints[baseTintIdx | 1],
                                    cachedTransitionTints[baseTintIdx | 2],
                                    cachedTransitionTints[baseTintIdx | 3]);
                        }
                    }
                }
            } else if (hasTransitions && hasAnyCachedTransitions) {
                // Legacy D.1 Pass 2: Tinted grass overhangs & shoreline fringes via autotiler
                for (int ly = 0; ly < CHUNK_TILES; ly++) {
                    int rowOffset = ly << 5;
                    float drawY = worldOriginY + ly * TileMap.TILE_SIZE;

                    for (int lx = 0; lx < CHUNK_TILES; lx++) {
                        int idx = rowOffset | lx;
                        int packedMask = cachedTransitionMasks[idx] & 0xFF;
                        if (packedMask == 0) {
                            continue;
                        }
                        int grassMask = packedMask & 0x0F;
                        int shoreMask = (packedMask >>> 4) & 0x0F;
                        float drawX = worldOriginX + lx * TileMap.TILE_SIZE;

                        int baseTintIdx = idx << 2;
                        int tN = cachedTransitionTints[baseTintIdx];
                        int tE = cachedTransitionTints[baseTintIdx | 1];
                        int tS = cachedTransitionTints[baseTintIdx | 2];
                        int tW = cachedTransitionTints[baseTintIdx | 3];
                        autotiler.drawTileTransitionsTinted(
                                batch, textureManager,
                                grassMask, shoreMask,
                                drawX, drawY,
                                tN, tE, tS, tW,
                                tN, tE, tS, tW);
                    }
                }
            }
        } finally {
            batch.setColor(Color.WHITE);
        }
    }

    private static void drawRegionYDown(SpriteBatch batch, TextureRegion region,
                                        float x, float y, float w, float h) {
        batch.draw(region.getTexture(), x, y, w, h,
                region.getRegionX(), region.getRegionY(), region.getRegionWidth(), region.getRegionHeight(),
                false, true);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        ChunkImpl chunk = (ChunkImpl) o;
        return chunkKey == chunk.chunkKey;
    }

    @Override
    public int hashCode() {
        return Long.hashCode(chunkKey);
    }

    @Override
    public String toString() {
        return "ChunkImpl{" +
                "coords=(" + chunkX + ", " + chunkY + ")" +
                ", key=" + chunkKey +
                ", obstacles=" + obstacles.size() +
                '}';
    }
}
