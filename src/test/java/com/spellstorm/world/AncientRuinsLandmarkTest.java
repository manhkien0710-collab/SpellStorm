package com.spellstorm.world;

import com.badlogic.gdx.math.Rectangle;
import com.spellstorm.assets.AssetRegistry;
import com.spellstorm.camera.GameCamera;
import com.spellstorm.core.GameScreen;
import com.spellstorm.entities.MeleeEnemy;
import com.spellstorm.entities.Player;
import com.spellstorm.entities.TankEnemy;
import com.spellstorm.math.Vector2D;
import com.spellstorm.navigation.AStarPathfinder;
import com.spellstorm.world.AncientRuinsLandmarkPlanner.LandmarkFloorDecal;
import com.spellstorm.world.AncientRuinsLandmarkPlanner.LandmarkInstance;
import com.spellstorm.world.AncientRuinsLandmarkPlanner.LandmarkProp;
import com.spellstorm.world.AncientRuinsLandmarkPlanner.VisibleFloorDecal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Phase E.1 (SS-032 / SS-033): Static Ancient Ruins Landmark Tests")
public class AncientRuinsLandmarkTest {

    @ParameterizedTest(name = "Seed {0}: Deterministic global placement, protected zones & solid corridors")
    @ValueSource(longs = {42L, 20261115L, 777L, -999L})
    void testDeterminismAndProtectedZonesAcrossSeeds(long seed) {
        TerrainGenerator gen = new TerrainGenerator(seed);
        TerrainGenerator gen2 = new TerrainGenerator(seed);

        int count = 0;
        int negativeSeamCrossings = 0;
        for (int lmy = -12; lmy <= 12; lmy++) {
            for (int lmx = -12; lmx <= 12; lmx++) {
                LandmarkInstance a = AncientRuinsLandmarkPlanner.evaluateMacrocell(gen, lmx, lmy);
                LandmarkInstance b = AncientRuinsLandmarkPlanner.evaluateMacrocell(gen2, lmx, lmy);
                if (a == null) {
                    assertNull(b);
                    continue;
                }
                assertNotNull(b);
                assertEquals(a.getLandmarkId(), b.getLandmarkId());
                assertEquals(a.getAnchorGlobalPxX(), b.getAnchorGlobalPxX());
                assertEquals(a.getAnchorGlobalPxY(), b.getAnchorGlobalPxY());
                assertEquals(a.getVariant(), b.getVariant());
                assertEquals(a.getProps().size(), b.getProps().size());
                count++;

                // 1. Safe zone separation
                double ax = a.getAnchorGlobalPxX();
                double ay = a.getAnchorGlobalPxY();
                assertTrue(Math.hypot(ax, ay) >= AncientRuinsLandmarkPlanner.SAFE_ZONE_CLEARANCE_RADIUS_PX,
                        "Landmark must stay clear of spawn safe zone");

                // 2. Biome coherence
                assertTrue(a.getBiome() == BiomeType.PLAINS || a.getBiome() == BiomeType.FOREST);

                // 3. Full padded footprint must remain pure GRASS away from water/sand/dirt/road
                int anchorGx = (int) (a.getAnchorGlobalPxX() / (long) TileMap.TILE_SIZE);
                int anchorGy = (int) (a.getAnchorGlobalPxY() / (long) TileMap.TILE_SIZE);
                for (int dy = -AncientRuinsLandmarkPlanner.TERRAIN_CHECK_HALF_TILES;
                     dy <= AncientRuinsLandmarkPlanner.TERRAIN_CHECK_HALF_TILES; dy++) {
                    for (int dx = -AncientRuinsLandmarkPlanner.TERRAIN_CHECK_HALF_TILES;
                         dx <= AncientRuinsLandmarkPlanner.TERRAIN_CHECK_HALF_TILES; dx++) {
                        int gx = anchorGx + dx;
                        int gy = anchorGy + dy;
                        assertEquals(TileType.GRASS, gen.sampleTileType(gx, gy),
                                "Protected zone footprint violated at (" + gx + "," + gy + ")");
                        assertFalse(gen.isRoad(gx, gy), "Road overlaps landmark footprint");
                        assertFalse(gen.isRiverWater(gx, gy), "River water overlaps landmark footprint");
                        assertFalse(gen.isRiverSand(gx, gy), "Riverbank sand overlaps landmark footprint");
                    }
                }

                // 4. Extended bridge approach buffer
                for (int dy = -AncientRuinsLandmarkPlanner.BRIDGE_CHECK_HALF_TILES;
                     dy <= AncientRuinsLandmarkPlanner.BRIDGE_CHECK_HALF_TILES; dy++) {
                    for (int dx = -AncientRuinsLandmarkPlanner.BRIDGE_CHECK_HALF_TILES;
                         dx <= AncientRuinsLandmarkPlanner.BRIDGE_CHECK_HALF_TILES; dx++) {
                        assertFalse(gen.sampleTileType(anchorGx + dx, anchorGy + dy).isBridge(),
                                "Bridge approach overlaps landmark buffer");
                    }
                }

                // 5. Internal prop spacing >= 44.0f across ALL props
                List<LandmarkProp> props = a.getProps();
                for (int i = 0; i < props.size(); i++) {
                    for (int j = i + 1; j < props.size(); j++) {
                        double dist = Math.hypot(
                                props.get(i).getGlobalPxX() - props.get(j).getGlobalPxX(),
                                props.get(i).getGlobalPxY() - props.get(j).getGlobalPxY());
                        assertTrue(dist >= 44.0,
                                "Props " + i + " and " + j + " too close: " + dist);
                    }
                }

                if (lmx < 0 && lmy < 0 && AncientRuinsLandmarkPlanner.spansMultipleChunks(a)) {
                    negativeSeamCrossings++;
                }
            }
        }
        assertTrue(count >= 20, "Seed " + seed + " should yield a healthy sample of ruins landmarks (got " + count + ")");
        assertTrue(negativeSeamCrossings >= 2,
                "Seed " + seed + " should produce cross-seam landmarks in negative coords (got " + negativeSeamCrossings + ")");
    }

