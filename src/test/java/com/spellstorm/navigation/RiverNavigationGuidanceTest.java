package com.spellstorm.navigation;

import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.math.Rectangle;
import com.spellstorm.HeadlessTestRunner;
import com.spellstorm.assets.TextureManager;
import com.spellstorm.camera.GameCamera;
import com.spellstorm.entities.BossEnemy;
import com.spellstorm.entities.Enemy;
import com.spellstorm.entities.MeleeEnemy;
import com.spellstorm.entities.RangedEnemy;
import com.spellstorm.entities.TankEnemy;
import com.spellstorm.math.CollisionUtils;
import com.spellstorm.math.Vector2D;
import com.spellstorm.world.Chunk;
import com.spellstorm.world.ChunkKey;
import com.spellstorm.world.ChunkManagerImpl;
import com.spellstorm.world.DecoType;
import com.spellstorm.world.FloatingOriginManager;
import com.spellstorm.world.InfiniteWorld;
import com.spellstorm.world.Obstacle;
import com.spellstorm.world.TerrainGenerator;
import com.spellstorm.world.TileMap;
import com.spellstorm.world.TileType;
import com.spellstorm.world.WorldGrid;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("SS-059: Local Navigation Optimization, Non-Loading Bridge Guidance & Steering")
public class RiverNavigationGuidanceTest {

    private static final float DT = 1.0f / 60.0f;

    @BeforeAll
    static void initHeadless() {
        HeadlessTestRunner.init();
    }

    @FunctionalInterface
    interface TileRule {
        TileType tileAt(int gx, int gy);
    }

    /**
     * Explicit synthetic unbounded WorldGrid fixture supporting configurable arterial bridge hints,
     * non-loading {@link #peekEffectiveGlobalTile(int, int)}, and tracked tile edits with epoch bumps.
     */
    static final class HintCapableUnboundedGrid implements WorldGrid {
        private final TileRule baseRule;
        private final boolean bridgeHintsSupported;
        private final Map<Long, TileType> edits = new HashMap<>();
        private final java.util.List<Obstacle> obstacles = new java.util.ArrayList<>();
        private long terrainEditEpoch = 0L;
        private long originShiftX = 0L;
        private long originShiftY = 0L;
        private int getTileCalls = 0;
        private int peekCalls = 0;
        private int roadPeriod = TerrainGenerator.ROAD_PERIOD;
        private int highwayHalfWidth = TerrainGenerator.HIGHWAY_HALF_WIDTH;
        private int trailHalfWidth = TerrainGenerator.TRAIL_HALF_WIDTH_V2;

        HintCapableUnboundedGrid(TileRule baseRule, boolean bridgeHintsSupported) {
            this.baseRule = baseRule;
            this.bridgeHintsSupported = bridgeHintsSupported;
        }

        void setTileEdit(int gx, int gy, TileType tile) {
            edits.put(BridgeGuidance.packTileKey(gx, gy), tile);
            terrainEditEpoch++;
        }

        void addObstacle(Obstacle obstacle) {
            if (obstacle != null) {
                obstacles.add(obstacle);
            }
        }

        void setArterialGeometry(int roadPeriod, int highwayHalfWidth, int trailHalfWidth) {
            this.roadPeriod = roadPeriod;
            this.highwayHalfWidth = highwayHalfWidth;
            this.trailHalfWidth = trailHalfWidth;
        }

        void rebase(long deltaX, long deltaY) {
            originShiftX += deltaX;
            originShiftY += deltaY;
        }

        void resetCounters() {
            getTileCalls = 0;
            peekCalls = 0;
        }

        int getGetTileCalls() {
            return getTileCalls;
        }

        int getPeekCalls() {
            return peekCalls;
        }

        private TileType effectiveTile(int gx, int gy) {
            TileType edited = edits.get(BridgeGuidance.packTileKey(gx, gy));
            return (edited != null) ? edited : baseRule.tileAt(gx, gy);
        }

        @Override
        public TileType peekEffectiveGlobalTile(int gx, int gy) {
            peekCalls++;
            return effectiveTile(gx, gy);
        }

        @Override
        public boolean supportsArterialBridgeHints() {
            return bridgeHintsSupported;
        }

        @Override
        public int getArterialRoadPeriod() {
            return roadPeriod;
        }

        @Override
        public int getArterialHighwayHalfWidth() {
            return highwayHalfWidth;
        }

        @Override
        public int getArterialTrailHalfWidth() {
            return trailHalfWidth;
        }

        @Override
        public long getTerrainEditEpoch() {
            return terrainEditEpoch;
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
        public TileType getTile(int tx, int ty) {
            getTileCalls++;
            return effectiveTile(tx, ty);
        }

        @Override
        public boolean isSolidTile(int tx, int ty) {
            return getTile(tx, ty).isSolid();
        }

        @Override
        public boolean isWaterTile(int tx, int ty) {
            return getTile(tx, ty) == TileType.WATER;
        }

        @Override
        public boolean isTraversable(float x, float y, float radius) {
            if (radius < 0.0f) {
                return false;
            }
            long gMinX = (long) Math.floor(x - radius) + originShiftX;
            long gMaxX = (long) Math.floor(x + radius) + originShiftX;
            long gMinY = (long) Math.floor(y - radius) + originShiftY;
            long gMaxY = (long) Math.floor(y + radius) + originShiftY;

            int minTx = (int) Math.floorDiv(gMinX, (long) TileMap.TILE_SIZE);
            int maxTx = (int) Math.floorDiv(gMaxX, (long) TileMap.TILE_SIZE);
            int minTy = (int) Math.floorDiv(gMinY, (long) TileMap.TILE_SIZE);
            int maxTy = (int) Math.floorDiv(gMaxY, (long) TileMap.TILE_SIZE);

            for (int ty = minTy; ty <= maxTy; ty++) {
                for (int tx = minTx; tx <= maxTx; tx++) {
                    if (effectiveTile(tx, ty).isSolid()) {
                        float left = (float) ((long) tx * TileMap.TILE_SIZE - originShiftX);
                        float top = (float) ((long) ty * TileMap.TILE_SIZE - originShiftY);
                        if (CollisionUtils.checkCircleVsAABB(x, y, radius, left, top,
                                TileMap.TILE_SIZE, TileMap.TILE_SIZE)) {
                            return false;
                        }
                    }
                }
            }
            for (int i = 0; i < obstacles.size(); i++) {
                Obstacle obs = obstacles.get(i);
                if (obs != null && obs.collidesWith(x - originShiftX, y - originShiftY, radius)) {
                    return false;
                }
            }
            return true;
        }

        @Override
        public Vector2D resolveCollision(float oldX, float oldY, float newX, float newY, float radius) {
            return CollisionUtils.resolveSlidingUnbounded(oldX, oldY, newX, newY, radius, this::isTraversable);
        }

        @Override
        public Vector2D resolveCollision(Vector2D oldPos, Vector2D newPos, float radius) {
            return resolveCollision(oldPos.x, oldPos.y, newPos.x, newPos.y, radius);
        }

        @Override
        public int worldToTileX(float worldX) {
            long gx = (long) Math.floor(worldX) + originShiftX;
            return (int) Math.floorDiv(gx, (long) TileMap.TILE_SIZE);
        }

        @Override
        public int worldToTileY(float worldY) {
            long gy = (long) Math.floor(worldY) + originShiftY;
            return (int) Math.floorDiv(gy, (long) TileMap.TILE_SIZE);
        }

        @Override
        public float tileToWorldX(int tx) {
            return (float) ((long) tx * TileMap.TILE_SIZE + (TileMap.TILE_SIZE / 2L) - originShiftX);
        }

        @Override
        public float tileToWorldY(int ty) {
            return (float) ((long) ty * TileMap.TILE_SIZE + (TileMap.TILE_SIZE / 2L) - originShiftY);
        }

        @Override
        public Vector2D tileToWorld(int tx, int ty) {
            return new Vector2D(tileToWorldX(tx), tileToWorldY(ty));
        }

        @Override
        public Rectangle getWorldBounds() {
            return null;
        }

        @Override
        public void drawTerrain(SpriteBatch batch, TextureManager textureManager, GameCamera camera, float elapsed) {
        }

        @Override
        public List<Obstacle> getVisibleObstacles(GameCamera camera) {
            return java.util.Collections.unmodifiableList(obstacles);
        }

        @Override
        public List<Obstacle> getObstaclesNear(float worldX, float worldY, float searchRadius) {
            return java.util.Collections.unmodifiableList(obstacles);
        }
    }

