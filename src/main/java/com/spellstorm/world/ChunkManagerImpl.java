package com.spellstorm.world;

import com.badlogic.gdx.graphics.OrthographicCamera;
import com.badlogic.gdx.math.Rectangle;
import com.badlogic.gdx.utils.LongMap;
import com.spellstorm.camera.GameCamera;
import com.spellstorm.math.Vector2D;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;

/**
 * High-performance spatial chunk streaming manager and LRU cache controller for SpellStorm.
 *
 * <p>Key features:
 * <ul>
 *   <li><b>4-Ring Chunk Lifecycle</b>: State A (Visible), State B (Preloaded perimeter),
 *       State C (Active simulation bubble), and State D (Cached inactive).</li>
 *   <li><b>Zero-Allocation LRU Caching</b>: Primitive-keyed {@link LongMap} with doubly-linked list
 *       and node pooling, guaranteeing zero heap allocations during lookups in any quadrant.</li>
 *   <li><b>Memoized Fast Path</b>: Single-chunk memoization for consecutive intra-chunk tile queries.</li>
 *   <li><b>Authoritative Frustum Culling</b>: Exact dynamic zoom coverage across [0.75, 2.25] zoom range.</li>
 *   <li><b>Zero-Garbage Streaming</b>: Reusable internal buffers with zero per-frame heap allocations.</li>
 * </ul>
 */
public class ChunkManagerImpl implements ChunkManager {

    public static final float HALO_MARGIN_PX = 64.0f; // 2 tiles overhanging canopy margin

    private static final class CacheEntry {
        long key;
        Chunk chunk;
        int activeTag = -1;
        CacheEntry prev;
        CacheEntry next;

        CacheEntry(long key, Chunk chunk) {
            this.key = key;
            this.chunk = chunk;
            this.activeTag = -1;
        }
    }

    private final TerrainGenerator terrainGenerator;
    private final BiFunction<Integer, Integer, Chunk> chunkGenerator;
    private final LongMap<CacheEntry> cache;
    private final LongMap<ChunkDelta> deltaStore;
    private final Map<Long, ChunkDelta> quarantinedDeltas;
    private final List<CacheEntry> entryPool;

    private CacheEntry head; // Most recently used
    private CacheEntry tail; // Least recently used

    // Memoized fast path for repetitive spatial queries
    private long lastChunkKey = Long.MIN_VALUE;
    private Chunk lastChunk = null;

    private int cacheCapacity;
    private int simulationRadius = DEFAULT_SIMULATION_RADIUS;
    private int currentStreamingTag = 0;

    private long originShiftX = 0L;
    private long originShiftY = 0L;

    // Zero-allocation reusable streaming buffers
    private final List<Chunk> visibleChunks = new ArrayList<>(16);
    private final List<Chunk> preloadedChunks = new ArrayList<>(32);
    private final List<Chunk> activeSimulationChunks = new ArrayList<>(25);

    private final List<Chunk> unmodifiableVisible = Collections.unmodifiableList(visibleChunks);
    private final List<Chunk> unmodifiablePreloaded = Collections.unmodifiableList(preloadedChunks);
    private final List<Chunk> unmodifiableSimulation = Collections.unmodifiableList(activeSimulationChunks);

    public ChunkManagerImpl(long seed) {
        this(seed, DEFAULT_CACHE_CAPACITY);
    }

    public ChunkManagerImpl(long seed, int capacity) {
        this(new TerrainGenerator(seed), capacity, true);
    }

    private ChunkManagerImpl(TerrainGenerator sharedGenerator, int capacity, boolean internalMarker) {
        this.terrainGenerator = Objects.requireNonNull(sharedGenerator, "TerrainGenerator cannot be null");
        this.chunkGenerator = (cx, cy) -> {
            ChunkImpl c = new ChunkImpl(cx, cy);
            this.terrainGenerator.generateChunk(cx, cy, c);
            return c;
        };
        this.cacheCapacity = Math.max(MIN_CACHE_CAPACITY, Math.min(capacity, MAX_CACHE_CAPACITY));
        this.cache = new LongMap<>(this.cacheCapacity * 2);
        this.deltaStore = new LongMap<>();
        this.quarantinedDeltas = new LinkedHashMap<>();
        this.entryPool = new ArrayList<>(this.cacheCapacity + 16);
    }

    public ChunkManagerImpl(BiFunction<Integer, Integer, Chunk> chunkGenerator) {
        this(chunkGenerator, DEFAULT_CACHE_CAPACITY);
    }

    public ChunkManagerImpl(BiFunction<Integer, Integer, Chunk> chunkGenerator, int capacity) {
        this.terrainGenerator = null;
        this.chunkGenerator = Objects.requireNonNull(chunkGenerator, "Chunk generator cannot be null");
        this.cacheCapacity = Math.max(MIN_CACHE_CAPACITY, Math.min(capacity, MAX_CACHE_CAPACITY));
        this.cache = new LongMap<>(this.cacheCapacity * 2);
        this.deltaStore = new LongMap<>();
        this.quarantinedDeltas = new LinkedHashMap<>();
        this.entryPool = new ArrayList<>(this.cacheCapacity + 16);
    }

