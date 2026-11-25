package com.spellstorm.world;

import com.spellstorm.camera.GameCamera;
import com.spellstorm.core.EngineConfig;
import com.spellstorm.core.GameSession;
import com.spellstorm.core.SpellStormGame;
import com.spellstorm.entities.Player;
import com.spellstorm.math.Vector2D;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Phase F.1 (SS-036 / SS-037 / SS-038): Stable Identity & Versioned ChunkDelta Lifecycle Tests")
public class PhaseF1ChunkDeltaTest {

    @ParameterizedTest(name = "Seed {0}: Procedural stable IDs invariant under load order, reload, world-view & rebase")
    @ValueSource(longs = {42L, 20261115L, -777L})
    void testStableIdDeterminismAcrossSeedsNegativeSeamsLoadOrderReloadAndRebase(long seed) {
        TerrainGenerator genA = new TerrainGenerator(seed);
        TerrainGenerator genB = new TerrainGenerator(seed);

        int[][] chunks = {{-2, -9}, {-1, -9}, {-1, -1}, {0, 0}, {1, -1}, {2, 2}};
        Map<String, Long> forwardIds = new HashMap<>();
        Set<Long> distinctIds = new HashSet<>();

        for (int[] c : chunks) {
            List<Obstacle> local = genA.generateDecorations(c[0], c[1]);
            List<Obstacle> global = genA.generateDecorationsGlobal(c[0], c[1]);
            assertEquals(local.size(), global.size());
            for (int i = 0; i < local.size(); i++) {
                Obstacle lo = local.get(i);
                Obstacle go = global.get(i);
                assertTrue(lo.hasStableId(), "Every generated obstacle must have a non-zero stableId");
                assertEquals(lo.getStableId(), go.getStableId(),
                        "Local-to-global conversion must preserve exact procedural stableId");
                String key = c[0] + "," + c[1] + ":" + i;
                forwardIds.put(key, lo.getStableId());
                assertTrue(distinctIds.add(lo.getStableId()),
                        "Distinct props must produce distinct 64-bit stableIds");
            }
        }
        assertFalse(forwardIds.isEmpty());

        // Reverse chunk load order + eviction/reload + origin rebase via ChunkManagerImpl & InfiniteWorld
        ChunkManagerImpl cm = new ChunkManagerImpl(seed, ChunkManager.MIN_CACHE_CAPACITY);
        FloatingOriginManager originManager = new FloatingOriginManager(0L, 0L, 2048.0f);
        InfiniteWorld world = new InfiniteWorld(cm, originManager);

        for (int idx = chunks.length - 1; idx >= 0; idx--) {
            int cx = chunks[idx][0];
            int cy = chunks[idx][1];
            Chunk loaded = cm.getChunk(cx, cy);
            List<Obstacle> worldObs = loaded.getWorldObstacles(cm.getOriginShiftX(), cm.getOriginShiftY());
            assertEquals(loaded.getObstacleCount(), worldObs.size());
            for (int i = 0; i < loaded.getObstacleCount(); i++) {
                String key = cx + "," + cy + ":" + i;
                assertEquals(forwardIds.get(key), loaded.getObstacle(i).getStableId(),
                        "Reverse load order altered stableId at " + key);
                assertEquals(forwardIds.get(key), worldObs.get(i).getStableId(),
                        "World representation altered stableId at " + key);
            }
        }

        originManager.rebaseWorldOrigin(3072L, -2048L);
        // Evict earlier chunks by loading 40 unrelated chunks cleanly
        for (int s = 0; s < 40; s++) {
            cm.getChunk(100 + s, 100 + s);
        }
        cm.updateStreaming(new Vector2D(102400f, 102400f), null);

        for (int[] c : chunks) {
            Chunk reloaded = cm.getChunk(c[0], c[1]);
            List<Obstacle> worldObs = reloaded.getWorldObstacles(cm.getOriginShiftX(), cm.getOriginShiftY());
            for (int i = 0; i < reloaded.getObstacleCount(); i++) {
                String key = c[0] + "," + c[1] + ":" + i;
                assertEquals(forwardIds.get(key), reloaded.getObstacle(i).getStableId());
                assertEquals(forwardIds.get(key), worldObs.get(i).getStableId(),
                        "Rebased world obstacles must keep identical stableId");
            }
        }

        // Cross-seed divergence check
        TerrainGenerator otherSeedGen = new TerrainGenerator(seed + 1L);
        List<Obstacle> other00 = otherSeedGen.generateDecorations(-1, -1);
        if (!other00.isEmpty() && !genB.generateDecorations(-1, -1).isEmpty()) {
            assertNotEquals(genB.generateDecorations(-1, -1).get(0).getStableId(), other00.get(0).getStableId());
        }

        // Custom / fixture obstacles without procedural ID must NEVER receive a fake display-index ID
        Obstacle unseededFixture = new Obstacle(DecoType.ROCK, 128.0f, 128.0f, true);
        assertFalse(unseededFixture.hasStableId());
        assertEquals(Obstacle.NO_STABLE_ID, unseededFixture.getStableId());
        ChunkDeltaResult missingIdRes = world.recordObstacleRemoval(unseededFixture);
        assertEquals(ChunkDeltaResult.Status.REJECTED_MISSING_STABLE_ID, missingIdRes.getStatus());
        assertEquals(0, cm.getDeltaCount());
    }