    @Test
    @DisplayName("Seed divergence: Distinct world seeds alter landmark IDs and layouts")
    void testSeedDivergence() {
        TerrainGenerator g1 = new TerrainGenerator(42L);
        TerrainGenerator g2 = new TerrainGenerator(20261115L);

        List<Long> ids1 = new ArrayList<>();
        List<Long> ids2 = new ArrayList<>();
        for (int lmy = -6; lmy <= 6; lmy++) {
            for (int lmx = -6; lmx <= 6; lmx++) {
                LandmarkInstance l1 = AncientRuinsLandmarkPlanner.evaluateMacrocell(g1, lmx, lmy);
                LandmarkInstance l2 = AncientRuinsLandmarkPlanner.evaluateMacrocell(g2, lmx, lmy);
                if (l1 != null) ids1.add(l1.getLandmarkId());
                if (l2 != null) ids2.add(l2.getLandmarkId());
            }
        }
        assertNotEquals(ids1, ids2, "Distinct seeds must generate distinct landmark distributions");
    }

    @Test
    @DisplayName("Reverse chunk load order & per-chunk seam isolation produce zero duplicates or missing props")
    void testLoadOrderIndependenceAndCrossSeamExactAssembly() {
        long seed = 20261115L;
        TerrainGenerator gen = new TerrainGenerator(seed);

        // Locate a cross-seam landmark in negative coordinates
        LandmarkInstance seamTarget = null;
        for (int lmy = -14; lmy <= -1 && seamTarget == null; lmy++) {
            for (int lmx = -14; lmx <= -1; lmx++) {
                LandmarkInstance cand = AncientRuinsLandmarkPlanner.evaluateMacrocell(gen, lmx, lmy);
                if (cand != null && AncientRuinsLandmarkPlanner.spansMultipleChunks(cand)) {
                    seamTarget = cand;
                    break;
                }
            }
        }
        assertNotNull(seamTarget, "Expected a cross-seam landmark in negative coordinates");

        Set<Long> touchedChunks = new HashSet<>();
        int minCx = Integer.MAX_VALUE;
        int maxCx = Integer.MIN_VALUE;
        int minCy = Integer.MAX_VALUE;
        int maxCy = Integer.MIN_VALUE;
        for (LandmarkProp p : seamTarget.getProps()) {
            int pcx = p.getOwnerChunkX();
            int pcy = p.getOwnerChunkY();
            touchedChunks.add(ChunkKey.of(pcx, pcy));
            minCx = Math.min(minCx, pcx);
            maxCx = Math.max(maxCx, pcx);
            minCy = Math.min(minCy, pcy);
            maxCy = Math.max(maxCy, pcy);
        }
        assertTrue(touchedChunks.size() >= 2, "Cross-seam landmark must partition props across >= 2 chunks");

        List<Long> keys = new ArrayList<>();
        for (int cy = minCy - 1; cy <= maxCy + 1; cy++) {
            for (int cx = minCx - 1; cx <= maxCx + 1; cx++) {
                keys.add(ChunkKey.of(cx, cy));
            }
        }

        // Compare forward load vs reverse load inside fresh ChunkManagerImpls (proves zero cross-chunk generation side effects)
        ChunkManagerImpl forwardCm = new ChunkManagerImpl(seed, 64);
        for (long k : keys) {
            forwardCm.getChunk(ChunkKey.getX(k), ChunkKey.getY(k));
        }

        ChunkManagerImpl reverseCm = new ChunkManagerImpl(seed, 64);
        List<Long> reversed = new ArrayList<>(keys);
        Collections.reverse(reversed);
        for (long k : reversed) {
            reverseCm.getChunk(ChunkKey.getX(k), ChunkKey.getY(k));
        }

        assertEquals(keys.size(), forwardCm.getLoadedChunkCount(), "Forward generation must only load requested chunks");
        assertEquals(keys.size(), reverseCm.getLoadedChunkCount(), "Reverse generation must only load requested chunks");

        // Reassemble all props owned by each chunk and match 1:1 with seamTarget.getProps()
        Set<String> expectedProps = new HashSet<>();
        for (LandmarkProp p : seamTarget.getProps()) {
            expectedProps.add(p.getType().name() + "@" + p.getGlobalPxX() + "," + p.getGlobalPxY());
        }

        Set<String> observedFromForward = new HashSet<>();
        int totalLandmarkRuinsObserved = 0;
        for (long k : touchedChunks) {
            int cx = ChunkKey.getX(k);
            int cy = ChunkKey.getY(k);
            Chunk fc = forwardCm.peekLoadedChunk(cx, cy);
            Chunk rc = reverseCm.peekLoadedChunk(cx, cy);
            assertNotNull(fc);
            assertNotNull(rc);
            assertEquals(fc.getObstacleCount(), rc.getObstacleCount());

            for (int i = 0; i < fc.getObstacleCount(); i++) {
                Obstacle fo = fc.getObstacle(i);
                Obstacle ro = rc.getObstacle(i);
                assertEquals(fo.getType(), ro.getType());
                assertEquals(fo.getPosition().x, ro.getPosition().x, 1e-4f);
                assertEquals(fo.getPosition().y, ro.getPosition().y, 1e-4f);
                assertTrue(fo.getPosition().x >= 0.0f && fo.getPosition().x < 1024.0f);
                assertTrue(fo.getPosition().y >= 0.0f && fo.getPosition().y < 1024.0f);

                long gxPx = (long) cx * 1024L + Math.round(fo.getPosition().x);
                long gyPx = (long) cy * 1024L + Math.round(fo.getPosition().y);
                String tag = fo.getType().name() + "@" + gxPx + "," + gyPx;
                if (expectedProps.contains(tag)) {
                    assertTrue(observedFromForward.add(tag), "Duplicate landmark prop emitted across chunk seam: " + tag);
                    if (fo.getType() == DecoType.RUINS) {
                        totalLandmarkRuinsObserved++;
                    }
                }
            }
        }
        assertEquals(expectedProps, observedFromForward,
                "Assembled seam chunks must match LandmarkInstance props 1-to-1 with zero clipping/drops");
        assertEquals(4, totalLandmarkRuinsObserved, "All 4 RUINS pillars must assemble seamlessly");
    }

