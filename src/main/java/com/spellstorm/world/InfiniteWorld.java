package com.spellstorm.world;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.math.Rectangle;
import com.badlogic.gdx.utils.LongMap;
import com.spellstorm.assets.TextureManager;
import com.spellstorm.camera.GameCamera;
import com.spellstorm.math.CollisionUtils;
import com.spellstorm.math.Vector2D;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Chunk-streamed infinite procedural world grid for SpellStorm.
 *
 * <p>Implements {@link WorldGrid} and {@link FloatingOriginAware}:
 * <ul>
 *   <li>Coordinates multi-chunk traversability and collision resolution across chunk boundaries without seams.</li>
 *   <li>Strictly unbounded: supports infinite 4-quadrant exploration (negative & positive coordinates).</li>
 *   <li>Two-tier spatial partitioning for zero-allocation, high-frequency collision queries.</li>
 *   <li>Caches visible obstacles in world-local coordinates for rendering without per-frame heap allocations.</li>
 *   <li>Atomic floating-origin rebasing response.</li>
 * </ul>
 */
public class InfiniteWorld implements WorldGrid, FloatingOriginAware {

    public static final float MAX_OBSTACLE_RADIUS = 16.0f;
    /**
     * Maximum spatial reach from an obstacle's visual anchor to any point on its collision circle
     * (covering {@code |collisionOffsetY| + collisionRadius}, e.g., {@code RUINS}: 10 + 14 = 24 px)
     * plus a seam safety buffer so cross-chunk queries never miss offset colliders.
     */
    public static final float MAX_OBSTACLE_QUERY_REACH_PX = 32.0f;
    private static final int FLOOR_DECAL_CACHE_MAX_CAPACITY = ChunkManager.MAX_CACHE_CAPACITY; // 128

    private static final class FloorDecalCacheEntry {
        long chunkKey;
        List<AncientRuinsLandmarkPlanner.LandmarkFloorDecal> decals;
        FloorDecalCacheEntry prev;
        FloorDecalCacheEntry next;
    }

    private final ChunkManager chunkManager;
    private final FloatingOriginManager originManager;
    private final Autotiler autotiler;
    private final TerrainGenerator terrainGenerator;

    // Zero-allocation rendering cache for visible obstacles in world-local coordinates
    private final List<Obstacle> cachedVisibleObstacles = new ArrayList<>(256);
    private final List<Obstacle> unmodifiableVisibleObstacles = Collections.unmodifiableList(cachedVisibleObstacles);

    // Bounded primitive-keyed LRU cache (full 64-bit key lookup, collision-resolved) + reusable view pool
    private final LongMap<FloorDecalCacheEntry> floorDecalCache =
            new LongMap<>(FLOOR_DECAL_CACHE_MAX_CAPACITY * 2, 0.75f);
    private final List<FloorDecalCacheEntry> floorDecalEntryPool =
            new ArrayList<>(FLOOR_DECAL_CACHE_MAX_CAPACITY);
    private FloorDecalCacheEntry floorDecalHead;
    private FloorDecalCacheEntry floorDecalTail;
    private final List<AncientRuinsLandmarkPlanner.VisibleFloorDecal> floorDecalPool = new ArrayList<>(16);
    private final List<AncientRuinsLandmarkPlanner.VisibleFloorDecal> cachedVisibleFloorDecals = new ArrayList<>(16);
    private final List<AncientRuinsLandmarkPlanner.VisibleFloorDecal> unmodifiableVisibleFloorDecals =
            Collections.unmodifiableList(cachedVisibleFloorDecals);
    private final Rectangle floorDecalCullScratch = new Rectangle();
    private final Rectangle obstacleCullScratch = new Rectangle();

    public InfiniteWorld(ChunkManager chunkManager) {
        this(chunkManager, null);
    }

    public InfiniteWorld(ChunkManager chunkManager, FloatingOriginManager originManager) {
        this(chunkManager, originManager, deriveAutotiler(chunkManager));
    }