    @Test
    @DisplayName("Idempotent stable-ID removal, merge vs replace semantics, empty snapshot vs omitted, and snapshot ownership")
    void testVersionedDeltaIdempotenceMergeVsReplaceAndSnapshotOwnership() {
        long seed = 20261115L;
        ChunkManagerImpl cm = new ChunkManagerImpl(seed, ChunkManager.MIN_CACHE_CAPACITY);
        TerrainGenerator gen = cm.getTerrainGenerator();

        AncientRuinsLandmarkPlanner.LandmarkInstance lm =
                AncientRuinsLandmarkPlanner.findNearestLandmark(gen, -1, -1, 12);
        assertNotNull(lm);
        AncientRuinsLandmarkPlanner.LandmarkProp targetPillar = lm.getProps().stream()
                .filter(p -> p.getType() == DecoType.RUINS)
                .skip(1) // Pick non-zero sorted pillar
                .findFirst()
                .orElseThrow();

        int cx = targetPillar.getOwnerChunkX();
        int cy = targetPillar.getOwnerChunkY();
        long chunkKey = ChunkKey.of(cx, cy);
        Chunk chunk = cm.getChunk(cx, cy);
        int initialCount = chunk.getObstacleCount();

        List<Obstacle> neighborsBefore = chunk.getObstacles().stream()
                .filter(o -> o.getStableId() != targetPillar.getStableId())
                .toList();

        // 1. Applying the exact same F.1 removal delta TWICE is strictly idempotent and preserves neighbors
        ChunkDelta removeDelta = ChunkDelta.versioned(chunkKey, seed);
        removeDelta.recordObstacleRemovedById(targetPillar.getStableId());
        removeDelta.replacePersistentPickups(List.of(new ChunkDelta.SavedPickup(64f, 64f, "EXP_GEM", 10)));

        ChunkDeltaResult r1 = cm.saveDeltaWithResult(removeDelta);
        assertEquals(ChunkDeltaResult.Status.APPLIED, r1.getStatus());
        assertEquals(initialCount - 1, chunk.getObstacleCount());
        assertEquals(1, ((ChunkImpl) chunk).getPersistentPickups().size());

        // Mutating caller's input delta after save MUST NOT mutate stored snapshot
        removeDelta.recordTileChange(5, 5, (byte) TileType.WATER.getId());
        removeDelta.addPersistentPickup(new ChunkDelta.SavedPickup(90f, 90f, "HACK", 99));
        ChunkDelta storedCopy = cm.getDelta(chunkKey);
        assertNotNull(storedCopy);
        assertTrue(storedCopy.isFrozen());
        assertTrue(storedCopy.getTileModifications().isEmpty(),
                "Input mutation after save must not alter stored delta snapshot");
        assertEquals(1, storedCopy.getPersistentPickups().size());
        assertThrows(IllegalStateException.class, () -> storedCopy.recordTileChange(1, 1, (byte) TileType.DIRT.getId()));

        // Apply the same removal again via ChunkImpl directly AND via ChunkManager: neighbor props untouched
        ChunkDelta sameRemovalPatch = ChunkDelta.versioned(chunkKey, seed);
        sameRemovalPatch.recordObstacleRemovedById(targetPillar.getStableId());
        assertEquals(ChunkDeltaResult.Status.APPLIED, chunk.applyDeltaWithResult(sameRemovalPatch).getStatus());
        assertEquals(ChunkDeltaResult.Status.APPLIED, cm.mergeDelta(sameRemovalPatch).getStatus());
        assertEquals(initialCount - 1, chunk.getObstacleCount());
        for (Obstacle expectedNeighbor : neighborsBefore) {
            assertNotNull(chunk.getObstacleByStableId(expectedNeighbor.getStableId()),
                    "Neighbor obstacle must not be removed by repeated apply");
        }

        // 2. Omitted pickup field in mergeDelta MUST keep existing pickups; explicit empty list MUST clear them
        ChunkDelta tilePatchWithoutPickups = ChunkDelta.versioned(chunkKey, seed);
        tilePatchWithoutPickups.recordTileChange(3, 4, (byte) TileType.STONE.getId());
        assertFalse(tilePatchWithoutPickups.hasPickupSnapshot());
        assertEquals(ChunkDeltaResult.Status.APPLIED, cm.mergeDelta(tilePatchWithoutPickups).getStatus());
        assertEquals(1, ((ChunkImpl) chunk).getPersistentPickups().size(),
                "Omitting pickup snapshot during merge must preserve existing pickups");
        assertEquals(TileType.STONE, chunk.getLocalTile(3, 4));

        ChunkDelta clearPickupsPatch = ChunkDelta.versioned(chunkKey, seed);
        clearPickupsPatch.replacePersistentPickups(Collections.emptyList());
        assertTrue(clearPickupsPatch.hasPickupSnapshot());
        assertFalse(clearPickupsPatch.isEmpty(), "Explicit empty pickup snapshot must not be treated as empty/unset");
        assertEquals(ChunkDeltaResult.Status.APPLIED, cm.mergeDelta(clearPickupsPatch).getStatus());
        assertTrue(((ChunkImpl) chunk).getPersistentPickups().isEmpty(),
                "Explicit empty pickup list must clear resident persistent pickups");

        // 3. Replace semantics (saveDeltaWithResult) drops old tile edit when replaced, empty removes chunk delta cleanly
        ChunkDelta replacement = ChunkDelta.versioned(chunkKey, seed);
        replacement.recordTileChange(7, 8, (byte) TileType.DIRT.getId());
        cm.saveDeltaWithResult(replacement);
        ChunkDelta storedAfterReplace = cm.getDelta(chunkKey);
        assertFalse(storedAfterReplace.getTileModifications().containsKey((short) (4 * 32 + 3)),
                "Replace semantics must replace prior tile keys in stored snapshot");
        assertTrue(storedAfterReplace.getTileModifications().containsKey((short) (8 * 32 + 7)));

        ChunkDelta emptyClear = ChunkDelta.versioned(chunkKey, seed);
        ChunkDeltaResult emptyRes = cm.saveDeltaWithResult(emptyClear);
        assertEquals(ChunkDeltaResult.Status.NO_OP_EMPTY, emptyRes.getStatus());
        assertNull(cm.getDelta(chunkKey));
        assertEquals(0, cm.getDeltaCount());

        // 4. Standalone legacy fixture idempotence on ChunkImpl: re-applying same legacy delta must not delete shifted obstacle
        ChunkImpl fixtureChunk = new ChunkImpl(9, 9);
        Obstacle f0 = new Obstacle(DecoType.ROCK, 100f, 100f, true);
        Obstacle f1 = new Obstacle(DecoType.ROCK, 200f, 200f, true);
        Obstacle f2 = new Obstacle(DecoType.ROCK, 300f, 300f, true);
        fixtureChunk.addObstacle(f0);
        fixtureChunk.addObstacle(f1);
        fixtureChunk.addObstacle(f2);
        ChunkDelta legacyFixture = new ChunkDelta(fixtureChunk.getChunkKey());
        legacyFixture.recordObstacleRemoved(0);
        fixtureChunk.applyDelta(legacyFixture);
        assertEquals(2, fixtureChunk.getObstacleCount());
        fixtureChunk.applyDelta(legacyFixture); // Repeat apply!
        assertEquals(2, fixtureChunk.getObstacleCount(),
                "Re-applying same legacy delta on fixture ChunkImpl must be idempotent rather than deleting shifted item");
    }

