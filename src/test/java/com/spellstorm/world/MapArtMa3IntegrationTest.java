package com.spellstorm.world;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.Texture.TextureFilter;
import com.badlogic.gdx.graphics.Texture.TextureWrap;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.math.Rectangle;
import com.spellstorm.HeadlessTestRunner;
import com.spellstorm.assets.AssetRegistry.TextureId;
import com.spellstorm.assets.BiomeArtRegistry;
import com.spellstorm.assets.BiomeArtRegistry.BiomeAtlasId;
import com.spellstorm.assets.BiomeArtRegistry.BiomePropId;
import com.spellstorm.assets.BiomeArtRegistry.BiomePropVisual;
import com.spellstorm.assets.TextureManager;
import com.spellstorm.camera.GameCamera;
import com.spellstorm.core.GameScreen;
import com.spellstorm.core.GameScreen.DepthSortedEntry;
import com.spellstorm.core.GameScreen.RenderableKind;
import com.spellstorm.entities.Player;
import com.spellstorm.math.Vector2D;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.lang.reflect.Proxy;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("MA.3 / SS-045: Biome Atlas Loader, 3x3 Motif, 12-Frame Transitions, Culling & Physics Invariance")
public class MapArtMa3IntegrationTest {

    private static final long SEED = 20261115L;

    @BeforeAll
    static void initHeadless() {
        HeadlessTestRunner.init();
    }

    @Test
    @DisplayName("1. Runtime biome atlases load all 149 frames with Nearest/ClampToEdge, scrub gap=2px, and idempotent dispose")
    void testBiomeAtlasLoaderAndMetadataContract() {
        TextureManager tm = new TextureManager();
        try {
            tm.loadAll();
            assertEquals(36, TextureId.values().length, "Canonical TextureId count must stay 36");
            assertEquals(31, TextureManager.getAllSheetIds().size(), "Canonical SpriteSheetId count must stay 31");
            assertTrue(tm.hasBiomeAtlases(), "MA.3 biome atlases must load cleanly");

            for (BiomeAtlasId id : BiomeAtlasId.values()) {
                Texture tex = tm.getBiomeAtlasTexture(id);
                assertNotNull(tex, "Atlas texture missing: " + id);
                assertEquals(TextureFilter.Nearest, tex.getMinFilter(), "Nearest minFilter required on " + id);
                assertEquals(TextureFilter.Nearest, tex.getMagFilter(), "Nearest magFilter required on " + id);
                assertEquals(TextureWrap.ClampToEdge, tex.getUWrap(), "ClampToEdge U wrap required on " + id);
                assertEquals(TextureWrap.ClampToEdge, tex.getVWrap(), "ClampToEdge V wrap required on " + id);
            }

            int totalRegions = 0;
            for (BiomeType biome : BiomeType.values()) {
                for (int g = 0; g < BiomeArtRegistry.BIOME_GROUND_FRAME_COUNT; g++) {
                    TextureRegion reg = tm.getBiomeGroundRegion(biome, g);
                    assertNotNull(reg);
                    assertEquals(32, reg.getRegionWidth());
                    assertEquals(32, reg.getRegionHeight());
                    totalRegions++;
                }
                for (int m = 0; m < BiomeArtRegistry.BIOME_MOTIF_FRAME_COUNT; m++) {
                    TextureRegion reg = tm.getBiomeMotifRegion(biome, m);
                    assertNotNull(reg);
                    assertEquals(32, reg.getRegionWidth());
                    assertEquals(32, reg.getRegionHeight());
                    totalRegions++;
                }
                for (int t = 0; t < BiomeArtRegistry.BIOME_TRANSITION_FRAME_COUNT; t++) {
                    TextureRegion reg = tm.getBiomeTransitionRegion(biome, t);
                    assertNotNull(reg);
                    assertEquals(32, reg.getRegionWidth());
                    assertEquals(32, reg.getRegionHeight());
                    totalRegions++;
                }
            }

            assertEquals(24, BiomePropId.values().length);
            for (BiomePropId propId : BiomePropId.values()) {
                BiomePropVisual visual = tm.getBiomePropVisual(propId);
                assertNotNull(visual, "Missing prop visual: " + propId);
                assertEquals(propId.getWidth(), visual.getWidth());
                assertEquals(propId.getHeight(), visual.getHeight());
                assertEquals(propId.getWidth(), visual.getRegion().getRegionWidth());
                assertEquals(propId.getHeight(), visual.getRegion().getRegionHeight());
                assertEquals(propId == BiomePropId.TUNDRA_FROST_SCRUB ? 2 : 0, visual.getGroundingOffsetY());
                totalRegions++;
            }
            assertEquals(149, totalRegions, "Expected 5*(4+9+12)+24 = 149 runtime biome atlas regions");

            // Disabling falls back cleanly without throwing
            tm.setBiomeAtlasesEnabled(false);
            assertFalse(tm.hasBiomeAtlases());
            assertNull(tm.getBiomeGroundRegion(BiomeType.FOREST, 0));
            assertNull(tm.getBiomePropVisual(BiomePropId.FOREST_CANOPY_TREE));
        } finally {
            tm.dispose();
            assertFalse(tm.hasBiomeAtlases());
            assertDoesNotThrow(tm::dispose);
        }
    }