    /**
     * Effective-world non-loading adapter over a real {@link InfiniteWorld} + {@link ChunkManagerImpl}
     * so tests verify zero chunk loads during BridgeGuidance scans even before SS-060 merges.
     */
    static final class RealInfiniteEffectiveWorldView implements WorldGrid {
        private final InfiniteWorld world;
        private final ChunkManagerImpl chunkManager;
        private final TerrainGenerator generator;
        private final FloatingOriginManager originManager;
        private long editEpoch = 0L;

        RealInfiniteEffectiveWorldView(long seed) {
            this.chunkManager = new ChunkManagerImpl(seed, 64);
            this.originManager = new FloatingOriginManager();
            this.world = new InfiniteWorld(chunkManager, originManager);
            this.generator = chunkManager.getTerrainGenerator();
        }

        InfiniteWorld getWorld() {
            return world;
        }

        ChunkManagerImpl getChunkManager() {
            return chunkManager;
        }

        FloatingOriginManager getOriginManager() {
            return originManager;
        }

        void recordTileEdit(int gx, int gy, TileType tile) {
            world.recordTileEdit(gx, gy, tile);
            editEpoch++;
        }

        @Override
        public TileType peekEffectiveGlobalTile(int gx, int gy) {
            int cx = Math.floorDiv(gx, Chunk.CHUNK_TILES);
            int cy = Math.floorDiv(gy, Chunk.CHUNK_TILES);
            int lx = Math.floorMod(gx, Chunk.CHUNK_TILES);
            int ly = Math.floorMod(gy, Chunk.CHUNK_TILES);

            Chunk resident = chunkManager.peekLoadedChunk(cx, cy);
            if (resident != null) {
                return resident.getLocalTile(lx, ly);
            }
            TileType stored = chunkManager.peekStoredTileOverride(cx, cy, lx, ly);
            if (stored != null) {
                return stored;
            }
            return generator.sampleTileType(gx, gy);
        }

        @Override
        public boolean supportsArterialBridgeHints() {
            return true;
        }

        @Override
        public long getTerrainEditEpoch() {
            return editEpoch;
        }

        @Override
        public long getOriginShiftX() {
            return chunkManager.getOriginShiftX();
        }

        @Override
        public long getOriginShiftY() {
            return chunkManager.getOriginShiftY();
        }

        @Override
        public TileType getTile(int tx, int ty) { return world.getTile(tx, ty); }
        @Override
        public boolean isSolidTile(int tx, int ty) { return world.isSolidTile(tx, ty); }
        @Override
        public boolean isWaterTile(int tx, int ty) { return world.isWaterTile(tx, ty); }
        @Override
        public boolean isTraversable(float x, float y, float radius) { return world.isTraversable(x, y, radius); }
        @Override
        public Vector2D resolveCollision(float oldX, float oldY, float newX, float newY, float radius) {
            return world.resolveCollision(oldX, oldY, newX, newY, radius);
        }
        @Override
        public Vector2D resolveCollision(Vector2D oldPos, Vector2D newPos, float radius) {
            return world.resolveCollision(oldPos, newPos, radius);
        }
        @Override
        public int worldToTileX(float worldX) { return world.worldToTileX(worldX); }
        @Override
        public int worldToTileY(float worldY) { return world.worldToTileY(worldY); }
        @Override
        public float tileToWorldX(int tx) { return world.tileToWorldX(tx); }
        @Override
        public float tileToWorldY(int ty) { return world.tileToWorldY(ty); }
        @Override
        public Vector2D tileToWorld(int tx, int ty) { return world.tileToWorld(tx, ty); }
        @Override
        public Rectangle getWorldBounds() { return world.getWorldBounds(); }
        @Override
        public void drawTerrain(SpriteBatch batch, TextureManager textureManager, GameCamera camera, float elapsed) {
            world.drawTerrain(batch, textureManager, camera, elapsed);
        }
        @Override
        public List<Obstacle> getVisibleObstacles(GameCamera camera) {
            return world.getVisibleObstacles(camera);
        }
    }

    private static Enemy createEnemyWithIdParity(float radius, Vector2D pos, int desiredParity) {
        for (int attempt = 0; attempt < 8; attempt++) {
            Enemy e;
            if (radius >= 45.0f) {
                e = new BossEnemy(pos.cpy());
            } else if (radius >= 24.0f) {
                e = new TankEnemy(pos.cpy());
            } else {
                e = new MeleeEnemy(pos.cpy());
            }
            if ((e.getId() & 1) == desiredParity) {
                return e;
            }
        }
        fail("Failed to allocate enemy with id parity=" + desiredParity);
        return null;
    }

    // =========================================================================
    // 1. Per-Query Walkability Cache & Bridge Penalty Removal
    // =========================================================================

    @Test
    @DisplayName("1. Per-query walkability cache cuts checks >=5x and never serves stale walkability after tile edit")
    void testWalkabilityCacheEfficiencyAndInvalidation() {
        // River at tx = 10..13 with BRIDGE_H at ty = 20..24 (20-tile detour from y=0)
        HintCapableUnboundedGrid grid = new HintCapableUnboundedGrid((gx, gy) -> {
            if (gx >= 10 && gx <= 13) {
                return (gy >= 20 && gy <= 24) ? TileType.BRIDGE_H : TileType.WATER;
            }
            return TileType.GRASS;
        }, false);

        AStarPathfinder pf = AStarPathfinder.forWorldGrid(grid);
        assertEquals(AStarPathfinder.DEFAULT_UNBOUNDED_MAX_EXPANSIONS, pf.getMaxExpansions());
        assertEquals(AStarPathfinder.DEFAULT_UNBOUNDED_HEURISTIC_WEIGHT, pf.getHeuristicWeight(), 1e-5f);

        Vector2D start = grid.tileToWorld(2, 0);
        Vector2D goal = grid.tileToWorld(20, 0);

        pf.resetMetrics();
        grid.resetCounters();
        List<Vector2D> pathBefore = pf.findPath(start, goal, MeleeEnemy.DEFAULT_RADIUS);
        assertTrue(pf.didLastSearchReachGoal(), "Detour across BRIDGE_H must succeed");
        assertFalse(pathBefore.isEmpty());

        int expansions = pf.getLastSearchExpansions();
        int walkChecks = pf.getLastSearchWalkabilityChecks();
        assertTrue(expansions > 50, "Expected non-trivial A* expansion count, got " + expansions);

        // Without per-query caching, 8-way STRICT A* performs ~12-16 walkability checks per expanded node
        // (8 target cells + up to 8 orthogonal corner-cut checks). With caching, each visited tile is checked once.
        int estimatedUncachedChecks = expansions * 12;
        assertTrue(walkChecks * 5 <= estimatedUncachedChecks,
                "Walkability cache must cut checks >=5x vs uncached (~" + estimatedUncachedChecks
                        + "), got walkChecks=" + walkChecks + " expansions=" + expansions);

        // Now mutate all 5 bridge tiles at gx=11 to WATER (completely severing the bridge)
        for (int gy = 20; gy <= 24; gy++) {
            grid.setTileEdit(11, gy, TileType.WATER);
        }

        List<Vector2D> pathAfter = pf.findPath(start, goal, MeleeEnemy.DEFAULT_RADIUS);
        assertFalse(pf.didLastSearchReachGoal(),
                "Subsequent query after WATER edit must NOT reuse stale walkability cache");
        for (Vector2D wp : pathAfter) {
            assertTrue(grid.isTraversable(wp, MeleeEnemy.DEFAULT_RADIUS),
                    "Fallback waypoints after edit must remain strictly traversable");
        }
    }