    @Test
    @DisplayName("Resident immediate updates (collider, render/RT-005 edge, visibility) and eviction -> reload parity")
    void testResidentImmediateEffectEvictionReloadCollisionAndRenderUpdate() {
        long seed = 20261115L;
        ChunkManagerImpl cm = new ChunkManagerImpl(seed, ChunkManager.MIN_CACHE_CAPACITY);
        InfiniteWorld world = new InfiniteWorld(cm);
        TerrainGenerator gen = cm.getTerrainGenerator();

        // Pick a negative seam-spanning landmark (preferring SW pillar in chunk (-2, -9))
        AncientRuinsLandmarkPlanner.LandmarkInstance seamLm = null;
        for (int ring = 0; ring <= 14 && seamLm == null; ring++) {
            for (int lmy = -1 - ring; lmy <= -1 && seamLm == null; lmy++) {
                for (int lmx = -1 - ring; lmx <= -1; lmx++) {
                    AncientRuinsLandmarkPlanner.LandmarkInstance cand =
                            AncientRuinsLandmarkPlanner.evaluateMacrocell(gen, lmx, lmy);
                    if (cand != null && AncientRuinsLandmarkPlanner.spansMultipleChunks(cand)) {
                        seamLm = cand;
                        break;
                    }
                }
            }
        }
        assertNotNull(seamLm);

        AncientRuinsLandmarkPlanner.LandmarkProp targetPillar = seamLm.getProps().stream()
                .filter(p -> "pillar_sw".equals(p.getSlotKey()))
                .findFirst()
                .orElseThrow();
        AncientRuinsLandmarkPlanner.LandmarkProp keepPillar = seamLm.getProps().stream()
                .filter(p -> "pillar_nw".equals(p.getSlotKey()))
                .findFirst()
                .orElseThrow();

        int cx = targetPillar.getOwnerChunkX();
        int cy = targetPillar.getOwnerChunkY();
        long swId = targetPillar.getStableId();
        long nwId = keepPillar.getStableId();

        float pillarWorldX = (float) targetPillar.getGlobalPxX();
        float pillarWorldY = (float) targetPillar.getGlobalPxY();
        float pillarColY = pillarWorldY - 10.0f;

        GameCamera camera = new GameCamera(1280f, 720f);
        camera.setClampingEnabled(false);
        camera.setZoom(GameCamera.DEFAULT_ZOOM);
        camera.setCenter(pillarWorldX, pillarWorldY);
        cm.updateStreaming(new Vector2D(pillarWorldX, pillarWorldY), camera);

        Chunk residentBefore = cm.getChunk(cx, cy);
        int countBefore = residentBefore.getObstacleCount();

        // Verify solid RUINS blocks movement before removal, and render cache warms cleanly
        assertFalse(world.isTraversable(pillarWorldX, pillarColY, 12.0f));
        assertTrue(world.getVisibleObstacles(camera).stream().anyMatch(o -> o.getStableId() == swId));

        // Prepare RT-005 neighbor seam check cleanly on seam (0,0)/(1,0) via InfiniteWorld.recordTileEdit
        Chunk leftSeam = cm.getChunk(0, 0);
        Chunk rightSeam = cm.getChunk(1, 0);
        cm.recordTileEdit(0, 0, 31, 10, TileType.DIRT);
        cm.recordTileEdit(1, 0, 0, 10, TileType.GRASS);
        Autotiler autotiler = world.getAutotiler();
        int beforeMask = autotiler.getGrassOverhangMask(leftSeam, 31, 10, world);
        ChunkDeltaResult seamTileRes = world.recordTileEdit(32, 10, TileType.WATER); // Chunk (1,0) local (0,10)
        assertTrue(seamTileRes.isAccepted());
        assertNotEquals(beforeMask, autotiler.getGrassOverhangMask(leftSeam, 31, 10, world),
                "Tracked recordTileEdit must trigger RT-005 seam border invalidation immediately");

        // Remove SW pillar and convert underlying tile to STONE on landmark chunk via authoritative F.1 API
        int tileGx = Math.floorDiv((int) targetPillar.getGlobalPxX(), (int) TileMap.TILE_SIZE);
        int tileGy = Math.floorDiv((int) targetPillar.getGlobalPxY(), (int) TileMap.TILE_SIZE);
        Obstacle worldTargetObs = world.getVisibleObstacles(camera).stream()
                .filter(o -> o.getStableId() == swId)
                .findFirst()
                .orElseThrow();
        assertTrue(world.recordObstacleRemoval(worldTargetObs).isAccepted());
        assertTrue(world.recordTileEdit(tileGx, tileGy, TileType.STONE).isAccepted());

        // Immediate resident verification (NOT waiting for eviction)
        assertEquals(countBefore - 1, residentBefore.getObstacleCount());
        assertTrue(world.isTraversable(pillarWorldX, pillarColY, 12.0f),
                "Collider must clear immediately after obstacle removal on resident chunk");
        assertFalse(world.getVisibleObstacles(camera).stream().anyMatch(o -> o.getStableId() == swId),
                "Visible obstacle list must drop removed pillar immediately");
        assertTrue(world.getVisibleObstacles(camera).stream().anyMatch(o -> o.getStableId() == nwId),
                "Neighbor pillar must remain visible");
        assertEquals(TileType.STONE, world.getTile(tileGx, tileGy));

        // Force true LRU eviction past MIN_CACHE_CAPACITY (32)
        for (int step = 1; step <= 8 && cm.peekLoadedChunk(cx, cy) != null; step++) {
            float farX = 40_000.0f + step * 8_192.0f;
            float farY = 40_000.0f;
            camera.setCenter(farX, farY);
            cm.updateStreaming(new Vector2D(farX, farY), camera);
        }
        assertNull(cm.peekLoadedChunk(cx, cy), "Landmark chunk must be genuinely evicted before reload test");

        // Reload and verify fresh Chunk instance preserves exact tile, removed ID, collider, and neighbor
        camera.setCenter(pillarWorldX, pillarWorldY);
        cm.updateStreaming(new Vector2D(pillarWorldX, pillarWorldY), camera);
        Chunk reloaded = cm.getChunk(cx, cy);
        assertNotSame(residentBefore, reloaded, "Reload after eviction must instantiate a fresh Chunk");
        assertEquals(countBefore - 1, reloaded.getObstacleCount());
        assertNull(reloaded.getObstacleByStableId(swId));
        assertNotNull(reloaded.getObstacleByStableId(nwId));
        assertEquals(TileType.STONE, world.getTile(tileGx, tileGy));
        assertTrue(world.isTraversable(pillarWorldX, pillarColY, 12.0f));
        assertFalse(world.getVisibleObstacles(camera).stream().anyMatch(o -> o.getStableId() == swId));
        assertTrue(world.getVisibleObstacles(camera).stream().anyMatch(o -> o.getStableId() == nwId));

        // Verify simulated player steps freely through the former pillar collider after reload
        Player player = new Player(new Vector2D(pillarWorldX, pillarWorldY + 42.0f));
        Vector2D resolved = world.resolveCollision(player.getPosition(), new Vector2D(pillarWorldX, pillarColY), 12.0f);
        assertEquals(pillarWorldX, resolved.x, 1e-2f);
        assertEquals(pillarColY, resolved.y, 1e-2f);
    }