    @Test
    @DisplayName("2. Coherent 3x3 motifs use floorDiv/floorMod across negative seams, never scatter, and fall back on F.1 edits")
    void testMotifCoherenceNegativeSeamsAndDeltaFallback() {
        ChunkManagerImpl cm = new ChunkManagerImpl(SEED, 64);
        InfiniteWorld world = new InfiniteWorld(cm);
        TerrainGenerator gen = cm.getTerrainGenerator();
        Autotiler autotiler = world.getAutotiler();

        int verifiedMotifGroups = 0;
        ChunkImpl motifChunk = null;
        int motifLx = -1;
        int motifLy = -1;

        // Check both positive and negative chunk ranges
        int[][] probeChunks = {{0, 0}, {-1, -1}, {-2, 1}, {3, -2}, {5, 5}, {-5, -4}};
        for (int[] cCoords : probeChunks) {
            ChunkImpl chunk = (ChunkImpl) cm.getChunk(cCoords[0], cCoords[1]);
            chunk.prepareRenderCache(autotiler, world);

            for (int ly = 0; ly < Chunk.CHUNK_TILES; ly++) {
                for (int lx = 0; lx < Chunk.CHUNK_TILES; lx++) {
                    int gx = (int) ChunkKey.chunkLocalToGlobalTileX(cCoords[0], lx);
                    int gy = (int) ChunkKey.chunkLocalToGlobalTileY(cCoords[1], ly);
                    TileType t = chunk.getLocalTile(lx, ly);
                    int atlas = chunk.getCachedBiomeGroundAtlas(lx, ly);
                    int frame = chunk.getCachedBiomeGroundFrame(lx, ly);

                    if (t == TileType.WATER || t.isBridge()) {
                        assertEquals(-1, atlas, "WATER/BRIDGE must use canonical fallback");
                    } else if (t == TileType.DIRT) {
                        assertEquals(gen.getBiome(gx, gy).ordinal(), atlas);
                        assertEquals(BiomeArtRegistry.GROUND_FILL, frame);
                    } else if (frame >= BiomeArtRegistry.BIOME_GROUND_FRAME_COUNT) {
                        // Motif tile: verify ALL 9 tiles of its floorDiv 3x3 group share same biome & valid ordered cell index
                        int mx = Math.floorDiv(gx, 3);
                        int my = Math.floorDiv(gy, 3);
                        int expectedCell = Math.floorMod(gy, 3) * 3 + Math.floorMod(gx, 3);
                        assertEquals(expectedCell, frame - BiomeArtRegistry.BIOME_GROUND_FRAME_COUNT);
                        BiomeType expectedBiome = gen.getBiome(gx, gy);

                        for (int dy = 0; dy < 3; dy++) {
                            for (int dx = 0; dx < 3; dx++) {
                                int tx = mx * 3 + dx;
                                int ty = my * 3 + dy;
                                int cellIdx = BiomeTerrainAppearance.selectEligibleMotifFrame(
                                        gen, null, world, expectedBiome, tx, ty);
                                assertEquals(dy * 3 + dx, cellIdx,
                                        "3x3 group around (" + mx + "," + my + ") must be completely coherent");
                            }
                        }
                        verifiedMotifGroups++;
                        if (motifChunk == null && lx >= 2 && lx <= 29 && ly >= 2 && ly <= 29) {
                            motifChunk = chunk;
                            motifLx = lx;
                            motifLy = ly;
                        }
                    }
                }
            }
        }
        assertTrue(verifiedMotifGroups >= 20, "Must observe multiple intact 3x3 motifs across signed chunks");
        assertNotNull(motifChunk, "Expected at least one interior motif tile for F.1 mutation test");

        // Mutate 1 tile of the 3x3 motif group via F.1 ChunkDelta -> remaining 8 tiles must fall back cleanly to ground_0..2
        int mgx = (int) ChunkKey.chunkLocalToGlobalTileX(motifChunk.getChunkX(), motifLx);
        int mgy = (int) ChunkKey.chunkLocalToGlobalTileY(motifChunk.getChunkY(), motifLy);
        int anchorX = Math.floorDiv(mgx, 3) * 3;
        int anchorY = Math.floorDiv(mgy, 3) * 3;

        world.recordTileEdit(anchorX, anchorY, TileType.DIRT);
        for (int dy = 0; dy < 3; dy++) {
            for (int dx = 0; dx < 3; dx++) {
                int gx = anchorX + dx;
                int gy = anchorY + dy;
                ChunkImpl ownerChunk = (ChunkImpl) cm.getChunk(ChunkKey.tileToChunkX(gx), ChunkKey.tileToChunkY(gy));
                ownerChunk.prepareRenderCache(autotiler, world);
                int slx = ChunkKey.localTileX(gx);
                int sly = ChunkKey.localTileY(gy);
                int frame = ownerChunk.getCachedBiomeGroundFrame(slx, sly);
                if (dx == 0 && dy == 0) {
                    assertEquals(BiomeArtRegistry.GROUND_FILL, frame);
                } else {
                    assertTrue(frame >= BiomeArtRegistry.GROUND_BASE && frame <= BiomeArtRegistry.GROUND_VAR2,
                            "Partial 3x3 motif must fall back cleanly to single-tile ground variant, never partial motif: " + frame);
                }
            }
        }
    }