    @Test
    @DisplayName("2. Effective bridge tiles incur zero water-adjacency penalty in AStarPathfinder")
    void testZeroWaterAdjacencyPenaltyOnEffectiveBridgeTiles() {
        HintCapableUnboundedGrid grid = new HintCapableUnboundedGrid((gx, gy) -> {
            if (gx >= 10 && gx <= 13) {
                return (gy >= 0 && gy <= 4) ? TileType.BRIDGE_H : TileType.WATER;
            }
            return TileType.GRASS;
        }, false);

        AStarPathfinder pf = AStarPathfinder.forWorldGrid(grid);

        // Center and edge tiles of BRIDGE_H are adjacent to WATER, yet must return 0.0f penalty
        assertEquals(0.0f, pf.computeWaterAdjacencyPenalty(11, 2), 1e-6f);
        assertEquals(0.0f, pf.computeWaterAdjacencyPenalty(11, 0), 1e-6f);
        assertEquals(0.0f, pf.computeWaterAdjacencyPenalty(11, 4), 1e-6f);

        // Shoreline GRASS tile next to WATER must still have non-zero penalty
        assertTrue(pf.computeWaterAdjacencyPenalty(9, 10) > 0.0f,
                "Non-bridge tile adjacent to WATER must retain shoreline penalty");

        // F.2 edit turning WATER at (11, 6) into BRIDGE_V must immediately yield 0.0f penalty
        grid.setTileEdit(11, 6, TileType.BRIDGE_V);
        assertEquals(0.0f, pf.computeWaterAdjacencyPenalty(11, 6), 1e-6f);

        // F.2 edit turning BRIDGE_H at (11, 0) into GRASS (non-bridge) next to WATER at (11, -1) restores penalty
        grid.setTileEdit(11, 0, TileType.GRASS);
        assertTrue(pf.computeWaterAdjacencyPenalty(11, 0) > 0.0f);
    }

    // =========================================================================
    // 2. Non-Loading Effective-World Bridge Guidance & Capability Guard
    // =========================================================================

    @Test
    @DisplayName("3. BridgeGuidance hint scan triggers ZERO chunk loads on real ChunkManagerImpl")
    void testBridgeGuidanceZeroChunkLoads() {
        RealInfiniteEffectiveWorldView view = new RealInfiniteEffectiveWorldView(42L);
        ChunkManagerImpl cm = view.getChunkManager();

        long chunksBefore = cm.getTotalChunksGenerated();
        BridgeGuidance.resetMetrics();

        Vector2D start = view.tileToWorld(-40, 10);
        Vector2D goal = view.tileToWorld(40, 10);
        List<BridgeGuidance.BridgeCandidate> candidates =
                BridgeGuidance.findTopBridgeCandidates(view, start, goal, MeleeEnemy.DEFAULT_RADIUS, 4);

        long chunksAfter = cm.getTotalChunksGenerated();
        assertEquals(chunksBefore, chunksAfter,
                "BridgeGuidance arterial hint scan must generate ZERO chunks");
        assertTrue(BridgeGuidance.getTotalHintScans() >= 1);
        assertTrue(BridgeGuidance.getTotalHintTilePeeks() > 0);
        assertFalse(candidates.isEmpty(), "Real seed=42 world near origin should discover arterial bridges");
    }

    @Test
    @DisplayName("4. Grids with supportsArterialBridgeHints()==false never fabricate bridge hints")
    void testUnsupportedHintGridNeverFabricatesHints() {
        HintCapableUnboundedGrid noHintsGrid = new HintCapableUnboundedGrid((gx, gy) -> {
            if (gx >= 10 && gx <= 13) {
                return (gy >= 40 && gy <= 44) ? TileType.BRIDGE_H : TileType.WATER;
            }
            return TileType.GRASS;
        }, false);

        Vector2D start = noHintsGrid.tileToWorld(4, 0);
        Vector2D goal = noHintsGrid.tileToWorld(20, 0);

        List<BridgeGuidance.BridgeCandidate> candidates =
                BridgeGuidance.findTopBridgeCandidates(noHintsGrid, start, goal, MeleeEnemy.DEFAULT_RADIUS, 4);
        assertTrue(candidates.isEmpty(), "Grid without arterial hint support must return empty candidates");

        BridgeGuidance.BridgePlan plan = new BridgeGuidance.BridgePlan();
        assertFalse(BridgeGuidance.discoverBestPlan(noHintsGrid, start, goal, MeleeEnemy.DEFAULT_RADIUS, 130.0f, plan));
        assertFalse(plan.isActive());

        MeleeEnemy enemy = new MeleeEnemy(start);
        AStarPathfinder pf = AStarPathfinder.forWorldGrid(noHintsGrid);
        for (int tick = 0; tick < 60; tick++) {
            enemy.updateAIWithGrid(DT, goal, noHintsGrid, pf);
            enemy.update(DT);
            assertFalse(enemy.hasActiveBridgePursuit(),
                    "Enemy must not activate bridge pursuit on supportsArterialBridgeHints()==false grid");
        }
    }

    // =========================================================================
    // 3. Clearance & Dynamic F.2 Bridge Invalidation
    // =========================================================================