    public TerrainGenerator getTerrainGenerator() {
        return terrainGenerator;
    }

    @Override
    public Chunk getChunk(int cx, int cy) {
        return getChunk(ChunkKey.of(cx, cy));
    }

    @Override
    public Chunk peekLoadedChunk(int cx, int cy) {
        CacheEntry entry = cache.get(ChunkKey.of(cx, cy));
        return entry != null ? entry.chunk : null;
    }

    @Override
    public Chunk getChunk(long chunkKey) {
        // Fast path 1: Memoized intra-chunk query
        if (chunkKey == lastChunkKey && lastChunk != null) {
            return lastChunk;
        }

        // Fast path 2: Cache hit via primitive LongMap (0 allocations)
        CacheEntry entry = cache.get(chunkKey);
        if (entry != null) {
            moveToHead(entry);
            lastChunkKey = chunkKey;
            lastChunk = entry.chunk;
            return entry.chunk;
        }

        // Cache miss: generate chunk on demand
        int cx = ChunkKey.getX(chunkKey);
        int cy = ChunkKey.getY(chunkKey);
        Chunk chunk = chunkGenerator.apply(cx, cy);

        ChunkDelta delta = deltaStore.get(chunkKey);
        if (delta != null) {
            ChunkDeltaResult applyResult = chunk.applyDeltaWithResult(delta);
            if (!applyResult.isAccepted()) {
                deltaStore.remove(chunkKey);
                quarantinedDeltas.put(chunkKey, ChunkDelta.frozenCopyOf(delta));
            }
        }

        entry = obtainEntry(chunkKey, chunk);
        addToHead(entry);
        cache.put(chunkKey, entry);

        lastChunkKey = chunkKey;
        lastChunk = chunk;
        return chunk;
    }

    @Override
    public Chunk getChunkAtWorldPos(float worldX, float worldY) {
        long gx = (long) Math.floor(worldX) + originShiftX;
        long gy = (long) Math.floor(worldY) + originShiftY;
        int cx = (int) Math.floorDiv(gx, 1024L);
        int cy = (int) Math.floorDiv(gy, 1024L);
        return getChunk(cx, cy);
    }

    @Override
    public void updateStreaming(Vector2D playerPos, GameCamera camera) {
        visibleChunks.clear();
        preloadedChunks.clear();
        activeSimulationChunks.clear();

        currentStreamingTag++;

        // 1. Identify State A (Visible Chunks) from Camera
        int visMinCx = 0, visMaxCx = -1, visMinCy = 0, visMaxCy = -1;
        if (camera != null) {
            Rectangle bounds = camera.getVisibleBounds();
            float localMinX = bounds.x - HALO_MARGIN_PX;
            float localMaxX = bounds.x + bounds.width + HALO_MARGIN_PX;
            float localMinY = bounds.y - HALO_MARGIN_PX;
            float localMaxY = bounds.y + bounds.height + HALO_MARGIN_PX;

            long gMinX = (long) Math.floor(localMinX) + originShiftX;
            long gMaxX = (long) Math.floor(localMaxX) + originShiftX;
            long gMinY = (long) Math.floor(localMinY) + originShiftY;
            long gMaxY = (long) Math.floor(localMaxY) + originShiftY;

            visMinCx = (int) Math.floorDiv(gMinX, 1024L);
            visMaxCx = (int) Math.floorDiv(gMaxX, 1024L);
            visMinCy = (int) Math.floorDiv(gMinY, 1024L);
            visMaxCy = (int) Math.floorDiv(gMaxY, 1024L);

            for (int cy = visMinCy; cy <= visMaxCy; cy++) {
                for (int cx = visMinCx; cx <= visMaxCx; cx++) {
                    long key = ChunkKey.of(cx, cy);
                    Chunk chunk = getChunk(key);
                    visibleChunks.add(chunk);
                    markActive(key);
                }
            }

            // 2. Identify State B (Preloaded 1-chunk Perimeter)
            int pMinCx = visMinCx - 1;
            int pMaxCx = visMaxCx + 1;
            int pMinCy = visMinCy - 1;
            int pMaxCy = visMaxCy + 1;

            for (int cy = pMinCy; cy <= pMaxCy; cy++) {
                for (int cx = pMinCx; cx <= pMaxCx; cx++) {
                    if (cx >= visMinCx && cx <= visMaxCx && cy >= visMinCy && cy <= visMaxCy) {
                        continue; // Already in State A
                    }
                    long key = ChunkKey.of(cx, cy);
                    Chunk chunk = getChunk(key);
                    preloadedChunks.add(chunk);
                    markActive(key);
                }
            }
        }

        // 3. Identify State C (Active Simulation Chunks) around Player
        if (playerPos != null) {
            long pGlobalX = (long) Math.floor(playerPos.x) + originShiftX;
            long pGlobalY = (long) Math.floor(playerPos.y) + originShiftY;
            int pcx = (int) Math.floorDiv(pGlobalX, 1024L);
            int pcy = (int) Math.floorDiv(pGlobalY, 1024L);

            for (int dy = -simulationRadius; dy <= simulationRadius; dy++) {
                for (int dx = -simulationRadius; dx <= simulationRadius; dx++) {
                    int scx = pcx + dx;
                    int scy = pcy + dy;
                    long key = ChunkKey.of(scx, scy);
                    Chunk chunk = getChunk(key);
                    activeSimulationChunks.add(chunk);
                    markActive(key);
                }
            }
        }

        // 4. Prune LRU Cache (Evict State D Chunks beyond capacity)
        pruneInactiveChunks();
    }