    @Test
    @DisplayName("3. Cross-chunk 3x3 motif and diagonal inner-corner border invalidation work cleanly on 2-tile border & corner edits")
    void testCrossChunkTwoTileMotifAndDiagonalBorderInvalidation() {
        TerrainGenerator gen = new TerrainGenerator(SEED);
        ChunkManagerImpl manager = new ChunkManagerImpl(SEED, 64);
        InfiniteWorld world = new InfiniteWorld(manager);
        Autotiler tiler = world.getAutotiler();
        gen = manager.getTerrainGenerator();

        // Locate a 3x3 motif straddling a chunk seam (e.g. gx=-33..-31 spanning chunk -2 and chunk -1, or gx=30..32 spanning chunk 0 and chunk 1)
        int foundGx = Integer.MIN_VALUE;
        int foundGy = Integer.MIN_VALUE;
        for (int my = -120; my <= 120 && foundGx == Integer.MIN_VALUE; my++) {
            int gy = my * 3;
            for (int seamGx : new int[]{-33, 30, 63, -66}) {
                BiomeType b = gen.getBiome(seamGx, gy);
                if (BiomeTerrainAppearance.selectEligibleMotifFrame(gen, null, null, b, seamGx, gy) >= 0) {
                    foundGx = seamGx;
                    foundGy = gy;
                    break;
                }
            }
        }
        assertNotEquals(Integer.MIN_VALUE, foundGx, "Must find a deterministic 3x3 motif straddling a chunk seam");
        // Verify cross-seam 3x3 motif invalidates neighbor chunk across seam when mutated
        int mutGx = foundGx + 2; // sits on opposite side of seam when anchor is 30 (->32 in chunk 1) or -33 (->-31 in chunk -1)
        ChunkImpl baseChunk = (ChunkImpl) manager.getChunk(ChunkKey.tileToChunkX(foundGx), ChunkKey.tileToChunkY(foundGy));
        ChunkImpl mutChunk = (ChunkImpl) manager.getChunk(ChunkKey.tileToChunkX(mutGx), ChunkKey.tileToChunkY(foundGy));
        assertNotEquals(baseChunk.getChunkKey(), mutChunk.getChunkKey());
        baseChunk.prepareRenderCache(tiler, world);
        assertTrue(baseChunk.getCachedBiomeGroundFrame(ChunkKey.localTileX(foundGx), ChunkKey.localTileY(foundGy))
                >= BiomeArtRegistry.BIOME_GROUND_FRAME_COUNT);
        mutChunk.setLocalTile(ChunkKey.localTileX(mutGx), ChunkKey.localTileY(foundGy), TileType.DIRT);
        assertFalse(baseChunk.isRenderCacheReady(), "Mutating 3x3 motif across chunk seam must invalidate base chunk cache");
        baseChunk.prepareRenderCache(tiler, world);
        assertTrue(baseChunk.getCachedBiomeGroundFrame(ChunkKey.localTileX(foundGx), ChunkKey.localTileY(foundGy))
                < BiomeArtRegistry.BIOME_GROUND_FRAME_COUNT);

        // Diagonal inner corner at chunk corner (0,0) local(0,0) when (-1,-1).local(31,31) mutates
        ChunkImpl c00 = (ChunkImpl) manager.getChunk(0, 0);
        ChunkImpl cDiag = (ChunkImpl) manager.getChunk(-1, -1);
        for (int ly = 0; ly < 4; ly++) {
            for (int lx = 0; lx < 4; lx++) {
                c00.setLocalTile(lx, ly, TileType.DIRT);
            }
        }
        cDiag.setLocalTile(31, 31, TileType.DIRT);
        c00.prepareRenderCache(tiler, world);
        assertEquals(0, c00.getCachedBiomeTransitionCountAt(0, 0));

        // Change diagonal neighbor corner tile (-1,-1).local(31,31) to primary tile -> inner_nw appears on c00(0,0)
        BiomeType nwBiome = gen.getBiome(-1, -1);
        cDiag.setLocalTile(31, 31, nwBiome.getPrimaryTile());
        assertFalse(c00.isRenderCacheReady(), "Diagonal corner mutation must invalidate adjacent diagonal chunk cache");
        c00.prepareRenderCache(tiler, world);
        assertTrue(c00.getCachedBiomeTransitionCountAt(0, 0) >= 1);

        // Test 2-tile-deep seam invalidation (`lx = 30` in (-1,0) affects (0,0) edge version)
        ChunkImpl cLeft = (ChunkImpl) manager.getChunk(-1, 0);
        long prevEastVer = cLeft.getBorderEdgeVersion(Chunk.EDGE_E);
        cLeft.setLocalTile(30, 5, TileType.DIRT);
        assertNotEquals(prevEastVer, cLeft.getBorderEdgeVersion(Chunk.EDGE_E),
                "2-tile inner border mutation lx=30 must bump EAST border version");
        assertFalse(c00.isRenderCacheReady(), "Chunk (0,0) must detect 2-tile-deep EAST border bump on (-1,0)");
    }

    @Test
    @DisplayName("4. 12-frame transition emission covers all 16 cardinal masks and diagonal inner corners without gaps or bridge overlap")
    void testExhaustive12FrameTransitionMasksAndSaddles() {
        BiomeTerrainAppearance.TransitionScratch scratch = new BiomeTerrainAppearance.TransitionScratch();
        int forestOrd = BiomeType.FOREST.ordinal();

        for (int cardMask = 0; cardMask < 16; cardMask++) {
            scratch.clear();
            BiomeTerrainAppearance.emitFramesForMask(forestOrd, cardMask, 0, scratch);
            if (cardMask == 0) {
                assertEquals(0, scratch.count);
            } else {
                assertTrue(scratch.count == 1 || scratch.count == 2,
                        "Cardinal mask " + cardMask + " must emit 1 or 2 frames cleanly, got " + scratch.count);
                for (int i = 0; i < scratch.count; i++) {
                    assertTrue(scratch.outFrames[i] >= 0 && scratch.outFrames[i] < 8);
                }
            }
        }

        // Diagonal saddle NW + SE with cardMask = 0 -> emits inner_nw + inner_se
        scratch.clear();
        BiomeTerrainAppearance.emitFramesForMask(forestOrd, 0, (1 << 0) | (1 << 3), scratch);
        assertEquals(2, scratch.count);
        assertEquals(BiomeArtRegistry.TRANS_INNER_NW, scratch.outFrames[0]);
        assertEquals(BiomeArtRegistry.TRANS_INNER_SE, scratch.outFrames[1]);
    }

    @Test
    @DisplayName("5. Colliders, solidity, DecoType, and stableIds remain 100% invariant (none of the 8 differing manifest footprints override physics)")
    void testColliderAndStableIdInvarianceAcrossAllBiomesAndLandmarks() {
        TerrainGenerator gen = new TerrainGenerator(SEED);
        boolean sawLandmarkCluster = false;
        Set<BiomePropId> observedNaturalProps = EnumSet.noneOf(BiomePropId.class);

        for (int cy = -6; cy <= 6; cy++) {
            for (int cx = -6; cx <= 6; cx++) {
                ChunkImpl chunk = new ChunkImpl(cx, cy);
                gen.generateChunk(cx, cy, chunk);
                for (int i = 0; i < chunk.getObstacleCount(); i++) {
                    Obstacle obs = chunk.getObstacle(i);
                    DecoType dt = obs.getType();
                    assertEquals(dt.isDefaultSolid() ? dt.getDefaultCollisionRadius() : 0.0f,
                            obs.getCollisionRadius(), 1e-6f,
                            "Collider radius must follow DecoType, NEVER MA.2 art manifest for " + obs.getVisualPropId());
                    assertEquals(dt.getCollisionOffsetX(), obs.getCollisionOffset().x, 1e-6f);
                    assertEquals(dt.getCollisionOffsetY(), obs.getCollisionOffset().y, 1e-6f);
                    assertTrue(obs.hasStableId());
                    if (obs.isLandmarkProp()) {
                        sawLandmarkCluster = true;
                    }
                    if (obs.getVisualPropId() != null) {
                        observedNaturalProps.add(obs.getVisualPropId());
                    }
                }
            }
        }
        assertTrue(sawLandmarkCluster);
        assertTrue(observedNaturalProps.contains(BiomePropId.FOREST_CANOPY_TREE));
        assertTrue(observedNaturalProps.contains(BiomePropId.RUINS_BROKEN_PILLAR));

        // Verify all 24 BiomePropId values are deterministically reachable via BiomePropAppearance.resolve(...)
        Set<BiomePropId> resolverReachable = EnumSet.noneOf(BiomePropId.class);
        for (BiomeType b : BiomeType.values()) {
            for (DecoType dt : DecoType.values()) {
                for (int k = 0; k < 64; k++) {
                    long syntheticId = 0x9E3779B97F4A7C15L * (k + 1L) + dt.getId();
                    BiomePropId n = BiomePropAppearance.resolve(b, dt, syntheticId, false);
                    if (n != null) resolverReachable.add(n);
                    BiomePropId l = BiomePropAppearance.resolve(b, dt, syntheticId, true);
                    if (l != null) resolverReachable.add(l);
                }
            }
        }
        assertEquals(24, resolverReachable.size(), "All 24 MA.2 props must be mapped in BiomePropAppearance");

        // Desert ROCK keeps solid stone visual (PLAINS_FIELD_STONE), never soft scrub
        assertEquals(BiomePropId.PLAINS_FIELD_STONE,
                BiomePropAppearance.resolve(BiomeType.DESERT, DecoType.ROCK, 123L, false));
        // Tundra frost scrub grounding offset shifts effective visual bounds only, leaving position untouched
        Obstacle scrub = new Obstacle(DecoType.BUSH, 100.0f, 200.0f, false, 7L, false, BiomePropId.TUNDRA_FROST_SCRUB);
        assertEquals(200.0f, scrub.getPosition().y, 1e-6f);
        Rectangle eff = scrub.computeEffectiveVisualBounds(new Rectangle());
        assertEquals(100.0f - 18.0f, eff.x, 1e-6f);
        assertEquals(200.0f - 32.0f + 2.0f, eff.y, 1e-6f);
        assertEquals(36.0f, eff.width, 1e-6f);
        assertEquals(32.0f, eff.height, 1e-6f); // spans canonical [180..200] U visual [170..202] = [170..202] -> h=32
    }

