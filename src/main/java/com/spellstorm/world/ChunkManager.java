package com.spellstorm.world;

import com.badlogic.gdx.graphics.OrthographicCamera;
import com.spellstorm.camera.GameCamera;
import com.spellstorm.math.Vector2D;

import java.util.List;

/**
 * Spatial chunk streaming manager and LRU cache controller for SpellStorm.
 *
 * <p>Governs chunk lifecycles across 4 rings:
 * <ul>
 *   <li><b>State A (Visible)</b>: Directly intersecting the effective camera frustum.</li>
 *   <li><b>State B (Preloaded)</b>: 1-chunk predictive perimeter ring around visible frustum.</li>
 *   <li><b>State C (Active Simulation)</b>: Chebyshev distance &le; R_sim around player.</li>
 *   <li><b>State D (Cached Inactive)</b>: Retained in bounded LRU cache up to capacity.</li>
 * </ul>
 */
public interface ChunkManager extends FloatingOriginAware {

    int DEFAULT_CACHE_CAPACITY = 64;
    int MIN_CACHE_CAPACITY = 32;
    int MAX_CACHE_CAPACITY = 128;
    int DEFAULT_SIMULATION_RADIUS = 1; // 3x3 chunks = 3072x3072 px

    /**
     * Retrieves chunk at signed chunk coordinates (cx, cy), generating on demand if absent.
     */
    Chunk getChunk(int cx, int cy);

    /**
     * Returns chunk at signed chunk coordinates (cx, cy) ONLY if it is already loaded in memory,
     * without generating missing chunks or mutating LRU eviction order.
     */
    default Chunk peekLoadedChunk(int cx, int cy) {
        return null;
    }

    /**
     * Non-loading lookup for a validated persisted tile override at chunk {@code (cx, cy)} and
     * local tile {@code (lx, ly)}, returning {@code null} when no valid delta override exists.
     */
    default TileType peekStoredTileOverride(int cx, int cy, int lx, int ly) {
        return null;
    }

    /**
     * Non-loading revision token for persisted stored-delta border tile mutations along edge
     * {@code edgeDir} ({@link Chunk#EDGE_N}..{@link Chunk#EDGE_W}) of chunk {@code (cx, cy)}.
     */
    default long peekStoredDeltaBorderVersion(int cx, int cy, int edgeDir) {
        return 0L;
    }

    /**
     * Fast retrieval by 64-bit packed chunk key.
     */
    Chunk getChunk(long chunkKey);

    /**
     * Retrieves chunk enclosing continuous local world coordinates (worldX, worldY).
     */
    Chunk getChunkAtWorldPos(float worldX, float worldY);

    /**
     * Updates streaming rings, preloading, simulation active sets, and LRU pruning.
     */
    void updateStreaming(Vector2D playerPos, GameCamera camera);

    /**
     * Returns chunks currently visible in GameCamera frustum (expanded by 64px halo margin).
     */
    List<Chunk> getVisibleChunks(GameCamera camera);

    /**
     * Authoritative visibility query directly from LibGDX OrthographicCamera frustum.
     */
    List<Chunk> getVisibleChunks(OrthographicCamera gdxCamera);

    /**
     * Returns preloaded 1-chunk perimeter chunks (State B).
     */
    List<Chunk> getPreloadedChunks();

    /**
     * Returns active simulation chunks (State C, Chebyshev distance &le; R_sim).
     */
    List<Chunk> getActiveSimulationChunks();

    /**
     * Active simulation radius in chunks (default 1).
     */
    int getSimulationRadius();

    void setSimulationRadius(int radius);

    /**
     * Global origin shift offsets.
     */
    long getOriginShiftX();

    long getOriginShiftY();

    /**
     * Updates world origin offsets during atomic floating-origin rebasing.
     */
    void triggerOriginShift(long deltaX, long deltaY);

    @Override
    default void onOriginShift(long deltaX, long deltaY) {
        triggerOriginShift(deltaX, deltaY);
    }

    /**
     * Cache metrics.
     */
    int getLoadedChunkCount();

    int getCacheCapacity();

    void setCacheCapacity(int capacity);

    /**
     * Mutable state delta management (Phase F.1 versioned lifecycle + snapshot ownership).
     */
    ChunkDelta getDelta(long chunkKey);

    void saveDelta(ChunkDelta delta);

    default ChunkDeltaResult saveDeltaWithResult(ChunkDelta delta) {
        saveDelta(delta);
        if (delta == null || delta.isEmpty()) {
            return new ChunkDeltaResult(ChunkDeltaResult.Status.NO_OP_EMPTY, null, "Empty or null delta");
        }
        return new ChunkDeltaResult(ChunkDeltaResult.Status.APPLIED, ChunkDelta.frozenCopyOf(delta), "Saved via default ChunkManager");
    }

    default ChunkDeltaResult mergeDelta(ChunkDelta patch) {
        return saveDeltaWithResult(patch);
    }

    default ChunkDeltaResult recordTileEdit(int cx, int cy, int lx, int ly, TileType newTile) {
        return new ChunkDeltaResult(ChunkDeltaResult.Status.REJECTED_INVALID_DELTA, null, "recordTileEdit unsupported");
    }

    default ChunkDeltaResult recordObstacleRemoval(long chunkKey, long obstacleStableId) {
        return new ChunkDeltaResult(ChunkDeltaResult.Status.REJECTED_MISSING_STABLE_ID, null, "recordObstacleRemoval unsupported");
    }

    default ChunkDeltaResult recordObstacleRemoval(Chunk chunk, Obstacle obstacle) {
        if (chunk == null || obstacle == null || !obstacle.hasStableId()) {
            return new ChunkDeltaResult(ChunkDeltaResult.Status.REJECTED_MISSING_STABLE_ID, null,
                    "Obstacle lacks valid procedural stable identity");
        }
        return recordObstacleRemoval(chunk.getChunkKey(), obstacle.getStableId());
    }

    default java.util.Map<Long, ChunkDelta> getQuarantinedDeltas() {
        return java.util.Collections.emptyMap();
    }

    default int getDeltaCount() {
        return 0;
    }

    /**
     * Returns an immutable sorted list of frozen copies of all non-empty deltas in session storage.
     */
    default java.util.List<ChunkDelta> exportDeltaSnapshots() {
        return java.util.Collections.emptyList();
    }

    /**
     * Atomically validates, stages, and publishes a full {@link WorldSaveSnapshot} onto session storage
     * and any resident chunks without generating unloaded chunks or partially mutating live state on error.
     */
    default WorldSaveResult importDeltaSnapshots(WorldSaveSnapshot snapshot) {
        return WorldSaveResult.failure(WorldSaveResult.Status.UNSUPPORTED_WORLD_MODE, null,
                "Delta snapshot import unsupported");
    }

    default int getActiveGenerationVersion() {
        return TerrainGenerator.LEGACY_GENERATION_VERSION_1;
    }

    default long getTerrainEditEpoch() {
        return 0L;
    }

    /**
     * Clears transient resident chunks only; preserved session deltas remain intact for reload.
     */
    void clear();

    /**
     * Explicitly resets session persistence state (session deltas, quarantined entries, and resident cache).
     */
    default void resetSession() {
        clear();
    }
}