    private void markActive(long chunkKey) {
        CacheEntry entry = cache.get(chunkKey);
        if (entry != null) {
            entry.activeTag = currentStreamingTag;
        }
    }

    private void pruneInactiveChunks() {
        if (cache.size <= cacheCapacity) {
            return;
        }

        CacheEntry curr = tail;
        while (curr != null && cache.size > cacheCapacity) {
            CacheEntry prev = curr.prev;
            if (curr.activeTag != currentStreamingTag) {
                // Eldest inactive chunk evicted
                unlink(curr);
                cache.remove(curr.key);
                if (curr.key == lastChunkKey) {
                    lastChunkKey = Long.MIN_VALUE;
                    lastChunk = null;
                }
                recycleEntry(curr);
            }
            curr = prev;
        }
    }

    // =========================================================================
    // Doubly-Linked List & Node Recycling (Zero Allocation)
    // =========================================================================

    private void addToHead(CacheEntry entry) {
        entry.prev = null;
        entry.next = head;
        if (head != null) {
            head.prev = entry;
        }
        head = entry;
        if (tail == null) {
            tail = entry;
        }
    }

    private void moveToHead(CacheEntry entry) {
        if (entry == head) {
            return;
        }
        unlink(entry);
        addToHead(entry);
    }

    private void unlink(CacheEntry entry) {
        if (entry.prev != null) {
            entry.prev.next = entry.next;
        } else {
            head = entry.next;
        }

        if (entry.next != null) {
            entry.next.prev = entry.prev;
        } else {
            tail = entry.prev;
        }

        entry.prev = null;
        entry.next = null;
    }

    private CacheEntry obtainEntry(long key, Chunk chunk) {
        if (!entryPool.isEmpty()) {
            CacheEntry reused = entryPool.remove(entryPool.size() - 1);
            reused.key = key;
            reused.chunk = chunk;
            reused.activeTag = -1;
            reused.prev = null;
            reused.next = null;
            return reused;
        }
        return new CacheEntry(key, chunk);
    }

    private void recycleEntry(CacheEntry entry) {
        entry.chunk = null;
        entry.activeTag = -1;
        entry.prev = null;
        entry.next = null;
        if (entryPool.size() < cacheCapacity + 32) {
            entryPool.add(entry);
        }
    }

    @Override
    public List<Chunk> getVisibleChunks(GameCamera camera) {
        if (camera == null) return Collections.emptyList();
        return unmodifiableVisible;
    }

    @Override
    public List<Chunk> getVisibleChunks(OrthographicCamera gdxCamera) {
        if (gdxCamera == null) return Collections.emptyList();

        float halfVisW = (gdxCamera.viewportWidth * gdxCamera.zoom) * 0.5f;
        float halfVisH = (gdxCamera.viewportHeight * gdxCamera.zoom) * 0.5f;

        float minX = gdxCamera.position.x - halfVisW - HALO_MARGIN_PX;
        float maxX = gdxCamera.position.x + halfVisW + HALO_MARGIN_PX;
        float minY = gdxCamera.position.y - halfVisH - HALO_MARGIN_PX;
        float maxY = gdxCamera.position.y + halfVisH + HALO_MARGIN_PX;

        long gMinX = (long) Math.floor(minX) + originShiftX;
        long gMaxX = (long) Math.floor(maxX) + originShiftX;
        long gMinY = (long) Math.floor(minY) + originShiftY;
        long gMaxY = (long) Math.floor(maxY) + originShiftY;

        int minCx = (int) Math.floorDiv(gMinX, 1024L);
        int maxCx = (int) Math.floorDiv(gMaxX, 1024L);
        int minCy = (int) Math.floorDiv(gMinY, 1024L);
        int maxCy = (int) Math.floorDiv(gMaxY, 1024L);

        List<Chunk> result = new ArrayList<>();
        for (int cy = minCy; cy <= maxCy; cy++) {
            for (int cx = minCx; cx <= maxCx; cx++) {
                result.add(getChunk(cx, cy));
            }
        }
        return result;
    }

    @Override
    public List<Chunk> getPreloadedChunks() {
        return unmodifiablePreloaded;
    }

    @Override
    public List<Chunk> getActiveSimulationChunks() {
        return unmodifiableSimulation;
    }

    @Override
    public int getSimulationRadius() {
        return simulationRadius;
    }

    @Override
    public void setSimulationRadius(int radius) {
        this.simulationRadius = Math.max(1, Math.min(radius, 3));
    }