    @Test
    @DisplayName("Wrong seed/chunk/version/schema rejection and legacy index quarantine / adapter policies")
    void testMismatchAndQuarantinePoliciesWithoutCorruptingChunk() {
        long seed = 20261115L;
        ChunkManagerImpl cm = new ChunkManagerImpl(seed, ChunkManager.MIN_CACHE_CAPACITY);
        TerrainGenerator gen = cm.getTerrainGenerator();

        // Find one chunk WITH landmark divergence and one WITHOUT
        AncientRuinsLandmarkPlanner.LandmarkInstance lm = AncientRuinsLandmarkPlanner.findNearestLandmark(gen, 0, 0, 12);
        assertNotNull(lm);
        AncientRuinsLandmarkPlanner.LandmarkProp prop = lm.getProps().get(0);
        int lmCx = prop.getOwnerChunkX();
        int lmCy = prop.getOwnerChunkY();
        long lmKey = ChunkKey.of(lmCx, lmCy);
        assertTrue(gen.hasLandmarkLayoutDivergence(lmCx, lmCy));

        int cleanCx = 0;
        int cleanCy = 0;
        for (int c = 20; c < 40; c++) {
            if (!gen.hasLandmarkLayoutDivergence(c, c) && !gen.generateDecorations(c, c).isEmpty()) {
                cleanCx = c;
                cleanCy = c;
                break;
            }
        }
        assertFalse(gen.hasLandmarkLayoutDivergence(cleanCx, cleanCy));
        long cleanKey = ChunkKey.of(cleanCx, cleanCy);

        Chunk lmChunk = cm.getChunk(lmCx, lmCy);
        int lmInitCount = lmChunk.getObstacleCount();

        // 1. Wrong seed
        ChunkDelta wrongSeed = ChunkDelta.versioned(lmKey, seed + 999L);
        wrongSeed.recordObstacleRemovedById(prop.getStableId());
        ChunkDeltaResult wrongSeedRes = cm.saveDeltaWithResult(wrongSeed);
        assertEquals(ChunkDeltaResult.Status.REJECTED_SEED_MISMATCH, wrongSeedRes.getStatus());
        assertEquals(ChunkDeltaResult.Status.REJECTED_SEED_MISMATCH, lmChunk.applyDeltaWithResult(wrongSeed).getStatus());
        assertEquals(lmInitCount, lmChunk.getObstacleCount());
        assertEquals(0, cm.getDeltaCount());

        // 2. Wrong chunkKey
        ChunkDelta wrongChunk = ChunkDelta.versioned(ChunkKey.of(99, 99), seed);
        wrongChunk.recordTileChange(1, 1, (byte) TileType.STONE.getId());
        assertEquals(ChunkDeltaResult.Status.REJECTED_CHUNK_MISMATCH, lmChunk.applyDeltaWithResult(wrongChunk).getStatus());

        // 3. Wrong generationVersion / templateVersion / unsupported schemaVersion
        ChunkDelta wrongGen = ChunkDelta.versioned(lmKey, seed, TerrainGenerator.GENERATION_VERSION + 1,
                AncientRuinsLandmarkPlanner.TEMPLATE_VERSION);
        wrongGen.recordTileChange(2, 2, (byte) TileType.WATER.getId());
        assertEquals(ChunkDeltaResult.Status.REJECTED_GENERATION_MISMATCH, cm.saveDeltaWithResult(wrongGen).getStatus());

        ChunkDelta wrongTpl = ChunkDelta.versioned(lmKey, seed, TerrainGenerator.GENERATION_VERSION,
                AncientRuinsLandmarkPlanner.TEMPLATE_VERSION + 1);
        wrongTpl.recordTileChange(2, 2, (byte) TileType.WATER.getId());
        assertEquals(ChunkDeltaResult.Status.REJECTED_TEMPLATE_MISMATCH, cm.saveDeltaWithResult(wrongTpl).getStatus());

        ChunkDelta futureSchema = ChunkDelta.withSchemaVersion(99, lmKey, seed, 1, 1);
        futureSchema.recordTileChange(2, 2, (byte) TileType.WATER.getId());
        assertEquals(ChunkDeltaResult.Status.REJECTED_UNSUPPORTED_SCHEMA, cm.saveDeltaWithResult(futureSchema).getStatus());
        assertEquals(lmInitCount, lmChunk.getObstacleCount());

        // Versioned delta forbids legacy index removal
        ChunkDelta v2 = ChunkDelta.versioned(lmKey, seed);
        assertThrows(UnsupportedOperationException.class, () -> v2.recordObstacleRemoved(0));

        // 4. Unspecified legacy index delta quarantined without modifying state
        ChunkDelta unspecifiedLegacy = new ChunkDelta(lmKey);
        unspecifiedLegacy.recordObstacleRemoved(0);
        ChunkDeltaResult unspecRes = cm.saveDeltaWithResult(unspecifiedLegacy);
        assertEquals(ChunkDeltaResult.Status.QUARANTINED_UNKNOWN_LEGACY, unspecRes.getStatus());
        assertEquals(lmInitCount, lmChunk.getObstacleCount());
        assertTrue(cm.getQuarantinedDeltas().containsKey(lmKey));
        assertNull(cm.getDelta(lmKey));

        // 5. Explicit legacy UNKNOWN_VERSION (0) is quarantined; pre-landmark (gen=1) on landmark chunk quarantined; non-landmark (gen=1) adapted
        ChunkDelta unknownGenPreLm = ChunkDelta.legacyPreLandmark(cleanKey, seed, ChunkDelta.UNKNOWN_VERSION);
        unknownGenPreLm.recordObstacleRemoved(0);
        ChunkDeltaResult unknownGenRes = cm.saveDeltaWithResult(unknownGenPreLm);
        assertEquals(ChunkDeltaResult.Status.QUARANTINED_UNKNOWN_LEGACY, unknownGenRes.getStatus());
        assertEquals(0, cm.getDeltaCount());
        assertTrue(cm.getQuarantinedDeltas().containsKey(cleanKey));

        ChunkDelta preLmOnLandmark = ChunkDelta.legacyPreLandmark(lmKey, seed, TerrainGenerator.GENERATION_VERSION);
        preLmOnLandmark.recordObstacleRemoved(0);
        ChunkDeltaResult incompatRes = cm.saveDeltaWithResult(preLmOnLandmark);
        assertEquals(ChunkDeltaResult.Status.QUARANTINED_INCOMPATIBLE_LEGACY, incompatRes.getStatus());
        assertEquals(lmInitCount, lmChunk.getObstacleCount());

        Chunk cleanChunk = cm.getChunk(cleanCx, cleanCy);
        int cleanInitCount = cleanChunk.getObstacleCount();
        long expectedRemovedId = cleanChunk.getObstacle(0).getStableId();
        ChunkDelta preLmClean = ChunkDelta.legacyPreLandmark(cleanKey, seed, TerrainGenerator.GENERATION_VERSION);
        preLmClean.recordObstacleRemoved(0);
        ChunkDeltaResult adaptRes = cm.saveDeltaWithResult(preLmClean);
        assertEquals(ChunkDeltaResult.Status.APPLIED_LEGACY_ADAPTED, adaptRes.getStatus());
        assertEquals(cleanInitCount - 1, cleanChunk.getObstacleCount());
        assertNull(cleanChunk.getObstacleByStableId(expectedRemovedId));
        ChunkDelta storedAdapted = cm.getDelta(cleanKey);
        assertNotNull(storedAdapted);
        assertEquals(ChunkDelta.CURRENT_SCHEMA_VERSION, storedAdapted.getSchemaVersion(),
                "Proven legacy adapter must persist safe F.1 stable-ID tombstones");
        assertTrue(storedAdapted.isObstacleIdRemoved(expectedRemovedId));
        assertFalse(storedAdapted.hasLegacyIndexRemovals());
    }