    @Test
    @DisplayName("LRU Eviction + Reload & F.1 versioned stable-ID ChunkDelta compatibility")
    void testLruEvictionReloadAndChunkDeltaCompatibility() {
        long seed = 20261115L;
        TerrainGenerator gen = new TerrainGenerator(seed);
        LandmarkInstance lm = AncientRuinsLandmarkPlanner.findNearestLandmark(gen, 0, 0, 12);
        assertNotNull(lm);

        LandmarkProp pillar = lm.getProps().stream()
                .filter(p -> p.getType() == DecoType.RUINS)
                .findFirst()
                .orElseThrow();
        int targetCx = pillar.getOwnerChunkX();
        int targetCy = pillar.getOwnerChunkY();
        long targetStableId = pillar.getStableId();
        assertNotEquals(Obstacle.NO_STABLE_ID, targetStableId);

        ChunkManagerImpl cm = new ChunkManagerImpl(seed, ChunkManager.MIN_CACHE_CAPACITY);
        Chunk loaded = cm.getChunk(targetCx, targetCy);
        int initialCount = loaded.getObstacleCount();

        Obstacle targetObs = loaded.getObstacleByStableId(targetStableId);
        assertNotNull(targetObs, "Loaded landmark chunk must carry exact procedural stableId on RUINS prop");

        // Record removal via F.1 stable-ID API and confirm unproven legacy index delta on landmark chunk is quarantined
        ChunkDelta unknownLegacy = new ChunkDelta(ChunkKey.of(targetCx, targetCy));
        unknownLegacy.recordObstacleRemoved(0);
        ChunkDeltaResult legacyRes = cm.saveDeltaWithResult(unknownLegacy);
        assertEquals(ChunkDeltaResult.Status.QUARANTINED_UNKNOWN_LEGACY, legacyRes.getStatus());
        assertEquals(initialCount, loaded.getObstacleCount(), "Quarantined legacy delta must leave chunk untouched");

        ChunkDeltaResult removeRes = cm.recordObstacleRemoval(ChunkKey.of(targetCx, targetCy), targetStableId);
        assertTrue(removeRes.isAccepted());
        assertEquals(initialCount - 1, loaded.getObstacleCount());
        assertNull(loaded.getObstacleByStableId(targetStableId));

        // Stream through distant locations via updateStreaming to push loaded chunks well past MIN_CACHE_CAPACITY (32)
        GameCamera farCam = new GameCamera(1280.0f, 720.0f);
        farCam.setClampingEnabled(false);
        farCam.setZoom(GameCamera.DEFAULT_ZOOM);
        for (int step = 1; step <= 4; step++) {
            float farX = step * 30_000.0f;
            farCam.setCenter(farX, 50_000.0f);
            cm.updateStreaming(new Vector2D(farX, 50_000.0f), farCam);
        }
        assertNull(cm.peekLoadedChunk(targetCx, targetCy), "LRU cache should have evicted landmark chunk");

        // Reload and verify deterministic regeneration + versioned ChunkDelta stable-ID parity
        Chunk reloaded = cm.getChunk(targetCx, targetCy);
        assertNotNull(reloaded);
        assertEquals(initialCount - 1, reloaded.getObstacleCount(),
                "Evicted & reloaded landmark chunk must preserve exact obstacle count + F.1 stable-ID removal");
        assertNull(reloaded.getObstacleByStableId(targetStableId));

        // Verify RT-005 cross-seam invalidation still works cleanly with InfiniteWorld active
        InfiniteWorld world = new InfiniteWorld(cm);
        Chunk seamA = cm.getChunk(0, 0);
        Chunk seamB = cm.getChunk(1, 0);
        seamA.setLocalTile(31, 10, TileType.DIRT);
        seamB.setLocalTile(0, 10, TileType.GRASS);
        Autotiler autotiler = world.getAutotiler();
        int beforeMask = autotiler.getGrassOverhangMask(seamA, 31, 10, world);
        seamB.setLocalTile(0, 10, TileType.WATER);
        int afterMask = autotiler.getGrassOverhangMask(seamA, 31, 10, world);
        assertNotEquals(beforeMask, afterMask, "RT-005 cross-seam invalidation must remain intact");
    }