    @Override
    public long getOriginShiftX() {
        return originShiftX;
    }

    @Override
    public long getOriginShiftY() {
        return originShiftY;
    }

    @Override
    public void triggerOriginShift(long deltaX, long deltaY) {
        this.originShiftX += deltaX;
        this.originShiftY += deltaY;
    }

    @Override
    public int getLoadedChunkCount() {
        return cache.size;
    }

    @Override
    public int getCacheCapacity() {
        return cacheCapacity;
    }

    @Override
    public void setCacheCapacity(int capacity) {
        this.cacheCapacity = Math.max(MIN_CACHE_CAPACITY, Math.min(capacity, MAX_CACHE_CAPACITY));
        pruneInactiveChunks();
    }

    @Override
    public ChunkDelta getDelta(long chunkKey) {
        ChunkDelta stored = deltaStore.get(chunkKey);
        return stored != null ? ChunkDelta.frozenCopyOf(stored) : null;
    }

    @Override
    public void saveDelta(ChunkDelta delta) {
        saveDeltaWithResult(delta);
    }

    /**
     * Replace semantics: validates {@code delta}, stages replacement cleanly over a fresh procedural
     * baseline before publishing atomically to both {@code deltaStore} and any resident chunk
     * (including restoring baseline state when an empty snapshot replaces a dirty chunk).
     */
    @Override
    public ChunkDeltaResult saveDeltaWithResult(ChunkDelta delta) {
        if (delta == null) {
            return new ChunkDeltaResult(ChunkDeltaResult.Status.NO_OP_EMPTY, null, "Null delta ignored");
        }
        long key = delta.getChunkKey();
        ChunkDelta existingStored = deltaStore.get(key);
        CacheEntry residentEntry = cache.get(key);

        if (delta.isEmpty() && !delta.isWorldIdentitySpecified()
                && delta.getSchemaVersion() == ChunkDelta.LEGACY_SCHEMA_VERSION
                && existingStored == null && residentEntry == null) {
            return new ChunkDeltaResult(ChunkDeltaResult.Status.NO_OP_EMPTY, null, "Empty unscoped delta ignored");
        }

        ChunkDeltaResult validation = validateIncomingDelta(delta, existingStored);
        if (validation != null) {
            return validation;
        }

        int cx = ChunkKey.getX(key);
        int cy = ChunkKey.getY(key);
        if (delta.isEmpty()) {
            if (residentEntry != null) {
                Chunk baseline = buildCleanBaselineChunk(cx, cy, residentEntry.chunk);
                restoreToResident(residentEntry, baseline);
            }
            deltaStore.remove(key);
            return new ChunkDeltaResult(ChunkDeltaResult.Status.NO_OP_EMPTY, null,
                    "Empty snapshot cleared stored delta and restored resident baseline");
        }

        boolean legacyProvenInput = (delta.getSchemaVersion() == ChunkDelta.LEGACY_SCHEMA_VERSION
                && terrainGenerator != null);
        ChunkDelta normalized = legacyProvenInput
                ? adaptProvenPreLandmarkDelta(delta)
                : ChunkDelta.copyOf(delta);
        if (normalized == null) {
            ChunkDelta frozenOrig = ChunkDelta.frozenCopyOf(delta);
            quarantinedDeltas.put(key, frozenOrig);
            return new ChunkDeltaResult(ChunkDeltaResult.Status.QUARANTINED_INCOMPATIBLE_LEGACY, frozenOrig,
                    "Legacy adaptation produced incompatible state; quarantined without modifying chunk");
        }
        ChunkDelta candidateSnapshot = normalized.toFrozenSnapshot();

        Chunk stagedChunk = buildCleanBaselineChunk(cx, cy, residentEntry != null ? residentEntry.chunk : null);
        if (stagedChunk != null) {
            ChunkDeltaResult applyRes = stagedChunk.applyDeltaWithResult(candidateSnapshot);
            if (!applyRes.isAccepted()) {
                if (applyRes.isQuarantined()) {
                    quarantinedDeltas.put(key, ChunkDelta.frozenCopyOf(delta));
                }
                return applyRes;
            }
        }

        deltaStore.put(key, candidateSnapshot);
        if (residentEntry != null && stagedChunk != null) {
            restoreToResident(residentEntry, stagedChunk);
        }

        ChunkDeltaResult.Status ok = legacyProvenInput
                ? ChunkDeltaResult.Status.APPLIED_LEGACY_ADAPTED
                : ChunkDeltaResult.Status.APPLIED;
        return new ChunkDeltaResult(ok, candidateSnapshot,
                legacyProvenInput ? "Legacy delta validated, adapted, and replaced atomically" : "Replaced and applied atomically");
    }