    @Test
    @DisplayName("5. Clearance & F.2 WATER edits: v1 96px rejects Boss r=50; v2 narrowing/cut invalidates Boss & reroutes")
    void testDynamicBridgeClearanceAndWaterEditInvalidation() {
        // E-W river at gy = 10..13.
        // Arterial N-S trail at gx = 0 (5 tiles wide: -2..+2, 160px) and alternate trail at gx = 256 (outside 192 unless midpoint shifts)
        // Place a second arterial N-S trail at gx = 0 and E-W highway bridge or second N-S bridge at gx = 128?
        // Use roadPeriod = 128 so gx = 0 and gx = 128 are both arterial trails within 192 tiles.
        HintCapableUnboundedGrid grid = new HintCapableUnboundedGrid((gx, gy) -> {
            if (gy >= 10 && gy <= 13) {
                if ((gx >= -2 && gx <= 2) || (gx >= 126 && gx <= 130)) {
                    return TileType.BRIDGE_V;
                }
                return TileType.WATER;
            }
            return TileType.GRASS;
        }, true);
        grid.setArterialGeometry(128, 2, 2);

        Vector2D startSouth = grid.tileToWorld(4, 2);
        Vector2D goalNorth = grid.tileToWorld(4, 22);

        // On 5-tile (160px) BRIDGE_V, Boss (r=50), Tank (r=26), Melee (r=16), Ranged (r=15) all pass clearance
        assertFalse(BridgeGuidance.findTopBridgeCandidates(grid, startSouth, goalNorth, BossEnemy.BOSS_RADIUS, 4).isEmpty());
        assertFalse(BridgeGuidance.findTopBridgeCandidates(grid, startSouth, goalNorth, TankEnemy.DEFAULT_RADIUS, 4).isEmpty());
        assertFalse(BridgeGuidance.findTopBridgeCandidates(grid, startSouth, goalNorth, MeleeEnemy.DEFAULT_RADIUS, 4).isEmpty());
        assertFalse(BridgeGuidance.findTopBridgeCandidates(grid, startSouth, goalNorth, RangedEnemy.DEFAULT_RADIUS, 4).isEmpty());

        // Narrow bridge at gx=0 from 5 tiles (160px) down to v1-equivalent 3 tiles (96px) using F.2 WATER edits at gx=-2 and gx=+2
        for (int gy = 10; gy <= 13; gy++) {
            grid.setTileEdit(-2, gy, TileType.WATER);
            grid.setTileEdit(2, gy, TileType.WATER);
        }

        // Boss (r=50) must reject narrowed gx=0 bridge and select alternate 160px bridge at gx=128
        List<BridgeGuidance.BridgeCandidate> bossCandidates =
                BridgeGuidance.findTopBridgeCandidates(grid, startSouth, goalNorth, BossEnemy.BOSS_RADIUS, 4);
        assertEquals(1, bossCandidates.size(), "Boss must reject narrowed gx=0 bridge and keep gx=128");
        assertEquals(128, bossCandidates.get(0).getBridgeCenterGx());

        // Melee (r=16) still accepts narrowed 96px gx=0 bridge as #1 candidate
        List<BridgeGuidance.BridgeCandidate> meleeCandidates =
                BridgeGuidance.findTopBridgeCandidates(grid, startSouth, goalNorth, MeleeEnemy.DEFAULT_RADIUS, 4);
        assertEquals(2, meleeCandidates.size());
        assertEquals(0, meleeCandidates.get(0).getBridgeCenterGx());

        // Verify terrainEditEpoch invalidation of an active BridgePlan when F.2 WATER cuts across gx=128
        BridgeGuidance.BridgePlan bossPlan = new BridgeGuidance.BridgePlan();
        assertTrue(BridgeGuidance.discoverBestPlan(grid, startSouth, goalNorth,
                BossEnemy.BOSS_RADIUS, BossEnemy.BOSS_MOVE_SPEED, bossPlan));
        assertTrue(bossPlan.isActive());
        assertEquals(128, bossPlan.getBridgeCenterGx());

        // Sever gx=128 bridge completely with WATER across all lanes at gy=12
        for (int gx = 126; gx <= 130; gx++) {
            grid.setTileEdit(gx, 12, TileType.WATER);
        }
        assertFalse(bossPlan.updateAndValidate(grid, startSouth, goalNorth, DT),
                "F.2 terrainEditEpoch change must invalidate active BridgePlan");
        assertTrue(BridgeGuidance.findTopBridgeCandidates(grid, startSouth, goalNorth, BossEnemy.BOSS_RADIUS, 4).isEmpty(),
                "Severed bridge must not be returned by BridgeGuidance");
    }

    // =========================================================================
    // 4. Synthetic Detour Trajectory Matrix (20..100 tiles, parities 0/1, r=16/26/50)
    // =========================================================================

    @Test
    @DisplayName("6. Synthetic detours 20/40/55/75/100t complete across river for idParity=0 & 1 across r=16, 26, 50")
    void testSyntheticDetourMatrixBothParitiesAndAllRadii() {
        int[] detours = { 20, 40, 55, 75, 100 };
        float[] radii = { MeleeEnemy.DEFAULT_RADIUS, TankEnemy.DEFAULT_RADIUS, BossEnemy.BOSS_RADIUS };

        for (int detour : detours) {
            // Alternate north (+detour) and south (-detour) bridge placement on arterial highway gy = 0
            // Wait: arterial E-W highway is gy = 0 (5 tiles wide: -2..+2, 160px, traversable for r=16, 26, 50)
            // Place enemy & target at gy = -detour (so bridge is +detour north) AND test gy = +detour for 40t
            int[] targetRows = (detour == 40) ? new int[]{ -detour, detour } : new int[]{ -detour };

            for (int row : targetRows) {
                HintCapableUnboundedGrid grid = new HintCapableUnboundedGrid((gx, gy) -> {
                    if (gx >= 10 && gx <= 13) {
                        return (gy >= -2 && gy <= 2) ? TileType.BRIDGE_H : TileType.WATER;
                    }
                    return TileType.GRASS;
                }, true);
                AStarPathfinder pf = AStarPathfinder.forWorldGrid(grid);

                Vector2D startWest = grid.tileToWorld(4, row);
                Vector2D targetEast = grid.tileToWorld(18, row);

                for (float radius : radii) {
                    for (int parity = 0; parity <= 1; parity++) {
                        Enemy enemy = createEnemyWithIdParity(radius, startWest, parity);
                        int maxTicks = (radius >= 45.0f) ? 9000 : (radius >= 24.0f ? 6000 : 4800);
                        boolean reached = false;

                        for (int tick = 0; tick < maxTicks; tick++) {
                            enemy.updateAIWithGrid(DT, targetEast, grid, pf);
                            enemy.update(DT);

                            assertTrue(grid.isTraversable(enemy.getPosition(), enemy.getRadius()),
                                    "Non-traversable state at detour=" + detour + " row=" + row
                                            + " r=" + radius + " parity=" + parity + " tick=" + tick
                                            + " pos=" + enemy.getPosition());

                            if (enemy.getPosition().dist(targetEast) <= enemy.getRadius() + 28.0f) {
                                reached = true;
                                break;
                            }
                        }

                        assertTrue(reached,
                                "Enemy failed to reach opposite bank for detour=" + detour + " row=" + row
                                        + " r=" + radius + " parity=" + parity
                                        + " endedAt=" + enemy.getPosition() + " target=" + targetEast
                                        + " bridgeActive=" + enemy.hasActiveBridgePursuit()
                                        + " bridgeStage=" + enemy.getBridgePursuitStage());
                    }
                }
            }
        }
    }

    // =========================================================================
    // 5. RangedEnemy Cross-River Firing Without Detour
    // =========================================================================

    @Test
    @DisplayName("7. RangedEnemy (r=15) fires across river within 350px without unnecessary bridge detour")
    void testRangedEnemyFiresAcrossRiverWithoutDetour() {
        // River at gx = 10..13, distant bridge at gy = 0, combatants at gy = 60 (~256px apart across water)
        HintCapableUnboundedGrid grid = new HintCapableUnboundedGrid((gx, gy) -> {
            if (gx >= 10 && gx <= 13) {
                return (gy >= -2 && gy <= 2) ? TileType.BRIDGE_H : TileType.WATER;
            }
            return TileType.GRASS;
        }, true);
        AStarPathfinder pf = AStarPathfinder.forWorldGrid(grid);

        Vector2D rangedPos = grid.tileToWorld(8, 60);
        Vector2D targetAcrossRiver = grid.tileToWorld(15, 60); // 7 tiles = 224px <= 350px shootRange
        RangedEnemy ranged = new RangedEnemy(rangedPos);

        boolean shotFired = false;
        for (int tick = 0; tick < 180; tick++) {
            ranged.updateAIWithGrid(DT, targetAcrossRiver, grid, pf);
            ranged.update(DT);
            assertTrue(grid.isTraversable(ranged.getPosition(), ranged.getRadius()));
            assertFalse(ranged.hasActiveBridgePursuit(),
                    "RangedEnemy with clear projectile LOS within 350px must NOT detour via bridge");
            if (ranged.canShoot()) {
                assertNotNull(ranged.shoot(targetAcrossRiver));
                shotFired = true;
                break;
            }
        }
        assertTrue(ranged.isInAttackRange());
        assertTrue(shotFired, "RangedEnemy must fire across river within 350px");
    }