    public InfiniteWorld(ChunkManager chunkManager, FloatingOriginManager originManager, Autotiler autotiler) {
        this.chunkManager = Objects.requireNonNull(chunkManager, "ChunkManager cannot be null");
        this.originManager = originManager;
        this.autotiler = autotiler;
        this.terrainGenerator = deriveTerrainGenerator(chunkManager);
        if (originManager != null) {
            originManager.registerListener(this);
            originManager.registerListener(chunkManager);
        }
    }

    private static Autotiler deriveAutotiler(ChunkManager chunkManager) {
        if (chunkManager instanceof ChunkManagerImpl cmi && cmi.getTerrainGenerator() != null) {
            return new Autotiler(cmi.getTerrainGenerator());
        }
        return null;
    }

    private static TerrainGenerator deriveTerrainGenerator(ChunkManager chunkManager) {
        if (chunkManager instanceof ChunkManagerImpl cmi) {
            return cmi.getTerrainGenerator();
        }
        return null;
    }

    public ChunkManager getChunkManager() {
        return chunkManager;
    }

    public FloatingOriginManager getOriginManager() {
        return originManager;
    }

    public Autotiler getAutotiler() {
        return autotiler;
    }

    // =========================================================================
    // FloatingOriginAware Implementation
    // =========================================================================

    @Override
    public void onOriginShift(long deltaX, long deltaY) {
        cachedVisibleObstacles.clear();
    }

    // =========================================================================
    // WorldGrid Grid Queries
    // =========================================================================

    @Override
    public TileType getTile(int tx, int ty) {
        int cx = Math.floorDiv(tx, Chunk.CHUNK_TILES);
        int cy = Math.floorDiv(ty, Chunk.CHUNK_TILES);
        int lx = Math.floorMod(tx, Chunk.CHUNK_TILES);
        int ly = Math.floorMod(ty, Chunk.CHUNK_TILES);
        Chunk chunk = chunkManager.getChunk(cx, cy);
        return chunk.getLocalTile(lx, ly);
    }

    /**
     * Authoritative tracked tile mutation helper routing through {@link ChunkManager#recordTileEdit}.
     * Updates both session persistence and any resident chunk cache cleanly.
     */
    public ChunkDeltaResult recordTileEdit(int globalTileX, int globalTileY, TileType newTile) {
        int cx = Math.floorDiv(globalTileX, Chunk.CHUNK_TILES);
        int cy = Math.floorDiv(globalTileY, Chunk.CHUNK_TILES);
        int lx = Math.floorMod(globalTileX, Chunk.CHUNK_TILES);
        int ly = Math.floorMod(globalTileY, Chunk.CHUNK_TILES);
        return chunkManager.recordTileEdit(cx, cy, lx, ly, newTile);
    }

    /**
     * Authoritative obstacle removal helper requiring a procedural stable ID on {@code obstacle}.
     * Updates both session persistence and resident chunk visuals/colliders immediately.
     */
    public ChunkDeltaResult recordObstacleRemoval(Obstacle obstacle) {
        if (obstacle == null || !obstacle.hasStableId()) {
            return new ChunkDeltaResult(ChunkDeltaResult.Status.REJECTED_MISSING_STABLE_ID, null,
                    "Obstacle does not carry a stable procedural ID");
        }
        if (chunkManager instanceof ChunkManagerImpl impl) {
            Chunk owner = impl.findLoadedChunkByObstacleId(obstacle.getStableId());
            if (owner != null) {
                return chunkManager.recordObstacleRemoval(owner.getChunkKey(), obstacle.getStableId());
            }
        }
        long gx = (long) Math.floor(obstacle.getPosition().x) + chunkManager.getOriginShiftX();
        long gy = (long) Math.floor(obstacle.getPosition().y) + chunkManager.getOriginShiftY();
        int cx = (int) Math.floorDiv(gx, (long) Chunk.CHUNK_SIZE_PX);
        int cy = (int) Math.floorDiv(gy, (long) Chunk.CHUNK_SIZE_PX);
        return chunkManager.recordObstacleRemoval(ChunkKey.of(cx, cy), obstacle.getStableId());
    }

    @Override
    public Chunk peekLoadedChunk(int cx, int cy) {
        return chunkManager.peekLoadedChunk(cx, cy);
    }

    @Override
    public TileType peekStoredTileOverride(int cx, int cy, int lx, int ly) {
        return chunkManager.peekStoredTileOverride(cx, cy, lx, ly);
    }

