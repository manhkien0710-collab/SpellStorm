package com.spellstorm.world;

import com.spellstorm.HeadlessTestRunner;
import com.spellstorm.assets.BiomeArtRegistry;
import com.spellstorm.entities.BossEnemy;
import com.spellstorm.math.Vector2D;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("SS-060: Versioned WorldGen (v1/v2), Golden V1 Parity & Save Compatibility Tests")
public class VersionedWorldGenAndSaveCompatTest {

    private static final String GOLDEN_INVENTORY_RESOURCE = "/v1_golden_inventory.txt";
    private static final String GOLDEN_SAVE_RESOURCE = "/v1_golden_world_save_seed42.json";
    private static final String GOLDEN_INVENTORY_SHA256 =
            "71c58d9e814afc529644bd234edea4f5a0408786b9a3be347e595b521e16a125";
    private static final Path BASELINE_JAR_FILE = Path.of(
            "build", "review-candidates", "SpellStorm-spawner-safety-followup-f5fcc1bda42c.jar");

    private static final long[] GOLDEN_SEEDS = {42L, 20261115L, -777L};
    private static final String GOLDEN_SAVE_SHA256 =
            "a087d250ac3e662a5ff75515411f5274d0ed936840a8f59e19c02f8970996755";

    private record GoldenSeedExpectation(
            long seed, String tilesSha256, String biomesSha256, int obsCount, int lmVisits) {
    }

    @BeforeAll
    static void initHeadless() {
        HeadlessTestRunner.init();
    }