    // =========================================================================
    // 6. Negative Seam & Mid-Bridge Floating-Origin Rebase Continuity
    // =========================================================================

    @Test
    @DisplayName("8. Negative seam & mid-bridge FloatingOriginManager rebase keeps BridgePlan & navPath synchronized")
    void testNegativeSeamAndMidBridgeRebaseContinuity() {
        // River across negative seam gx = -33..-30 with BRIDGE_H at gy = 0 (-2..+2), detour = 70t from gy = -70
        HintCapableUnboundedGrid grid = new HintCapableUnboundedGrid((gx, gy) -> {
            if (gx >= -33 && gx <= -30) {
                return (gy >= -2 && gy <= 2) ? TileType.BRIDGE_H : TileType.WATER;
            }
            return TileType.GRASS;
        }, true);
        AStarPathfinder pf = AStarPathfinder.forWorldGrid(grid);

        Vector2D startWest = grid.tileToWorld(-38, -70);
        Vector2D targetEast = grid.tileToWorld(-25, -70);
        MeleeEnemy enemy = new MeleeEnemy(startWest);

        // Advance until bridge pursuit reaches STAGE_CROSS (on/near bridge across negative seam)
        boolean enteredStageCross = false;
        for (int tick = 0; tick < 2400; tick++) {
            enemy.updateAIWithGrid(DT, targetEast, grid, pf);
            enemy.update(DT);
            assertTrue(grid.isTraversable(enemy.getPosition(), enemy.getRadius()));
            if (enemy.getBridgePursuitStage() == BridgeGuidance.STAGE_CROSS) {
                enteredStageCross = true;
                break;
            }
        }
        assertTrue(enteredStageCross, "Enemy must reach STAGE_CROSS on negative-seam bridge");

        // Trigger mid-bridge floating-origin rebase
        long rebaseDx = -1024L;
        long rebaseDy = 1024L;
        grid.rebase(rebaseDx, rebaseDy);
        enemy.applyOriginDelta(rebaseDx, rebaseDy);
        targetEast.sub(rebaseDx, rebaseDy);

        assertTrue(enemy.hasActiveBridgePursuit(), "BridgePlan must remain active across origin rebase");
        assertEquals(0.0f, enemy.getBridgePursuitTargetDriftPx(targetEast), 1e-2f,
                "Global target anchor must report zero drift immediately after rebase");
        assertTrue(grid.isTraversable(enemy.getPosition(), enemy.getRadius()));

        boolean reachedTarget = false;
        for (int tick = 0; tick < 2400; tick++) {
            enemy.updateAIWithGrid(DT, targetEast, grid, pf);
            enemy.update(DT);
            assertTrue(grid.isTraversable(enemy.getPosition(), enemy.getRadius()));
            if (enemy.getPosition().dist(targetEast) <= enemy.getRadius() + 28.0f) {
                reachedTarget = true;
                break;
            }
        }
        assertTrue(reachedTarget,
                "Enemy must reach target on opposite negative-seam bank after mid-bridge rebase; endedAt="
                        + enemy.getPosition() + " target=" + targetEast);
    }

    // =========================================================================
    // 7. Finite TileMap Backward Compatibility
    // =========================================================================

    @Test
    @DisplayName("9. Finite TileMap retains heuristicWeight=1.0, maxExpansions=2500, and normal navigation")
    void testFiniteTileMapBackwardCompatibility() {
        TileMap map = new TileMap(42);
        AStarPathfinder pf = new AStarPathfinder(map);

        assertEquals(AStarPathfinder.DEFAULT_MAX_EXPANSIONS, pf.getMaxExpansions());
        assertEquals(AStarPathfinder.DEFAULT_BOUNDED_HEURISTIC_WEIGHT, pf.getHeuristicWeight(), 1e-6f);

        Vector2D start = new Vector2D(500.0f, 500.0f);
        Vector2D target = new Vector2D(500.0f, 650.0f);
        List<Vector2D> path = pf.findPath(start, target, MeleeEnemy.DEFAULT_RADIUS);
        assertTrue(pf.didLastSearchReachGoal());
        assertFalse(path.isEmpty());

        MeleeEnemy enemy = new MeleeEnemy(start);
        for (int tick = 0; tick < 180; tick++) {
            enemy.updateAI(DT, target, map, pf);
            enemy.update(DT);
            assertFalse(enemy.hasActiveBridgePursuit());
            if (enemy.getPosition().dist(target) <= enemy.getRadius() + 16.0f) {
                break;
            }
        }
        assertTrue(enemy.getPosition().dist(target) <= enemy.getRadius() + 16.0f);
    }

    // =========================================================================
    // 8. Small Prop Collider Slide Regression (No Tunneling / Freeze at vel=0)
    // =========================================================================

    @Test
    @DisplayName("10. Enemy pinned flush against small prop collider slides smoothly without freezing at vel=(0,0)")
    void testPinnedFlushAgainstSmallPropColliderSlidesSmoothlyWithoutFreezing() {
        HintCapableUnboundedGrid grid = new HintCapableUnboundedGrid((gx, gy) -> TileType.GRASS, false);
        // DecoType.ROCK: collisionRadius=9.0f, collisionOffset=(0, -4.0f)
        // Place rock so collisionCenter is at (200.0f, 16.0f).
        Obstacle smallRock = new Obstacle(DecoType.ROCK, 200.0f, 20.0f, true);
        grid.addObstacle(smallRock);
        assertEquals(200.0f, smallRock.getCollisionCenter().x, 1e-4f);
        assertEquals(16.0f, smallRock.getCollisionCenter().y, 1e-4f);

        AStarPathfinder pf = AStarPathfinder.forWorldGrid(grid);
        Vector2D target = new Vector2D(900.0f, 16.0f);

        // Test both parities with RangedEnemy (r=15.0f) and MeleeEnemy (r=16.0f) pinned 1px outside collider:
        // dist to center = r + 9.0 + 1.0 => isTraversable(pos, r)==true and isTraversable(pos, r+2)==false.
        for (int parity = 0; parity <= 1; parity++) {
            RangedEnemy ranged = null;
            for (int attempt = 0; attempt < 8; attempt++) {
                float r = RangedEnemy.DEFAULT_RADIUS;
                Vector2D flushPos = new Vector2D(200.0f - (r + smallRock.getCollisionRadius() + 1.0f), 16.0f);
                RangedEnemy cand = new RangedEnemy(flushPos);
                if ((cand.getId() & 1) == parity) {
                    ranged = cand;
                    break;
                }
            }
            assertNotNull(ranged);
            assertTrue(grid.isTraversable(ranged.getPosition(), ranged.getRadius()));
            assertFalse(grid.isTraversable(ranged.getPosition(), ranged.getRadius() + 2.0f));

            int zeroVelTicks = 0;
            boolean passedObstacle = false;
            for (int tick = 0; tick < 300; tick++) {
                ranged.updateAIWithGrid(DT, target, grid, pf);
                ranged.update(DT);
                assertTrue(grid.isTraversable(ranged.getPosition(), ranged.getRadius()),
                        "Enemy must stay traversable around small prop collider at tick=" + tick);
                if (ranged.getVelocity().len2() < 1e-2f) {
                    zeroVelTicks++;
                }
                if (ranged.getX() > 260.0f) {
                    passedObstacle = true;
                    break;
                }
            }
            assertEquals(0, zeroVelTicks,
                    "Enemy pinned flush against small prop collider must not freeze at vel=(0,0); parity=" + parity);
            assertTrue(passedObstacle,
                    "Enemy must slide cleanly past small prop collider; endedAt=" + ranged.getPosition());
        }
    }

    // =========================================================================
    // 9. Stage Exit Land Guard & Multi-River Water-Band Ranking
    // =========================================================================