    @Test
    @DisplayName("Cross-seam RUINS offset collider blocks both player & small projectile across chunk boundary")
    void testCrossSeamRuinsOffsetColliderReach() {
        TerrainGenerator emptyGen = new TerrainGenerator(1234L) {
            @Override
            public List<Obstacle> generateDecorations(int cx, int cy) {
                return Collections.emptyList();
            }

            @Override
            public TileType sampleTileType(int gx, int gy) {
                return TileType.GRASS;
            }
        };
        ChunkManagerImpl cm = new ChunkManagerImpl((cx, cy) -> {
            ChunkImpl chunk = new ChunkImpl(cx, cy);
            emptyGen.generateChunk(cx, cy, chunk);
            return chunk;
        }, 16);
        InfiniteWorld world = new InfiniteWorld(cm);

        // Place a RUINS pillar just south of horizontal seam y = 1024 in chunk (0, 1) at local (512, 18) -> world (512, 1042)
        // RUINS colOffsetY = -10, colRadius = 14 -> collision circle center (512, 1032), reaches up to y = 1018 in chunk (0, 0)
        Chunk southChunk = cm.getChunk(0, 1);
        southChunk.addObstacle(new Obstacle(DecoType.RUINS, 512.0f, 18.0f, true));

        assertFalse(world.isTraversable(512.0f, 1012.0f, 16.0f),
                "Player (r=16) north of seam (y=1012) must collide with RUINS across seam at y=1032 (d=20 < 30)");
        assertFalse(world.isProjectileTraversable(512.0f, 1014.0f, 6.0f),
                "Small projectile (r=6) north of seam (y=1014) must collide with RUINS across seam at y=1032 (d=18 < 20)");
        assertTrue(world.isTraversable(560.0f, 1012.0f, 16.0f),
                "Lateral corridor past pillar must remain walkable");
    }