    @Test
    @DisplayName("6. Visual-bounds culling keeps 48x64 canopy visible after feet leave camera and Y-depth anchors at ground contact")
    void testVisualBoundsCullingAndYDepthSorting() {
        // Place 48x64 forest_canopy_tree in chunk (0, 1) just below seam at localY = 2.0 -> world (500, 1026)
        // Visual canopy spans y=[962..1026], while canonical deco spans y=[978..1026], feet at y=1026.
        // Camera spans y=[600..970]: feet & canonical top (978) are BELOW camera bottom 970, yet 48x64 canopy top 962 is INSIDE camera!
        ChunkImpl chunk = new ChunkImpl(0, 1);
        Obstacle canopyTree = new Obstacle(
                DecoType.TREE_OAK, 500.0f, 2.0f, true, 999L, false, BiomePropId.FOREST_CANOPY_TREE);
        chunk.addObstacle(canopyTree);

        ChunkManager cm = new ChunkManagerImpl((cx, cy) -> (cx == 0 && cy == 1) ? chunk : new ChunkImpl(cx, cy), 64);
        InfiniteWorld world = new InfiniteWorld(cm, new FloatingOriginManager());
        GameCamera camera = new GameCamera(1280.0f, 370.0f);
        camera.setClampingEnabled(false);
        camera.setZoom(1.0f);
        camera.snapTo(500.0f, 785.0f); // visible Y = [600, 970]
        cm.updateStreaming(new Vector2D(500.0f, 785.0f), camera);

        List<Obstacle> visible = world.getVisibleObstacles(camera);
        assertEquals(1, visible.size(), "Effective visual bounds culling must retain 48x64 tree canopy");

        List<DepthSortedEntry> entries = GameScreen.buildYDepthSortedEntries(
                visible, List.of(), new Player(new Vector2D(500.0f, 990.0f), 100f, 0f, 200f, 16f), camera);
        assertEquals(2, entries.size());
        assertEquals(RenderableKind.PLAYER, entries.get(0).getKind(), "Player north of tree anchor renders behind canopy");
        assertEquals(RenderableKind.OBSTACLE, entries.get(1).getKind());

        List<DepthSortedEntry> southEntries = GameScreen.buildYDepthSortedEntries(
                visible, List.of(), new Player(new Vector2D(500.0f, 1040.0f), 100f, 0f, 200f, 16f), camera);
        assertEquals(2, southEntries.size());
        assertEquals(RenderableKind.OBSTACLE, southEntries.get(0).getKind());
        assertEquals(RenderableKind.PLAYER, southEntries.get(1).getKind(), "Player south of tree anchor renders in front");

        // Zero-allocation verify on steady-state getVisibleObstacles
        var bean = ManagementFactory.getThreadMXBean();
        if (bean instanceof com.sun.management.ThreadMXBean tBean && tBean.isThreadAllocatedMemorySupported()) {
            long tid = Thread.currentThread().threadId();
            tBean.getThreadAllocatedBytes(tid);
            for (int i = 0; i < 5000; i++) world.getVisibleObstacles(camera);
            // Warm the delta-measurement pair itself before checking steady state
            long warmBefore = tBean.getThreadAllocatedBytes(tid);
            long warmAfter = tBean.getThreadAllocatedBytes(tid);
            long overhead = Math.max(0L, warmAfter - warmBefore);

            long before = tBean.getThreadAllocatedBytes(tid);
            for (int i = 0; i < 1000; i++) world.getVisibleObstacles(camera);
            long after = tBean.getThreadAllocatedBytes(tid);
            assertEquals(0L, Math.max(0L, (after - before) - overhead),
                    "Steady-state getVisibleObstacles must allocate 0 bytes (raw delta=" + (after - before) + ")");
        }
    }

    // =========================================================================
    // SS-047 / RT-009: Non-Loading Stored Delta Appearance & Cache Invalidation
    // =========================================================================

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

    private static SpriteBatch createMockDrawBatch() {
        GL20 prevGl = Gdx.gl;
        GL20 prevGl20 = Gdx.gl20;
        AtomicInteger bufIds = new AtomicInteger(2000);
        GL20 safeGl = (GL20) Proxy.newProxyInstance(
                GL20.class.getClassLoader(),
                new Class<?>[]{GL20.class},
                (proxy, method, args) -> {
                    if ("glGenBuffer".equals(method.getName())) {
                        return bufIds.incrementAndGet();
                    }
                    return method.invoke(prevGl20, args);
                });
        Gdx.gl = safeGl;
        Gdx.gl20 = safeGl;
        try {
            return new SpriteBatch() {
                @Override
                public void draw(Texture texture, float x, float y, float width, float height,
                                 int srcX, int srcY, int srcWidth, int srcHeight,
                                 boolean flipX, boolean flipY) {
                    // No-op draw sink for allocation and query-count assertions
                }
            };
        } finally {
            Gdx.gl = prevGl;
            Gdx.gl20 = prevGl20;
        }
    }