    @Test
    @DisplayName("11. STAGE_CROSS does not exit to STAGE_EXIT_TO_PLAYER while on bridge tile or > 1.6 tiles from exit")
    void testStageCrossRequiresLandAndCloseExitBeforeExiting() {
        // River at gx = 10..13 with BRIDGE_H at gy = -2..+2 (exit landing at gx = 14, gy = 0)
        HintCapableUnboundedGrid grid = new HintCapableUnboundedGrid((gx, gy) -> {
            if (gx >= 10 && gx <= 13) {
                return (gy >= -2 && gy <= 2) ? TileType.BRIDGE_H : TileType.WATER;
            }
            return TileType.GRASS;
        }, true);

        Vector2D startWest = grid.tileToWorld(2, -40);
        Vector2D goalEast = grid.tileToWorld(20, -40);

        BridgeGuidance.BridgePlan plan = new BridgeGuidance.BridgePlan();
        assertTrue(BridgeGuidance.discoverBestPlan(grid, startWest, goalEast,
                MeleeEnemy.DEFAULT_RADIUS, MeleeEnemy.DEFAULT_SPEED, plan));
        assertEquals(BridgeGuidance.STAGE_APPROACH, plan.getStage());
        assertEquals(14, plan.getExitGx());

        // Move to approach landing (gx=9, gy=0): should advance ONLY once to STAGE_CROSS (never directly to STAGE_EXIT_TO_PLAYER)
        Vector2D atApproach = grid.tileToWorld(9, 0);
        assertTrue(plan.updateAndValidate(grid, atApproach, goalEast, DT));
        assertEquals(BridgeGuidance.STAGE_CROSS, plan.getStage());

        // Stand on last bridge tile (gx=13, gy=0): distance to exit (gx=14, gy=0) is 1.0 tile <= 1.6 tiles,
        // BUT enemy is still on BRIDGE_H -> must remain in STAGE_CROSS!
        Vector2D onBridgeEnd = grid.tileToWorld(13, 0);
        assertTrue(plan.updateAndValidate(grid, onBridgeEnd, goalEast, DT));
        assertEquals(BridgeGuidance.STAGE_CROSS, plan.getStage(),
                "STAGE_CROSS must NOT exit while standing on a bridge tile");

        // Stand on non-bridge bank land (gx=16, gy=0): 2.0 tiles > 1.6 tiles from exit (gx=14, gy=0) -> remain STAGE_CROSS
        Vector2D farBank = grid.tileToWorld(16, 0);
        assertTrue(plan.updateAndValidate(grid, farBank, goalEast, DT));
        assertEquals(BridgeGuidance.STAGE_CROSS, plan.getStage(),
                "STAGE_CROSS must NOT exit when > 1.6 tiles from exitPos");

        // Stand on non-bridge bank land (gx=14, gy=0): distance 0.0 <= 1.6 tiles AND non-bridge land -> STAGE_EXIT_TO_PLAYER
        Vector2D onExitLand = grid.tileToWorld(14, 0);
        assertTrue(plan.updateAndValidate(grid, onExitLand, goalEast, DT));
        assertEquals(BridgeGuidance.STAGE_EXIT_TO_PLAYER, plan.getStage());
    }

    @Test
    @DisplayName("12. Two-river corridor ranks bridge crossing separating river above nearer non-separating river bridge with 0 chunk loads")
    void testTwoRiverWaterBandRankingPrefersSeparatingBridgeZeroGetTile() {
        // Two parallel N-S rivers:
        // - Separating river between start (gx=6) and goal (gx=26) at gx = 10..13, bridged on highway gy = 40 (38..42)
        // - Non-separating river behind start at gx = -10..-7, bridged at gy = 0 (-2..+2)
        HintCapableUnboundedGrid grid = new HintCapableUnboundedGrid((gx, gy) -> {
            // Non-separating west river at gx = -10..-7, bridged on highway gy = 0 (-2..+2)
            if (gx >= -10 && gx <= -7) {
                return (gy >= -2 && gy <= 2) ? TileType.BRIDGE_H : TileType.WATER;
            }
            // Separating river between start (gx=6) and goal (gx=26) at gx = 10..13, bridged on highway gy = 40 (38..42)
            if (gx >= 10 && gx <= 13) {
                return (gy >= 38 && gy <= 42) ? TileType.BRIDGE_H : TileType.WATER;
            }
            return TileType.GRASS;
        }, true);
        grid.setArterialGeometry(40, 2, 2);

        Vector2D start = grid.tileToWorld(6, 0);
        Vector2D goal = grid.tileToWorld(26, 0);

        grid.resetCounters();
        BridgeGuidance.resetMetrics();
        List<BridgeGuidance.BridgeCandidate> ranked =
                BridgeGuidance.findTopBridgeCandidates(grid, start, goal, MeleeEnemy.DEFAULT_RADIUS, 4);

        assertEquals(0, grid.getGetTileCalls(), "Hint scan + water-band ranking must NEVER call getTile()");
        assertTrue(BridgeGuidance.getTotalHintTilePeeks() > 0);
        assertEquals(2, ranked.size());

        // Candidate 0 must be the separating-river bridge at gy=40 (0 water bands crossed on approach/exit),
        // even though the non-separating west bridge at gy=0 has shorter raw Euclidean length!
        BridgeGuidance.BridgeCandidate best = ranked.get(0);
        BridgeGuidance.BridgeCandidate wrong = ranked.get(1);
        assertEquals(40, best.getBridgeCenterGy(),
                "Separating river bridge (gy=40) must rank #1 over nearer wrong-river bridge (gy=0)");
        assertEquals(0, wrong.getBridgeCenterGy());
        assertTrue(best.getRankScorePx() < wrong.getRankScorePx());
        assertTrue(best.getEstimatedTotalRoutePx() > wrong.getEstimatedTotalRoutePx(),
                "Separating bridge is physically farther than wrong-river bridge, verifying water-band penalty drove ranking");

        // Also verify zero chunk loads on RealInfiniteEffectiveWorldView
        RealInfiniteEffectiveWorldView realView = new RealInfiniteEffectiveWorldView(42L);
        long chunksBefore = realView.getChunkManager().getTotalChunksGenerated();
        BridgeGuidance.findTopBridgeCandidates(realView, realView.tileToWorld(-40, 10),
                realView.tileToWorld(40, 10), MeleeEnemy.DEFAULT_RADIUS, 4);
        assertEquals(chunksBefore, realView.getChunkManager().getTotalChunksGenerated(),
                "Hint scan + water-band ranking must trigger 0 chunk loads on real ChunkManagerImpl");
    }