    @Test
    @DisplayName("Courtyard corridors allow Player & Tank traversal, block pillars, sort Y-depth & guide AStarPathfinder")
    void testCourtyardWalkabilityPathfindingAndYDepthSort() {
        long seed = 20261115L;
        ChunkManagerImpl cm = new ChunkManagerImpl(seed, 64);
        InfiniteWorld world = new InfiniteWorld(cm);
        TerrainGenerator gen = cm.getTerrainGenerator();

        LandmarkInstance lm = AncientRuinsLandmarkPlanner.findNearestLandmark(gen, 0, 0, 12);
        assertNotNull(lm);
        float ax = (float) lm.getAnchorGlobalPxX();
        float ay = (float) lm.getAnchorGlobalPxY();

        // Central dais + N/S/E/W entrances must be traversable even for large TankEnemy (radius=26)
        float tankR = TankEnemy.DEFAULT_RADIUS;
        assertTrue(world.isTraversable(ax, ay, tankR), "Central ARENA_FLOOR dais must be walkable for Tank");
        assertTrue(world.isTraversable(ax, ay - 56.0f, tankR), "North courtyard gate must fit Tank");
        assertTrue(world.isTraversable(ax, ay + 64.0f, tankR), "South courtyard gate must fit Tank");
        assertTrue(world.isTraversable(ax - 56.0f, ay + 4.0f, tankR), "West courtyard gate must fit Tank");
        assertTrue(world.isTraversable(ax + 56.0f, ay + 4.0f, tankR), "East courtyard gate must fit Tank");

        // RUINS corner pillars must block overlap
        assertFalse(world.isTraversable(ax - 56.0f, ay - 56.0f, 16.0f),
                "NW RUINS pillar collider must block player");

        // A* pathfinder routes cleanly through courtyard & around pillars
        AStarPathfinder pf = AStarPathfinder.forWorldGrid(world);
        List<Vector2D> thruPath = pf.findPath(new Vector2D(ax, ay + 144.0f), new Vector2D(ax, ay - 144.0f), 16.0f);
        assertFalse(thruPath.isEmpty(), "A* must path cleanly S->N through ancient ruins entrance gates");
        assertTrue(pf.didLastSearchReachGoal());

        List<Vector2D> diagonalPath = pf.findPath(
                new Vector2D(ax - 120.0f, ay - 110.0f), new Vector2D(ax + 96.0f, ay + 96.0f), MeleeEnemy.DEFAULT_RADIUS);
        assertFalse(diagonalPath.isEmpty(), "MeleeEnemy A* must navigate diagonally around ruin pillars & boulders");
        assertTrue(pf.didLastSearchReachGoal());

        // Y-depth sorting order around NW pillar (ax - 56, ay - 46)
        GameCamera camera = new GameCamera(1280.0f, 720.0f);
        camera.setClampingEnabled(false);
        camera.setZoom(GameCamera.DEFAULT_ZOOM);
        camera.setCenter(ax, ay);
        cm.updateStreaming(new Vector2D(ax, ay), camera);
        List<Obstacle> visible = world.getVisibleObstacles(camera);
        Obstacle nwPillar = visible.stream()
                .filter(o -> o.getType() == DecoType.RUINS
                        && Math.abs(o.getPosition().x - (ax - 56.0f)) < 2.0f
                        && Math.abs(o.getPosition().y - (ay - 46.0f)) < 2.0f)
                .findFirst()
                .orElseThrow();

        Player player = new Player(new Vector2D(ax - 56.0f, ay - 88.0f));
        List<GameScreen.DepthSortedEntry> behindEntries =
                GameScreen.buildYDepthSortedEntries(List.of(nwPillar), Collections.emptyList(), player, camera);
        assertEquals(2, behindEntries.size());
        assertEquals(GameScreen.RenderableKind.PLAYER, behindEntries.get(0).getKind(),
                "Player north of RUINS pillar must draw BEFORE (behind) pillar");
        assertEquals(GameScreen.RenderableKind.OBSTACLE, behindEntries.get(1).getKind());

        player.setPosition(ax - 56.0f, ay - 22.0f);
        List<GameScreen.DepthSortedEntry> frontEntries =
                GameScreen.buildYDepthSortedEntries(List.of(nwPillar), Collections.emptyList(), player, camera);
        assertEquals(2, frontEntries.size());
        assertEquals(GameScreen.RenderableKind.OBSTACLE, frontEntries.get(0).getKind(),
                "RUINS pillar must draw BEFORE player standing south (in front) of it");
        assertEquals(GameScreen.RenderableKind.PLAYER, frontEntries.get(1).getKind());
    }

    @Test
    @DisplayName("Zoom range culling, zero-alloc floor decals, floating-origin rebase & dual-mode parity")
    void testFrustumZoomZeroAllocFloatingOriginAndDualMode() {
        long seed = 20261115L;
        ChunkManagerImpl cm = new ChunkManagerImpl(seed, 64);
        FloatingOriginManager originManager = new FloatingOriginManager(0L, 0L, 2048.0f);
        InfiniteWorld world = new InfiniteWorld(cm, originManager);
        TerrainGenerator gen = cm.getTerrainGenerator();

        LandmarkInstance lm = AncientRuinsLandmarkPlanner.findNearestLandmark(gen, 0, 0, 12);
        assertNotNull(lm);

        float ax = (float) lm.getAnchorGlobalPxX();
        float ay = (float) lm.getAnchorGlobalPxY();

        GameCamera camera = new GameCamera(1280.0f, 720.0f);
        camera.setClampingEnabled(false);

        float[] zooms = {GameCamera.MIN_ZOOM, GameCamera.DEFAULT_ZOOM, GameCamera.MAX_ZOOM};
        for (float z : zooms) {
            camera.setZoom(z);
            camera.setCenter(ax, ay);
            cm.updateStreaming(new Vector2D(ax, ay), camera);

            List<VisibleFloorDecal> decals = world.getVisibleFloorDecals(camera);
            assertFalse(decals.isEmpty(), "Central ARENA_FLOOR dais must remain visible at zoom " + z);
            assertEquals(AssetRegistry.TextureId.ARENA_FLOOR, decals.get(0).textureId);

            long visibleRuins = world.getVisibleObstacles(camera).stream()
                    .filter(o -> o.getType() == DecoType.RUINS)
                    .count();
            assertEquals(4L, visibleRuins, "All 4 RUINS pillars must remain visible centered at zoom " + z);
        }

        // Far pan culls dais & pillars
        camera.setZoom(GameCamera.DEFAULT_ZOOM);
        camera.setCenter(ax + 4096.0f, ay + 4096.0f);
        cm.updateStreaming(new Vector2D(ax + 4096.0f, ay + 4096.0f), camera);
        assertTrue(world.getVisibleFloorDecals(camera).isEmpty(), "Dais must be culled when panned far away");

        // Zero allocation guarantee for getVisibleFloorDecals in steady frames
        camera.setCenter(ax, ay);
        cm.updateStreaming(new Vector2D(ax, ay), camera);
        List<VisibleFloorDecal> baselineDecals = world.getVisibleFloorDecals(camera);
        assertFalse(baselineDecals.isEmpty());

        java.lang.management.ThreadMXBean baseBean = ManagementFactory.getThreadMXBean();
        if (baseBean instanceof com.sun.management.ThreadMXBean bean && bean.isThreadAllocatedMemorySupported()) {
            long tid = Thread.currentThread().threadId();
            bean.getThreadAllocatedBytes(tid);
            for (int i = 0; i < 1000; i++) {
                world.getVisibleFloorDecals(camera);
            }
            long before = bean.getThreadAllocatedBytes(tid);
            for (int i = 0; i < 1000; i++) {
                world.getVisibleFloorDecals(camera);
            }
            long after = bean.getThreadAllocatedBytes(tid);
            assertEquals(0L, after - before, "Steady-state getVisibleFloorDecals must allocate zero bytes");
        }

        // Floating-origin rebase must shift floor decal & obstacles identically
        long deltaX = 2048L;
        long deltaY = -1024L;
        originManager.rebaseWorldOrigin(deltaX, deltaY);
        camera.setCenter(ax - deltaX, ay - deltaY);
        cm.updateStreaming(new Vector2D(ax - deltaX, ay - deltaY), camera);

        List<VisibleFloorDecal> rebasedDecals = world.getVisibleFloorDecals(camera);
        assertFalse(rebasedDecals.isEmpty());
        assertEquals((float) lm.getFloorDecal().getGlobalLeftPx() - deltaX, rebasedDecals.get(0).worldX, 1e-3f);
        assertEquals((float) lm.getFloorDecal().getGlobalTopPx() - deltaY, rebasedDecals.get(0).worldY, 1e-3f);

        // Dual-mode contract check: TileMapAdapter cleanly returns empty floor decals without errors
        TileMapAdapter boundedAdapter = new TileMapAdapter(new TileMap(seed));
        assertTrue(boundedAdapter.getVisibleFloorDecals(camera).isEmpty());
    }