    @Test
    @DisplayName("RT-007: Replace & empty replace immediately match fresh baseline+snapshot across tiles, colliders, payloads & RT-005 seams")
    void testReplaceAndEmptyReplaceRestoreResidentBaselineParityImmediately() {
        long seed = 20261115L;
        ChunkManagerImpl cm = new ChunkManagerImpl(seed, ChunkManager.MIN_CACHE_CAPACITY);
        InfiniteWorld world = new InfiniteWorld(cm);
        Autotiler tiler = world.getAutotiler();

        // Use chunk (-2, -9) covering SW pillar collider and seam tile at (0, 10) adjacent to chunk (-3, -9)
        int cx = -2;
        int cy = -9;
        long key = ChunkKey.of(cx, cy);
        ChunkImpl resident = (ChunkImpl) cm.getChunk(cx, cy);
        ChunkImpl neighborWest = (ChunkImpl) cm.getChunk(-3, -9);

        // Snapshot untouched baseline values independently (no shared mutable view reuse)
        TileType base55 = resident.getLocalTile(5, 5);
        TileType edit55 = (base55 == TileType.STONE) ? TileType.DIRT : TileType.STONE;
        TileType base78 = resident.getLocalTile(7, 8);
        TileType edit78 = (base78 == TileType.DIRT) ? TileType.SAND : TileType.DIRT;
        TileType baseSeam010 = resident.getLocalTile(0, 10);
        Obstacle firstPillar = resident.getObstacles().stream()
                .filter(o -> o.getType() == DecoType.RUINS)
                .findFirst()
                .orElseThrow();
        long pillarId = firstPillar.getStableId();
        float pillarColX = firstPillar.getPosition().x + cx * Chunk.CHUNK_SIZE_PX;
        float pillarColY = firstPillar.getPosition().y + cy * Chunk.CHUNK_SIZE_PX + firstPillar.getType().getCollisionOffset().y;
        int initObsCount = resident.getObstacleCount();
        List<Long> baselineIds = resident.getObstacles().stream().map(Obstacle::getStableId).toList();

        // Warm neighbor seam cache, visible chunks, obstacle views, and floor decal cache
        GameCamera camera = new GameCamera(1280f, 720f);
        camera.setClampingEnabled(false);
        camera.setZoom(GameCamera.DEFAULT_ZOOM);
        camera.setCenter(pillarColX, pillarColY);
        cm.updateStreaming(new Vector2D(pillarColX, pillarColY), camera);
        assertFalse(world.isTraversable(pillarColX, pillarColY, 12.0f));

        // 1. Apply Delta A: tile(5,5), seam tile(0,10)=WATER, remove RUINS pillar, add pickup & entity payload
        ChunkDelta deltaA = ChunkDelta.versioned(key, seed);
        deltaA.recordTileChange(5, 5, (byte) edit55.getId());
        deltaA.recordTileChange(0, 10, (byte) TileType.WATER.getId());
        deltaA.recordObstacleRemovedById(pillarId);
        deltaA.replacePersistentPickups(List.of(new ChunkDelta.SavedPickup(64f, 64f, "EXP_GEM", 25)));
        deltaA.replacePersistentEntities(List.of(new ChunkDelta.SavedEntityState("E1", 96f, 96f, 80f, "ACTIVE")));
        assertEquals(ChunkDeltaResult.Status.APPLIED, cm.saveDeltaWithResult(deltaA).getStatus());

        assertEquals(edit55, resident.getLocalTile(5, 5));
        assertTrue(world.isTraversable(pillarColX, pillarColY, 12.0f));
        assertNull(resident.getObstacleByStableId(pillarId));
        assertEquals(1, resident.getPersistentPickups().size());
        assertEquals(1, resident.getPersistentEntities().size());
        neighborWest.setLocalTile(31, 10, TileType.DIRT);
        neighborWest.prepareRenderCache(tiler, world);
        resident.prepareRenderCache(tiler, world);
        assertTrue(neighborWest.isRenderCacheReady());

        // 2. Replace with Delta B (omits tile(5,5), seam tile(0,10), pillar removal, pickups, and entities; edits only tile(7,8))
        ChunkDelta deltaB = ChunkDelta.versioned(key, seed);
        deltaB.recordTileChange(7, 8, (byte) edit78.getId());
        assertEquals(ChunkDeltaResult.Status.APPLIED, cm.saveDeltaWithResult(deltaB).getStatus());

        // Immediately verify live resident chunk equals fresh baseline + B (no wait for eviction!)
        assertEquals(base55, resident.getLocalTile(5, 5), "Omitted tile(5,5) must revert immediately on replace");
        assertEquals(baseSeam010, resident.getLocalTile(0, 10), "Omitted seam tile(0,10) must revert immediately");
        assertEquals(edit78, resident.getLocalTile(7, 8), "Replacement tile(7,8) must apply immediately");
        assertNotNull(resident.getObstacleByStableId(pillarId), "Omitted removed pillar must return immediately");
        assertEquals(initObsCount, resident.getObstacleCount());
        assertEquals(baselineIds, resident.getObstacles().stream().map(Obstacle::getStableId).toList());
        assertFalse(world.isTraversable(pillarColX, pillarColY, 12.0f), "Restored pillar must immediately re-block collision");
        assertTrue(world.getVisibleObstacles(camera).stream().anyMatch(o -> o.getStableId() == pillarId));
        assertTrue(resident.getPersistentPickups().isEmpty(), "Omitted pickup snapshot must revert to empty baseline");
        assertTrue(resident.getPersistentEntities().isEmpty(), "Omitted entity snapshot must revert to empty baseline");
        assertFalse(neighborWest.isRenderCacheReady(), "Reverting border tile via replace must invalidate RT-005 neighbor cache");
        assertFalse(resident.isRenderCacheReady(), "Restored resident chunk must mark own render cache dirty");

        // Compare live parity against evicted & reloaded fresh generate + Delta B
        cm.clear();
        ChunkImpl reloadedB = (ChunkImpl) cm.getChunk(cx, cy);
        assertNotSame(resident, reloadedB);
        assertEquals(reloadedB.getLocalTile(5, 5), resident.getLocalTile(5, 5));
        assertEquals(reloadedB.getLocalTile(7, 8), resident.getLocalTile(7, 8));
        assertEquals(reloadedB.getObstacles(), resident.getObstacles());

        // 3. Empty merge is no-op (keeps Delta B!); empty replace restores pure procedural baseline immediately
        assertEquals(ChunkDeltaResult.Status.NO_OP_EMPTY, cm.mergeDelta(ChunkDelta.versioned(key, seed)).getStatus());
        assertEquals(edit78, reloadedB.getLocalTile(7, 8), "Empty merge must remain no-op");
        assertEquals(1, cm.getDeltaCount());

        ChunkDeltaResult emptyReplaceRes = cm.saveDeltaWithResult(ChunkDelta.versioned(key, seed));
        assertEquals(ChunkDeltaResult.Status.NO_OP_EMPTY, emptyReplaceRes.getStatus());
        assertEquals(base78, reloadedB.getLocalTile(7, 8), "Empty replace must immediately restore tile(7,8) to baseline");
        assertNull(cm.getDelta(key), "Empty replace must clear stored delta");
        assertEquals(0, cm.getDeltaCount());
        cm.updateStreaming(new Vector2D(pillarColX, pillarColY), camera);
        assertFalse(world.getVisibleFloorDecals(camera).isEmpty(), "RT-006 landmark floor cache must remain functional");
        assertTrue(world.getFloorDecalCacheSize() > 0 && world.getFloorDecalCacheSize() <= ChunkManager.MIN_CACHE_CAPACITY);
    }

