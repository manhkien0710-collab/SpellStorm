package com.spellstorm.world;

import com.spellstorm.HeadlessTestRunner;
import com.spellstorm.assets.BiomeArtRegistry;
import com.spellstorm.core.EngineConfig;
import com.spellstorm.core.GameSession;
import com.spellstorm.core.SpellStormGame;
import com.spellstorm.math.Vector2D;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Phase F.2 (SS-048 / SS-049 / SS-050): Local World Delta Persistence & Two-JVM Recovery Tests")
public class PhaseF2WorldPersistenceTest {

    private static final long SEED = 20261115L;

    @BeforeAll
    static void initHeadless() {
        HeadlessTestRunner.init();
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
    // 1. Format Codec, Signed 64-bit IDs, Sparse-Only & Snapshot Semantics
    // =========================================================================

    @Test
    @DisplayName("1. Codec round-trips multi-chunk +/- coords, 64-bit seed/IDs, omitted vs empty snapshots & excludes derived state")
    void testCodecRoundTrip64BitPrecisionSnapshotFlagsAndSparseOnly() {
        long extremeSeed = Long.MIN_VALUE + 1234567890123L;
        long highBitIdA = 0xFEDCBA9876543210L;
        long highBitIdB = 0x8000000000000001L;

        long keyNeg = ChunkKey.of(-12, -34);
        long keyPos = ChunkKey.of(45, 0);
        long keyMixed = ChunkKey.of(-1, 9);

        ChunkDelta d1 = ChunkDelta.versioned(keyNeg, extremeSeed);
        d1.recordTileChange(0, 0, (byte) TileType.STONE.getId());
        d1.recordTileChange(31, 31, (byte) TileType.WATER.getId());
        d1.recordObstacleRemovedById(highBitIdA);
        d1.recordObstacleRemovedById(highBitIdB);
        // Explicitly empty pickup snapshot (distinguished from omitted entity snapshot)
        d1.replacePersistentPickups(List.of());

        ChunkDelta d2 = ChunkDelta.versioned(keyPos, extremeSeed);
        d2.recordTileChange(15, 7, (byte) TileType.DIRT.getId());
        d2.replacePersistentEntities(List.of(
                new ChunkDelta.SavedEntityState("fiend_01", 128.5f, 256.25f, 42.0f, "AGGRO")));

        ChunkDelta d3 = ChunkDelta.versioned(keyMixed, extremeSeed);
        d3.recordTileChange(3, 19, (byte) TileType.SAND.getId());

        WorldSaveSnapshot input = new WorldSaveSnapshot(
                extremeSeed,
                TerrainGenerator.GENERATION_VERSION,
                AncientRuinsLandmarkPlanner.TEMPLATE_VERSION,
                ChunkDelta.CURRENT_SCHEMA_VERSION,
                List.of(d2, d3, d1));

        // Mutating original caller deltas after snapshot creation must NOT mutate snapshot
        d1.recordTileChange(1, 1, (byte) TileType.BRIDGE_H.getId());
        d2.addPersistentEntity(new ChunkDelta.SavedEntityState("hacked", 1f, 1f, 1f, "BAD"));

        byte[] encoded = WorldSaveCodec.encode(input);
        String json = new String(encoded, StandardCharsets.UTF_8);

        // Verify sparse-only contract & 64-bit precision in serialized JSON
        assertTrue(json.contains(Long.toString(extremeSeed)));
        assertTrue(json.contains("0xFEDCBA9876543210"));
        assertTrue(json.contains("0x8000000000000001"));
        assertFalse(json.contains("persistentEntities\": []"), "Omitted entity snapshot must NOT emit persistentEntities on d1/d3");
        assertFalse(json.contains("renderCache"));
        assertFalse(json.contains("deltaBorderVersions"));
        assertFalse(json.contains("originShift"));
        assertFalse(json.contains("collisionRadius"));
        assertFalse(json.contains("texture"));

        WorldSaveResult decoded = WorldSaveCodec.decode(encoded);
        assertTrue(decoded.isSuccess(), "Expected clean decode: " + decoded);
        WorldSaveSnapshot out = decoded.getSnapshot();
        assertEquals(WorldSaveSnapshot.FORMAT_VERSION, out.getFormatVersion());
        assertEquals(WorldSaveSnapshot.WORLD_MODE_INFINITE, out.getWorldMode());
        assertEquals(extremeSeed, out.getWorldSeed());
        assertEquals(3, out.getChunks().size());

        // Chunks sorted deterministically by (cy, cx): (-12,-34), (45,0), (-1,9)
        ChunkDelta out1 = out.getChunks().get(0);
        assertEquals(keyNeg, out1.getChunkKey());
        assertTrue(out1.isFrozen());
        assertEquals(2, out1.getTileModifications().size(), "Caller mutation post-snapshot must not leak into encoded snapshot");
        assertEquals(TileType.STONE, out1.getTileModification(0, 0));
        assertEquals(TileType.WATER, out1.getTileModification(31, 31));
        assertNull(out1.getTileModification(1, 1));
        assertTrue(out1.isObstacleIdRemoved(highBitIdA));
        assertTrue(out1.isObstacleIdRemoved(highBitIdB));
        assertTrue(out1.hasPickupSnapshot(), "Empty pickup snapshot flag must round-trip as true");
        assertTrue(out1.getPersistentPickups().isEmpty());
        assertFalse(out1.hasEntitySnapshot(), "Omitted entity snapshot must round-trip as false");

        ChunkDelta out2 = out.getChunks().get(1);
        assertEquals(keyPos, out2.getChunkKey());
        assertFalse(out2.hasPickupSnapshot());
        assertTrue(out2.hasEntitySnapshot());
        assertEquals(1, out2.getPersistentEntities().size());
        assertEquals("fiend_01", out2.getPersistentEntities().get(0).entityId());
        assertEquals(42.0f, out2.getPersistentEntities().get(0).health(), 1e-6f);

        // Export sparse check on real InfiniteWorld: viewing 9 untouched chunks exports ONLY 1 edited chunk
        ChunkManagerImpl mgr = new ChunkManagerImpl(SEED, 64);
        InfiniteWorld world = new InfiniteWorld(mgr);
        for (int cy = -1; cy <= 1; cy++) {
            for (int cx = -1; cx <= 1; cx++) {
                mgr.getChunk(cx, cy);
            }
        }
        assertTrue(world.recordTileEdit(-5, -5, TileType.DIRT).isAccepted());
        WorldSaveSnapshot sparseSnap = world.exportWorldSaveSnapshot();
        assertEquals(1, sparseSnap.getChunks().size(), "Only truly edited chunks may appear in export");
        assertEquals(ChunkKey.of(-1, -1), sparseSnap.getChunks().get(0).getChunkKey());
    }

    // =========================================================================
    // 2. Real Two-JVM Save -> Exit -> Load -> Empty-Replace Verification
    // =========================================================================

    /**
     * Standalone child JVM harness invoked by {@link #testTwoSeparateJvmsPersistMutateLoadAndEmptyReplace}.
     */
    public static void main(String[] args) {
        HeadlessTestRunner.init();
        String mode = args[0];
        Path saveFile = Path.of(args[1]);
        WorldSaveStore store = new WorldSaveStore();

        switch (mode) {
            case "write" -> {
                ChunkManagerImpl cm = new ChunkManagerImpl(SEED, 32);
                InfiniteWorld world = new InfiniteWorld(cm);
                TerrainGenerator gen = cm.getTerrainGenerator();

                AncientRuinsLandmarkPlanner.LandmarkInstance lm =
                        AncientRuinsLandmarkPlanner.findNearestLandmark(gen, -1, -1, 14);
                AncientRuinsLandmarkPlanner.LandmarkProp sw = null;
                AncientRuinsLandmarkPlanner.LandmarkProp nw = null;
                for (AncientRuinsLandmarkPlanner.LandmarkProp p : lm.getProps()) {
                    if ("pillar_sw".equals(p.getSlotKey())) sw = p;
                    else if ("pillar_nw".equals(p.getSlotKey())) nw = p;
                }
                if (sw == null || nw == null) throw new AssertionError("Missing RUINS props");

                Chunk swChunk = cm.getChunk(sw.getOwnerChunkX(), sw.getOwnerChunkY());
                Obstacle swObs = swChunk.getObstacleByStableId(sw.getStableId());
                if (!world.recordObstacleRemoval(swObs).isAccepted()) throw new AssertionError("Removal failed");
                int tx = Math.floorDiv((int) sw.getGlobalPxX(), (int) TileMap.TILE_SIZE);
                int ty = Math.floorDiv((int) sw.getGlobalPxY(), (int) TileMap.TILE_SIZE);
                if (!world.recordTileEdit(tx, ty, TileType.STONE).isAccepted()) throw new AssertionError("Tile edit failed");

                // Also add RT-009 negative seam edit in another chunk
                int[] anchor = findSeamMotifAnchor(gen);
                if (anchor == null) throw new AssertionError("No RT-009 seam motif");
                if (!world.recordTileEdit(anchor[0] + 2, anchor[1], TileType.DIRT).isAccepted()) {
                    throw new AssertionError("RT-009 edit failed");
                }

                // Multi-chunk signed coordinate tombstone + snapshot flags
                Chunk extraPos = cm.getChunk(3, 2);
                Obstacle extraObs = extraPos.getObstacleCount() > 0 ? extraPos.getObstacle(0) : null;
                if (extraObs != null && extraObs.hasStableId()) {
                    if (!world.recordObstacleRemoval(extraObs).isAccepted()) throw new AssertionError("Pos removal failed");
                }

                WorldSaveSnapshot snap = world.exportWorldSaveSnapshot();
                WorldSaveResult saveRes = store.save(saveFile, snap);
                if (!saveRes.isSuccess()) throw new AssertionError("Save failed: " + saveRes);
            }
            case "verify-read" -> {
                // Zero mutations in Process B: cold-load save file in fresh JVM
                WorldSaveResult loadRes = store.load(saveFile);
                if (!loadRes.isSuccess()) throw new AssertionError("Load failed: " + loadRes);
                WorldSaveSnapshot loadedSnap = loadRes.getSnapshot();
                if (loadedSnap.getWorldSeed() != SEED) throw new AssertionError("Seed mismatch");

                ChunkManagerImpl cm = new ChunkManagerImpl(loadedSnap.getWorldSeed(), 32);
                FloatingOriginManager originMgr = new FloatingOriginManager();
                InfiniteWorld world = new InfiniteWorld(cm, originMgr);
                WorldSaveResult impRes = world.importWorldSaveSnapshot(loadedSnap);
                if (!impRes.isSuccess()) throw new AssertionError("Import failed: " + impRes);

                TerrainGenerator gen = cm.getTerrainGenerator();
                // 1. Check RT-009 unloaded neighbor appearance BEFORE edited neighbor loads
                int[] anchor = findSeamMotifAnchor(gen);
                int ax = anchor[0], ay = anchor[1];
                int bx = ChunkKey.tileToChunkX(ax), by = ChunkKey.tileToChunkY(ay);
                int ecx = ChunkKey.tileToChunkX(ax + 2), ecy = ChunkKey.tileToChunkY(ay);

                ChunkImpl base = (ChunkImpl) cm.getChunk(bx, by);
                if (cm.peekLoadedChunk(ecx, ecy) != null) throw new AssertionError("Neighbor should still be unloaded");
                base.prepareRenderCache(world.getAutotiler(), world);
                int unloadedFrame = base.getCachedBiomeGroundFrame(ChunkKey.localTileX(ax), ChunkKey.localTileY(ay));
                if (unloadedFrame >= BiomeArtRegistry.BIOME_GROUND_FRAME_COUNT) {
                    throw new AssertionError("RT-009 failed after import while neighbor unloaded: frame=" + unloadedFrame);
                }

                // 2. Load Ruins chunk, assert pillar_sw removed, stone tile preserved, gap traversable, nw intact
                AncientRuinsLandmarkPlanner.LandmarkInstance lm =
                        AncientRuinsLandmarkPlanner.findNearestLandmark(gen, -1, -1, 14);
                AncientRuinsLandmarkPlanner.LandmarkProp sw = null;
                AncientRuinsLandmarkPlanner.LandmarkProp nw = null;
                for (AncientRuinsLandmarkPlanner.LandmarkProp p : lm.getProps()) {
                    if ("pillar_sw".equals(p.getSlotKey())) sw = p;
                    else if ("pillar_nw".equals(p.getSlotKey())) nw = p;
                }
                Chunk loadedSwChunk = cm.getChunk(sw.getOwnerChunkX(), sw.getOwnerChunkY());
                if (loadedSwChunk.getObstacleByStableId(sw.getStableId()) != null) {
                    throw new AssertionError("Removed pillar_sw still present in JVM B");
                }
                if (loadedSwChunk.getObstacleByStableId(nw.getStableId()) == null) {
                    throw new AssertionError("Sibling pillar_nw missing in JVM B");
                }
                int tx = Math.floorDiv((int) sw.getGlobalPxX(), (int) TileMap.TILE_SIZE);
                int ty = Math.floorDiv((int) sw.getGlobalPxY(), (int) TileMap.TILE_SIZE);
                if (world.getTile(tx, ty) != TileType.STONE) throw new AssertionError("Edited STONE tile missing in JVM B");
                if (!world.isTraversable((float) sw.getGlobalPxX(), (float) sw.getGlobalPxY() - 10.0f, 12.0f)) {
                    throw new AssertionError("Collider blocking cleared pillar_sw gap in JVM B");
                }
                if (world.isTraversable((float) nw.getGlobalPxX(), (float) nw.getGlobalPxY() - 10.0f, 12.0f)) {
                    throw new AssertionError("Sibling pillar_nw collider lost in JVM B");
                }

                // 3. Rebase origin & force LRU eviction + reload
                originMgr.rebaseWorldOrigin(2048L, -1024L);
                for (int i = 0; i < 45; i++) {
                    cm.getChunk(100 + i, 100 + i);
                }
                cm.updateStreaming(new Vector2D(102400f, 102400f), null);
                if (cm.peekLoadedChunk(sw.getOwnerChunkX(), sw.getOwnerChunkY()) != null) {
                    throw new AssertionError("Chunk was not evicted cleanly");
                }
                Chunk reloaded = cm.getChunk(sw.getOwnerChunkX(), sw.getOwnerChunkY());
                if (reloaded.getObstacleByStableId(sw.getStableId()) != null) {
                    throw new AssertionError("Removed pillar_sw resurrected after eviction/reload");
                }
                // Check reloaded RT-009 parity
                cm.getChunk(ecx, ecy);
                ChunkImpl reBase = (ChunkImpl) cm.getChunk(bx, by);
                reBase.prepareRenderCache(world.getAutotiler(), world);
                if (reBase.getCachedBiomeGroundFrame(ChunkKey.localTileX(ax), ChunkKey.localTileY(ay)) != unloadedFrame) {
                    throw new AssertionError("Frame changed after neighbor reload in JVM B");
                }
            }
            case "empty-replace-save" -> {
                WorldSaveResult loadRes = store.load(saveFile);
                if (!loadRes.isSuccess()) throw new AssertionError("Load failed: " + loadRes);
                WorldSaveSnapshot loadedSnap = loadRes.getSnapshot();
                ChunkManagerImpl cm = new ChunkManagerImpl(loadedSnap.getWorldSeed(), 32);
                InfiniteWorld world = new InfiniteWorld(cm);
                if (!world.importWorldSaveSnapshot(loadedSnap).isSuccess()) throw new AssertionError("Import failed");

                AncientRuinsLandmarkPlanner.LandmarkInstance lm =
                        AncientRuinsLandmarkPlanner.findNearestLandmark(cm.getTerrainGenerator(), -1, -1, 14);
                AncientRuinsLandmarkPlanner.LandmarkProp sw = lm.getProps().stream()
                        .filter(p -> "pillar_sw".equals(p.getSlotKey())).findFirst().orElseThrow();
                long swKey = ChunkKey.of(sw.getOwnerChunkX(), sw.getOwnerChunkY());
                cm.saveDeltaWithResult(ChunkDelta.versioned(swKey, loadedSnap.getWorldSeed()));
                WorldSaveResult res = store.save(saveFile, world.exportWorldSaveSnapshot());
                if (!res.isSuccess()) throw new AssertionError("Re-save after empty-replace failed: " + res);
            }
            case "verify-empty-replaced" -> {
                WorldSaveResult loadRes = store.load(saveFile);
                if (!loadRes.isSuccess()) throw new AssertionError("Load failed: " + loadRes);
                WorldSaveSnapshot snap = loadRes.getSnapshot();
                ChunkManagerImpl cm = new ChunkManagerImpl(snap.getWorldSeed(), 32);
                InfiniteWorld world = new InfiniteWorld(cm);
                if (!world.importWorldSaveSnapshot(snap).isSuccess()) throw new AssertionError("Import failed");
                AncientRuinsLandmarkPlanner.LandmarkInstance lm =
                        AncientRuinsLandmarkPlanner.findNearestLandmark(cm.getTerrainGenerator(), -1, -1, 14);
                AncientRuinsLandmarkPlanner.LandmarkProp sw = lm.getProps().stream()
                        .filter(p -> "pillar_sw".equals(p.getSlotKey())).findFirst().orElseThrow();
                Chunk swChunk = cm.getChunk(sw.getOwnerChunkX(), sw.getOwnerChunkY());
                if (swChunk.getObstacleByStableId(sw.getStableId()) == null) {
                    throw new AssertionError("Deleted tombstone resurrected after empty-replace save!");
                }
            }
            default -> throw new IllegalArgumentException("Unknown child mode: " + mode);
        }
    }

    private static void runChildProcess(String mode, Path saveFile) throws Exception {
        String javaBin = ProcessHandle.current().info().command()
                .orElse(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        String cp = System.getProperty("java.class.path");
        List<String> cmd = new ArrayList<>();
        cmd.add(javaBin);
        String assetsDir = System.getProperty("spellstorm.assets.dir");
        if (assetsDir != null && !assetsDir.isEmpty()) {
            cmd.add("-Dspellstorm.assets.dir=" + assetsDir);
        }
        cmd.add("-cp");
        cmd.add(cp);
        cmd.add(PhaseF2WorldPersistenceTest.class.getName());
        cmd.add(mode);
        cmd.add(saveFile.toString());

        Process proc = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String output = new String(proc.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(proc.waitFor(30, TimeUnit.SECONDS), "Child JVM timed out (" + mode + ")");
        assertEquals(0, proc.exitValue(), "Child JVM failed (" + mode + "):\n" + output);
    }

    @Test
    @DisplayName("2. Two separate OS JVM processes save, exit, load, verify colliders/RT-009/rebase & empty-replace")
    void testTwoSeparateJvmsPersistMutateLoadAndEmptyReplace(@TempDir Path tempDir) throws Exception {
        Path saveFile = tempDir.resolve("world_two_jvm.json");
        runChildProcess("write", saveFile);
        assertTrue(Files.isRegularFile(saveFile));

        runChildProcess("verify-read", saveFile);
        runChildProcess("empty-replace-save", saveFile);
        runChildProcess("verify-empty-replaced", saveFile);
    }

    // =========================================================================
    // 3. Resident Eviction / Rebase / RT-009 After Import & Lifecycle Semantics
    // =========================================================================

    @Test
    @DisplayName("3. importWorldSaveSnapshot rebuilds RT-009 cardinal/diagonal invalidation on resident chunks & preserves RT-005..008")
    void testImportRebuildsRt009ResidentInvalidationAndLifecycle(@TempDir Path tempDir) {
        // Prepare valid save containing negative seam RT-009 edit AND (-1,-1) diagonal corner edit
        ChunkManagerImpl writer = new ChunkManagerImpl(SEED, 64);
        InfiniteWorld writerWorld = new InfiniteWorld(writer);
        TerrainGenerator gen = writer.getTerrainGenerator();
        int[] anchor = findSeamMotifAnchor(gen);
        assertNotNull(anchor);
        int ax = anchor[0], ay = anchor[1];
        int bx = ChunkKey.tileToChunkX(ax), by = ChunkKey.tileToChunkY(ay);
        int ecx = ChunkKey.tileToChunkX(ax + 2), ecy = ChunkKey.tileToChunkY(ay);

        assertTrue(writerWorld.recordTileEdit(ax + 2, ay, TileType.DIRT).isAccepted());
        assertTrue(writerWorld.recordTileEdit(-1, -1, gen.getBiome(-1, -1).getPrimaryTile()).isAccepted());
        WorldSaveSnapshot snap = writerWorld.exportWorldSaveSnapshot();

        // Resident reader already warmed up BEFORE import, while edited neighbors remain unloaded!
        ChunkManagerImpl reader = new ChunkManagerImpl(SEED, 64);
        InfiniteWorld readerWorld = new InfiniteWorld(reader);
        Autotiler tiler = readerWorld.getAutotiler();
        ChunkImpl baseChunk = (ChunkImpl) reader.getChunk(bx, by);
        ChunkImpl cornerChunk = (ChunkImpl) reader.getChunk(0, 0);
        cornerChunk.setLocalTile(0, 0, TileType.DIRT);
        baseChunk.prepareRenderCache(tiler, readerWorld);
        cornerChunk.prepareRenderCache(tiler, readerWorld);
        assertTrue(baseChunk.getCachedBiomeGroundFrame(ChunkKey.localTileX(ax), ChunkKey.localTileY(ay))
                >= BiomeArtRegistry.BIOME_GROUND_FRAME_COUNT);
        int transBeforeImport = cornerChunk.getCachedBiomeTransitionCountAt(0, 0);

        int loadedBeforeImport = reader.getLoadedChunkCount();
        assertNull(reader.peekLoadedChunk(ecx, ecy));
        assertNull(reader.peekLoadedChunk(-1, -1));

        // Import snapshot: MUST invalidate warm caches for unloaded edited neighbors WITHOUT loading them
        WorldSaveResult impRes = readerWorld.importWorldSaveSnapshot(snap);
        assertTrue(impRes.isSuccess());
        assertEquals(loadedBeforeImport, reader.getLoadedChunkCount(), "Import must not force-load absent chunks");
        assertNull(reader.peekLoadedChunk(ecx, ecy));
        assertNull(reader.peekLoadedChunk(-1, -1));

        assertFalse(baseChunk.isRenderCacheReady(), "Resident base chunk MUST invalidate after import introduces neighbor delta");
        assertFalse(cornerChunk.isRenderCacheReady(), "Resident corner chunk MUST invalidate after import introduces diagonal delta");

        baseChunk.prepareRenderCache(tiler, readerWorld);
        cornerChunk.prepareRenderCache(tiler, readerWorld);
        assertTrue(baseChunk.getCachedBiomeGroundFrame(ChunkKey.localTileX(ax), ChunkKey.localTileY(ay))
                < BiomeArtRegistry.BIOME_GROUND_FRAME_COUNT);
        assertTrue(cornerChunk.getCachedBiomeTransitionCountAt(0, 0) > transBeforeImport);

        // Idempotent second import & empty-snapshot import cleanly restores empty state
        assertTrue(readerWorld.importWorldSaveSnapshot(snap).isSuccess());
        WorldSaveSnapshot emptySnap = new WorldSaveSnapshot(
                SEED, TerrainGenerator.GENERATION_VERSION,
                AncientRuinsLandmarkPlanner.TEMPLATE_VERSION, ChunkDelta.CURRENT_SCHEMA_VERSION, List.of());
        assertTrue(readerWorld.importWorldSaveSnapshot(emptySnap).isSuccess());
        assertEquals(0, reader.getDeltaCount());
        assertEquals(0, reader.getDeltaBorderVersionEntryCount());
        assertFalse(baseChunk.isRenderCacheReady());

        // clear() preserves persisted deltas; restartMatch preserves ONLY when armed
        assertTrue(readerWorld.importWorldSaveSnapshot(snap).isSuccess());
        reader.clear();
        assertEquals(2, reader.getDeltaCount(), "clear() must keep imported deltas");

        GameSession sPreserve = GameSession.createInfiniteSession(null, SEED, false);
        assertTrue(sPreserve.getInfiniteWorld().importWorldSaveSnapshot(snap).isSuccess());
        sPreserve.setPreserveWorldDeltasOnRestart(true);
        sPreserve.restartMatch();
        assertEquals(2, ((ChunkManagerImpl) sPreserve.getInfiniteWorld().getChunkManager()).getDeltaCount(),
                "restartMatch must retain world deltas when save persistence is armed");

        GameSession sDefault = GameSession.createInfiniteSession(null, SEED, false);
        assertTrue(sDefault.getInfiniteWorld().importWorldSaveSnapshot(snap).isSuccess());
        sDefault.restartMatch();
        assertEquals(0, ((ChunkManagerImpl) sDefault.getInfiniteWorld().getChunkManager()).getDeltaCount(),
                "Default restartMatch without save persistence must still call resetSession()");
    }

    // =========================================================================
    // 4. Corruption, Invalid Provenance, Startup Abort & I/O Fault Injection
    // =========================================================================

    @Test
    @DisplayName("4. Invalid/corrupt/mismatching files leave state & disk untouched, including startup failure + dispose")
    void testInvalidAndCorruptPayloadsPreserveLiveStateAndDiskFile(@TempDir Path tempDir) throws Exception {
        WorldSaveStore store = new WorldSaveStore();
        ChunkManagerImpl liveMgr = new ChunkManagerImpl(SEED, 64);
        InfiniteWorld liveWorld = new InfiniteWorld(liveMgr);
        assertTrue(liveWorld.recordTileEdit(5, 5, TileType.WATER).isAccepted());

        byte[] validBytes = WorldSaveCodec.encode(liveWorld.exportWorldSaveSnapshot());
        String validJson = new String(validBytes, StandardCharsets.UTF_8);

        // Codec rejection matrix
        assertEquals(WorldSaveResult.Status.CORRUPT_FILE, WorldSaveCodec.decode(new byte[0]).getStatus());
        assertEquals(WorldSaveResult.Status.CORRUPT_FILE, WorldSaveCodec.decode("{\"format\":".getBytes(StandardCharsets.UTF_8)).getStatus());
        assertEquals(WorldSaveResult.Status.CORRUPT_FILE, WorldSaveCodec.decode((validJson + " extra").getBytes(StandardCharsets.UTF_8)).getStatus());
        assertEquals(WorldSaveResult.Status.CORRUPT_FILE, WorldSaveCodec.decode(new byte[]{(byte) 0xFF, (byte) 0xFE, 0x7B}).getStatus());
        assertEquals(WorldSaveResult.Status.CORRUPT_FILE,
                WorldSaveCodec.decode("{\"format\":\"spellstorm-world-delta\",\"format\":1}".getBytes(StandardCharsets.UTF_8)).getStatus());

        assertEquals(WorldSaveResult.Status.UNSUPPORTED_FORMAT_VERSION,
                WorldSaveCodec.decode(validJson.replace("\"formatVersion\": 1", "\"formatVersion\": 99").getBytes(StandardCharsets.UTF_8)).getStatus());
        assertEquals(WorldSaveResult.Status.UNSUPPORTED_FORMAT_VERSION,
                WorldSaveCodec.decode(validJson.replace("\"formatVersion\": 1", "\"formatVersion\": 0").getBytes(StandardCharsets.UTF_8)).getStatus());
        assertEquals(WorldSaveResult.Status.UNSUPPORTED_WORLD_MODE,
                WorldSaveCodec.decode(validJson.replace("\"INFINITE_WORLD\"", "\"TILE_MAP\"").getBytes(StandardCharsets.UTF_8)).getStatus());
        assertEquals(WorldSaveResult.Status.GENERATION_VERSION_MISMATCH,
                WorldSaveCodec.decode(validJson.replace("\"generationVersion\": 1", "\"generationVersion\": 0").getBytes(StandardCharsets.UTF_8)).getStatus());
        assertEquals(WorldSaveResult.Status.TEMPLATE_VERSION_MISMATCH,
                WorldSaveCodec.decode(validJson.replace("\"templateVersion\": 1", "\"templateVersion\": 2").getBytes(StandardCharsets.UTF_8)).getStatus());
        assertEquals(WorldSaveResult.Status.UNSUPPORTED_DELTA_SCHEMA,
                WorldSaveCodec.decode(validJson.replace("\"deltaSchemaVersion\": 2", "\"deltaSchemaVersion\": 1").getBytes(StandardCharsets.UTF_8)).getStatus());
        assertEquals(WorldSaveResult.Status.INVALID_SCHEMA,
                WorldSaveCodec.decode(validJson.replace("\"spellstorm-world-delta\"", "\"other-format\"").getBytes(StandardCharsets.UTF_8)).getStatus());

        // Duplicate tile / chunk / obstacle / invalid float
        String dupTileJson = validJson.replace(
                "{\"lx\": 5, \"ly\": 5, \"tile\": \"WATER\"}",
                "{\"lx\": 5, \"ly\": 5, \"tile\": \"WATER\"}, {\"lx\": 5, \"ly\": 5, \"tile\": \"DIRT\"}");
        assertEquals(WorldSaveResult.Status.DUPLICATE_TILE_ENTRY,
                WorldSaveCodec.decode(dupTileJson.getBytes(StandardCharsets.UTF_8)).getStatus());

        String twoChunkJson = new String(WorldSaveCodec.encode(new WorldSaveSnapshot(
                SEED, 1, 1, 2, List.of(
                createSampleTileDelta(0, 0, SEED),
                createSampleTileDelta(1, 0, SEED)))), StandardCharsets.UTF_8);
        String dupChunkJson = twoChunkJson.replace("\"cx\": 1,", "\"cx\": 0,");
        assertEquals(WorldSaveResult.Status.DUPLICATE_CHUNK_RECORD,
                WorldSaveCodec.decode(dupChunkJson.getBytes(StandardCharsets.UTF_8)).getStatus());

        String dupObsJson = WorldSaveCodec.encode(new WorldSaveSnapshot(
                SEED, 1, 1, 2, List.of(createSampleRemovalDelta(0, 0, SEED, 0x1111222233334444L))))
                .length > 0
                ? new String(WorldSaveCodec.encode(new WorldSaveSnapshot(
                SEED, 1, 1, 2, List.of(createSampleRemovalDelta(0, 0, SEED, 0x1111222233334444L)))), StandardCharsets.UTF_8)
                .replace("\"0x1111222233334444\"", "\"0x1111222233334444\", \"0x1111222233334444\"")
                : "";
        assertEquals(WorldSaveResult.Status.DUPLICATE_OBSTACLE_ID,
                WorldSaveCodec.decode(dupObsJson.getBytes(StandardCharsets.UTF_8)).getStatus());

        // Oversized file guard
        Path huge = tempDir.resolve("huge.json");
        byte[] overLimit = new byte[WorldSaveCodec.MAX_SAVE_FILE_BYTES + 8];
        Files.write(huge, overLimit);
        assertEquals(WorldSaveResult.Status.FILE_TOO_LARGE, store.load(huge).getStatus());

        // Seed mismatch import leaves liveChunkManager untouched
        WorldSaveSnapshot wrongSeedSnap = new WorldSaveSnapshot(
                SEED + 1L, TerrainGenerator.GENERATION_VERSION,
                AncientRuinsLandmarkPlanner.TEMPLATE_VERSION, ChunkDelta.CURRENT_SCHEMA_VERSION,
                List.of(createSampleTileDelta(2, 2, SEED + 1L)));
        WorldSaveResult mismatchImport = liveWorld.importWorldSaveSnapshot(wrongSeedSnap);
        assertEquals(WorldSaveResult.Status.SEED_MISMATCH, mismatchImport.getStatus());
        assertEquals(1, liveMgr.getDeltaCount(), "Failed import must leave live deltaStore untouched");
        assertEquals(TileType.WATER, liveWorld.getTile(5, 5));

        // Missing file -> NOT_FOUND
        assertEquals(WorldSaveResult.Status.NOT_FOUND, store.load(tempDir.resolve("missing.json")).getStatus());

        // Corrupt file on disk preserved through SpellStormGame startup preflight + dispose
        Path corruptFile = tempDir.resolve("corrupt_keep.json");
        byte[] corruptBytes = "{truncated_bad_save".getBytes(StandardCharsets.UTF_8);
        Files.write(corruptFile, corruptBytes);
        EngineConfig badCfg = new EngineConfig.Builder()
                .worldSavePath(corruptFile.toString())
                .build();
        SpellStormGame game = new SpellStormGame(badCfg);
        game.create();
        assertTrue(game.isWorldSaveLoadFailed());
        assertFalse(game.hasArmedWorldSave());
        assertEquals(WorldSaveResult.Status.CORRUPT_FILE, game.getLastWorldSaveResult().getStatus());
        game.dispose();
        assertArrayEquals(corruptBytes, Files.readAllBytes(corruptFile),
                "Failed startup load + exit must NEVER overwrite or discard a corrupt save file");

        // Explicit CLI --seed conflict against valid save
        Path validFile = tempDir.resolve("valid_seed_check.json");
        assertTrue(store.save(validFile, liveWorld.exportWorldSaveSnapshot()).isSuccess());
        EngineConfig conflictCfg = new EngineConfig.Builder()
                .seed(999999L)
                .worldSavePath(validFile.toString())
                .build();
        assertEquals(WorldSaveResult.Status.SEED_MISMATCH,
                SpellStormGame.preflightWorldSave(conflictCfg).getStatus());
        assertArrayEquals(validBytes, Files.readAllBytes(validFile));
    }

    @Test
    @DisplayName("5. Fault injection on atomic save preserves prior valid save, cleans own temp file & keeps sibling files")
    void testAtomicSaveFaultInjectionPreservesPreviousSave(@TempDir Path tempDir) throws Exception {
        Path saveFile = tempDir.resolve("world_atomic.json");
        Path siblingKeep = tempDir.resolve("other_user_file.txt");
        Files.writeString(siblingKeep, "keep-me", StandardCharsets.UTF_8);

        ChunkManagerImpl cm1 = new ChunkManagerImpl(SEED, 32);
        InfiniteWorld w1 = new InfiniteWorld(cm1);
        assertTrue(w1.recordTileEdit(4, 4, TileType.DIRT).isAccepted());
        WorldSaveSnapshot v1Snap = w1.exportWorldSaveSnapshot();

        WorldSaveStore realStore = new WorldSaveStore();
        assertTrue(realStore.save(saveFile, v1Snap).isSuccess());
        byte[] goodV1Bytes = Files.readAllBytes(saveFile);

        assertTrue(w1.recordTileEdit(8, 8, TileType.STONE).isAccepted());
        WorldSaveSnapshot v2Snap = w1.exportWorldSaveSnapshot();

        // Inject failures: (a) writeAllAndSync throws IOException, (b) atomicReplace throws AtomicMoveNotSupportedException
        AtomicInteger deletedTmpCount = new AtomicInteger(0);
        WorldSaveStore.FileOperations failingWriteOps = new WorldSaveStore.FileOperations() {
            @Override
            public void ensureParentDirectory(Path parent) throws IOException {
                WorldSaveStore.NIO_OPS.ensureParentDirectory(parent);
            }

            @Override
            public Path createSiblingTempFile(Path parent, String prefix, String suffix) throws IOException {
                return WorldSaveStore.NIO_OPS.createSiblingTempFile(parent, prefix, suffix);
            }

            @Override
            public void writeAllAndSync(Path tempFile, byte[] payload) throws IOException {
                throw new IOException("Simulated disk full mid-write");
            }

            @Override
            public void atomicReplace(Path tempFile, Path targetFile) throws IOException {
                WorldSaveStore.NIO_OPS.atomicReplace(tempFile, targetFile);
            }

            @Override
            public void deleteIfExists(Path file) throws IOException {
                deletedTmpCount.incrementAndGet();
                WorldSaveStore.NIO_OPS.deleteIfExists(file);
            }
        };

        WorldSaveStore failingStore = new WorldSaveStore(failingWriteOps);
        WorldSaveResult failWrite = failingStore.save(saveFile, v2Snap);
        assertEquals(WorldSaveResult.Status.IO_ERROR, failWrite.getStatus());
        assertEquals(1, deletedTmpCount.get());
        assertArrayEquals(goodV1Bytes, Files.readAllBytes(saveFile), "Prior valid save must survive failed write intact");
        assertTrue(realStore.load(saveFile).isSuccess());
        assertEquals("keep-me", Files.readString(siblingKeep, StandardCharsets.UTF_8));
        assertEquals(2, Files.list(tempDir).count(), "Only target save & unrelated sibling should exist after temp cleanup");

        // Atomic move unsupported failure
        WorldSaveStore unsupportedMoveStore = new WorldSaveStore(new WorldSaveStore.FileOperations() {
            @Override
            public void ensureParentDirectory(Path parent) throws IOException {
                WorldSaveStore.NIO_OPS.ensureParentDirectory(parent);
            }

            @Override
            public Path createSiblingTempFile(Path parent, String prefix, String suffix) throws IOException {
                return WorldSaveStore.NIO_OPS.createSiblingTempFile(parent, prefix, suffix);
            }

            @Override
            public void writeAllAndSync(Path tempFile, byte[] payload) throws IOException {
                WorldSaveStore.NIO_OPS.writeAllAndSync(tempFile, payload);
            }

            @Override
            public void atomicReplace(Path tempFile, Path targetFile) throws IOException {
                throw new AtomicMoveNotSupportedException(tempFile.toString(), targetFile.toString(), "No atomic move");
            }

            @Override
            public void deleteIfExists(Path file) throws IOException {
                WorldSaveStore.NIO_OPS.deleteIfExists(file);
            }
        });
        assertEquals(WorldSaveResult.Status.ATOMIC_MOVE_UNSUPPORTED,
                unsupportedMoveStore.save(saveFile, v2Snap).getStatus());
        assertArrayEquals(goodV1Bytes, Files.readAllBytes(saveFile));
        assertEquals(2, Files.list(tempDir).count());
    }

    @Test
    @DisplayName("6. RT-010: invalid save/merge/import payloads rejected pre-publish while preserving existing files, absent paths & valid empty stateData")
    void testRt010SymmetricSaveValidationPreservesExistingFilesAndAbsentPaths(@TempDir Path tempDir) throws Exception {
        WorldSaveStore store = new WorldSaveStore();
        ChunkManagerImpl writerMgr = new ChunkManagerImpl(SEED, 64);
        InfiniteWorld writerWorld = new InfiniteWorld(writerMgr);
        assertTrue(writerWorld.recordTileEdit(5, 5, TileType.STONE).isAccepted());
        WorldSaveSnapshot baselineSnap = writerWorld.exportWorldSaveSnapshot();

        Path validFile = tempDir.resolve("rt010_existing.json");
        assertTrue(store.save(validFile, baselineSnap).isSuccess());
        byte[] expectedBytes = Files.readAllBytes(validFile);
        byte[] expectedSha = java.security.MessageDigest.getInstance("SHA-256").digest(expectedBytes);

        // 1. All 4 probe failure shapes + unsupported headers + bad DTO fields + duplicate chunk
        ChunkDelta emptyEntityDelta = ChunkDelta.versioned(ChunkKey.of(0, 0), SEED);
        emptyEntityDelta.addPersistentEntity(new ChunkDelta.SavedEntityState("", 1f, 2f, 3f, "idle"));

        ChunkDelta emptyPickupDelta = ChunkDelta.versioned(ChunkKey.of(-2, -9), SEED);
        emptyPickupDelta.addPersistentPickup(new ChunkDelta.SavedPickup(1f, 2f, "", 3));

        ChunkDelta nanPickupDelta = ChunkDelta.versioned(ChunkKey.of(1, 0), SEED);
        nanPickupDelta.addPersistentPickup(new ChunkDelta.SavedPickup(Float.NaN, 2f, "EXP_GEM", 3));

        ChunkDelta infEntityDelta = ChunkDelta.versioned(ChunkKey.of(0, 1), SEED);
        infEntityDelta.addPersistentEntity(new ChunkDelta.SavedEntityState("e1", 1f, 2f, Float.POSITIVE_INFINITY, "OK"));

        ChunkDelta nullStateDelta = ChunkDelta.versioned(ChunkKey.of(2, 0), SEED);
        nullStateDelta.addPersistentEntity(new ChunkDelta.SavedEntityState("e2", 1f, 2f, 10f, null));

        ChunkDelta overlongTypeDelta = ChunkDelta.versioned(ChunkKey.of(3, 0), SEED);
        overlongTypeDelta.addPersistentPickup(new ChunkDelta.SavedPickup(
                1f, 2f, "X".repeat(WorldSaveCodec.MAX_STRING_LEN + 1), 1));

        List<WorldSaveSnapshot> invalidSnapshots = List.of(
                new WorldSaveSnapshot(SEED, TerrainGenerator.GENERATION_VERSION,
                        AncientRuinsLandmarkPlanner.TEMPLATE_VERSION, ChunkDelta.CURRENT_SCHEMA_VERSION,
                        List.of(emptyEntityDelta)),
                new WorldSaveSnapshot(SEED, TerrainGenerator.GENERATION_VERSION,
                        AncientRuinsLandmarkPlanner.TEMPLATE_VERSION, ChunkDelta.CURRENT_SCHEMA_VERSION,
                        List.of(emptyPickupDelta)),
                new WorldSaveSnapshot(SEED, TerrainGenerator.SUPPORTED_MAX_GENERATION_VERSION + 1,
                        AncientRuinsLandmarkPlanner.TEMPLATE_VERSION, ChunkDelta.CURRENT_SCHEMA_VERSION,
                        List.of()),
                new WorldSaveSnapshot(SEED, TerrainGenerator.GENERATION_VERSION,
                        AncientRuinsLandmarkPlanner.TEMPLATE_VERSION + 1, ChunkDelta.CURRENT_SCHEMA_VERSION,
                        List.of()),
                new WorldSaveSnapshot(WorldSaveSnapshot.FORMAT_VERSION + 1, WorldSaveSnapshot.WORLD_MODE_INFINITE,
                        SEED, TerrainGenerator.GENERATION_VERSION,
                        AncientRuinsLandmarkPlanner.TEMPLATE_VERSION, ChunkDelta.CURRENT_SCHEMA_VERSION,
                        List.of()),
                new WorldSaveSnapshot(WorldSaveSnapshot.FORMAT_VERSION, "TILE_MAP",
                        SEED, TerrainGenerator.GENERATION_VERSION,
                        AncientRuinsLandmarkPlanner.TEMPLATE_VERSION, ChunkDelta.CURRENT_SCHEMA_VERSION,
                        List.of()),
                new WorldSaveSnapshot(WorldSaveSnapshot.FORMAT_VERSION, WorldSaveSnapshot.WORLD_MODE_INFINITE,
                        SEED, TerrainGenerator.GENERATION_VERSION,
                        AncientRuinsLandmarkPlanner.TEMPLATE_VERSION, ChunkDelta.LEGACY_SCHEMA_VERSION,
                        List.of()),
                new WorldSaveSnapshot(SEED, TerrainGenerator.GENERATION_VERSION,
                        AncientRuinsLandmarkPlanner.TEMPLATE_VERSION, ChunkDelta.CURRENT_SCHEMA_VERSION,
                        List.of(nanPickupDelta)),
                new WorldSaveSnapshot(SEED, TerrainGenerator.GENERATION_VERSION,
                        AncientRuinsLandmarkPlanner.TEMPLATE_VERSION, ChunkDelta.CURRENT_SCHEMA_VERSION,
                        List.of(infEntityDelta)),
                new WorldSaveSnapshot(SEED, TerrainGenerator.GENERATION_VERSION,
                        AncientRuinsLandmarkPlanner.TEMPLATE_VERSION, ChunkDelta.CURRENT_SCHEMA_VERSION,
                        List.of(nullStateDelta)),
                new WorldSaveSnapshot(SEED, TerrainGenerator.GENERATION_VERSION,
                        AncientRuinsLandmarkPlanner.TEMPLATE_VERSION, ChunkDelta.CURRENT_SCHEMA_VERSION,
                        List.of(overlongTypeDelta)),
                new WorldSaveSnapshot(SEED, TerrainGenerator.GENERATION_VERSION,
                        AncientRuinsLandmarkPlanner.TEMPLATE_VERSION, ChunkDelta.CURRENT_SCHEMA_VERSION,
                        List.of(createSampleTileDelta(4, 4, SEED), createSampleTileDelta(4, 4, SEED)))
        );

        WorldSaveResult.Status[] expectedStatuses = new WorldSaveResult.Status[]{
                WorldSaveResult.Status.INVALID_PAYLOAD,
                WorldSaveResult.Status.INVALID_PAYLOAD,
                WorldSaveResult.Status.GENERATION_VERSION_MISMATCH,
                WorldSaveResult.Status.TEMPLATE_VERSION_MISMATCH,
                WorldSaveResult.Status.UNSUPPORTED_FORMAT_VERSION,
                WorldSaveResult.Status.UNSUPPORTED_WORLD_MODE,
                WorldSaveResult.Status.UNSUPPORTED_DELTA_SCHEMA,
                WorldSaveResult.Status.INVALID_PAYLOAD,
                WorldSaveResult.Status.INVALID_PAYLOAD,
                WorldSaveResult.Status.INVALID_PAYLOAD,
                WorldSaveResult.Status.INVALID_PAYLOAD,
                WorldSaveResult.Status.DUPLICATE_CHUNK_RECORD
        };

        for (int i = 0; i < invalidSnapshots.size(); i++) {
            WorldSaveSnapshot badSnap = invalidSnapshots.get(i);
            WorldSaveResult.Status expectedStatus = expectedStatuses[i];

            assertThrows(IllegalArgumentException.class, () -> WorldSaveCodec.encode(badSnap),
                    "encode() must throw on invalid snapshot #" + i);

            WorldSaveResult failExisting = store.save(validFile, badSnap);
            assertEquals(expectedStatus, failExisting.getStatus(), "Unexpected save status for case #" + i);
            assertFalse(failExisting.isSuccess());
            assertArrayEquals(expectedBytes, Files.readAllBytes(validFile),
                    "Existing valid save bytes must remain untouched for case #" + i);
            assertArrayEquals(expectedSha,
                    java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(validFile)));

            WorldSaveResult reloaded = store.load(validFile);
            assertTrue(reloaded.isSuccess(), "Valid save must still load after rejected write #" + i);
            assertEquals(TileType.STONE, reloaded.getSnapshot().getChunks().get(0).getTileModification(5, 5));

            Path absentParent = tempDir.resolve("absent_dir_" + i);
            Path absentTarget = absentParent.resolve("never_created.json");
            WorldSaveResult failAbsent = store.save(absentTarget, badSnap);
            assertEquals(expectedStatus, failAbsent.getStatus(), "Unexpected absent-path status for case #" + i);
            assertFalse(Files.exists(absentTarget), "Invalid save must not create target file");
            assertFalse(Files.exists(absentParent), "Invalid save must not even create parent directory");
        }
        assertEquals(1, Files.list(tempDir).count(), "Zero temp files or stray directories allowed in save dir");

        // 2. Valid empty stateData + omitted vs empty snapshots + ID64 + tile parity still round-trips
        ChunkDelta validEmptyStateChunk = ChunkDelta.versioned(ChunkKey.of(-1, 2), SEED);
        validEmptyStateChunk.recordTileChange(7, 8, (byte) TileType.WATER.getId());
        validEmptyStateChunk.recordObstacleRemovedById(0xFEDCBA9876543210L);
        validEmptyStateChunk.addPersistentEntity(new ChunkDelta.SavedEntityState("fixture", 1f, 2f, 3f, ""));
        ChunkDelta emptyPickupsChunk = ChunkDelta.versioned(ChunkKey.of(0, 2), SEED);
        emptyPickupsChunk.replacePersistentPickups(List.of());

        Path parityFile = tempDir.resolve("valid_parity.json");
        WorldSaveSnapshot paritySnap = new WorldSaveSnapshot(
                SEED, TerrainGenerator.GENERATION_VERSION,
                AncientRuinsLandmarkPlanner.TEMPLATE_VERSION, ChunkDelta.CURRENT_SCHEMA_VERSION,
                List.of(validEmptyStateChunk, emptyPickupsChunk));
        assertTrue(store.save(parityFile, paritySnap).isSuccess());
        WorldSaveResult parityLoad = store.load(parityFile);
        assertTrue(parityLoad.isSuccess());
        assertEquals(2, parityLoad.getSnapshot().getChunks().size());
        ChunkDelta loaded0 = parityLoad.getSnapshot().getChunks().get(0);
        assertEquals("", loaded0.getPersistentEntities().get(0).stateData());
        assertFalse(loaded0.hasPickupSnapshot());
        assertTrue(loaded0.isObstacleIdRemoved(0xFEDCBA9876543210L));
        assertEquals(TileType.WATER, loaded0.getTileModification(7, 8));
        ChunkDelta loaded1 = parityLoad.getSnapshot().getChunks().get(1);
        assertTrue(loaded1.hasPickupSnapshot());
        assertTrue(loaded1.getPersistentPickups().isEmpty());
        assertFalse(loaded1.hasEntitySnapshot());

        // 3. Mixed invalid mergeDelta / saveDeltaWithResult / direct applyDeltaWithResult must NOT mutate store or live chunk
        ChunkManagerImpl liveMgr = new ChunkManagerImpl(SEED, 64);
        InfiniteWorld liveWorld = new InfiniteWorld(liveMgr);
        assertTrue(liveWorld.recordTileEdit(5, 5, TileType.WATER).isAccepted());
        Chunk residentZeroZero = liveMgr.getChunk(0, 0);
        assertEquals(TileType.WATER, residentZeroZero.getLocalTile(5, 5));

        TileType before1010 = liveWorld.getTile(10, 10);
        TileType edit1010 = (before1010 == TileType.BRIDGE_H) ? TileType.WATER : TileType.BRIDGE_H;
        ChunkDelta mixedMergeBadEntity = ChunkDelta.versioned(ChunkKey.of(0, 0), SEED);
        mixedMergeBadEntity.recordTileChange(10, 10, (byte) edit1010.getId());
        mixedMergeBadEntity.addPersistentEntity(new ChunkDelta.SavedEntityState("", 1f, 2f, 3f, "idle"));
        assertEquals(ChunkDeltaResult.Status.REJECTED_INVALID_DELTA, liveMgr.mergeDelta(mixedMergeBadEntity).getStatus());
        assertEquals(TileType.WATER, liveWorld.getTile(5, 5));
        assertEquals(before1010, liveWorld.getTile(10, 10));
        assertNull(liveMgr.getDelta(ChunkKey.of(0, 0)).getTileModification(10, 10));

        TileType before1111 = residentZeroZero.getLocalTile(11, 11);
        TileType edit1111 = (before1111 == TileType.BRIDGE_V) ? TileType.DIRT : TileType.BRIDGE_V;
        ChunkDelta mixedSaveBadPickup = ChunkDelta.versioned(ChunkKey.of(0, 0), SEED);
        mixedSaveBadPickup.recordTileChange(11, 11, (byte) edit1111.getId());
        mixedSaveBadPickup.addPersistentPickup(new ChunkDelta.SavedPickup(1f, 2f, "", 5));
        assertEquals(ChunkDeltaResult.Status.REJECTED_INVALID_DELTA,
                liveMgr.saveDeltaWithResult(mixedSaveBadPickup).getStatus());
        assertEquals(ChunkDeltaResult.Status.REJECTED_INVALID_DELTA,
                residentZeroZero.applyDeltaWithResult(mixedSaveBadPickup).getStatus());
        assertEquals(before1111, residentZeroZero.getLocalTile(11, 11));
        assertEquals(TileType.WATER, liveWorld.getTile(5, 5));

        // 4. Mixed invalid importWorldSaveSnapshot (Chunk A valid + Chunk B invalid) must reject all-or-nothing
        ChunkDelta validChunkA = ChunkDelta.versioned(ChunkKey.of(1, 0), SEED);
        validChunkA.recordTileChange(6, 6, (byte) TileType.DIRT.getId());
        WorldSaveSnapshot mixedBadEntityImport = new WorldSaveSnapshot(
                SEED, TerrainGenerator.GENERATION_VERSION,
                AncientRuinsLandmarkPlanner.TEMPLATE_VERSION, ChunkDelta.CURRENT_SCHEMA_VERSION,
                List.of(validChunkA, emptyEntityDelta));
        WorldSaveResult importRes1 = liveWorld.importWorldSaveSnapshot(mixedBadEntityImport);
        assertEquals(WorldSaveResult.Status.INVALID_PAYLOAD, importRes1.getStatus());
        assertEquals(1, liveMgr.getDeltaCount(), "Failed mixed import must not half-publish valid Chunk A");
        assertNull(liveMgr.getDelta(ChunkKey.of(1, 0)));
        assertEquals(TileType.WATER, liveWorld.getTile(5, 5));

        WorldSaveSnapshot mixedBadPickupImport = new WorldSaveSnapshot(
                SEED, TerrainGenerator.GENERATION_VERSION,
                AncientRuinsLandmarkPlanner.TEMPLATE_VERSION, ChunkDelta.CURRENT_SCHEMA_VERSION,
                List.of(validChunkA, emptyPickupDelta));
        WorldSaveResult importRes2 = liveWorld.importWorldSaveSnapshot(mixedBadPickupImport);
        assertEquals(WorldSaveResult.Status.INVALID_PAYLOAD, importRes2.getStatus());
        assertEquals(1, liveMgr.getDeltaCount());
        assertNull(liveMgr.getDelta(ChunkKey.of(1, 0)));
    }

    private static ChunkDelta createSampleTileDelta(int cx, int cy, long seed) {
        ChunkDelta d = ChunkDelta.versioned(ChunkKey.of(cx, cy), seed);
        d.recordTileChange(2, 3, (byte) TileType.DIRT.getId());
        return d;
    }

    private static ChunkDelta createSampleRemovalDelta(int cx, int cy, long seed, long id) {
        ChunkDelta d = ChunkDelta.versioned(ChunkKey.of(cx, cy), seed);
        d.recordObstacleRemovedById(id);
        return d;
    }
}