    @ParameterizedTest(name = "Seed {0}: Floor decal cache resolves viewport collisions with 0 recompute & 0 alloc")
    @ValueSource(longs = {1L, 4L})
    void testFloorDecalCacheHandlesCollidingViewportChunksAndAllZooms(long seed) {
        final class CountingGenerator extends TerrainGenerator {
            long tileSamples;
            long biomeSamples;

            CountingGenerator(long s) {
                super(s);
            }

            @Override
            public TileType sampleTileType(int x, int y) {
                tileSamples++;
                return super.sampleTileType(x, y);
            }

            @Override
            public BiomeType getBiome(int x, int y) {
                biomeSamples++;
                return super.getBiome(x, y);
            }
        }
        final class CountingManager extends ChunkManagerImpl {
            final CountingGenerator counter;

            CountingManager(long s) {
                super(s, ChunkManager.DEFAULT_CACHE_CAPACITY);
                this.counter = new CountingGenerator(s);
            }

            @Override
            public TerrainGenerator getTerrainGenerator() {
                return counter;
            }
        }

        CountingManager cm = new CountingManager(seed);
        InfiniteWorld world = new InfiniteWorld(cm);
        GameCamera camera = new GameCamera(1280.0f, 720.0f);
        camera.setClampingEnabled(false);

        // Locate an actual negative-coordinate ruins cluster for seed to guarantee real ARENA_FLOOR visibility
        LandmarkInstance negLandmark = null;
        for (int ring = 1; ring <= 14 && negLandmark == null; ring++) {
            for (int lmy = -1 - ring; lmy <= -1 && negLandmark == null; lmy++) {
                for (int lmx = -1 - ring; lmx <= -1; lmx++) {
                    LandmarkInstance candidate = AncientRuinsLandmarkPlanner.evaluateMacrocell(cm.counter, lmx, lmy);
                    if (candidate != null) {
                        negLandmark = candidate;
                        break;
                    }
                }
            }
        }
        assertNotNull(negLandmark, "Expected real negative-quadrant landmark for seed " + seed);

        // Include exact RT-006 colliding camera pose (512, 0) plus negative-chunk real-floor pose across zooms
        float[][] poses = new float[][]{
                {512.0f, 0.0f},
                {(float) negLandmark.getAnchorGlobalPxX(), (float) negLandmark.getAnchorGlobalPxY()}
        };
        float[] zooms = {GameCamera.MIN_ZOOM, GameCamera.DEFAULT_ZOOM, GameCamera.MAX_ZOOM};

        for (int p = 0; p < poses.length; p++) {
            float cx = poses[p][0];
            float cy = poses[p][1];
            for (float z : zooms) {
                camera.setZoom(z);
                camera.setCenter(cx, cy);
                cm.updateStreaming(new Vector2D(cx, cy), camera);

                for (int i = 0; i < 2000; i++) {
                    world.getVisibleFloorDecals(camera);
                }

                // Exact identity parity against direct planner computation
                List<VisibleFloorDecal> cachedDecals = world.getVisibleFloorDecals(camera);
                List<LandmarkFloorDecal> expectedOwned = new ArrayList<>();
                for (Chunk ch : cm.getVisibleChunks(camera)) {
                    for (LandmarkFloorDecal d : AncientRuinsLandmarkPlanner.getOwnedFloorDecalsForChunk(
                            cm.counter, ch.getChunkX(), ch.getChunkY())) {
                        expectedOwned.add(d);
                    }
                }
                Set<Long> visibleIds = new HashSet<>();
                for (VisibleFloorDecal vd : cachedDecals) {
                    assertTrue(visibleIds.add(vd.landmarkId), "Duplicate visible floor decal ID " + vd.landmarkId);
                    assertEquals(AssetRegistry.TextureId.ARENA_FLOOR, vd.textureId);
                }
                if (p == 1) {
                    assertTrue(visibleIds.contains(negLandmark.getLandmarkId()),
                            "Real floor decal must remain visible for negative landmark at zoom " + z);
                }
                for (LandmarkFloorDecal d : expectedOwned) {
                    // Any visible owned decal inside camera bounds must appear once
                    if (camera.isVisible(new Rectangle(
                            d.getGlobalLeftPx(), d.getGlobalTopPx(), d.getWidth(), d.getHeight()))) {
                        assertTrue(visibleIds.contains(d.getLandmarkId()),
                                "Missing expected floor decal " + d.getLandmarkId() + " at pose=" + p + " zoom=" + z);
                    }
                }

                // Warmup settle, then assert zero recompute & zero allocations across 1000 stationary queries
                cm.counter.tileSamples = 0L;
                cm.counter.biomeSamples = 0L;

                java.lang.management.ThreadMXBean baseBean = ManagementFactory.getThreadMXBean();
                long allocatedBefore = -1L;
                long tid = Thread.currentThread().threadId();
                if (baseBean instanceof com.sun.management.ThreadMXBean bean && bean.isThreadAllocatedMemorySupported()) {
                    bean.getThreadAllocatedBytes(tid);
                    allocatedBefore = bean.getThreadAllocatedBytes(tid);
                }
                for (int i = 0; i < 1000; i++) {
                    world.getVisibleFloorDecals(camera);
                }
                long allocated = (allocatedBefore >= 0L)
                        ? ((com.sun.management.ThreadMXBean) baseBean).getThreadAllocatedBytes(tid) - allocatedBefore
                        : 0L;

                assertEquals(0L, cm.counter.tileSamples,
                        "Colliding stationary camera must trigger zero tile sample calls after warmup (seed="
                                + seed + ", pose=" + p + ", zoom=" + z + ")");
                assertEquals(0L, cm.counter.biomeSamples,
                        "Colliding stationary camera must trigger zero biome calls after warmup (seed="
                                + seed + ", pose=" + p + ", zoom=" + z + ")");
                if (allocated != 0L) {
                    // Re-measure one extra settled pass to distinguish one-time JIT/MBean overhead from per-call churn
                    long retryBefore = ((com.sun.management.ThreadMXBean) baseBean).getThreadAllocatedBytes(tid);
                    for (int i = 0; i < 1000; i++) {
                        world.getVisibleFloorDecals(camera);
                    }
                    long retryAllocated = ((com.sun.management.ThreadMXBean) baseBean).getThreadAllocatedBytes(tid) - retryBefore;
                    assertEquals(0L, retryAllocated,
                            "Steady colliding camera floor decal query must allocate zero bytes even after initial pass (seed="
                                    + seed + ", pose=" + p + ", zoom=" + z + ", firstAllocated=" + allocated + ")");
                }
                assertTrue(world.getFloorDecalCacheSize() <= cm.getCacheCapacity(),
                        "Floor decal cache must stay bounded within ChunkManager cache capacity");
            }
        }
    }