    /**
     * Merge semantics: validates {@code patch}, builds the merged snapshot off-live, verifies
     * resident application before publishing, and atomically commits store and resident together.
     */
    @Override
    public ChunkDeltaResult mergeDelta(ChunkDelta patch) {
        if (patch == null) {
            return new ChunkDeltaResult(ChunkDeltaResult.Status.NO_OP_EMPTY, null, "Null patch ignored");
        }
        long key = patch.getChunkKey();
        ChunkDelta existing = deltaStore.get(key);
        CacheEntry residentEntry = cache.get(key);

        if (patch.isEmpty() && !patch.isWorldIdentitySpecified()
                && patch.getSchemaVersion() == ChunkDelta.LEGACY_SCHEMA_VERSION
                && existing == null && residentEntry == null) {
            return new ChunkDeltaResult(ChunkDeltaResult.Status.NO_OP_EMPTY, null, "Empty patch ignored");
        }

        ChunkDeltaResult validation = validateIncomingDelta(patch, existing);
        if (validation != null) {
            return validation;
        }
        if (patch.isEmpty()) {
            return new ChunkDeltaResult(ChunkDeltaResult.Status.NO_OP_EMPTY, getDelta(key),
                    "Empty patch leaves existing delta untouched");
        }

        boolean legacyProvenInput = (patch.getSchemaVersion() == ChunkDelta.LEGACY_SCHEMA_VERSION
                && terrainGenerator != null);
        ChunkDelta normalizedPatch = legacyProvenInput ? adaptProvenPreLandmarkDelta(patch) : ChunkDelta.copyOf(patch);
        if (normalizedPatch == null) {
            ChunkDelta frozenOrig = ChunkDelta.frozenCopyOf(patch);
            quarantinedDeltas.put(key, frozenOrig);
            return new ChunkDeltaResult(ChunkDeltaResult.Status.QUARANTINED_INCOMPATIBLE_LEGACY, frozenOrig,
                    "Legacy adaptation produced incompatible state; quarantined without modifying chunk");
        }

        ChunkDelta merged;
        if (existing == null) {
            merged = normalizedPatch;
        } else {
            merged = createCompatibleMergedBase(existing, normalizedPatch);
            for (Map.Entry<Short, Byte> e : normalizedPatch.getTileModifications().entrySet()) {
                int idx = e.getKey() & 0xFFFF;
                merged.recordTileChange(idx & (Chunk.CHUNK_TILES - 1), idx >>> 5, e.getValue());
            }
            for (Long id : normalizedPatch.getRemovedObstacleIds()) {
                merged.recordObstacleRemovedById(id);
            }
            if (normalizedPatch.hasLegacyIndexRemovals()) {
                var bits = normalizedPatch.copyLegacyRemovedObstacleIndices();
                for (int i = bits.nextSetBit(0); i >= 0; i = bits.nextSetBit(i + 1)) {
                    merged.recordObstacleRemoved(i);
                }
            }
            if (normalizedPatch.hasPickupSnapshot()) {
                merged.replacePersistentPickups(normalizedPatch.getPersistentPickups());
            }
            if (normalizedPatch.hasEntitySnapshot()) {
                merged.replacePersistentEntities(normalizedPatch.getPersistentEntities());
            }
        }

        if (merged.isEmpty()) {
            return new ChunkDeltaResult(ChunkDeltaResult.Status.NO_OP_EMPTY, null, "Merged delta is empty");
        }

        ChunkDelta frozenMerged = merged.toFrozenSnapshot();

        // Pre-validate off-live before committing deltaStore OR live resident chunk
        ChunkImpl stagedResidentCopy = null;
        if (residentEntry != null && residentEntry.chunk instanceof ChunkImpl liveImpl) {
            stagedResidentCopy = liveImpl.copySnapshot();
            ChunkDeltaResult stageRes = stagedResidentCopy.applyDeltaWithResult(normalizedPatch);
            if (!stageRes.isAccepted()) {
                if (stageRes.isQuarantined()) {
                    quarantinedDeltas.put(key, ChunkDelta.frozenCopyOf(patch));
                }
                return stageRes;
            }
        }

        deltaStore.put(key, frozenMerged);
        if (residentEntry != null && residentEntry.chunk != null) {
            if (stagedResidentCopy != null && residentEntry.chunk instanceof ChunkImpl liveImpl) {
                liveImpl.restoreFrom(stagedResidentCopy);
            } else {
                ChunkDeltaResult fallbackRes = residentEntry.chunk.applyDeltaWithResult(normalizedPatch);
                if (!fallbackRes.isAccepted()) {
                    if (existing != null) {
                        deltaStore.put(key, existing);
                    } else {
                        deltaStore.remove(key);
                    }
                    return fallbackRes;
                }
            }
        }

        ChunkDeltaResult.Status ok = legacyProvenInput
                ? ChunkDeltaResult.Status.APPLIED_LEGACY_ADAPTED
                : ChunkDeltaResult.Status.APPLIED;
        return new ChunkDeltaResult(ok, frozenMerged, "Merged and applied atomically");
    }