    private static String sha256Hex(byte[] bytes) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
        return toHex(digest);
    }

    private static String toHex(byte[] digest) {
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            sb.append(String.format("%02x", b & 0xFF));
        }
        return sb.toString();
    }

    private static byte[] readRequiredResourceBytes(String resourcePath) throws Exception {
        try (InputStream is = VersionedWorldGenAndSaveCompatTest.class.getResourceAsStream(resourcePath)) {
            assertNotNull(is, "Missing test classpath fixture resource: " + resourcePath);
            return is.readAllBytes();
        }
    }

    private static Map<Long, GoldenSeedExpectation> parseGoldenInventory() throws Exception {
        byte[] invBytes = readRequiredResourceBytes(GOLDEN_INVENTORY_RESOURCE);
        assertEquals(GOLDEN_INVENTORY_SHA256, sha256Hex(invBytes),
                "v1_golden_inventory.txt SHA-256 mismatch");
        List<String> lines = Arrays.asList(new String(invBytes, StandardCharsets.UTF_8).split("\\R"));
        Map<Long, GoldenSeedExpectation> result = new HashMap<>();
        Pattern p = Pattern.compile(
                "seed=(-?\\d+)\\s+chunks=\\[-2\\.\\.2\\]\\s+tilesSha256=([0-9a-f]{64})\\s+"
                        + "biomesSha256=([0-9a-f]{64})\\s+obsCount=(\\d+)\\s+obsSha256=([0-9a-f]{64})\\s+"
                        + "lmVisits=(\\d+)\\s+lmSha256=([0-9a-f]{64})");
        for (String line : lines) {
            Matcher m = p.matcher(line);
            if (m.find()) {
                long seed = Long.parseLong(m.group(1));
                result.put(seed, new GoldenSeedExpectation(
                        seed,
                        m.group(2),
                        m.group(3),
                        Integer.parseInt(m.group(4)),
                        Integer.parseInt(m.group(6))));
            }
        }
        assertEquals(3, result.size(), "Expected 3 seed lines in v1_golden_inventory.txt");
        return result;
    }

    private static int[] findSeamMotifAnchor(TerrainGenerator gen) {
        for (int my = -120; my <= 120; my++) {
            int gy = my * 3;
            if (Math.floorMod(gy, Chunk.CHUNK_TILES) > 29) {
                continue;
            }
            for (int gx : new int[]{-33, 30, 63, -66}) {
                if (BiomeTerrainAppearance.selectEligibleMotifFrame(gen, null, null, gen.getBiome(gx, gy), gx, gy) >= 0) {
                    return new int[]{gx, gy};
                }
            }
        }
        return null;
    }

    // =========================================================================
    // 1. V1 Bit-Exactness Against Baseline Golden Inventory & Jar
    // =========================================================================

    @Test
    @DisplayName("1. TerrainGenerator(seed, 1) and (seed) are bit-exact with v1_golden_inventory across seeds 42, 20261115, -777")
    void testV1BitExactAgainstGoldenInventoryAndBaseline() throws Exception {
        Map<Long, GoldenSeedExpectation> expectations = parseGoldenInventory();

        for (long seed : GOLDEN_SEEDS) {
            GoldenSeedExpectation exp = expectations.get(seed);
            assertNotNull(exp);

            TerrainGenerator genExplicit = new TerrainGenerator(seed, TerrainGenerator.LEGACY_GENERATION_VERSION_1);
            TerrainGenerator genDefault = new TerrainGenerator(seed);
            assertEquals(1, genExplicit.getGenerationVersion());
            assertEquals(1, genDefault.getGenerationVersion());
            assertEquals(TerrainGenerator.TRAIL_HALF_WIDTH, genExplicit.getTrailHalfWidth());
            assertEquals(TerrainGenerator.HIGHWAY_HALF_WIDTH, genExplicit.getHighwayHalfWidth());

            MessageDigest mdTiles = MessageDigest.getInstance("SHA-256");
            MessageDigest mdBiomes = MessageDigest.getInstance("SHA-256");
            int obsCount = 0;
            int lmVisits = 0;

            for (int cy = -2; cy <= 2; cy++) {
                for (int cx = -2; cx <= 2; cx++) {
                    ChunkImpl c1 = new ChunkImpl(cx, cy);
                    ChunkImpl cDefault = new ChunkImpl(cx, cy);
                    genExplicit.generateChunk(cx, cy, c1);
                    genDefault.generateChunk(cx, cy, cDefault);

                    assertEquals(1, c1.getProceduralGenerationVersion());
                    assertArrayEquals(c1.getTileData(), cDefault.getTileData());
                    assertEquals(c1.getObstacleCount(), cDefault.getObstacleCount());
                    for (int i = 0; i < c1.getObstacleCount(); i++) {
                        Obstacle o1 = c1.getObstacle(i);
                        Obstacle od = cDefault.getObstacle(i);
                        assertEquals(o1.getStableId(), od.getStableId());
                        assertEquals(o1.getType(), od.getType());
                        assertEquals(o1.getPosition().x, od.getPosition().x);
                        assertEquals(o1.getPosition().y, od.getPosition().y);
                        assertEquals(o1.isSolid(), od.isSolid());
                    }

                    mdTiles.update(ByteBuffer.allocate(8).putInt(cx).putInt(cy).array());
                    mdTiles.update(c1.getTileData());
                    for (int ly = 0; ly < Chunk.CHUNK_TILES; ly++) {
                        for (int lx = 0; lx < Chunk.CHUNK_TILES; lx++) {
                            int gx = cx * Chunk.CHUNK_TILES + lx;
                            int gy = cy * Chunk.CHUNK_TILES + ly;
                            mdBiomes.update((byte) genExplicit.getBiome(gx, gy).ordinal());
                        }
                    }
                    obsCount += c1.getObstacleCount();
                    lmVisits += AncientRuinsLandmarkPlanner.getLandmarksForChunk(genExplicit, cx, cy).size();
                }
            }

            assertEquals(exp.tilesSha256(), toHex(mdTiles.digest()), "tilesSha256 mismatch for seed=" + seed);
            assertEquals(exp.biomesSha256(), toHex(mdBiomes.digest()), "biomesSha256 mismatch for seed=" + seed);
            assertEquals(exp.obsCount(), obsCount, "obsCount mismatch for seed=" + seed);
            assertEquals(exp.lmVisits(), lmVisits, "lmVisits mismatch for seed=" + seed);
        }

        // Verify exact known golden IDs & coords for seed=42
        TerrainGenerator gen42 = new TerrainGenerator(42L, 1);
        ChunkImpl swChunk = new ChunkImpl(0, -1);
        gen42.generateChunk(0, -1, swChunk);
        Obstacle swPillar = swChunk.getObstacleByStableId(0x75463071FD7AA274L);
        assertNotNull(swPillar, "Golden swPillar 0x75463071FD7AA274 must exist in (0,-1)");
        assertEquals(872.0f, swPillar.getPosition().x, 1e-4f);
        assertEquals(-566.0f + 1024.0f, swPillar.getPosition().y, 1e-4f);

        ChunkImpl originChunk = new ChunkImpl(0, 0);
        gen42.generateChunk(0, 0, originChunk);
        assertNotNull(originChunk.getObstacleByStableId(0xE13AE8F10B9D993AL),
                "Golden natVictim 0xE13AE8F10B9D993A must exist in (0,0)");

        // If baseline candidate JAR is present, cross-check every obstacle and landmark prop 1:1
        if (Files.isRegularFile(BASELINE_JAR_FILE)) {
            File jar = BASELINE_JAR_FILE.toFile();
            try (URLClassLoader baseCl = new URLClassLoader(
                    new URL[]{jar.toURI().toURL()}, ClassLoader.getPlatformClassLoader())) {
                Class<?> baseGenCls = baseCl.loadClass("com.spellstorm.world.TerrainGenerator");
                Class<?> baseChunkCls = baseCl.loadClass("com.spellstorm.world.ChunkImpl");
                Class<?> baseObsCls = baseCl.loadClass("com.spellstorm.world.Obstacle");
                Class<?> baseVecCls = baseCl.loadClass("com.spellstorm.math.Vector2D");
                Class<?> basePlannerCls = baseCl.loadClass("com.spellstorm.world.AncientRuinsLandmarkPlanner");

                for (long seed : GOLDEN_SEEDS) {
                    Object baseGen = baseGenCls.getConstructor(long.class).newInstance(seed);
                    TerrainGenerator newGen = new TerrainGenerator(seed, 1);
                    for (int cy = -2; cy <= 2; cy++) {
                        for (int cx = -2; cx <= 2; cx++) {
                            Object baseChunk = baseChunkCls.getConstructor(int.class, int.class).newInstance(cx, cy);
                            baseGenCls.getMethod("generateChunk", int.class, int.class,
                                    baseCl.loadClass("com.spellstorm.world.Chunk")).invoke(baseGen, cx, cy, baseChunk);
                            ChunkImpl newChunk = new ChunkImpl(cx, cy);
                            newGen.generateChunk(cx, cy, newChunk);

                            List<?> baseObs = (List<?>) baseChunkCls.getMethod("getObstacles").invoke(baseChunk);
                            assertEquals(baseObs.size(), newChunk.getObstacleCount());
                            for (int i = 0; i < baseObs.size(); i++) {
                                Object bo = baseObs.get(i);
                                Obstacle no = newChunk.getObstacle(i);
                                assertEquals((long) baseObsCls.getMethod("getStableId").invoke(bo), no.getStableId());
                                Object bPos = baseObsCls.getMethod("getPosition").invoke(bo);
                                assertEquals(baseVecCls.getField("x").getFloat(bPos), no.getPosition().x);
                                assertEquals(baseVecCls.getField("y").getFloat(bPos), no.getPosition().y);
                                assertEquals(baseObsCls.getMethod("getType").invoke(bo).toString(), no.getType().name());
                                assertEquals((boolean) baseObsCls.getMethod("isSolid").invoke(bo), no.isSolid());
                                assertEquals((boolean) baseObsCls.getMethod("isLandmarkProp").invoke(bo), no.isLandmarkProp());
                            }
                            List<?> baseLms = (List<?>) basePlannerCls.getMethod(
                                    "getLandmarksForChunk", baseGenCls, int.class, int.class)
                                    .invoke(null, baseGen, cx, cy);
                            assertEquals(baseLms.size(),
                                    AncientRuinsLandmarkPlanner.getLandmarksForChunk(newGen, cx, cy).size());
                        }
                    }
                }
            }
        }
    }

    // =========================================================================
    // 2. V1 Golden Save Load -> Mutate -> Evict/Reload -> Re-Save Preserves v1
    // =========================================================================

    @Test
    @DisplayName("2. Golden v1 save loads, verifies RT-009/ID64/snapshots, mutates, evicts/reloads, re-saves as gen1 & keeps golden untouched")
    void testGoldenV1SaveRoundTripMutateAndPreserve(@TempDir Path tempDir) throws Exception {
        byte[] goldenBytesBefore = readRequiredResourceBytes(GOLDEN_SAVE_RESOURCE);
        assertEquals(GOLDEN_SAVE_SHA256, sha256Hex(goldenBytesBefore));
        Path goldenCopy = tempDir.resolve("v1_golden_world_save_seed42.json");
        Files.write(goldenCopy, goldenBytesBefore);

        WorldSaveStore store = new WorldSaveStore();
        WorldSaveResult loadRes = store.load(goldenCopy);
        assertTrue(loadRes.isSuccess(), "Golden v1 save must load cleanly: " + loadRes);
        WorldSaveSnapshot goldenSnap = loadRes.getSnapshot();
        assertEquals(42L, goldenSnap.getWorldSeed());
        assertEquals(1, goldenSnap.getGenerationVersion());
        assertEquals(1, goldenSnap.getTemplateVersion());
        assertEquals(2, goldenSnap.getDeltaSchemaVersion());
        assertEquals(5, goldenSnap.getChunks().size());

        ChunkManagerImpl cm = new ChunkManagerImpl(goldenSnap.getWorldSeed(), 32, goldenSnap.getGenerationVersion());
        InfiniteWorld world = new InfiniteWorld(cm);
        assertEquals(1, world.getActiveGenerationVersion());
        assertEquals(1, world.getArterialTrailHalfWidth());

        WorldSaveResult impRes = world.importWorldSaveSnapshot(goldenSnap);
        assertTrue(impRes.isSuccess(), "Golden v1 snapshot must import into gen1 world: " + impRes);
        assertEquals(5, cm.getDeltaCount());

        // Non-loading check on RT-009 seam edit (-97,-117) BEFORE chunk (-4,-4) loads
        assertNull(cm.peekLoadedChunk(-4, -4));
        assertEquals(TileType.DIRT, world.peekEffectiveGlobalTile(-97, -117));
        assertEquals(0L, cm.getTotalChunksGenerated());

        // Check RT-009 unloaded neighbor frame on (-5,-4) if seamAnchor (-99,-117) motif touches (-3,-4) or (-4,-4)
        ChunkImpl seamChunk = (ChunkImpl) cm.getChunk(-4, -4);
        assertEquals(TileType.DIRT, world.getTile(-97, -117));
        seamChunk.prepareRenderCache(world.getAutotiler(), world);
        int brokenMotifFrame = seamChunk.getCachedBiomeGroundFrame(
                ChunkKey.localTileX(-99), ChunkKey.localTileY(-117));
        assertTrue(brokenMotifFrame < BiomeArtRegistry.BIOME_GROUND_FRAME_COUNT,
                "RT-009 seam edit (-97,-117) must break motif at (-99,-117)");

        // Check tile edits & removals & pickup/entity snapshots
        assertEquals(TileType.STONE, world.getTile(-5, -5));
        assertEquals(TileType.GRASS, world.getTile(1, 0));

        Chunk zeroChunk = cm.getChunk(0, 0);
        assertNull(zeroChunk.getObstacleByStableId(0xE13AE8F10B9D993AL),
                "Natural victim 0xE13AE8F10B9D993A must remain removed");

        Chunk swChunk = cm.getChunk(0, -1);
        assertNull(swChunk.getObstacleByStableId(0x75463071FD7AA274L),
                "pillar_sw 0x75463071FD7AA274 must remain removed");
        assertTrue(world.isTraversable(872.0f, -566.0f - 10.0f, 12.0f),
                "Cleared pillar_sw gap must be traversable");

        ChunkImpl snapChunk = (ChunkImpl) cm.getChunk(1, -1);
        assertEquals(1, snapChunk.getPersistentPickups().size());
        ChunkDelta.SavedPickup p = snapChunk.getPersistentPickups().get(0);
        assertEquals("EXP_ORB", p.pickupType());
        assertEquals(25, p.value());
        assertEquals(1, snapChunk.getPersistentEntities().size());
        ChunkDelta.SavedEntityState ent = snapChunk.getPersistentEntities().get(0);
        assertEquals("golden_npc_01", ent.entityId());
        assertEquals("", ent.stateData());

        // Mutate more in v1 session
        assertTrue(world.recordTileEdit(10, 10, TileType.SAND).isAccepted());
        Obstacle extraVictim = zeroChunk.getObstacleCount() > 0 ? zeroChunk.getObstacle(0) : null;
        assertNotNull(extraVictim);
        long extraVictimId = extraVictim.getStableId();
        assertTrue(world.recordObstacleRemoval(extraVictim).isAccepted());

        // Verify v1 trail width stayed 3 tiles (96px), not v2 5 tiles
        assertEquals(TileType.GRASS, cm.getTerrainGenerator().sampleTileType(2, 10) == TileType.DIRT
                ? TileType.WATER : TileType.GRASS);
        assertFalse(cm.getTerrainGenerator().isNorthSouthTrail(2, 10));

        // Force clear() + LRU eviction/reload
        cm.clear();
        assertEquals(0, cm.getLoadedChunkCount());
        for (int i = 0; i < 40; i++) {
            cm.getChunk(50 + i, 50 + i);
        }
        cm.updateStreaming(new Vector2D(80000f, 80000f), null);
        assertNull(cm.peekLoadedChunk(0, 0));

        // Save to temp file and reload into fresh gen1 manager
        Path mutatedSave = tempDir.resolve("golden_v1_mutated.json");
        WorldSaveSnapshot exported = world.exportWorldSaveSnapshot();
        assertEquals(1, exported.getGenerationVersion(), "Re-exported v1 world must preserve generationVersion=1");
        assertTrue(store.save(mutatedSave, exported).isSuccess());

        WorldSaveResult reloadRes = store.load(mutatedSave);
        assertTrue(reloadRes.isSuccess());
        WorldSaveSnapshot reloadedSnap = reloadRes.getSnapshot();
        assertEquals(1, reloadedSnap.getGenerationVersion());

        ChunkManagerImpl freshCm = new ChunkManagerImpl(42L, 64, reloadedSnap.getGenerationVersion());
        InfiniteWorld freshWorld = new InfiniteWorld(freshCm);
        assertTrue(freshWorld.importWorldSaveSnapshot(reloadedSnap).isSuccess());

        assertEquals(TileType.STONE, freshWorld.getTile(-5, -5));
        assertEquals(TileType.GRASS, freshWorld.getTile(1, 0));
        assertEquals(TileType.DIRT, freshWorld.getTile(-97, -117));
        assertEquals(TileType.SAND, freshWorld.getTile(10, 10));
        assertNull(freshCm.getChunk(0, 0).getObstacleByStableId(0xE13AE8F10B9D993AL));
        assertNull(freshCm.getChunk(0, 0).getObstacleByStableId(extraVictimId));
        assertNull(freshCm.getChunk(0, -1).getObstacleByStableId(0x75463071FD7AA274L));
        ChunkImpl freshSnapChunk = (ChunkImpl) freshCm.getChunk(1, -1);
        assertEquals("golden_npc_01", freshSnapChunk.getPersistentEntities().get(0).entityId());
        assertEquals("", freshSnapChunk.getPersistentEntities().get(0).stateData());

        // Golden fixture & working copy MUST remain completely untouched
        assertEquals(GOLDEN_SAVE_SHA256, sha256Hex(Files.readAllBytes(goldenCopy)));
        assertEquals(GOLDEN_SAVE_SHA256, sha256Hex(readRequiredResourceBytes(GOLDEN_SAVE_RESOURCE)));
    }

    // =========================================================================
    // 3. V2 WorldGen, 52/52 BRIDGE_V Boss Clearance & Save/RT Round-Trips
    // =========================================================================

    @Test
    @DisplayName("3. V2 has 160px BRIDGE_V (52/52 Boss r=50 pass vs 0/52 on v1), distinct natural IDs, and RT-007..010 round-trips")
    void testV2BridgeWidthBossClearanceAndRoundTrips(@TempDir Path tempDir) throws Exception {
        assertEquals(2, TerrainGenerator.TRAIL_HALF_WIDTH_V2);
        TerrainGenerator genV1 = new TerrainGenerator(42L, 1);
        TerrainGenerator genV2 = new TerrainGenerator(42L, 2);
        assertEquals(2, genV2.getGenerationVersion());
        assertEquals(2, genV2.getTrailHalfWidth());
        assertEquals(2, genV2.getHighwayHalfWidth());

        // V2 widens N-S trail to [-2..+2] (5 tiles = 160px) while keeping E-W highway at 5 tiles (160px)
        assertFalse(genV1.isNorthSouthTrail(2, 10));
        assertFalse(genV1.isNorthSouthTrail(-2, 10));
        assertTrue(genV2.isNorthSouthTrail(2, 10));
        assertTrue(genV2.isNorthSouthTrail(-2, 10));

        // Natural obstacle IDs use active generationVersion namespace
        long idV1 = ChunkSeeder.computeNaturalObstacleId(42L, 1, 5, -3, DecoType.TREE_OAK.getId());
        long idV2 = ChunkSeeder.computeNaturalObstacleId(42L, 2, 5, -3, DecoType.TREE_OAK.getId());
        assertNotEquals(idV1, idV2);
        ChunkImpl v2Chunk = new ChunkImpl(0, 0);
        genV2.generateChunk(0, 0, v2Chunk);
        assertEquals(2, v2Chunk.getProceduralGenerationVersion());

        // Boss (r=50) full-span crossing across 3 seeds in [-400..400]:
        // v1: 0/52 BRIDGE_V + 63/63 BRIDGE_H
        // v2: 52/52 BRIDGE_V + 63/63 BRIDGE_H
        int[] v1Counts = scanBridgeClearance(1, BossEnemy.BOSS_RADIUS);
        int[] v2Counts = scanBridgeClearance(2, BossEnemy.BOSS_RADIUS);
        assertEquals(52, v1Counts[1]);
        assertEquals(0, v1Counts[0], "V1 narrow 96px BRIDGE_V must reject Boss r=50");
        assertEquals(63, v1Counts[3]);
        assertEquals(63, v1Counts[2]);

        assertEquals(52, v2Counts[1]);
        assertEquals(52, v2Counts[0], "V2 widened 160px BRIDGE_V must allow Boss r=50 across all 52/52 spans");
        assertEquals(63, v2Counts[3]);
        assertEquals(63, v2Counts[2]);

        // V2 save/edit/RT-007/008/009/010 round-trip
        ChunkManagerImpl cm = new ChunkManagerImpl(20261115L, 32, TerrainGenerator.LATEST_GENERATION_VERSION);
        FloatingOriginManager originMgr = new FloatingOriginManager();
        InfiniteWorld world = new InfiniteWorld(cm, originMgr);
        assertEquals(2, world.getActiveGenerationVersion());
        assertEquals(2, world.getArterialTrailHalfWidth());
        assertTrue(world.supportsArterialBridgeHints());

        int[] anchor = findSeamMotifAnchor(cm.getTerrainGenerator());
        assertNotNull(anchor);
        int ax = anchor[0], ay = anchor[1];
        int bx = ChunkKey.tileToChunkX(ax), by = ChunkKey.tileToChunkY(ay);
        int ecx = ChunkKey.tileToChunkX(ax + 2), ecy = ChunkKey.tileToChunkY(ay);

        assertTrue(world.recordTileEdit(ax + 2, ay, TileType.DIRT).isAccepted());
        assertTrue(world.recordTileEdit(-5, -5, TileType.STONE).isAccepted());

        Chunk c00 = cm.getChunk(0, 0);
        Obstacle victim = c00.getObstacleCount() > 0 ? c00.getObstacle(0) : null;
        assertNotNull(victim);
        assertTrue(world.recordObstacleRemoval(victim).isAccepted());

        ChunkDelta attachDelta = ChunkDelta.versioned(
                ChunkKey.of(1, 0), 20261115L, 2, AncientRuinsLandmarkPlanner.TEMPLATE_VERSION);
        attachDelta.addPersistentEntity(new ChunkDelta.SavedEntityState("v2_guard", 64f, 96f, 80f, ""));
        attachDelta.replacePersistentPickups(List.of());
        assertTrue(cm.mergeDelta(attachDelta).isAccepted());

        WorldSaveSnapshot v2Snap = world.exportWorldSaveSnapshot();
        assertEquals(2, v2Snap.getGenerationVersion());
        for (ChunkDelta d : v2Snap.getChunks()) {
            assertEquals(2, d.getGenerationVersion(), "Every exported v2 delta must carry generationVersion=2");
        }

        WorldSaveStore store = new WorldSaveStore();
        Path v2SaveFile = tempDir.resolve("world_v2.json");
        assertTrue(store.save(v2SaveFile, v2Snap).isSuccess());

        WorldSaveResult loaded = store.load(v2SaveFile);
        assertTrue(loaded.isSuccess());
        assertEquals(2, loaded.getSnapshot().getGenerationVersion());

        ChunkManagerImpl readerCm = new ChunkManagerImpl(20261115L, 32, 2);
        FloatingOriginManager readerOrigin = new FloatingOriginManager();
        InfiniteWorld readerWorld = new InfiniteWorld(readerCm, readerOrigin);
        ChunkImpl preloadedBase = (ChunkImpl) readerCm.getChunk(bx, by);
        preloadedBase.prepareRenderCache(readerWorld.getAutotiler(), readerWorld);
        assertTrue(preloadedBase.getCachedBiomeGroundFrame(ChunkKey.localTileX(ax), ChunkKey.localTileY(ay))
                >= BiomeArtRegistry.BIOME_GROUND_FRAME_COUNT);

        assertTrue(readerWorld.importWorldSaveSnapshot(loaded.getSnapshot()).isSuccess());
        assertFalse(preloadedBase.isRenderCacheReady(), "RT-009: import must invalidate neighbor chunk");
        assertNull(readerCm.peekLoadedChunk(ecx, ecy), "Import must not load edited neighbor");
        preloadedBase.prepareRenderCache(readerWorld.getAutotiler(), readerWorld);
        int frameAfterImport = preloadedBase.getCachedBiomeGroundFrame(
                ChunkKey.localTileX(ax), ChunkKey.localTileY(ay));
        assertTrue(frameAfterImport < BiomeArtRegistry.BIOME_GROUND_FRAME_COUNT);

        // RT-008 rebase + RT-007 eviction & reload
        readerOrigin.rebaseWorldOrigin(2048L, -1024L);
        assertEquals(2048L, readerWorld.getOriginShiftX());
        assertEquals(-1024L, readerWorld.getOriginShiftY());
        for (int i = 0; i < 40; i++) {
            readerCm.getChunk(100 + i, 100 + i);
        }
        readerCm.updateStreaming(new Vector2D(102400f, 102400f), null);
        assertNull(readerCm.peekLoadedChunk(0, 0));

        assertEquals(TileType.STONE, readerWorld.getTile(-5, -5));
        assertNull(readerCm.getChunk(0, 0).getObstacleByStableId(victim.getStableId()));
        ChunkImpl reloadedAttach = (ChunkImpl) readerCm.getChunk(1, 0);
        assertEquals("", reloadedAttach.getPersistentEntities().get(0).stateData());
        assertTrue(reloadedAttach.getPersistentPickups().isEmpty());

        // RT-010: invalid v2 payload does not overwrite valid v2SaveFile
        byte[] beforeBytes = Files.readAllBytes(v2SaveFile);
        ChunkDelta badEntity = ChunkDelta.versioned(ChunkKey.of(2, 2), 20261115L, 2, 1);
        badEntity.addPersistentEntity(new ChunkDelta.SavedEntityState("", 1f, 2f, 3f, "ok"));
        WorldSaveSnapshot badV2Snap = new WorldSaveSnapshot(20261115L, 2, 1, 2, List.of(badEntity));
        assertEquals(WorldSaveResult.Status.INVALID_PAYLOAD, store.save(v2SaveFile, badV2Snap).getStatus());
        assertArrayEquals(beforeBytes, Files.readAllBytes(v2SaveFile));
    }

    private static int[] scanBridgeClearance(int generationVersion, float radius) {
        int passBV = 0, totalBV = 0, passBH = 0, totalBH = 0;
        for (long seed : GOLDEN_SEEDS) {
            TerrainGenerator gen = new TerrainGenerator(seed, generationVersion);
            InfiniteWorld world = new InfiniteWorld(new ChunkManagerImpl(seed, 64, generationVersion));
            for (int gxBase = -256; gxBase <= 256; gxBase += TerrainGenerator.ROAD_PERIOD) {
                int gy = -400;
                while (gy <= 400) {
                    if (gen.sampleTileType(gxBase, gy) == TileType.BRIDGE_V) {
                        int startY = gy;
                        while (gy <= 400 && gen.sampleTileType(gxBase, gy) == TileType.BRIDGE_V) {
                            gy++;
                        }
                        int endY = gy - 1;
                        if (startY == -400 || endY == 400 || endY - startY + 1 < 3) {
                            continue;
                        }
                        totalBV++;
                        boolean allOk = true;
                        for (int y = startY; y <= endY; y++) {
                            if (!world.isTraversable(world.tileToWorldX(gxBase), world.tileToWorldY(y), radius)) {
                                allOk = false;
                                break;
                            }
                        }
                        if (allOk) {
                            passBV++;
                        }
                    } else {
                        gy++;
                    }
                }
            }
            for (int gyBase = -256; gyBase <= 256; gyBase += TerrainGenerator.ROAD_PERIOD) {
                int gx = -400;
                while (gx <= 400) {
                    if (gen.sampleTileType(gx, gyBase) == TileType.BRIDGE_H) {
                        int startX = gx;
                        while (gx <= 400 && gen.sampleTileType(gx, gyBase) == TileType.BRIDGE_H) {
                            gx++;
                        }
                        int endX = gx - 1;
                        if (startX == -400 || endX == 400 || endX - startX + 1 < 3) {
                            continue;
                        }
                        totalBH++;
                        boolean allOk = true;
                        for (int x = startX; x <= endX; x++) {
                            if (!world.isTraversable(world.tileToWorldX(x), world.tileToWorldY(gyBase), radius)) {
                                allOk = false;
                                break;
                            }
                        }
                        if (allOk) {
                            passBH++;
                        }
                    } else {
                        gx++;
                    }
                }
            }
        }
        return new int[]{passBV, totalBV, passBH, totalBH};
    }

    // =========================================================================
    // 4. Fail-Closed Rejection (0, 3) & Cross-Version Import/Delta Isolation
    // =========================================================================

    @Test
    @DisplayName("4. Rejects genVer 0 & 3 atomically and rejects cross-version v1<->v2 imports (both empty & non-empty)")
    void testFailClosedVersionRejectionAndCrossVersionImport(@TempDir Path tempDir) throws Exception {
        WorldSaveStore store = new WorldSaveStore();

        ChunkManagerImpl cmV1 = new ChunkManagerImpl(42L, 64, 1);
        InfiniteWorld wV1 = new InfiniteWorld(cmV1);
        assertTrue(wV1.recordTileEdit(3, 3, TileType.STONE).isAccepted());
        WorldSaveSnapshot v1Snap = wV1.exportWorldSaveSnapshot();

        ChunkManagerImpl cmV2 = new ChunkManagerImpl(42L, 64, 2);
        InfiniteWorld wV2 = new InfiniteWorld(cmV2);
        assertTrue(wV2.recordTileEdit(4, 4, TileType.DIRT).isAccepted());
        WorldSaveSnapshot v2Snap = wV2.exportWorldSaveSnapshot();

        Path v1File = tempDir.resolve("valid_v1.json");
        Path v2File = tempDir.resolve("valid_v2.json");
        assertTrue(store.save(v1File, v1Snap).isSuccess());
        assertTrue(store.save(v2File, v2Snap).isSuccess());
        byte[] v1Bytes = Files.readAllBytes(v1File);
        byte[] v2Bytes = Files.readAllBytes(v2File);
        String v1Json = new String(v1Bytes, StandardCharsets.UTF_8);

        // Unsupported versions 0 and 3 rejected in codec & store without touching prior v1/v2 files
        for (int badVer : new int[]{0, 3, -1}) {
            WorldSaveSnapshot badSnap = new WorldSaveSnapshot(
                    42L, badVer, AncientRuinsLandmarkPlanner.TEMPLATE_VERSION, ChunkDelta.CURRENT_SCHEMA_VERSION, List.of());
            assertEquals(WorldSaveResult.Status.GENERATION_VERSION_MISMATCH,
                    WorldSaveCodec.validateSnapshot(badSnap).getStatus());
            assertEquals(WorldSaveResult.Status.GENERATION_VERSION_MISMATCH,
                    store.save(v1File, badSnap).getStatus());
            assertEquals(WorldSaveResult.Status.GENERATION_VERSION_MISMATCH,
                    store.save(v2File, badSnap).getStatus());
            assertEquals(WorldSaveResult.Status.GENERATION_VERSION_MISMATCH,
                    WorldSaveCodec.decode(v1Json.replace("\"generationVersion\": 1",
                            "\"generationVersion\": " + badVer).getBytes(StandardCharsets.UTF_8)).getStatus());
        }
        assertArrayEquals(v1Bytes, Files.readAllBytes(v1File));
        assertArrayEquals(v2Bytes, Files.readAllBytes(v2File));

        // Cross-version imports: non-empty AND empty snapshots MUST fail with GENERATION_VERSION_MISMATCH
        WorldSaveSnapshot emptyV1 = new WorldSaveSnapshot(
                42L, 1, AncientRuinsLandmarkPlanner.TEMPLATE_VERSION, ChunkDelta.CURRENT_SCHEMA_VERSION, List.of());
        WorldSaveSnapshot emptyV2 = new WorldSaveSnapshot(
                42L, 2, AncientRuinsLandmarkPlanner.TEMPLATE_VERSION, ChunkDelta.CURRENT_SCHEMA_VERSION, List.of());

        long epochV2Before = wV2.getTerrainEditEpoch();
        assertEquals(WorldSaveResult.Status.GENERATION_VERSION_MISMATCH,
                wV2.importWorldSaveSnapshot(v1Snap).getStatus());
        assertEquals(WorldSaveResult.Status.GENERATION_VERSION_MISMATCH,
                wV2.importWorldSaveSnapshot(emptyV1).getStatus());
        assertEquals(epochV2Before, wV2.getTerrainEditEpoch());
        assertEquals(1, cmV2.getDeltaCount());
        assertEquals(TileType.DIRT, wV2.getTile(4, 4));

        long epochV1Before = wV1.getTerrainEditEpoch();
        assertEquals(WorldSaveResult.Status.GENERATION_VERSION_MISMATCH,
                wV1.importWorldSaveSnapshot(v2Snap).getStatus());
        assertEquals(WorldSaveResult.Status.GENERATION_VERSION_MISMATCH,
                wV1.importWorldSaveSnapshot(emptyV2).getStatus());
        assertEquals(epochV1Before, wV1.getTerrainEditEpoch());
        assertEquals(1, cmV1.getDeltaCount());
        assertEquals(TileType.STONE, wV1.getTile(3, 3));

        // Cross-version mergeDelta, saveDeltaWithResult, and direct ChunkImpl.applyDeltaWithResult
        ChunkDelta d1ForV2 = ChunkDelta.versioned(ChunkKey.of(0, 0), 42L, 1, 1);
        d1ForV2.recordTileChange(1, 1, (byte) TileType.SAND.getId());
        assertEquals(ChunkDeltaResult.Status.REJECTED_GENERATION_MISMATCH, cmV2.mergeDelta(d1ForV2).getStatus());
        assertEquals(ChunkDeltaResult.Status.REJECTED_GENERATION_MISMATCH, cmV2.saveDeltaWithResult(d1ForV2).getStatus());
        assertEquals(ChunkDeltaResult.Status.REJECTED_GENERATION_MISMATCH,
                cmV2.getChunk(0, 0).applyDeltaWithResult(d1ForV2).getStatus());
        assertEquals(epochV2Before, wV2.getTerrainEditEpoch());

        ChunkDelta d2ForV1 = ChunkDelta.versioned(ChunkKey.of(0, 0), 42L, 2, 1);
        d2ForV1.recordTileChange(1, 1, (byte) TileType.SAND.getId());
        assertEquals(ChunkDeltaResult.Status.REJECTED_GENERATION_MISMATCH, cmV1.mergeDelta(d2ForV1).getStatus());
        assertEquals(ChunkDeltaResult.Status.REJECTED_GENERATION_MISMATCH, cmV1.saveDeltaWithResult(d2ForV1).getStatus());
        assertEquals(ChunkDeltaResult.Status.REJECTED_GENERATION_MISMATCH,
                cmV1.getChunk(0, 0).applyDeltaWithResult(d2ForV1).getStatus());
        assertEquals(epochV1Before, wV1.getTerrainEditEpoch());
    }

    // =========================================================================
    // 5. Non-Loading peekEffectiveGlobalTile, Precedence & terrainEditEpoch
    // =========================================================================

    @Test
    @DisplayName("5. peekEffectiveGlobalTile loads 0 chunks, obeys loaded->stored->procedural, and terrainEditEpoch tracks edits")
    void testPeekEffectiveGlobalTileZeroLoadPrecedenceAndEpoch() {
        ChunkManagerImpl cmV1 = new ChunkManagerImpl(42L, 64, 1);
        InfiniteWorld wV1 = new InfiniteWorld(cmV1);
        ChunkManagerImpl cmV2 = new ChunkManagerImpl(42L, 64, 2);
        InfiniteWorld wV2 = new InfiniteWorld(cmV2);

        // Find a river coordinate on N-S trail edge gx=2 where v1 != v2
        int probeGy = Integer.MIN_VALUE;
        for (int gy = -400; gy <= 400; gy++) {
            if (cmV2.getTerrainGenerator().isRiverWater(2, gy)) {
                probeGy = gy;
                break;
            }
        }
        assertNotEquals(Integer.MIN_VALUE, probeGy);

        // 1. Procedural fallback without loading ANY chunk
        assertEquals(TileType.WATER, wV1.peekEffectiveGlobalTile(2, probeGy));
        assertEquals(TileType.BRIDGE_V, wV2.peekEffectiveGlobalTile(2, probeGy));
        for (int gx = -100; gx <= 100; gx += 17) {
            for (int gy = -100; gy <= 100; gy += 19) {
                assertEquals(cmV1.getTerrainGenerator().sampleTileType(gx, gy), wV1.peekEffectiveGlobalTile(gx, gy));
                assertEquals(cmV2.getTerrainGenerator().sampleTileType(gx, gy), wV2.peekEffectiveGlobalTile(gx, gy));
            }
        }
        assertEquals(0L, cmV1.getTotalChunksGenerated());
        assertEquals(0, cmV1.getLoadedChunkCount());
        assertEquals(0L, cmV2.getTotalChunksGenerated());
        assertEquals(0, cmV2.getLoadedChunkCount());

        // 2. Stored override (unloaded chunk) takes precedence over procedural fallback
        long epoch0 = wV2.getTerrainEditEpoch();
        assertTrue(wV2.recordTileEdit(2, probeGy, TileType.STONE).isAccepted());
        assertEquals(epoch0 + 1, wV2.getTerrainEditEpoch());
        assertEquals(0L, cmV2.getTotalChunksGenerated(), "recordTileEdit + peek must not generate chunks");
        assertEquals(TileType.STONE, wV2.peekEffectiveGlobalTile(2, probeGy));
        assertEquals(0L, cmV2.getTotalChunksGenerated());

        // 3. Loaded resident chunk takes precedence over stored/procedural
        Chunk resident = cmV2.getChunk(0, 0);
        assertEquals(1L, cmV2.getTotalChunksGenerated());
        resident.setLocalTile(5, 5, TileType.SAND);
        assertEquals(TileType.SAND, wV2.peekEffectiveGlobalTile(5, 5));

        // 4. Epoch increments on saveDeltaWithResult, importDeltaSnapshots, resetSession; stays unchanged on no-op/reject
        long eBeforeSave = wV2.getTerrainEditEpoch();
        ChunkDelta dReplace = ChunkDelta.versioned(ChunkKey.of(5, 5), 42L, 2, 1);
        dReplace.recordTileChange(1, 1, (byte) TileType.WATER.getId());
        assertTrue(cmV2.saveDeltaWithResult(dReplace).isAccepted());
        assertEquals(eBeforeSave + 1, wV2.getTerrainEditEpoch());

        // Empty replace on stored delta clears it and increments epoch
        assertEquals(ChunkDeltaResult.Status.NO_OP_EMPTY,
                cmV2.saveDeltaWithResult(ChunkDelta.versioned(ChunkKey.of(5, 5), 42L, 2, 1)).getStatus());
        assertEquals(eBeforeSave + 2, wV2.getTerrainEditEpoch());

        // No-op empty replace on clean unloaded chunk does NOT increment epoch
        assertEquals(ChunkDeltaResult.Status.NO_OP_EMPTY,
                cmV2.saveDeltaWithResult(ChunkDelta.versioned(ChunkKey.of(99, 99), 42L, 2, 1)).getStatus());
        assertEquals(eBeforeSave + 2, wV2.getTerrainEditEpoch());

        // Valid import increments epoch
        WorldSaveSnapshot emptyValidV2 = new WorldSaveSnapshot(
                42L, 2, AncientRuinsLandmarkPlanner.TEMPLATE_VERSION, ChunkDelta.CURRENT_SCHEMA_VERSION, List.of());
        assertTrue(wV2.importWorldSaveSnapshot(emptyValidV2).isSuccess());
        assertEquals(eBeforeSave + 3, wV2.getTerrainEditEpoch());

        // resetSession increments epoch
        cmV2.resetSession();
        assertEquals(eBeforeSave + 4, wV2.getTerrainEditEpoch());

        // 5. Custom manager without TerrainGenerator returns null on unloaded clean tiles & disables bridge hints
        ChunkManagerImpl customCm = new ChunkManagerImpl((cx, cy) -> new ChunkImpl(cx, cy));
        InfiniteWorld customWorld = new InfiniteWorld(customCm);
        assertFalse(customWorld.supportsArterialBridgeHints());
        assertNull(customWorld.peekEffectiveGlobalTile(10, 10));
        assertEquals(0L, customCm.getTotalChunksGenerated());

        ChunkDelta customDelta = ChunkDelta.versioned(ChunkKey.of(1, 1), 0L, 1, 1);
        customDelta.recordTileChange(0, 0, (byte) TileType.DIRT.getId());
        assertTrue(customCm.mergeDelta(customDelta).isAccepted());
        assertEquals(TileType.DIRT, customWorld.peekEffectiveGlobalTile(32, 32));
        assertEquals(0L, customCm.getTotalChunksGenerated());
    }
}