    @Test
    @DisplayName("Floor decal LRU stays bounded across heavy exploration, clearCache resets cleanly & origin rebase matches keys")
    void testFloorDecalCacheBoundedEvictionClearCacheAndFloatingOriginIsolation() {
        final class CountingGenerator extends TerrainGenerator {
            long tileSamples;

            CountingGenerator(long s) {
                super(s);
            }

            @Override
            public TileType sampleTileType(int x, int y) {
                tileSamples++;
                return super.sampleTileType(x, y);
            }
        }
        final class BoundedManager extends ChunkManagerImpl {
            final CountingGenerator counter;

            BoundedManager(long s, int cap) {
                super(s, cap);
                this.counter = new CountingGenerator(s);
            }

            @Override
            public TerrainGenerator getTerrainGenerator() {
                return counter;
            }
        }

        BoundedManager cm = new BoundedManager(4L, ChunkManager.DEFAULT_CACHE_CAPACITY);
        FloatingOriginManager originManager = new FloatingOriginManager(0L, 0L, 2048.0f);
        InfiniteWorld world = new InfiniteWorld(cm, originManager);
        GameCamera camera = new GameCamera(1280.0f, 720.0f);
        camera.setClampingEnabled(false);
        camera.setZoom(GameCamera.DEFAULT_ZOOM);

        LandmarkInstance targetLm = AncientRuinsLandmarkPlanner.findNearestLandmark(cm.counter, -4, -3, 14);
        assertNotNull(targetLm);

        float lx = (float) targetLm.getAnchorGlobalPxX();
        float ly = (float) targetLm.getAnchorGlobalPxY();

        // Warm target landmark before eviction to record baseline floor decal and prop counts
        camera.setCenter(lx, ly);
        cm.updateStreaming(new Vector2D(lx, ly), camera);
        List<VisibleFloorDecal> baselineFloors = world.getVisibleFloorDecals(camera);
        long baselineRuinsCount = world.getVisibleObstacles(camera).stream()
                .filter(o -> o.getType() == DecoType.RUINS)
                .count();
        assertEquals(4L, baselineRuinsCount);
        assertTrue(baselineFloors.stream().anyMatch(d -> d.landmarkId == targetLm.getLandmarkId()));

        // Populate beyond MIN_CACHE_CAPACITY, then shrink capacity to MIN_CACHE_CAPACITY to test pruneFloorDecalCache
        for (int step = 0; step < 36; step++) {
            float wx = 20480.0f + step * 1024.0f;
            float wy = 20480.0f + (step % 2 == 0 ? 0.0f : 1024.0f);
            camera.setCenter(wx, wy);
            cm.updateStreaming(new Vector2D(wx, wy), camera);
            world.getVisibleFloorDecals(camera);
            assertTrue(world.getFloorDecalCacheSize() <= ChunkManager.DEFAULT_CACHE_CAPACITY,
                    "LRU floor decal cache must remain capped at " + ChunkManager.DEFAULT_CACHE_CAPACITY);
        }
        cm.setCacheCapacity(ChunkManager.MIN_CACHE_CAPACITY);
        world.getVisibleFloorDecals(camera);
        assertTrue(world.getFloorDecalCacheSize() <= ChunkManager.MIN_CACHE_CAPACITY,
                "Shrinking ChunkManager capacity must prune floor decal LRU to <= " + ChunkManager.MIN_CACHE_CAPACITY
                        + ", got " + world.getFloorDecalCacheSize());
        int ownerCx = targetLm.getFloorDecal().getOwnerChunkX();
        int ownerCy = targetLm.getFloorDecal().getOwnerChunkY();
        assertNull(cm.peekLoadedChunk(ownerCx, ownerCy),
                "Target owner chunk should have been evicted from bounded ChunkManager before reload check");

        // Reload target landmark after eviction and confirm parity of floor decal & props
        camera.setCenter(lx, ly);
        cm.updateStreaming(new Vector2D(lx, ly), camera);
        List<VisibleFloorDecal> reloadedFloors = world.getVisibleFloorDecals(camera);
        long reloadedRuinsCount = world.getVisibleObstacles(camera).stream()
                .filter(o -> o.getType() == DecoType.RUINS)
                .count();
        assertEquals(4L, reloadedRuinsCount);
        assertEquals(baselineFloors.size(), reloadedFloors.size());
        assertTrue(reloadedFloors.stream().anyMatch(d -> d.landmarkId == targetLm.getLandmarkId()));

        // clearCache must drop cached floor entries and force fresh recomputation cleanly
        assertTrue(world.getFloorDecalCacheSize() > 0);
        world.clearCache();
        assertEquals(0, world.getFloorDecalCacheSize());

        cm.counter.tileSamples = 0L;
        List<VisibleFloorDecal> firstAfterClear = world.getVisibleFloorDecals(camera);
        assertFalse(firstAfterClear.isEmpty());
        assertTrue(cm.counter.tileSamples > 0L, "First query after clearCache must recompute floor decals");

        cm.counter.tileSamples = 0L;
        List<VisibleFloorDecal> secondAfterClear = world.getVisibleFloorDecals(camera);
        assertEquals(0L, cm.counter.tileSamples, "Repeated query after clearCache warmup must hit LRU cache");
        assertTrue(secondAfterClear.stream().anyMatch(d -> d.landmarkId == targetLm.getLandmarkId()));

        // Floating-origin rebase must preserve exact key identity and transform coordinates without mixing keys
        long shiftX = -3072L;
        long shiftY = 2048L;
        originManager.rebaseWorldOrigin(shiftX, shiftY);
        camera.setCenter(lx - shiftX, ly - shiftY);
        cm.updateStreaming(new Vector2D(lx - shiftX, ly - shiftY), camera);

        cm.counter.tileSamples = 0L;
        List<VisibleFloorDecal> rebased = world.getVisibleFloorDecals(camera);
        assertEquals(0L, cm.counter.tileSamples, "Origin shift alone must still hit cached chunk keys");
        VisibleFloorDecal matched = null;
        for (VisibleFloorDecal d : rebased) {
            if (d.landmarkId == targetLm.getLandmarkId()) {
                matched = d;
                break;
            }
        }
        assertNotNull(matched, "Target landmark floor decal must survive origin rebase");
        assertEquals((float) (targetLm.getFloorDecal().getGlobalLeftPx() - shiftX), matched.worldX, 1e-3f);
        assertEquals((float) (targetLm.getFloorDecal().getGlobalTopPx() - shiftY), matched.worldY, 1e-3f);
    }
}