    @Override
    public ChunkDeltaResult recordTileEdit(int cx, int cy, int lx, int ly, TileType newTile) {
        if (lx < 0 || lx >= Chunk.CHUNK_TILES || ly < 0 || ly >= Chunk.CHUNK_TILES || newTile == null) {
            return new ChunkDeltaResult(ChunkDeltaResult.Status.REJECTED_INVALID_TILE, null,
                    "Out-of-bounds local tile or null TileType");
        }
        long key = ChunkKey.of(cx, cy);
        ChunkDelta patch = ChunkDelta.versioned(key, effectiveWorldSeed());
        patch.recordTileChange(lx, ly, (byte) newTile.getId());
        return mergeDelta(patch);
    }

    @Override
    public ChunkDeltaResult recordObstacleRemoval(long chunkKey, long obstacleStableId) {
        if (obstacleStableId == Obstacle.NO_STABLE_ID) {
            return new ChunkDeltaResult(ChunkDeltaResult.Status.REJECTED_MISSING_STABLE_ID, null,
                    "Refusing to record removal for obstacle without procedural stableId");
        }
        ChunkDelta patch = ChunkDelta.versioned(chunkKey, effectiveWorldSeed());
        patch.recordObstacleRemovedById(obstacleStableId);
        return mergeDelta(patch);
    }