    @Test
    @DisplayName("7. RT-009 Case 1: Resident edit -> clear/evict -> reload base only -> reload edited neighbor keeps identical motif & transition appearance")
    void testRt009ResidentEditEvictReloadBaseOnlyThenReloadNeighbor() {
        ChunkManagerImpl manager = new ChunkManagerImpl(SEED, 64);
        InfiniteWorld world = new InfiniteWorld(manager);
        TerrainGenerator gen = manager.getTerrainGenerator();
        Autotiler autotiler = world.getAutotiler();

        int[] anchor = findSeamMotifAnchor(gen);
        assertNotNull(anchor, "Must find negative/positive seam motif anchor");
        int ax = anchor[0];
        int ay = anchor[1];
        int bx = ChunkKey.tileToChunkX(ax);
        int by = ChunkKey.tileToChunkY(ay);
        int ex = ax + 2; // Opposite side of vertical chunk seam from anchor
        int ey = ay;
        int ecx = ChunkKey.tileToChunkX(ex);
        int ecy = ChunkKey.tileToChunkY(ey);
        assertNotEquals(bx, ecx, "Edit tile must reside in adjacent chunk across vertical seam");

        // 1. Load both chunks and apply resident F.1 tile edit to (ex, ey) -> DIRT
        ChunkImpl baseResident = (ChunkImpl) manager.getChunk(bx, by);
        manager.getChunk(ecx, ecy);
        assertTrue(world.recordTileEdit(ex, ey, TileType.DIRT).isAccepted());
        // Also ensure seam neighbor tile (ax + 1, ay) in base gets tested for DIRT/transition parity
        int seamLeftLx = ChunkKey.localTileX(ax + 1);
        int seamLeftLy = ChunkKey.localTileY(ay);
        baseResident.prepareRenderCache(autotiler, world);

        int residentMotifFrame = baseResident.getCachedBiomeGroundFrame(ChunkKey.localTileX(ax), ChunkKey.localTileY(ay));
        int residentSeamTransCount = baseResident.getCachedBiomeTransitionCountAt(seamLeftLx, seamLeftLy);
        assertTrue(residentMotifFrame < BiomeArtRegistry.BIOME_GROUND_FRAME_COUNT,
                "3x3 motif must deactivate when neighbor seam tile becomes DIRT");
        assertNotNull(manager.getDelta(ChunkKey.of(ecx, ecy)));

        // 2. Clear transient chunk cache while preserving F.1 deltas, then reload base chunk ONLY
        manager.clear();
        assertNull(manager.peekLoadedChunk(ecx, ecy));
        int loadedBeforeCache = manager.getLoadedChunkCount();

        ChunkImpl baseWithAbsentNeighbor = (ChunkImpl) manager.getChunk(bx, by);
        int loadedRightAfterBase = manager.getLoadedChunkCount();
        baseWithAbsentNeighbor.prepareRenderCache(autotiler, world);

        assertNull(manager.peekLoadedChunk(ecx, ecy),
                "Preparing base chunk appearance must NOT trigger generation/loading of absent edited neighbor");
        assertEquals(loadedRightAfterBase, manager.getLoadedChunkCount());
        assertTrue(loadedBeforeCache <= manager.getLoadedChunkCount());

        int unloadedMotifFrame = baseWithAbsentNeighbor.getCachedBiomeGroundFrame(ChunkKey.localTileX(ax), ChunkKey.localTileY(ay));
        int unloadedSeamTransCount = baseWithAbsentNeighbor.getCachedBiomeTransitionCountAt(seamLeftLx, seamLeftLy);
        assertEquals(residentMotifFrame, unloadedMotifFrame,
                "Unloaded neighbor stored F.1 delta must produce exact same fallback frame as resident neighbor");
        assertEquals(residentSeamTransCount, unloadedSeamTransCount,
                "Transition count across seam must match while edited neighbor is unloaded");

        // 3. Reload edited neighbor chunk and verify tile/delta preserved and appearance stays identical
        Chunk editedReloaded = manager.getChunk(ecx, ecy);
        assertEquals(TileType.DIRT, editedReloaded.getLocalTile(ChunkKey.localTileX(ex), ChunkKey.localTileY(ey)));
        assertNotNull(manager.getDelta(ChunkKey.of(ecx, ecy)));

        baseWithAbsentNeighbor.prepareRenderCache(autotiler, world);
        int reloadedMotifFrame = baseWithAbsentNeighbor.getCachedBiomeGroundFrame(ChunkKey.localTileX(ax), ChunkKey.localTileY(ay));
        int reloadedSeamTransCount = baseWithAbsentNeighbor.getCachedBiomeTransitionCountAt(seamLeftLx, seamLeftLy);
        assertEquals(residentMotifFrame, reloadedMotifFrame);
        assertEquals(residentSeamTransCount, reloadedSeamTransCount);
    }