    @Test
    @DisplayName("RT-008: Strict pre-validation for all legacy/V2 payloads, schema enforcement & atomic publication")
    void testPreValidationAcrossAllPayloadsAndAtomicPublishRejection() {
        long seed = 20261115L;
        int cx = -3;
        int cy = -3;
        long key = ChunkKey.of(cx, cy);

        // Fresh store atomic rejection tests for wrong seed/gen across ALL payload categories (tile, pickup, entity)
        for (int payloadKind = 0; payloadKind < 3; payloadKind++) {
            ChunkManagerImpl fresh = new ChunkManagerImpl(seed, ChunkManager.MIN_CACHE_CAPACITY);
            ChunkImpl resident = (ChunkImpl) fresh.getChunk(cx, cy);
            TileType baseTile = resident.getLocalTile(5, 5);
            TileType altTile = (baseTile == TileType.STONE) ? TileType.DIRT : TileType.STONE;

            ChunkDelta badLegacy = ChunkDelta.legacyPreLandmark(key, 999L, 42);
            if (payloadKind == 0) {
                badLegacy.recordTileChange(5, 5, (byte) altTile.getId());
            } else if (payloadKind == 1) {
                badLegacy.addPersistentPickup(new ChunkDelta.SavedPickup(32f, 32f, "EXP_GEM", 5));
            } else {
                badLegacy.addPersistentEntity(new ChunkDelta.SavedEntityState("ORC", 64f, 64f, 100f, "IDLE"));
            }

            ChunkDeltaResult saveRes = fresh.saveDeltaWithResult(badLegacy);
            assertEquals(ChunkDeltaResult.Status.REJECTED_SEED_MISMATCH, saveRes.getStatus());
            assertNull(fresh.getDelta(key), "Rejected save must not poison deltaStore");
            assertEquals(0, fresh.getDeltaCount());
            assertEquals(baseTile, resident.getLocalTile(5, 5));
            assertTrue(resident.getPersistentPickups().isEmpty());
            assertTrue(resident.getPersistentEntities().isEmpty());

            ChunkDeltaResult mergeRes = fresh.mergeDelta(badLegacy);
            assertEquals(ChunkDeltaResult.Status.REJECTED_SEED_MISMATCH, mergeRes.getStatus());
            assertNull(fresh.getDelta(key), "Rejected merge must not poison deltaStore");
            assertEquals(0, fresh.getDeltaCount());
        }

        // Existing V2 store must NOT mask incoming wrong-world / wrong-gen legacy payloads or lose original metadata
        ChunkManagerImpl cm = new ChunkManagerImpl(seed, ChunkManager.MIN_CACHE_CAPACITY);
        assertFalse(cm.getTerrainGenerator().hasLandmarkLayoutDivergence(cx, cy));
        ChunkImpl chunk = (ChunkImpl) cm.getChunk(cx, cy);
        TileType beforeTile = chunk.getLocalTile(5, 5);
        TileType editTile = (beforeTile == TileType.STONE) ? TileType.DIRT : TileType.STONE;
        assertTrue(cm.recordTileEdit(cx, cy, 1, 1, TileType.STONE).isAccepted());

        ChunkDelta wrongSeedV1 = ChunkDelta.legacyPreLandmark(key, 999L, 42);
        wrongSeedV1.recordTileChange(5, 5, (byte) editTile.getId());
        assertEquals(ChunkDeltaResult.Status.REJECTED_SEED_MISMATCH, cm.mergeDelta(wrongSeedV1).getStatus());
        assertEquals(beforeTile, chunk.getLocalTile(5, 5));
        assertEquals(seed, cm.getDelta(key).getWorldSeed());

        ChunkDelta wrongGenV1 = ChunkDelta.legacyPreLandmark(key, seed, 42);
        wrongGenV1.recordTileChange(5, 5, (byte) editTile.getId());
        assertEquals(ChunkDeltaResult.Status.REJECTED_GENERATION_MISMATCH, cm.mergeDelta(wrongGenV1).getStatus());
        assertEquals(beforeTile, chunk.getLocalTile(5, 5));

        // V1 delta must reject V2 stable-ID tombstones at mutation time cleanly
        long obsId = chunk.getObstacle(0).getStableId();
        ChunkDelta legacyV1 = new ChunkDelta(key);
        assertThrows(UnsupportedOperationException.class, () -> legacyV1.recordObstacleRemovedById(obsId));

        // Out-of-range legacy index (even mixed with a valid tile edit!) must quarantine entire snapshot & mutate ZERO tiles
        int beforeQuarantineCount = cm.getQuarantinedDeltas().size();
        ChunkDelta outOfRangeMixed = ChunkDelta.legacyPreLandmark(key, seed, TerrainGenerator.GENERATION_VERSION);
        outOfRangeMixed.recordTileChange(5, 5, (byte) editTile.getId());
        outOfRangeMixed.recordObstacleRemoved(chunk.getObstacleCount() + 100);
        ChunkDeltaResult outRes = cm.saveDeltaWithResult(outOfRangeMixed);
        assertEquals(ChunkDeltaResult.Status.QUARANTINED_INCOMPATIBLE_LEGACY, outRes.getStatus());
        assertEquals(beforeTile, chunk.getLocalTile(5, 5), "Rejected mixed payload must not partially mutate tiles");
        assertEquals(beforeQuarantineCount + 1, cm.getQuarantinedDeltas().size());
        assertEquals(1, cm.getQuarantinedDeltas().get(key).copyLegacyRemovedObstacleIndices().cardinality());
        assertEquals(TileType.STONE, chunk.getLocalTile(1, 1), "Existing valid stored delta must remain intact");
        assertNull(cm.getDelta(key).getTileModifications().get((short) (5 * 32 + 5)));

        // Valid mixed-payload legacy adaptation (in-range index + tile + pickup) on proven non-landmark chunk succeeds
        long cleanKey = ChunkKey.of(-4, -4);
        assertFalse(cm.getTerrainGenerator().hasLandmarkLayoutDivergence(-4, -4));
        ChunkImpl cleanChunk = (ChunkImpl) cm.getChunk(-4, -4);
        long cleanObsId = cleanChunk.getObstacle(0).getStableId();
        ChunkDelta validMixed = ChunkDelta.legacyPreLandmark(cleanKey, seed, TerrainGenerator.GENERATION_VERSION);
        validMixed.recordTileChange(2, 2, (byte) TileType.DIRT.getId());
        validMixed.recordObstacleRemoved(0);
        validMixed.addPersistentPickup(new ChunkDelta.SavedPickup(40f, 40f, "EXP_GEM", 15));
        assertEquals(ChunkDeltaResult.Status.APPLIED_LEGACY_ADAPTED, cm.saveDeltaWithResult(validMixed).getStatus());
        assertEquals(TileType.DIRT, cleanChunk.getLocalTile(2, 2));
        assertNull(cleanChunk.getObstacleByStableId(cleanObsId));
        assertEquals(1, cleanChunk.getPersistentPickups().size());
        cm.clear();
        ChunkImpl reloadedClean = (ChunkImpl) cm.getChunk(-4, -4);
        assertEquals(TileType.DIRT, reloadedClean.getLocalTile(2, 2));
        assertNull(reloadedClean.getObstacleByStableId(cleanObsId));
        assertEquals(1, reloadedClean.getPersistentPickups().size());
    }