    @Override
    public long peekStoredDeltaBorderVersion(int cx, int cy, int edgeDir) {
        return chunkManager.peekStoredDeltaBorderVersion(cx, cy, edgeDir);
    }

    @Override
    public TileType peekEffectiveGlobalTile(int gx, int gy) {
        if (chunkManager == null && terrainGenerator == null) {
            return null;
        }
        int cx = Math.floorDiv(gx, Chunk.CHUNK_TILES);
        int cy = Math.floorDiv(gy, Chunk.CHUNK_TILES);
        int lx = Math.floorMod(gx, Chunk.CHUNK_TILES);
        int ly = Math.floorMod(gy, Chunk.CHUNK_TILES);
        if (chunkManager != null) {
            Chunk loaded = chunkManager.peekLoadedChunk(cx, cy);
            if (loaded != null) {
                return loaded.getLocalTile(lx, ly);
            }
            TileType stored = chunkManager.peekStoredTileOverride(cx, cy, lx, ly);
            if (stored != null) {
                return stored;
            }
        }
        if (terrainGenerator != null) {
            return terrainGenerator.sampleTileType(gx, gy);
        }
        return null;
    }

    @Override
    public boolean supportsArterialBridgeHints() {
        return terrainGenerator != null;
    }

    @Override
    public int getArterialRoadPeriod() {
        return TerrainGenerator.ROAD_PERIOD;
    }

    @Override
    public int getArterialHighwayHalfWidth() {
        return terrainGenerator != null ? terrainGenerator.getHighwayHalfWidth() : TerrainGenerator.HIGHWAY_HALF_WIDTH;
    }

    @Override
    public int getArterialTrailHalfWidth() {
        return terrainGenerator != null ? terrainGenerator.getTrailHalfWidth() : TerrainGenerator.TRAIL_HALF_WIDTH;
    }

    @Override
    public long getTerrainEditEpoch() {
        return chunkManager.getTerrainEditEpoch();
    }

    @Override
    public long getOriginShiftX() {
        return chunkManager.getOriginShiftX();
    }

    @Override
    public long getOriginShiftY() {
        return chunkManager.getOriginShiftY();
    }

    public int getActiveGenerationVersion() {
        return chunkManager.getActiveGenerationVersion();
    }

    /**
     * Exports a sparse, immutable {@link WorldSaveSnapshot} bound to this infinite world's seed
     * and procedural/landmark versions. Contains ONLY edited chunks.
     */
    public WorldSaveSnapshot exportWorldSaveSnapshot() {
        long seed = terrainGenerator != null ? terrainGenerator.getWorldSeed() : 0L;
        return new WorldSaveSnapshot(
                seed,
                getActiveGenerationVersion(),
                AncientRuinsLandmarkPlanner.TEMPLATE_VERSION,
                ChunkDelta.CURRENT_SCHEMA_VERSION,
                chunkManager.exportDeltaSnapshots());
    }

    /**
     * Atomically validates and imports a {@link WorldSaveSnapshot} into the backing {@link ChunkManager}.
     */
    public WorldSaveResult importWorldSaveSnapshot(WorldSaveSnapshot snapshot) {
        WorldSaveResult res = chunkManager.importDeltaSnapshots(snapshot);
        if (res.isSuccess()) {
            cachedVisibleObstacles.clear();
        }
        return res;
    }

    @Override
    public boolean isSolidTile(int tx, int ty) {
        return getTile(tx, ty).isSolid();
    }

    @Override
    public boolean isWaterTile(int tx, int ty) {
        return getTile(tx, ty) == TileType.WATER;
    }

    // =========================================================================
    // Traversability & Sliding Collision (Seam-Free Multi-Chunk Resolution)
    // =========================================================================