    @Test
    @DisplayName("13. STAGE_EXIT_TO_PLAYER clamps >52t targets to <=57t non-solid subgoal and survives 3 subgoal misses while progressing")
    void testStageExitToPlayerClampsLongSubgoalAndRequiresStallToReject() {
        HintCapableUnboundedGrid grid = new HintCapableUnboundedGrid((gx, gy) -> {
            if (gx >= 10 && gx <= 13) {
                return (gy >= -2 && gy <= 2) ? TileType.BRIDGE_H : TileType.WATER;
            }
            return TileType.GRASS;
        }, true);

        Vector2D startWest = grid.tileToWorld(4, -100);
        Vector2D farGoalEast = grid.tileToWorld(20, -100);

        BridgeGuidance.BridgePlan plan = new BridgeGuidance.BridgePlan();
        assertTrue(BridgeGuidance.discoverBestPlan(grid, startWest, farGoalEast,
                MeleeEnemy.DEFAULT_RADIUS, MeleeEnemy.DEFAULT_SPEED, plan));

        // Transition APPROACH -> CROSS -> EXIT_TO_PLAYER
        assertTrue(plan.updateAndValidate(grid, grid.tileToWorld(9, 0), farGoalEast, DT));
        assertEquals(BridgeGuidance.STAGE_CROSS, plan.getStage());
        Vector2D exitLand = grid.tileToWorld(14, 0);
        assertTrue(plan.updateAndValidate(grid, exitLand, farGoalEast, DT));
        assertEquals(BridgeGuidance.STAGE_EXIT_TO_PLAYER, plan.getStage());

        // Goal is 100+ tiles away from exitLand; computeStageGoal must return a non-solid subgoal <= 57 tiles away
        // (either an extracted 32t coarse on-bank waypoint or a <=52t clamped step)
        Vector2D subgoal = plan.computeStageGoal(grid, exitLand, farGoalEast);
        float subgoalTiles = exitLand.dist(subgoal) / TileMap.TILE_SIZE;
        assertTrue(subgoalTiles <= 57.0f,
                "STAGE_EXIT_TO_PLAYER subgoal must be clamped <= 57 tiles, got " + subgoalTiles);
        assertTrue(subgoalTiles >= 20.0f,
                "STAGE_EXIT_TO_PLAYER subgoal should step meaningfully toward goal, got " + subgoalTiles);
        assertFalse(grid.peekEffectiveGlobalTile(grid.worldToTileX(subgoal.x), grid.worldToTileY(subgoal.y)).isSolid());

        // With noProgressSeconds == 0, 3 consecutive subgoal search failures must NOT drop the plan
        assertEquals(0.0f, plan.getNoProgressSeconds(), 1e-6f);
        assertFalse(plan.recordSubgoalSearchResult(false));
        assertFalse(plan.recordSubgoalSearchResult(false));
        assertFalse(plan.recordSubgoalSearchResult(false));
        assertTrue(plan.isActive(),
                "STAGE_EXIT_TO_PLAYER must remain active after 3 subgoal misses when noProgressSeconds == 0");

        // Once direct local A* reaches targetPos, markDirectGoalReachable() returns exact targetPos
        plan.markDirectGoalReachable();
        Vector2D exactGoal = plan.computeStageGoal(grid, exitLand, farGoalEast);
        assertEquals(farGoalEast.x, exactGoal.x, 1e-4f);
        assertEquals(farGoalEast.y, exactGoal.y, 1e-4f);
    }

    // =========================================================================
    // 10. Coarse Bank-Connectivity Ranker, Direct-Detour Plan & Immediate Re-Discovery
    // =========================================================================

    @Test
    @DisplayName("14. Coarse bank-connectivity ranker picks true Tier-0 bridge with on-bank waypoints and 0 chunk loads")
    void testCoarseBankConnectivityRankerAndWaypoints() {
        // West non-separating river at gx = -12..-9 with bridge at gy = 0 (shorter Euclidean distance)
        // Separating river between start (gx=4) and goal (gx=28) at gx = 10..13 with bridge at gy = 64 (Tier-0)
        HintCapableUnboundedGrid grid = new HintCapableUnboundedGrid((gx, gy) -> {
            if (gx >= -12 && gx <= -9) {
                return (gy >= -2 && gy <= 2) ? TileType.BRIDGE_H : TileType.WATER;
            }
            if (gx >= 10 && gx <= 13) {
                return (gy >= 62 && gy <= 66) ? TileType.BRIDGE_H : TileType.WATER;
            }
            return TileType.GRASS;
        }, true);
        grid.setArterialGeometry(64, 2, 2);

        Vector2D start = grid.tileToWorld(4, 0);
        Vector2D goal = grid.tileToWorld(28, 0);

        grid.resetCounters();
        List<BridgeGuidance.BridgeCandidate> ranked =
                BridgeGuidance.findTopBridgeCandidates(grid, start, goal, MeleeEnemy.DEFAULT_RADIUS, 4);

        assertEquals(0, grid.getGetTileCalls(), "Coarse ranker must NEVER call getTile()");
        assertEquals(2, ranked.size());

        BridgeGuidance.BridgeCandidate tier0 = ranked.get(0);
        BridgeGuidance.BridgeCandidate wrong = ranked.get(1);
        assertEquals(64, tier0.getBridgeCenterGy());
        assertEquals(0, wrong.getBridgeCenterGy());
        assertTrue(tier0.getRankScorePx() < BridgeGuidance.TIER1_START_ONLY_PENALTY_PX,
                "Tier-0 candidate must not incur Tier-1 penalty");
        assertTrue(wrong.getRankScorePx() >= BridgeGuidance.TIER1_START_ONLY_PENALTY_PX,
                "Wrong-river bridge disconnected from goal bank must incur Tier-1/2 penalty");
        assertTrue(tier0.getApproachWaypointCount() >= 1,
                "Tier-0 64-tile detour must extract >=1 on-bank approach waypoint");
        assertTrue(tier0.getExitWaypointCount() >= 1,
                "Tier-0 64-tile detour must extract >=1 on-bank exit waypoint");

        for (int i = 0; i < tier0.getApproachWaypointCount(); i++) {
            TileType wpTile = grid.peekEffectiveGlobalTile(tier0.getApproachWpGx()[i], tier0.getApproachWpGy()[i]);
            assertTrue(wpTile != null && !wpTile.isSolid() && !wpTile.isBridge());
        }
        for (int i = 0; i < tier0.getExitWaypointCount(); i++) {
            TileType wpTile = grid.peekEffectiveGlobalTile(tier0.getExitWpGx()[i], tier0.getExitWpGy()[i]);
            assertTrue(wpTile != null && !wpTile.isSolid() && !wpTile.isBridge());
        }

        // Verify 0 chunk loads on real ChunkManagerImpl
        RealInfiniteEffectiveWorldView realView = new RealInfiniteEffectiveWorldView(42L);
        long chunksBefore = realView.getChunkManager().getTotalChunksGenerated();
        BridgeGuidance.findTopBridgeCandidates(realView, realView.tileToWorld(-40, 10),
                realView.tileToWorld(40, 10), MeleeEnemy.DEFAULT_RADIUS, 4);
        assertEquals(chunksBefore, realView.getChunkManager().getTotalChunksGenerated());
    }