    @Test
    @DisplayName("8. RT-009 Case 2: Stored-only edit on absent cardinal & diagonal neighbor invalidates resident cache and updates motif/transitions before load")
    void testRt009UnloadedNeighborEditUpdatesMotifAndCornerTransitionBeforeLoad() {
        ChunkManagerImpl manager = new ChunkManagerImpl(SEED, 64);
        InfiniteWorld world = new InfiniteWorld(manager);
        TerrainGenerator gen = manager.getTerrainGenerator();
        Autotiler autotiler = world.getAutotiler();

        int[] anchor = findSeamMotifAnchor(gen);
        assertNotNull(anchor);
        int ax = anchor[0];
        int ay = anchor[1];
        int bx = ChunkKey.tileToChunkX(ax);
        int by = ChunkKey.tileToChunkY(ay);
        int ex = ax + 2;
        int ey = ay;
        int ecx = ChunkKey.tileToChunkX(ex);
        int ecy = ChunkKey.tileToChunkY(ey);

        // Warm resident base chunk ONLY while edited neighbor has never been loaded
        ChunkImpl base = (ChunkImpl) manager.getChunk(bx, by);
        base.prepareRenderCache(autotiler, world);
        assertNull(manager.peekLoadedChunk(ecx, ecy));
        int loadedCountBefore = manager.getLoadedChunkCount();
        int beforeFrame = base.getCachedBiomeGroundFrame(ChunkKey.localTileX(ax), ChunkKey.localTileY(ay));
        assertTrue(beforeFrame >= BiomeArtRegistry.BIOME_GROUND_FRAME_COUNT,
                "Baseline seam motif must be active prior to unloaded neighbor edit");

        // Record stored-only edit on absent neighbor
        assertTrue(world.recordTileEdit(ex, ey, TileType.DIRT).isAccepted());
        assertNull(manager.peekLoadedChunk(ecx, ecy), "recordTileEdit on absent chunk must not force-load neighbor");
        assertEquals(loadedCountBefore, manager.getLoadedChunkCount());
        assertFalse(base.isRenderCacheReady(),
                "Resident chunk cache MUST immediately report stale after absent neighbor receives border delta");

        base.prepareRenderCache(autotiler, world);
        assertNull(manager.peekLoadedChunk(ecx, ecy), "prepareRenderCache must not load absent neighbor");
        int afterEditFrame = base.getCachedBiomeGroundFrame(ChunkKey.localTileX(ax), ChunkKey.localTileY(ay));
        assertTrue(afterEditFrame < BiomeArtRegistry.BIOME_GROUND_FRAME_COUNT,
                "Unloaded edit must deactivate 3x3 motif BEFORE neighbor loads");

        // Verify Autotiler grass/shore seam masks also read stored delta without loading absent chunk
        ChunkDelta waterEdit = ChunkDelta.versioned(ChunkKey.of(ecx, ecy), SEED);
        waterEdit.recordTileChange(0, ChunkKey.localTileY(ay), (byte) TileType.WATER.getId());
        assertTrue(world.recordTileEdit(ax + 1, ay, TileType.DIRT).isAccepted());
        assertTrue(manager.mergeDelta(waterEdit).isAccepted());
        assertNull(manager.peekLoadedChunk(ecx, ecy));
        int seamLx = ChunkKey.localTileX(ax + 1);
        int seamLy = ChunkKey.localTileY(ay);
        base.prepareRenderCache(autotiler, world);
        assertEquals(autotiler.getGrassOverhangMask(base, seamLx, seamLy, world),
                base.getCachedGrassOverhangMask(seamLx, seamLy));
        assertNull(manager.peekLoadedChunk(ecx, ecy), "Autotiler seam check must never load absent neighbor");

        // Load neighbor later and ensure frames match identically
        manager.getChunk(ecx, ecy);
        base.prepareRenderCache(autotiler, world);
        assertEquals(afterEditFrame, base.getCachedBiomeGroundFrame(ChunkKey.localTileX(ax), ChunkKey.localTileY(ay)));

        // Diagonal chunk corner (-1, -1) -> (0, 0) stored-only edit invalidates diagonal corner transition cleanly
        ChunkManagerImpl diagCm = new ChunkManagerImpl(SEED, 64);
        InfiniteWorld diagWorld = new InfiniteWorld(diagCm);
        Autotiler diagTiler = diagWorld.getAutotiler();
        TerrainGenerator diagGen = diagCm.getTerrainGenerator();

        assertTrue(diagWorld.recordTileEdit(0, 0, TileType.DIRT).isAccepted());
        diagCm.clear();
        ChunkImpl c00 = (ChunkImpl) diagCm.getChunk(0, 0);
        c00.prepareRenderCache(diagTiler, diagWorld);
        assertNull(diagCm.peekLoadedChunk(-1, -1));
        int transBeforeDiagEdit = c00.getCachedBiomeTransitionCountAt(0, 0);

        BiomeType nwBiome = diagGen.getBiome(-1, -1);
        assertTrue(diagWorld.recordTileEdit(-1, -1, nwBiome.getPrimaryTile()).isAccepted());
        assertNull(diagCm.peekLoadedChunk(-1, -1));
        assertFalse(c00.isRenderCacheReady(),
                "Diagonal corner stored-only edit on (-1,-1).local(31,31) must invalidate resident corner chunk (0,0)");
        c00.prepareRenderCache(diagTiler, diagWorld);
        int transAfterUnloadedDiagEdit = c00.getCachedBiomeTransitionCountAt(0, 0);
        assertTrue(transAfterUnloadedDiagEdit > transBeforeDiagEdit,
                "Diagonal inner corner transition must appear BEFORE (-1,-1) loads");
        assertNull(diagCm.peekLoadedChunk(-1, -1));

        diagCm.getChunk(-1, -1);
        c00.prepareRenderCache(diagTiler, diagWorld);
        assertEquals(transAfterUnloadedDiagEdit, c00.getCachedBiomeTransitionCountAt(0, 0));
    }