    @Override
    public boolean isTraversable(float worldX, float worldY, float radius) {
        if (radius < 0.0f) {
            return false;
        }

        long originX = chunkManager.getOriginShiftX();
        long originY = chunkManager.getOriginShiftY();

        // 1. Circle-AABB test against solid tiles across touched chunks
        long gMinX = (long) Math.floor(worldX - radius) + originX;
        long gMaxX = (long) Math.floor(worldX + radius) + originX;
        long gMinY = (long) Math.floor(worldY - radius) + originY;
        long gMaxY = (long) Math.floor(worldY + radius) + originY;

        int minTx = (int) Math.floorDiv(gMinX, (long) TileMap.TILE_SIZE);
        int maxTx = (int) Math.floorDiv(gMaxX, (long) TileMap.TILE_SIZE);
        int minTy = (int) Math.floorDiv(gMinY, (long) TileMap.TILE_SIZE);
        int maxTy = (int) Math.floorDiv(gMaxY, (long) TileMap.TILE_SIZE);

        for (int ty = minTy; ty <= maxTy; ty++) {
            for (int tx = minTx; tx <= maxTx; tx++) {
                int cx = Math.floorDiv(tx, Chunk.CHUNK_TILES);
                int cy = Math.floorDiv(ty, Chunk.CHUNK_TILES);
                int lx = Math.floorMod(tx, Chunk.CHUNK_TILES);
                int ly = Math.floorMod(ty, Chunk.CHUNK_TILES);
                Chunk chunk = chunkManager.getChunk(cx, cy);
                if (chunk.getLocalTile(lx, ly).isSolid()) {
                    float tileWorldLeft = (float) (((long) tx * TileMap.TILE_SIZE) - originX);
                    float tileWorldTop = (float) (((long) ty * TileMap.TILE_SIZE) - originY);
                    if (CollisionUtils.checkCircleVsAABB(worldX, worldY, radius,
                            tileWorldLeft, tileWorldTop, TileMap.TILE_SIZE, TileMap.TILE_SIZE)) {
                        return false;
                    }
                }
            }
        }

        // 2. Circle-circle test against obstacles across touched chunks
        return !collidesWithChunkObstacles(worldX, worldY, radius, originX, originY);
    }

    @Override
    public boolean isProjectileTraversable(float worldX, float worldY, float radius) {
        if (radius < 0.0f) {
            return false;
        }
        return !collidesWithChunkObstacles(worldX, worldY, radius,
                chunkManager.getOriginShiftX(), chunkManager.getOriginShiftY());
    }

    @Override
    public List<Obstacle> getObstaclesNear(float worldX, float worldY, float searchRadius) {
        float r = Math.max(0.0f, searchRadius);
        long originX = chunkManager.getOriginShiftX();
        long originY = chunkManager.getOriginShiftY();

        long obsGMinX = (long) Math.floor(worldX - r - MAX_OBSTACLE_QUERY_REACH_PX) + originX;
        long obsGMaxX = (long) Math.floor(worldX + r + MAX_OBSTACLE_QUERY_REACH_PX) + originX;
        long obsGMinY = (long) Math.floor(worldY - r - MAX_OBSTACLE_QUERY_REACH_PX) + originY;
        long obsGMaxY = (long) Math.floor(worldY + r + MAX_OBSTACLE_QUERY_REACH_PX) + originY;

        int minCx = (int) Math.floorDiv(obsGMinX, (long) Chunk.CHUNK_SIZE_PX);
        int maxCx = (int) Math.floorDiv(obsGMaxX, (long) Chunk.CHUNK_SIZE_PX);
        int minCy = (int) Math.floorDiv(obsGMinY, (long) Chunk.CHUNK_SIZE_PX);
        int maxCy = (int) Math.floorDiv(obsGMaxY, (long) Chunk.CHUNK_SIZE_PX);

        List<Obstacle> result = new ArrayList<>();
        for (int cy = minCy; cy <= maxCy; cy++) {
            for (int cx = minCx; cx <= maxCx; cx++) {
                Chunk chunk = chunkManager.getChunk(cx, cy);
                List<Obstacle> worldObstacles = chunk.getWorldObstacles(originX, originY);
                for (int i = 0; i < worldObstacles.size(); i++) {
                    Obstacle obs = worldObstacles.get(i);
                    if (obs == null) {
                        continue;
                    }
                    Vector2D center = obs.getCollisionCenter();
                    float limit = r + Math.max(0.0f, obs.getCollisionRadius());
                    float dx = worldX - center.x;
                    float dy = worldY - center.y;
                    if ((dx * dx + dy * dy) <= (limit * limit)) {
                        result.add(obs);
                    }
                }
            }
        }
        return result;
    }