    @Test
    @DisplayName("15. activateDirectBridgeDetour advances APPROACH->CROSS->EXIT_TO_PLAYER and invalidates on edit/drift")
    void testActivateDirectBridgeDetourLifecycleAndInvalidation() {
        HintCapableUnboundedGrid grid = new HintCapableUnboundedGrid((gx, gy) -> {
            if (gx >= 10 && gx <= 13) {
                return (gy >= -2 && gy <= 2) ? TileType.BRIDGE_H : TileType.WATER;
            }
            return TileType.GRASS;
        }, true);

        Vector2D goal = grid.tileToWorld(20, -40);
        BridgeGuidance.BridgePlan plan = new BridgeGuidance.BridgePlan();
        plan.activateDirectBridgeDetour(grid, goal, 9, 0, 11, 0, 14, 0, 2600.0f, MeleeEnemy.DEFAULT_SPEED);

        assertTrue(plan.isActive());
        assertEquals(BridgeGuidance.STAGE_APPROACH, plan.getStage());
        assertTrue(plan.isDirectGoalReachable());
        Vector2D stageGoal = plan.computeStageGoal(grid, grid.tileToWorld(4, -40), goal);
        assertEquals(goal.x, stageGoal.x, 1e-4f);
        assertEquals(goal.y, stageGoal.y, 1e-4f);

        // Advance APPROACH -> CROSS -> EXIT_TO_PLAYER
        assertTrue(plan.updateAndValidate(grid, grid.tileToWorld(9, 0), goal, DT));
        assertEquals(BridgeGuidance.STAGE_CROSS, plan.getStage());
        assertTrue(plan.updateAndValidate(grid, grid.tileToWorld(14, 0), goal, DT));
        assertEquals(BridgeGuidance.STAGE_EXIT_TO_PLAYER, plan.getStage());

        // Drift > 640px invalidates plan
        Vector2D driftedGoal = new Vector2D(goal.x + 700.0f, goal.y);
        assertFalse(plan.updateAndValidate(grid, grid.tileToWorld(14, 0), driftedGoal, DT));
        assertFalse(plan.isActive());

        // Terrain edit epoch bump (F.2 WATER cut) invalidates plan
        plan.activateDirectBridgeDetour(grid, goal, 9, 0, 11, 0, 14, 0, 2600.0f, MeleeEnemy.DEFAULT_SPEED);
        assertTrue(plan.isActive());
        grid.setTileEdit(11, 0, TileType.WATER);
        assertFalse(plan.updateAndValidate(grid, grid.tileToWorld(9, 0), goal, DT));
        assertFalse(plan.isActive());

        // Regression: transitioning a plan with exitWp into STAGE_EXIT_TO_PLAYER and calling markDirectGoalReachable()
        // must reset bestRemainingToStagePx / noProgressSeconds so moving toward farther targetPos keeps noProgressSeconds == 0.0f
        HintCapableUnboundedGrid cleanGrid = new HintCapableUnboundedGrid((gx, gy) -> {
            if (gx >= 10 && gx <= 13) {
                return (gy >= -2 && gy <= 2) ? TileType.BRIDGE_H : TileType.WATER;
            }
            return TileType.GRASS;
        }, true);
        Vector2D farGoal = cleanGrid.tileToWorld(24, -100);
        BridgeGuidance.BridgePlan wpPlan = new BridgeGuidance.BridgePlan();
        assertTrue(BridgeGuidance.discoverBestPlan(cleanGrid, cleanGrid.tileToWorld(4, -100), farGoal,
                MeleeEnemy.DEFAULT_RADIUS, MeleeEnemy.DEFAULT_SPEED, wpPlan));
        assertTrue(wpPlan.getExitWaypointCount() >= 1);
        assertTrue(wpPlan.updateAndValidate(cleanGrid, cleanGrid.tileToWorld(9, 0), farGoal, DT));
        assertEquals(BridgeGuidance.STAGE_CROSS, wpPlan.getStage());
        // Transition to STAGE_EXIT_TO_PLAYER: bestRemainingToStagePx is measured against exitWp[0] (~32 tiles)
        assertTrue(wpPlan.updateAndValidate(cleanGrid, cleanGrid.tileToWorld(14, 0), farGoal, DT));
        assertEquals(BridgeGuidance.STAGE_EXIT_TO_PLAYER, wpPlan.getStage());
        // Now markDirectGoalReachable switches active anchor to farGoal (~100 tiles away) and resets progress baseline
        wpPlan.markDirectGoalReachable();
        for (int step = 1; step <= 240; step++) {
            Vector2D movingPos = cleanGrid.tileToWorld(14, -step / 4);
            assertTrue(wpPlan.updateAndValidate(cleanGrid, movingPos, farGoal, DT),
                    "Plan must remain active while making progress toward farther targetPos at step=" + step);
        }
        assertEquals(0.0f, wpPlan.getNoProgressSeconds(), 1e-6f);
    }

    @Test
    @DisplayName("16. Post-rejection immediate re-discovery switches directly to Candidate #2 without 3s backoff")
    void testPostRejectionImmediateRediscoverySwitchesToCandidateTwo() {
        // Two bridges across separating river gx = 10..13:
        // - Closer Candidate #1 at gy = 64 (approach gx = 9, gy = 64 is walled off by WATER moat around gx = 8..9, gy = 60..68 so A* cannot reach it!)
        //   Wait: put WATER wall at gx = 6, gy = 55..75 (within 10 tiles of bridge 1 approach, blocking A* subgoal on west bank?
        //   Better: put a solid Obstacle ring or WATER wall at gx = 8, gy = 58..70 blocking approach to gy=64 bridge,
        //   Wait: Bridge #1 at gy = 64 has approach (9, 64), and we put WATER at gx = 8, gy = 56..72 EXCEPT leaving (9,64) land so BridgeGuidance finds it,
        //   Wait: coarse grid steps every 4 tiles, so a 1-tile wall at gx=6..7 could block A* or coarse; simplest: use Candidate #1 at gy = 64
        //   with a WATER moat at gx = 7..8, gy = 58..70? Wait: coarse grid checks gx = 4, 8, 12! If WATER is at gx=6 (between 4 and 8) around gy=64,
        //   actually if we block local A* with a dense Obstacle wall right in front of (9, 64) at gx = 8 (Obstacles are invisible to peekTile!),
        //   BridgeGuidance sees Candidate #1 (gy = 64) as reachable, Enemy rejects it when Obstacle wall blocks A*, and immediately switches to Candidate #2 (gy = -64)!)
        HintCapableUnboundedGrid grid = new HintCapableUnboundedGrid((gx, gy) -> {
            if (gx >= 10 && gx <= 13) {
                if ((gy >= 62 && gy <= 66) || (gy >= -66 && gy <= -62)) {
                    return TileType.BRIDGE_H;
                }
                return TileType.WATER;
            }
            return TileType.GRASS;
        }, true);
        grid.setArterialGeometry(64, 2, 2);

        // Seal off bridge #1 (gy = 64) on the west approach with solid ROCK obstacles (so BridgeGuidance discovers #1,
        // local A* cannot reach #1's approach/crossing, Enemy rejects #1 and immediately re-discovers #2 at gy = -64).
        for (int ty = 58; ty <= 70; ty++) {
            Vector2D obsPos = grid.tileToWorld(9, ty);
            grid.addObstacle(new Obstacle(DecoType.ROCK_LARGE, obsPos.x, obsPos.y + 6.0f, true));
        }

        AStarPathfinder pf = AStarPathfinder.forWorldGrid(grid);
        Vector2D start = grid.tileToWorld(4, -10); // slightly nearer gy = -64? No, use gy = +10 so #1 (gy=64) is closer!
        start = grid.tileToWorld(4, 10);
        Vector2D goal = grid.tileToWorld(20, 10);

        // Verify #1 ranked before #2 initially
        List<BridgeGuidance.BridgeCandidate> initial =
                BridgeGuidance.findTopBridgeCandidates(grid, start, goal, MeleeEnemy.DEFAULT_RADIUS, 4);
        assertEquals(2, initial.size());
        assertEquals(64, initial.get(0).getBridgeCenterGy());
        assertEquals(-64, initial.get(1).getBridgeCenterGy());

        MeleeEnemy enemy = new MeleeEnemy(start);
        boolean switchedToCandidateTwo = false;
        boolean reachedGoal = false;
        for (int tick = 0; tick < 5400; tick++) {
            enemy.updateAIWithGrid(DT, goal, grid, pf);
            enemy.update(DT);
            assertTrue(grid.isTraversable(enemy.getPosition(), enemy.getRadius()));
            if (enemy.hasActiveBridgePursuit() && enemy.getPosition().y < -1500.0f) {
                switchedToCandidateTwo = true;
            }
            if (enemy.getPosition().dist(goal) <= enemy.getRadius() + 28.0f) {
                reachedGoal = true;
                break;
            }
        }
        assertTrue(switchedToCandidateTwo, "Enemy must reject blocked Candidate #1 and switch to Candidate #2");
        assertTrue(reachedGoal, "Enemy must complete crossing via Candidate #2 to opposite bank; endedAt=" + enemy.getPosition());
    }
}