    @Test
    @DisplayName("9. RT-009 Stability across unload/reload, floating-origin rebase, replace/empty-replace, resetSession, and quarantine/identity guards")
    void testRt009RebaseLifecycleAndQuarantineIdentityGuards() {
        ChunkManagerImpl manager = new ChunkManagerImpl(SEED, 64);
        FloatingOriginManager origin = new FloatingOriginManager();
        InfiniteWorld world = new InfiniteWorld(manager, origin);
        TerrainGenerator gen = manager.getTerrainGenerator();
        Autotiler autotiler = world.getAutotiler();

        int[] anchor = findSeamMotifAnchor(gen);
        assertNotNull(anchor);
        int ax = anchor[0];
        int ay = anchor[1];
        int bx = ChunkKey.tileToChunkX(ax);
        int by = ChunkKey.tileToChunkY(ay);
        int ex = ax + 2;
        int ey = ay;
        int ecx = ChunkKey.tileToChunkX(ex);
        int ecy = ChunkKey.tileToChunkY(ey);

        // 1. Merge edit on unloaded neighbor, verify floating-origin rebase keeps cache steady and identical
        assertTrue(world.recordTileEdit(ex, ey, TileType.DIRT).isAccepted());
        ChunkImpl base = (ChunkImpl) manager.getChunk(bx, by);
        base.prepareRenderCache(autotiler, world);
        int preRebaseFrame = base.getCachedBiomeGroundFrame(ChunkKey.localTileX(ax), ChunkKey.localTileY(ay));
        assertTrue(preRebaseFrame < BiomeArtRegistry.BIOME_GROUND_FRAME_COUNT);

        origin.rebaseWorldOrigin(2048L, -2048L);
        assertTrue(base.isRenderCacheReady(), "Floating-origin rebase must preserve stored-delta render cache validity");
        assertEquals(preRebaseFrame, base.getCachedBiomeGroundFrame(ChunkKey.localTileX(ax), ChunkKey.localTileY(ay)));

        // 2. Non-empty saveDeltaWithResult replace moving edit to interior tile restores border motif on resident chunk
        ChunkDelta interiorOnly = ChunkDelta.versioned(ChunkKey.of(ecx, ecy), SEED);
        interiorOnly.recordTileChange(16, 16, (byte) TileType.DIRT.getId());
        ChunkDeltaResult replaceRes = manager.saveDeltaWithResult(interiorOnly);
        assertTrue(replaceRes.isAccepted());
        assertFalse(base.isRenderCacheReady(), "Replacing stored border delta with interior-only delta must invalidate neighbor cache");
        base.prepareRenderCache(autotiler, world);
        int afterReplaceFrame = base.getCachedBiomeGroundFrame(ChunkKey.localTileX(ax), ChunkKey.localTileY(ay));
        assertTrue(afterReplaceFrame >= BiomeArtRegistry.BIOME_GROUND_FRAME_COUNT,
                "3x3 motif must reactivate cleanly once border edit is replaced away while neighbor unloaded");

        // 3. Re-add border edit, verify empty replace invalidates and restores baseline, clear retains vs resetSession clears
        assertTrue(world.recordTileEdit(ex, ey, TileType.DIRT).isAccepted());
        base.prepareRenderCache(autotiler, world);
        assertTrue(base.getCachedBiomeGroundFrame(ChunkKey.localTileX(ax), ChunkKey.localTileY(ay))
                < BiomeArtRegistry.BIOME_GROUND_FRAME_COUNT);

        ChunkDeltaResult emptyReplace = manager.saveDeltaWithResult(ChunkDelta.versioned(ChunkKey.of(ecx, ecy), SEED));
        assertEquals(ChunkDeltaResult.Status.NO_OP_EMPTY, emptyReplace.getStatus());
        assertEquals(0, manager.getDeltaCount());
        assertEquals(0, manager.getDeltaBorderVersionEntryCount());
        assertFalse(base.isRenderCacheReady(), "Empty replace removing stored border delta must invalidate neighbor cache");
        base.prepareRenderCache(autotiler, world);
        assertTrue(base.getCachedBiomeGroundFrame(ChunkKey.localTileX(ax), ChunkKey.localTileY(ay))
                >= BiomeArtRegistry.BIOME_GROUND_FRAME_COUNT);

        // 4. clear() retains deltas while resetSession() wipes deltas & dependency entries
        assertTrue(world.recordTileEdit(ex, ey, TileType.DIRT).isAccepted());
        assertEquals(1, manager.getDeltaCount());
        assertEquals(1, manager.getDeltaBorderVersionEntryCount());
        manager.clear();
        assertEquals(1, manager.getDeltaCount(), "clear() must keep session deltas");
        assertEquals(1, manager.getDeltaBorderVersionEntryCount());
        manager.resetSession();
        assertEquals(0, manager.getDeltaCount(), "resetSession() must remove session deltas");
        assertEquals(0, manager.getDeltaBorderVersionEntryCount(), "resetSession() must clear deltaBorderVersions");

        // 5. Quarantine / wrong-seed / wrong-version / invalid legacy deltas NEVER leak into peekStoredTileOverride or appearance
        long targetKey = ChunkKey.of(ecx, ecy);
        ChunkDelta wrongSeed = ChunkDelta.versioned(targetKey, SEED + 999L);
        wrongSeed.recordTileChange(ChunkKey.localTileX(ex), ChunkKey.localTileY(ey), (byte) TileType.WATER.getId());
        assertEquals(ChunkDeltaResult.Status.REJECTED_SEED_MISMATCH, manager.saveDeltaWithResult(wrongSeed).getStatus());

        ChunkDelta wrongGen = ChunkDelta.versioned(targetKey, SEED,
                TerrainGenerator.GENERATION_VERSION + 7, AncientRuinsLandmarkPlanner.TEMPLATE_VERSION);
        wrongGen.recordTileChange(ChunkKey.localTileX(ex), ChunkKey.localTileY(ey), (byte) TileType.WATER.getId());
        assertEquals(ChunkDeltaResult.Status.REJECTED_GENERATION_MISMATCH, manager.mergeDelta(wrongGen).getStatus());

        ChunkDelta wrongTpl = ChunkDelta.versioned(targetKey, SEED,
                TerrainGenerator.GENERATION_VERSION, AncientRuinsLandmarkPlanner.TEMPLATE_VERSION + 7);
        wrongTpl.recordTileChange(ChunkKey.localTileX(ex), ChunkKey.localTileY(ey), (byte) TileType.WATER.getId());
        assertEquals(ChunkDeltaResult.Status.REJECTED_TEMPLATE_MISMATCH, manager.saveDeltaWithResult(wrongTpl).getStatus());

        ChunkDelta unspecifiedLegacy = new ChunkDelta(targetKey);
        unspecifiedLegacy.recordTileChange(ChunkKey.localTileX(ex), ChunkKey.localTileY(ey), (byte) TileType.WATER.getId());
        assertEquals(ChunkDeltaResult.Status.QUARANTINED_UNKNOWN_LEGACY, manager.mergeDelta(unspecifiedLegacy).getStatus());

        assertNull(manager.peekStoredTileOverride(ecx, ecy, ChunkKey.localTileX(ex), ChunkKey.localTileY(ey)),
                "Rejected or quarantined deltas must NEVER be exposed by peekStoredTileOverride");
        ChunkImpl cleanBaseAfterInvalid = (ChunkImpl) manager.getChunk(bx, by);
        cleanBaseAfterInvalid.prepareRenderCache(autotiler, world);
        assertTrue(cleanBaseAfterInvalid.getCachedBiomeGroundFrame(ChunkKey.localTileX(ax), ChunkKey.localTileY(ay))
                >= BiomeArtRegistry.BIOME_GROUND_FRAME_COUNT,
                "Invalid/quarantined neighbor deltas must not suppress procedural motif");

        // Preserved RT-006 floor decal cache bounds alongside delta storage
        assertNotNull(world.getVisibleFloorDecals(null));
    }