    private boolean collidesWithChunkObstacles(float worldX, float worldY, float radius, long originX, long originY) {
        // Expanded by MAX_OBSTACLE_QUERY_REACH_PX to evaluate offset/large obstacles crossing chunk seams
        long obsGMinX = (long) Math.floor(worldX - radius - MAX_OBSTACLE_QUERY_REACH_PX) + originX;
        long obsGMaxX = (long) Math.floor(worldX + radius + MAX_OBSTACLE_QUERY_REACH_PX) + originX;
        long obsGMinY = (long) Math.floor(worldY - radius - MAX_OBSTACLE_QUERY_REACH_PX) + originY;
        long obsGMaxY = (long) Math.floor(worldY + radius + MAX_OBSTACLE_QUERY_REACH_PX) + originY;

        int minCx = (int) Math.floorDiv(obsGMinX, (long) Chunk.CHUNK_SIZE_PX);
        int maxCx = (int) Math.floorDiv(obsGMaxX, (long) Chunk.CHUNK_SIZE_PX);
        int minCy = (int) Math.floorDiv(obsGMinY, (long) Chunk.CHUNK_SIZE_PX);
        int maxCy = (int) Math.floorDiv(obsGMaxY, (long) Chunk.CHUNK_SIZE_PX);

        for (int cy = minCy; cy <= maxCy; cy++) {
            long chunkOriginY = ((long) cy * (long) Chunk.CHUNK_SIZE_PX) - originY;
            float localY = worldY - (float) chunkOriginY;

            for (int cx = minCx; cx <= maxCx; cx++) {
                long chunkOriginX = ((long) cx * (long) Chunk.CHUNK_SIZE_PX) - originX;
                float localX = worldX - (float) chunkOriginX;

                Chunk chunk = chunkManager.getChunk(cx, cy);
                if (chunk.collidesWithLocalObstacle(localX, localY, radius)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public Vector2D resolveCollision(float oldX, float oldY, float newX, float newY, float radius) {
        return CollisionUtils.resolveSlidingUnbounded(oldX, oldY, newX, newY, radius, this::isTraversable);
    }

    @Override
    public Vector2D resolveCollision(Vector2D oldPos, Vector2D newPos, float radius) {
        float ox = oldPos != null ? oldPos.x : 0.0f;
        float oy = oldPos != null ? oldPos.y : 0.0f;
        float nx = newPos != null ? newPos.x : 0.0f;
        float ny = newPos != null ? newPos.y : 0.0f;
        return resolveCollision(ox, oy, nx, ny, radius);
    }

    // =========================================================================
    // Coordinate Conversions
    // =========================================================================

    @Override
    public int worldToTileX(float worldX) {
        long gx = (long) Math.floor(worldX) + chunkManager.getOriginShiftX();
        return (int) Math.floorDiv(gx, (long) TileMap.TILE_SIZE);
    }

    @Override
    public int worldToTileY(float worldY) {
        long gy = (long) Math.floor(worldY) + chunkManager.getOriginShiftY();
        return (int) Math.floorDiv(gy, (long) TileMap.TILE_SIZE);
    }

    @Override
    public float tileToWorldX(int tx) {
        return (float) (((long) tx * (long) TileMap.TILE_SIZE + ((long) TileMap.TILE_SIZE / 2L)) - chunkManager.getOriginShiftX());
    }

    @Override
    public float tileToWorldY(int ty) {
        return (float) (((long) ty * (long) TileMap.TILE_SIZE + ((long) TileMap.TILE_SIZE / 2L)) - chunkManager.getOriginShiftY());
    }

    @Override
    public Vector2D tileToWorld(int tx, int ty) {
        return new Vector2D(tileToWorldX(tx), tileToWorldY(ty));
    }

    @Override
    public Rectangle getWorldBounds() {
        return null; // Unbounded infinite world
    }

    @Override
    public boolean isBounded() {
        return false;
    }

    // =========================================================================
    // Rendering & Visible Obstacle Caching (Zero GC Allocations)
    // =========================================================================

    @Override
    public void drawTerrain(SpriteBatch batch, TextureManager textureManager, GameCamera camera, float elapsed) {
        if (batch == null || textureManager == null) {
            return;
        }
        List<Chunk> visibleChunks = chunkManager.getVisibleChunks(camera);
        long originX = chunkManager.getOriginShiftX();
        long originY = chunkManager.getOriginShiftY();

        try {
            for (int i = 0; i < visibleChunks.size(); i++) {
                Chunk chunk = visibleChunks.get(i);
                float drawX = (float) (((long) chunk.getChunkX() * (long) Chunk.CHUNK_SIZE_PX) - originX);
                float drawY = (float) (((long) chunk.getChunkY() * (long) Chunk.CHUNK_SIZE_PX) - originY);
                chunk.draw(batch, textureManager, drawX, drawY, elapsed, autotiler, this);
            }
        } finally {
            batch.setColor(Color.WHITE);
        }
    }

    @Override
    public List<Obstacle> getVisibleObstacles(GameCamera camera) {
        cachedVisibleObstacles.clear();

        List<Chunk> chunks = (camera != null)
                ? chunkManager.getVisibleChunks(camera)
                : chunkManager.getActiveSimulationChunks();

        long originX = chunkManager.getOriginShiftX();
        long originY = chunkManager.getOriginShiftY();

        for (int i = 0; i < chunks.size(); i++) {
            Chunk chunk = chunks.get(i);
            List<Obstacle> worldObstacles = chunk.getWorldObstacles(originX, originY);
            for (int j = 0; j < worldObstacles.size(); j++) {
                Obstacle obs = worldObstacles.get(j);
                if (camera == null || camera.isVisible(obs.computeEffectiveVisualBounds(obstacleCullScratch))) {
                    cachedVisibleObstacles.add(obs);
                }
            }
        }

        return unmodifiableVisibleObstacles;
    }

    @Override
    public List<AncientRuinsLandmarkPlanner.VisibleFloorDecal> getVisibleFloorDecals(GameCamera camera) {
        cachedVisibleFloorDecals.clear();
        if (terrainGenerator == null) {
            return unmodifiableVisibleFloorDecals;
        }

        int maxCacheEntries = getFloorDecalCacheCapacity();
        if (floorDecalCache.size > maxCacheEntries) {
            pruneFloorDecalCache(maxCacheEntries);
        }

        List<Chunk> chunks = (camera != null)
                ? chunkManager.getVisibleChunks(camera)
                : chunkManager.getActiveSimulationChunks();

        long originX = chunkManager.getOriginShiftX();
        long originY = chunkManager.getOriginShiftY();
        int poolIdx = 0;

        for (int i = 0; i < chunks.size(); i++) {
            Chunk chunk = chunks.get(i);
            List<AncientRuinsLandmarkPlanner.LandmarkFloorDecal> chunkDecals =
                    getOrComputeChunkFloorDecals(chunk, maxCacheEntries);
            for (int j = 0; j < chunkDecals.size(); j++) {
                AncientRuinsLandmarkPlanner.LandmarkFloorDecal decal = chunkDecals.get(j);
                float worldX = (float) (decal.getGlobalLeftPx() - originX);
                float worldY = (float) (decal.getGlobalTopPx() - originY);
                float width = decal.getWidth();
                float height = decal.getHeight();
                if (camera != null) {
                    floorDecalCullScratch.set(worldX, worldY, width, height);
                    if (!camera.isVisible(floorDecalCullScratch)) {
                        continue;
                    }
                }
                AncientRuinsLandmarkPlanner.VisibleFloorDecal pooled;
                if (poolIdx < floorDecalPool.size()) {
                    pooled = floorDecalPool.get(poolIdx);
                } else {
                    pooled = new AncientRuinsLandmarkPlanner.VisibleFloorDecal();
                    floorDecalPool.add(pooled);
                }
                poolIdx++;
                pooled.landmarkId = decal.getLandmarkId();
                pooled.textureId = decal.getTextureId();
                pooled.worldX = worldX;
                pooled.worldY = worldY;
                pooled.width = width;
                pooled.height = height;
                pooled.biome = decal.getBiome();
                cachedVisibleFloorDecals.add(pooled);
            }
        }

        return unmodifiableVisibleFloorDecals;
    }

    public void clearCache() {
        cachedVisibleObstacles.clear();
        cachedVisibleFloorDecals.clear();
        FloorDecalCacheEntry curr = floorDecalHead;
        while (curr != null) {
            FloorDecalCacheEntry next = curr.next;
            curr.decals = null;
            curr.prev = null;
            curr.next = null;
            if (floorDecalEntryPool.size() < FLOOR_DECAL_CACHE_MAX_CAPACITY) {
                floorDecalEntryPool.add(curr);
            }
            curr = next;
        }
        floorDecalCache.clear();
        floorDecalHead = null;
        floorDecalTail = null;
    }

    int getFloorDecalCacheSize() {
        return floorDecalCache.size;
    }

    private int getFloorDecalCacheCapacity() {
        int cmCapacity = chunkManager.getCacheCapacity();
        return Math.max(ChunkManager.MIN_CACHE_CAPACITY, Math.min(cmCapacity, FLOOR_DECAL_CACHE_MAX_CAPACITY));
    }

    private List<AncientRuinsLandmarkPlanner.LandmarkFloorDecal> getOrComputeChunkFloorDecals(Chunk chunk, int maxCapacity) {
        int cx = chunk.getChunkX();
        int cy = chunk.getChunkY();
        long key = ChunkKey.of(cx, cy);
        FloorDecalCacheEntry entry = floorDecalCache.get(key);
        if (entry != null && entry.chunkKey == key) {
            moveFloorEntryToHead(entry);
            return entry.decals;
        }

        List<AncientRuinsLandmarkPlanner.LandmarkFloorDecal> chunkDecals =
                AncientRuinsLandmarkPlanner.getOwnedFloorDecalsForChunk(terrainGenerator, cx, cy);

        FloorDecalCacheEntry target;
        if (floorDecalCache.size >= maxCapacity && floorDecalTail != null) {
            target = evictFloorDecalTail();
        } else if (!floorDecalEntryPool.isEmpty()) {
            target = floorDecalEntryPool.remove(floorDecalEntryPool.size() - 1);
        } else {
            target = new FloorDecalCacheEntry();
        }
        if (target == null) {
            target = new FloorDecalCacheEntry();
        }
        target.chunkKey = key;
        target.decals = chunkDecals;
        addFloorEntryToHead(target);
        floorDecalCache.put(key, target);
        return chunkDecals;
    }

    private void pruneFloorDecalCache(int maxCapacity) {
        while (floorDecalCache.size > maxCapacity && floorDecalTail != null) {
            FloorDecalCacheEntry evicted = evictFloorDecalTail();
            if (evicted != null && floorDecalEntryPool.size() < FLOOR_DECAL_CACHE_MAX_CAPACITY) {
                floorDecalEntryPool.add(evicted);
            }
        }
    }

    private FloorDecalCacheEntry evictFloorDecalTail() {
        FloorDecalCacheEntry evicted = floorDecalTail;
        if (evicted == null) {
            return null;
        }
        unlinkFloorEntry(evicted);
        floorDecalCache.remove(evicted.chunkKey);
        evicted.decals = null;
        return evicted;
    }

    private void addFloorEntryToHead(FloorDecalCacheEntry entry) {
        entry.prev = null;
        entry.next = floorDecalHead;
        if (floorDecalHead != null) {
            floorDecalHead.prev = entry;
        }
        floorDecalHead = entry;
        if (floorDecalTail == null) {
            floorDecalTail = entry;
        }
    }

    private void moveFloorEntryToHead(FloorDecalCacheEntry entry) {
        if (entry == floorDecalHead) {
            return;
        }
        unlinkFloorEntry(entry);
        addFloorEntryToHead(entry);
    }

    private void unlinkFloorEntry(FloorDecalCacheEntry entry) {
        if (entry.prev != null) {
            entry.prev.next = entry.next;
        } else {
            floorDecalHead = entry.next;
        }
        if (entry.next != null) {
            entry.next.prev = entry.prev;
        } else {
            floorDecalTail = entry.prev;
        }
        entry.prev = null;
        entry.next = null;
    }
}