    @Test
    @DisplayName("Only edited chunks store deltas, clearCache keeps deltas, resetSession clears them & debug scenario verifies end-to-end")
    void testTransientClearCachePreservesDeltasVsResetSessionAndDebugScenario() {
        long seed = 20261115L;
        ChunkManagerImpl cm = new ChunkManagerImpl(seed, ChunkManager.MIN_CACHE_CAPACITY);
        InfiniteWorld world = new InfiniteWorld(cm);

        // Explore 80 unedited chunks: deltaCount must stay 0
        for (int i = 0; i < 80; i++) {
            cm.getChunk(i, 10);
        }
        assertEquals(0, cm.getDeltaCount(), "Unedited streamed chunks must not create deltas");

        // Record edit in (0, 0), clear resident/render cache -> chunk reloads with delta intact
        assertTrue(world.recordTileEdit(4, 5, TileType.STONE).isAccepted());
        assertEquals(1, cm.getDeltaCount());
        cm.clear();
        world.clearCache();
        assertEquals(1, cm.getDeltaCount(), "Transient clear()/clearCache() must preserve session deltas");
        assertEquals(TileType.STONE, world.getTile(4, 5), "Reload after transient cache clear must apply persisted delta");

        // Explicit session reset wipes deltas and quarantined entries
        ChunkDelta badLegacy = new ChunkDelta(ChunkKey.of(1, 1));
        badLegacy.recordObstacleRemoved(0);
        cm.saveDeltaWithResult(badLegacy);
        assertEquals(1, cm.getQuarantinedDeltas().size());

        cm.resetSession();
        world.clearCache();
        assertEquals(0, cm.getDeltaCount(), "resetSession must clear all session deltas");
        assertTrue(cm.getQuarantinedDeltas().isEmpty(), "resetSession must clear quarantined entries");

        // End-to-end verification of opt-in debug-chunk-delta scenario
        EngineConfig cfg = EngineConfig.fromArgs(new String[]{"--mode", "infinite", "--seed", "20261115", "--scenario", "debug-chunk-delta"});
        GameSession session = GameSession.createInfiniteSession(null, cfg.getSeed(), false);
        SpellStormGame.applyConfiguredScenarios(session, cfg);
        ChunkManager sessionCm = session.getInfiniteWorld().getChunkManager();
        long ox = sessionCm.getOriginShiftX();
        long oy = sessionCm.getOriginShiftY();
        assertEquals(1, sessionCm.getDeltaCount(), "debug-chunk-delta should persist 1 edited chunk");
        assertNotNull(sessionCm.getDelta(ChunkKey.of(-2, -9)));
        assertTrue(session.getWorldGrid().isTraversable(-1048.0f - ox, -8512.0f - oy, 12.0f),
                "Cleared SW pillar gap must be traversable after forced eviction and reload");
        assertFalse(session.getWorldGrid().isTraversable(-1048.0f - ox, -8632.0f - oy, 12.0f),
                "Adjacent NW RUINS pillar in same chunk must remain solid");
        assertEquals(TileType.STONE, session.getWorldGrid().getTile(-33, -266));

        // Bounded RT-006 floor decal cache remains intact & TileMapAdapter stays untouched
        TileMapAdapter bounded = new TileMapAdapter(new TileMap(seed));
        assertTrue(bounded.isBounded());
    }
}