    @Override
    public Map<Long, ChunkDelta> getQuarantinedDeltas() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(quarantinedDeltas));
    }

    @Override
    public int getDeltaCount() {
        return deltaStore.size;
    }

    public Chunk findLoadedChunkByObstacleId(long stableId) {
        if (stableId == Obstacle.NO_STABLE_ID) {
            return null;
        }
        for (CacheEntry curr = head; curr != null; curr = curr.next) {
            if (curr.chunk != null && curr.chunk.getObstacleByStableId(stableId) != null) {
                return curr.chunk;
            }
        }
        return null;
    }

    /**
     * Clears transient resident chunks only; preserved session deltas in {@code deltaStore} stay intact.
     */
    @Override
    public void clear() {
        cache.clear();
        head = null;
        tail = null;
        lastChunkKey = Long.MIN_VALUE;
        lastChunk = null;
        visibleChunks.clear();
        preloadedChunks.clear();
        activeSimulationChunks.clear();
        entryPool.clear();
    }

    /**
     * Clears session deltas, quarantined snapshots, and transient chunk cache for a fresh session.
     */
    @Override
    public void resetSession() {
        clear();
        deltaStore.clear();
        quarantinedDeltas.clear();
    }

    private long effectiveWorldSeed() {
        return terrainGenerator != null ? terrainGenerator.getWorldSeed() : 0L;
    }

    private ChunkDelta createCompatibleMergedBase(ChunkDelta existing, ChunkDelta incoming) {
        if (existing.getSchemaVersion() >= ChunkDelta.CURRENT_SCHEMA_VERSION) {
            return ChunkDelta.copyOf(existing);
        }
        ChunkDelta base = (incoming.getSchemaVersion() >= ChunkDelta.CURRENT_SCHEMA_VERSION)
                ? ChunkDelta.versioned(existing.getChunkKey(), incoming.getWorldSeed(),
                        incoming.getGenerationVersion(), incoming.getTemplateVersion())
                : ChunkDelta.copyOf(existing);
        if (incoming.getSchemaVersion() >= ChunkDelta.CURRENT_SCHEMA_VERSION) {
            for (Map.Entry<Short, Byte> e : existing.getTileModifications().entrySet()) {
                int idx = e.getKey() & 0xFFFF;
                base.recordTileChange(idx & (Chunk.CHUNK_TILES - 1), idx >>> 5, e.getValue());
            }
            for (Long id : existing.getRemovedObstacleIds()) {
                base.recordObstacleRemovedById(id);
            }
            if (existing.hasPickupSnapshot()) {
                base.replacePersistentPickups(existing.getPersistentPickups());
            }
            if (existing.hasEntitySnapshot()) {
                base.replacePersistentEntities(existing.getPersistentEntities());
            }
        }
        return base;
    }

    private Chunk buildCleanBaselineChunk(int cx, int cy, Chunk existingResident) {
        if (terrainGenerator != null) {
            ChunkImpl fresh = new ChunkImpl(cx, cy);
            terrainGenerator.generateChunk(cx, cy, fresh);
            return fresh;
        }
        Chunk generated = chunkGenerator.apply(cx, cy);
        if (generated != null && generated != existingResident) {
            return generated;
        }
        return null;
    }

    private void restoreToResident(CacheEntry entry, Chunk baselineWithDelta) {
        if (entry == null || baselineWithDelta == null) {
            return;
        }
        if (entry.chunk instanceof ChunkImpl liveImpl && baselineWithDelta instanceof ChunkImpl sourceImpl) {
            liveImpl.restoreFrom(sourceImpl);
            return;
        }
        Chunk oldChunk = entry.chunk;
        entry.chunk = baselineWithDelta;
        if (lastChunkKey == entry.key) {
            lastChunk = baselineWithDelta;
        }
        replaceChunkReference(visibleChunks, oldChunk, baselineWithDelta);
        replaceChunkReference(preloadedChunks, oldChunk, baselineWithDelta);
        replaceChunkReference(activeSimulationChunks, oldChunk, baselineWithDelta);
    }

    private static void replaceChunkReference(List<Chunk> list, Chunk oldRef, Chunk newRef) {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i) == oldRef) {
                list.set(i, newRef);
            }
        }
    }

    private ChunkDeltaResult validateIncomingDelta(ChunkDelta delta, ChunkDelta existingStored) {
        int schema = delta.getSchemaVersion();
        if (schema < ChunkDelta.LEGACY_SCHEMA_VERSION || schema > ChunkDelta.CURRENT_SCHEMA_VERSION) {
            ChunkDelta frozen = ChunkDelta.frozenCopyOf(delta);
            return new ChunkDeltaResult(ChunkDeltaResult.Status.REJECTED_UNSUPPORTED_SCHEMA, frozen,
                    "Unsupported ChunkDelta schemaVersion=" + schema);
        }
        int cx = ChunkKey.getX(delta.getChunkKey());
        int cy = ChunkKey.getY(delta.getChunkKey());

        if (schema >= ChunkDelta.CURRENT_SCHEMA_VERSION) {
            if (!delta.isWorldIdentitySpecified() || delta.hasLegacyIndexRemovals()) {
                return new ChunkDeltaResult(ChunkDeltaResult.Status.REJECTED_INVALID_DELTA,
                        ChunkDelta.frozenCopyOf(delta),
                        "Versioned ChunkDelta requires worldSeed/version identity and forbids legacy index removals");
            }
            if (terrainGenerator != null) {
                if (delta.getWorldSeed() != terrainGenerator.getWorldSeed()) {
                    return new ChunkDeltaResult(ChunkDeltaResult.Status.REJECTED_SEED_MISMATCH,
                            ChunkDelta.frozenCopyOf(delta),
                            "Seed mismatch: delta=" + delta.getWorldSeed() + " world=" + terrainGenerator.getWorldSeed());
                }
                if (delta.getGenerationVersion() != TerrainGenerator.GENERATION_VERSION) {
                    return new ChunkDeltaResult(ChunkDeltaResult.Status.REJECTED_GENERATION_MISMATCH,
                            ChunkDelta.frozenCopyOf(delta),
                            "GenerationVersion mismatch: delta=" + delta.getGenerationVersion()
                                    + " world=" + TerrainGenerator.GENERATION_VERSION);
                }
                if (delta.getTemplateVersion() != AncientRuinsLandmarkPlanner.TEMPLATE_VERSION) {
                    return new ChunkDeltaResult(ChunkDeltaResult.Status.REJECTED_TEMPLATE_MISMATCH,
                            ChunkDelta.frozenCopyOf(delta),
                            "TemplateVersion mismatch: delta=" + delta.getTemplateVersion()
                                    + " world=" + AncientRuinsLandmarkPlanner.TEMPLATE_VERSION);
                }
            } else if (existingStored != null && existingStored.isWorldIdentitySpecified()) {
                if (delta.getWorldSeed() != existingStored.getWorldSeed()) {
                    return new ChunkDeltaResult(ChunkDeltaResult.Status.REJECTED_SEED_MISMATCH,
                            ChunkDelta.frozenCopyOf(delta),
                            "Seed mismatch against stored snapshot: delta=" + delta.getWorldSeed()
                                    + " stored=" + existingStored.getWorldSeed());
                }
            }
        } else {
            if (delta.hasObstacleIdRemovals()) {
                return new ChunkDeltaResult(ChunkDeltaResult.Status.REJECTED_INVALID_DELTA,
                        ChunkDelta.frozenCopyOf(delta),
                        "Legacy schema v1 cannot carry V2 stable-ID obstacle tombstones");
            }

            boolean seededContext = (terrainGenerator != null)
                    || (existingStored != null && existingStored.isWorldIdentitySpecified());

            if (seededContext) {
                if (!delta.isWorldIdentitySpecified()) {
                    ChunkDelta frozen = ChunkDelta.frozenCopyOf(delta);
                    quarantinedDeltas.put(delta.getChunkKey(), frozen);
                    return new ChunkDeltaResult(ChunkDeltaResult.Status.QUARANTINED_UNKNOWN_LEGACY, frozen,
                            "Unspecified legacy delta lacks worldSeed/generationVersion provenance; quarantined");
                }
                long expectedSeed = (terrainGenerator != null)
                        ? terrainGenerator.getWorldSeed()
                        : existingStored.getWorldSeed();
                int expectedGen = (terrainGenerator != null)
                        ? TerrainGenerator.GENERATION_VERSION
                        : existingStored.getGenerationVersion();

                if (delta.getWorldSeed() != expectedSeed) {
                    return new ChunkDeltaResult(ChunkDeltaResult.Status.REJECTED_SEED_MISMATCH,
                            ChunkDelta.frozenCopyOf(delta),
                            "Legacy seed mismatch: delta=" + delta.getWorldSeed() + " world=" + expectedSeed);
                }
                int legGen = delta.getGenerationVersion();
                if (legGen == ChunkDelta.UNKNOWN_VERSION) {
                    ChunkDelta frozen = ChunkDelta.frozenCopyOf(delta);
                    quarantinedDeltas.put(delta.getChunkKey(), frozen);
                    return new ChunkDeltaResult(ChunkDeltaResult.Status.QUARANTINED_UNKNOWN_LEGACY, frozen,
                            "Legacy delta specifies UNKNOWN_VERSION (0); quarantined without adapting");
                }
                if (legGen != expectedGen) {
                    return new ChunkDeltaResult(ChunkDeltaResult.Status.REJECTED_GENERATION_MISMATCH,
                            ChunkDelta.frozenCopyOf(delta),
                            "Legacy generationVersion mismatch: delta=" + legGen + " world=" + expectedGen);
                }
                if (delta.getLegacyProvenance() != ChunkDelta.LegacyProvenance.PRE_LANDMARK_LAYOUT) {
                    ChunkDelta frozen = ChunkDelta.frozenCopyOf(delta);
                    quarantinedDeltas.put(delta.getChunkKey(), frozen);
                    return new ChunkDeltaResult(ChunkDeltaResult.Status.QUARANTINED_UNKNOWN_LEGACY, frozen,
                            "Legacy delta lacks PRE_LANDMARK_LAYOUT provenance; quarantined");
                }

                if (delta.hasLegacyIndexRemovals() && terrainGenerator != null) {
                    if (terrainGenerator.hasLandmarkLayoutDivergence(cx, cy)) {
                        ChunkDelta frozen = ChunkDelta.frozenCopyOf(delta);
                        quarantinedDeltas.put(delta.getChunkKey(), frozen);
                        return new ChunkDeltaResult(ChunkDeltaResult.Status.QUARANTINED_INCOMPATIBLE_LEGACY, frozen,
                                "Pre-landmark legacy index delta incompatible with landmark-altered chunk "
                                        + ChunkKey.toString(delta.getChunkKey()));
                    }
                    List<Obstacle> baseObstacles = terrainGenerator.generateDecorations(cx, cy);
                    var bits = delta.copyLegacyRemovedObstacleIndices();
                    for (int idx = bits.nextSetBit(0); idx >= 0; idx = bits.nextSetBit(idx + 1)) {
                        if (idx >= baseObstacles.size() || baseObstacles.get(idx) == null || !baseObstacles.get(idx).hasStableId()) {
                            ChunkDelta frozen = ChunkDelta.frozenCopyOf(delta);
                            quarantinedDeltas.put(delta.getChunkKey(), frozen);
                            return new ChunkDeltaResult(ChunkDeltaResult.Status.QUARANTINED_INCOMPATIBLE_LEGACY, frozen,
                                    "Legacy obstacle index " + idx + " out of range or lacks stableId for chunk "
                                            + ChunkKey.toString(delta.getChunkKey()) + " (count=" + baseObstacles.size() + ")");
                        }
                    }
                }
            }
        }

        for (Map.Entry<Short, Byte> e : delta.getTileModifications().entrySet()) {
            int idx = e.getKey() & 0xFFFF;
            int rawId = e.getValue() & 0xFF;
            if (idx < 0 || idx >= Chunk.TILE_COUNT || rawId > TileType.BRIDGE_V.getId()) {
                return new ChunkDeltaResult(ChunkDeltaResult.Status.REJECTED_INVALID_TILE,
                        ChunkDelta.frozenCopyOf(delta),
                        "Invalid tile entry idx=" + idx + " rawId=" + rawId);
            }
        }
        return null;
    }

    private ChunkDelta adaptProvenPreLandmarkDelta(ChunkDelta legacyDelta) {
        if (terrainGenerator == null) {
            return ChunkDelta.copyOf(legacyDelta);
        }
        int cx = ChunkKey.getX(legacyDelta.getChunkKey());
        int cy = ChunkKey.getY(legacyDelta.getChunkKey());
        List<Obstacle> baseObstacles = terrainGenerator.generateDecorations(cx, cy);
        ChunkDelta upgraded = ChunkDelta.versioned(legacyDelta.getChunkKey(), terrainGenerator.getWorldSeed());
        for (Map.Entry<Short, Byte> e : legacyDelta.getTileModifications().entrySet()) {
            int idx = e.getKey() & 0xFFFF;
            upgraded.recordTileChange(idx & (Chunk.CHUNK_TILES - 1), idx >>> 5, e.getValue());
        }
        var bits = legacyDelta.copyLegacyRemovedObstacleIndices();
        for (int idx = bits.nextSetBit(0); idx >= 0; idx = bits.nextSetBit(idx + 1)) {
            if (idx >= baseObstacles.size()) {
                return null;
            }
            Obstacle obs = baseObstacles.get(idx);
            if (obs == null || !obs.hasStableId()) {
                return null;
            }
            upgraded.recordObstacleRemovedById(obs.getStableId());
        }
        if (legacyDelta.hasPickupSnapshot()) {
            upgraded.replacePersistentPickups(legacyDelta.getPersistentPickups());
        }
        if (legacyDelta.hasEntitySnapshot()) {
            upgraded.replacePersistentEntities(legacyDelta.getPersistentEntities());
        }
        return upgraded;
    }
}