    @Test
    @DisplayName("10. RT-009 Warm-cache draw with stored deltas performs zero noise/gen/tile queries, zero steady-state allocations, and keeps border revisions bounded")
    void testRt009WarmCacheZeroNoiseZeroAllocAndBoundedDeltaVersions() {
        AtomicInteger noiseQueries = new AtomicInteger(0);
        AtomicInteger sampleQueries = new AtomicInteger(0);

        BiomeClassifier countingClassifier = new BiomeClassifier(SEED) {
            @Override
            public float getTemperature(int gx, int gy) {
                noiseQueries.incrementAndGet();
                return super.getTemperature(gx, gy);
            }

            @Override
            public float getMoisture(int gx, int gy) {
                noiseQueries.incrementAndGet();
                return super.getMoisture(gx, gy);
            }
        };
        TerrainGenerator countingGen = new TerrainGenerator(
                SEED,
                countingClassifier,
                new com.spellstorm.world.noise.FractalNoise(SEED ^ 0x52697665724E6F69L, 2, 0.5f, 2.0f, TerrainGenerator.DEFAULT_RIVER_SCALE),
                new com.spellstorm.world.noise.FractalNoise(SEED ^ 0x4865696768744E6FL, 2, 0.5f, 2.0f, TerrainGenerator.DEFAULT_HEIGHT_SCALE)
        ) {
            @Override
            public TileType sampleTileType(int gx, int gy) {
                sampleQueries.incrementAndGet();
                return super.sampleTileType(gx, gy);
            }
        };

        // Construct manager & world wired cleanly with countingGen via custom ChunkManagerImpl + shared Autotiler
        ChunkManagerImpl manager = new ChunkManagerImpl((cx, cy) -> {
            ChunkImpl c = new ChunkImpl(cx, cy);
            countingGen.generateChunk(cx, cy, c);
            return c;
        }, 64);
        Autotiler autotiler = new Autotiler(countingGen);
        InfiniteWorld world = new InfiniteWorld(manager, new FloatingOriginManager(), autotiler);

        // Save stored border delta on absent neighbor chunk (1, 0) while keeping resident chunk (0, 0) warm
        ChunkDelta neighborDelta = ChunkDelta.versioned(ChunkKey.of(1, 0), SEED);
        neighborDelta.recordTileChange(0, 10, (byte) TileType.DIRT.getId());
        assertTrue(manager.saveDeltaWithResult(neighborDelta).isAccepted());

        TextureManager tm = new TextureManager();
        tm.loadAll();
        SpriteBatch batch = createMockDrawBatch();
        try {
            ChunkImpl chunk = (ChunkImpl) manager.getChunk(0, 0);
            chunk.draw(batch, tm, 0.0f, 0.0f, 0.0f, autotiler, world);
            assertTrue(chunk.isRenderCacheReady());
            assertNull(manager.peekLoadedChunk(1, 0), "Warming (0,0) must keep stored-delta neighbor (1,0) unloaded");

            // Warm-up loop before steady-state checks
            for (int i = 0; i < 64; i++) {
                chunk.draw(batch, tm, 0.0f, 0.0f, i * 0.016f, autotiler, world);
            }

            noiseQueries.set(0);
            sampleQueries.set(0);

            var bean = ManagementFactory.getThreadMXBean();
            long allocDelta = 0L;
            if (bean instanceof com.sun.management.ThreadMXBean tBean && tBean.isThreadAllocatedMemorySupported()) {
                long tid = Thread.currentThread().threadId();
                long w0 = tBean.getThreadAllocatedBytes(tid);
                long w1 = tBean.getThreadAllocatedBytes(tid);
                long overhead = Math.max(0L, w1 - w0);

                long before = tBean.getThreadAllocatedBytes(tid);
                for (int f = 0; f < 30; f++) {
                    chunk.draw(batch, tm, 0.0f, 0.0f, f * 0.016f, autotiler, world);
                }
                long after = tBean.getThreadAllocatedBytes(tid);
                allocDelta = Math.max(0L, (after - before) - overhead);
            } else {
                for (int f = 0; f < 30; f++) {
                    chunk.draw(batch, tm, 0.0f, 0.0f, f * 0.016f, autotiler, world);
                }
            }

            assertEquals(0, noiseQueries.get(), "Warm-cache draw with stored deltas must perform 0 biome noise queries");
            assertEquals(0, sampleQueries.get(), "Warm-cache draw with stored deltas must perform 0 generator tile queries");
            assertEquals(0L, allocDelta, "Warm-cache ChunkImpl.draw must allocate 0 steady-state bytes");
        } finally {
            batch.dispose();
            tm.dispose();
        }

        // Bounded dependency/border version table under varying resident capacities
        ChunkManagerImpl capMgr = new ChunkManagerImpl(SEED, 64);
        InfiniteWorld capWorld = new InfiniteWorld(capMgr);
        for (int cx = 10; cx < 30; cx++) {
            assertTrue(capWorld.recordTileEdit(cx * Chunk.CHUNK_TILES, 0, TileType.DIRT).isAccepted());
        }
        // Edit interior tile in another chunk -> should NOT add to deltaBorderVersions
        assertTrue(capWorld.recordTileEdit(40 * Chunk.CHUNK_TILES + 16, 16, TileType.DIRT).isAccepted());
        assertEquals(21, capMgr.getDeltaCount());
        assertEquals(20, capMgr.getDeltaBorderVersionEntryCount());
        assertTrue(capMgr.getDeltaBorderVersionEntryCount() <= capMgr.getDeltaCount());

        capMgr.setCacheCapacity(ChunkManager.MIN_CACHE_CAPACITY);
        assertEquals(20, capMgr.getDeltaBorderVersionEntryCount());
        capMgr.setCacheCapacity(ChunkManager.MAX_CACHE_CAPACITY);
        assertTrue(capMgr.getDeltaBorderVersionEntryCount() <= capMgr.getDeltaCount());
        capMgr.resetSession();
        assertEquals(0, capMgr.getDeltaCount());
        assertEquals(0, capMgr.getDeltaBorderVersionEntryCount());
    }
}
