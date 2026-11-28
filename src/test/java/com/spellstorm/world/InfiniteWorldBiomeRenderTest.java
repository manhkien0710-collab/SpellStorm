package com.spellstorm.world;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.math.Rectangle;
import com.spellstorm.HeadlessTestRunner;
import com.spellstorm.assets.TextureManager;
import com.spellstorm.assets.TextureManager.CompleteSheetId;
import com.spellstorm.camera.GameCamera;
import com.spellstorm.math.Vector2D;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Phase D.1: InfiniteWorld Biome Ground Rendering & Per-Chunk Cache Tests")
public class InfiniteWorldBiomeRenderTest {

    private static final long PRIMARY_SEED = 20261115L;

    @BeforeAll
    public static void setupHeadless() {
        HeadlessTestRunner.init();
    }

    private static class ClusterWorldGrid implements WorldGrid {
        private final Map<Long, Chunk> chunks = new HashMap<>();

        void addChunk(Chunk chunk) {
            chunks.put(chunk.getChunkKey(), chunk);
        }

        @Override
        public Chunk peekLoadedChunk(int cx, int cy) {
            return chunks.get(ChunkKey.of(cx, cy));
        }

        @Override
        public TileType getTile(int tx, int ty) {
            int cx = ChunkKey.tileToChunkX(tx);
            int cy = ChunkKey.tileToChunkY(ty);
            Chunk c = chunks.get(ChunkKey.of(cx, cy));
            if (c == null) {
                return null;
            }
            return c.getLocalTile(ChunkKey.localTileX(tx), ChunkKey.localTileY(ty));
        }

        @Override public boolean isSolidTile(int tx, int ty) { return false; }
        @Override public boolean isWaterTile(int tx, int ty) { return false; }
        @Override public boolean isTraversable(float x, float y, float radius) { return false; }
        @Override public Vector2D resolveCollision(float oldX, float oldY, float newX, float newY, float radius) { return null; }
        @Override public Vector2D resolveCollision(Vector2D oldPos, Vector2D newPos, float radius) { return null; }
        @Override public int worldToTileX(float worldX) { return ChunkKey.worldToTileX(worldX); }
        @Override public int worldToTileY(float worldY) { return ChunkKey.worldToTileY(worldY); }
        @Override public float tileToWorldX(int tx) { return (tx + 0.5f) * TileMap.TILE_SIZE; }
        @Override public float tileToWorldY(int ty) { return (ty + 0.5f) * TileMap.TILE_SIZE; }
        @Override public Vector2D tileToWorld(int tx, int ty) { return new Vector2D(tileToWorldX(tx), tileToWorldY(ty)); }
        @Override public Rectangle getWorldBounds() { return null; }
        @Override public void drawTerrain(SpriteBatch batch, TextureManager textureManager, GameCamera camera, float elapsed) {}
        @Override public List<Obstacle> getVisibleObstacles(GameCamera camera) { return List.of(); }
    }

    private static final class DrawCall {
        final float x;
        final float y;
        final int srcX;
        final int rgba;
        final Texture texture;

        DrawCall(float x, float y, int srcX, int rgba, Texture texture) {
            this.x = x;
            this.y = y;
            this.srcX = srcX;
            this.rgba = rgba;
            this.texture = texture;
        }
    }

    private static final class RecordingSpriteBatch extends SpriteBatch {
        final List<DrawCall> draws = new ArrayList<>();
        int setColorCalls = 0;

        static RecordingSpriteBatch create() {
            GL20 prevGl = Gdx.gl;
            GL20 prevGl20 = Gdx.gl20;
            AtomicInteger bufIds = new AtomicInteger(1000);
            GL20 bufferSafeGl = (GL20) Proxy.newProxyInstance(
                    GL20.class.getClassLoader(),
                    new Class<?>[]{GL20.class},
                    (proxy, method, args) -> {
                        if ("glGenBuffer".equals(method.getName())) {
                            return bufIds.incrementAndGet();
                        }
                        return method.invoke(prevGl20, args);
                    });
            Gdx.gl = bufferSafeGl;
            Gdx.gl20 = bufferSafeGl;
            try {
                return new RecordingSpriteBatch();
            } finally {
                Gdx.gl = prevGl;
                Gdx.gl20 = prevGl20;
            }
        }

        @Override
        public void setColor(Color tint) {
            setColorCalls++;
            super.setColor(tint);
        }

        @Override
        public void setColor(float r, float g, float b, float a) {
            setColorCalls++;
            super.setColor(r, g, b, a);
        }

        @Override
        public void draw(Texture texture, float x, float y, float width, float height,
                         int srcX, int srcY, int srcWidth, int srcHeight,
                         boolean flipX, boolean flipY) {
            Color c = getColor();
            int rgba = (Math.round(c.r * 255.0f) << 24)
                    | (Math.round(c.g * 255.0f) << 16)
                    | (Math.round(c.b * 255.0f) << 8)
                    | Math.round(c.a * 255.0f);
            draws.add(new DrawCall(x, y, srcX, rgba, texture));
        }
    }

    @Test
    @DisplayName("Lazy render cache stays unallocated in non-rendered chunks until prepareRenderCache or tinted draw")
    public void testLazyRenderCacheLifecycle() {
        TerrainGenerator gen = new TerrainGenerator(PRIMARY_SEED);
        Autotiler autotiler = new Autotiler(gen);

        ChunkImpl chunk = new ChunkImpl(-1, 2);
        gen.generateChunk(-1, 2, chunk);

        assertFalse(chunk.isRenderCacheReady(), "New/generated non-rendered chunk must not preallocate render cache");
        assertEquals(-1, chunk.getCachedVariantFrame(0, 0));
        assertEquals(BiomeVisualProfile.WHITE_RGBA8888, chunk.getCachedTileTintRgba8888(0, 0));
        assertEquals(0, chunk.getCachedGrassOverhangMask(0, 0));
        assertEquals(0, chunk.getCachedShoreTransitionMask(0, 0));

        // Legacy draw(..., null, null) with null batch also must not allocate render cache
        chunk.draw(null, null, 0.0f, 0.0f, 0.0f);
        assertFalse(chunk.isRenderCacheReady(), "Legacy draw without Autotiler must not allocate render cache");

        // prepareRenderCache(null, null) safely no-ops
        chunk.prepareRenderCache(null, null);
        assertFalse(chunk.isRenderCacheReady());

        // prepareRenderCache(autotiler, null) populates cache lazily
        chunk.prepareRenderCache(autotiler, null);
        assertTrue(chunk.isRenderCacheReady());

        // Out-of-bounds inspection helpers safely return defaults
        assertEquals(-1, chunk.getCachedVariantFrame(-1, 0));
        assertEquals(-1, chunk.getCachedVariantFrame(32, 0));
        assertEquals(BiomeVisualProfile.WHITE_RGBA8888, chunk.getCachedTileTintRgba8888(0, -1));
        assertEquals(0, chunk.getCachedGrassOverhangMask(0, 32));
        assertEquals(0, chunk.getCachedShoreTransitionMask(-5, -5));
    }

    @Test
    @DisplayName("Positive & negative chunk seams: cached variants, tints, and transition masks are bit-identical and continuous")
    public void testPositiveAndNegativeChunkSeams() {
        long[] seeds = {42L, 123456789L, -987654321L};
        int[][] seamPairs = {
                {-1, 0, 0, 0, 1},     // East-West negative seam: gx=-1 <-> gx=0
                {0, 0, 1, 0, 1},      // East-West positive seam: gx=31 <-> gx=32
                {0, -2, 0, -1, 0},    // North-South negative seam: gy=-33 <-> gy=-32
                {0, 0, 0, 1, 0},      // North-South positive seam: gy=31 <-> gy=32
                {-100, -100, -99, -100, 1}
        };

        for (long seed : seeds) {
            ChunkManagerImpl cm = new ChunkManagerImpl(seed, 64);
            InfiniteWorld world = new InfiniteWorld(cm);
            Autotiler autotiler = world.getAutotiler();
            assertNotNull(autotiler);

            for (int[] pair : seamPairs) {
                int cx1 = pair[0];
                int cy1 = pair[1];
                int cx2 = pair[2];
                int cy2 = pair[3];
                boolean isEastWest = (pair[4] == 1);

                ChunkImpl c1 = (ChunkImpl) cm.getChunk(cx1, cy1);
                ChunkImpl c2 = (ChunkImpl) cm.getChunk(cx2, cy2);
                c1.prepareRenderCache(autotiler, world);
                c2.prepareRenderCache(autotiler, world);

                for (int k = 0; k < Chunk.CHUNK_TILES; k++) {
                    int lx1 = isEastWest ? 31 : k;
                    int ly1 = isEastWest ? k : 31;
                    int lx2 = isEastWest ? 0 : k;
                    int ly2 = isEastWest ? k : 0;

                    int gx1 = (int) ChunkKey.chunkLocalToGlobalTileX(cx1, lx1);
                    int gy1 = (int) ChunkKey.chunkLocalToGlobalTileY(cy1, ly1);
                    int gx2 = (int) ChunkKey.chunkLocalToGlobalTileX(cx2, lx2);
                    int gy2 = (int) ChunkKey.chunkLocalToGlobalTileY(cy2, ly2);

                    assertEquals(1, isEastWest ? (gx2 - gx1) : (gy2 - gy1));

                    TileType t1 = c1.getLocalTile(lx1, ly1);
                    TileType t2 = c2.getLocalTile(lx2, ly2);

                    assertEquals(autotiler.selectVariantFrame(t1, gx1, gy1), c1.getCachedVariantFrame(lx1, ly1));
                    assertEquals(autotiler.selectVariantFrame(t2, gx2, gy2), c2.getCachedVariantFrame(lx2, ly2));

                    int tint1 = c1.getCachedTileTintRgba8888(lx1, ly1);
                    int tint2 = c2.getCachedTileTintRgba8888(lx2, ly2);
                    assertEquals(autotiler.computeTileTintRgba8888(t1, gx1, gy1), tint1);
                    assertEquals(autotiler.computeTileTintRgba8888(t2, gx2, gy2), tint2);

                    if (t1 == TileType.WATER || t1.isBridge()) {
                        assertEquals(BiomeVisualProfile.WHITE_RGBA8888, tint1);
                    }
                    if (t2 == TileType.WATER || t2.isBridge()) {
                        assertEquals(BiomeVisualProfile.WHITE_RGBA8888, tint2);
                    }

                    // Same ground tile type across chunk seam must have smooth continuous tint delta
                    if (t1 == t2 && t1 != TileType.WATER && !t1.isBridge()) {
                        float dr = Math.abs(BiomeVisualProfile.unpackRed(tint1) - BiomeVisualProfile.unpackRed(tint2));
                        float dg = Math.abs(BiomeVisualProfile.unpackGreen(tint1) - BiomeVisualProfile.unpackGreen(tint2));
                        float db = Math.abs(BiomeVisualProfile.unpackBlue(tint1) - BiomeVisualProfile.unpackBlue(tint2));
                        assertTrue(dr < 0.05f && dg < 0.05f && db < 0.05f,
                                "Seam tint discontinuity at (" + gx1 + "," + gy1 + ")->(" + gx2 + "," + gy2 + ") for " + t1);
                    }

                    assertEquals(autotiler.getGrassOverhangMask(c1, lx1, ly1, world), c1.getCachedGrassOverhangMask(lx1, ly1));
                    assertEquals(autotiler.getShoreTransitionMask(c1, lx1, ly1, world), c1.getCachedShoreTransitionMask(lx1, ly1));
                    assertEquals(autotiler.getGrassOverhangMask(c2, lx2, ly2, world), c2.getCachedGrassOverhangMask(lx2, ly2));
                    assertEquals(autotiler.getShoreTransitionMask(c2, lx2, ly2, world), c2.getCachedShoreTransitionMask(lx2, ly2));
                }
            }
        }
    }

    @Test
    @DisplayName("Unloaded null neighbor vs loaded 3x3 cluster yields 100% bit-identical render cache")
    public void testUnloadedNullNeighborVsLoaded3x3ClusterBitIdentical() {
        TerrainGenerator gen = new TerrainGenerator(PRIMARY_SEED);
        Autotiler autotiler = new Autotiler(gen);

        int[][] regions = {
                {0, 0}, {-1, 0}, {0, -1}, {-1, -1}, {-2, -2},
                {1, 0}, {0, 1}, {8, 8}, {-8, -8}, {15, -20}
        };

        for (int[] center : regions) {
            int cx = center[0];
            int cy = center[1];

            ChunkImpl isolated = new ChunkImpl(cx, cy);
            gen.generateChunk(cx, cy, isolated);
            isolated.prepareRenderCache(autotiler, null);

            ClusterWorldGrid cluster = new ClusterWorldGrid();
            ChunkImpl centerCluster = null;
            for (int dy = -1; dy <= 1; dy++) {
                for (int dx = -1; dx <= 1; dx++) {
                    ChunkImpl nc = new ChunkImpl(cx + dx, cy + dy);
                    gen.generateChunk(cx + dx, cy + dy, nc);
                    cluster.addChunk(nc);
                    if (dx == 0 && dy == 0) {
                        centerCluster = nc;
                    }
                }
            }
            assertNotNull(centerCluster);
            centerCluster.prepareRenderCache(autotiler, cluster);

            for (int ly = 0; ly < Chunk.CHUNK_TILES; ly++) {
                for (int lx = 0; lx < Chunk.CHUNK_TILES; lx++) {
                    assertEquals(centerCluster.getCachedVariantFrame(lx, ly),
                            isolated.getCachedVariantFrame(lx, ly),
                            "Variant mismatch at chunk (" + cx + "," + cy + ") local (" + lx + "," + ly + ")");
                    assertEquals(centerCluster.getCachedTileTintRgba8888(lx, ly),
                            isolated.getCachedTileTintRgba8888(lx, ly),
                            "Tint mismatch at chunk (" + cx + "," + cy + ") local (" + lx + "," + ly + ")");
                    assertEquals(centerCluster.getCachedGrassOverhangMask(lx, ly),
                            isolated.getCachedGrassOverhangMask(lx, ly),
                            "Grass overhang mismatch at chunk (" + cx + "," + cy + ") local (" + lx + "," + ly + ")");
                    assertEquals(centerCluster.getCachedShoreTransitionMask(lx, ly),
                            isolated.getCachedShoreTransitionMask(lx, ly),
                            "Shore mask mismatch at chunk (" + cx + "," + cy + ") local (" + lx + "," + ly + ")");
                }
            }
        }
    }

    @Test
    @DisplayName("Reversed chunk load order and LRU eviction/reload preserve bit-identical render cache")
    public void testReversedLoadOrderAndLruEvictionReload() {
        int[][] targets = {{-1, -1}, {0, -1}, {-1, 0}, {0, 0}, {8, 0}, {0, 8}};

        ChunkManagerImpl forwardCm = new ChunkManagerImpl(PRIMARY_SEED, 32);
        InfiniteWorld forwardWorld = new InfiniteWorld(forwardCm);
        Autotiler forwardTiler = forwardWorld.getAutotiler();

        List<ChunkImpl> forwardChunks = new ArrayList<>();
        for (int[] coords : targets) {
            ChunkImpl c = (ChunkImpl) forwardCm.getChunk(coords[0], coords[1]);
            c.prepareRenderCache(forwardTiler, forwardWorld);
            forwardChunks.add(c);
        }

        // Reverse order + LRU eviction (capacity 32)
        ChunkManagerImpl reverseCm = new ChunkManagerImpl(PRIMARY_SEED, 32);
        InfiniteWorld reverseWorld = new InfiniteWorld(reverseCm);
        Autotiler reverseTiler = reverseWorld.getAutotiler();

        for (int i = targets.length - 1; i >= 0; i--) {
            ChunkImpl c = (ChunkImpl) reverseCm.getChunk(targets[i][0], targets[i][1]);
            c.prepareRenderCache(reverseTiler, reverseWorld);
        }

        // Flood cache with distant chunks far away and prune via updateStreaming
        GameCamera farCam = new GameCamera(1280.0f, 720.0f);
        farCam.setClampingEnabled(false);
        farCam.setCenter(500_000.0f, 500_000.0f);
        for (int i = 200; i < 280; i++) {
            reverseCm.getChunk(i, i);
        }
        reverseCm.updateStreaming(new Vector2D(500_000.0f, 500_000.0f), farCam);
        assertTrue(reverseCm.getLoadedChunkCount() <= 32, "LRU cache capacity must stay bounded <= 32");

        // Reload targets after eviction and verify bit-identical render caches
        for (int i = 0; i < targets.length; i++) {
            ChunkImpl reloaded = (ChunkImpl) reverseCm.getChunk(targets[i][0], targets[i][1]);
            assertFalse(reloaded.isRenderCacheReady(), "Freshly reloaded chunk must lazily await prepareRenderCache");
            reloaded.prepareRenderCache(reverseTiler, reverseWorld);
            assertTrue(reloaded.isRenderCacheReady());

            ChunkImpl baseline = forwardChunks.get(i);
            for (int ly = 0; ly < Chunk.CHUNK_TILES; ly++) {
                for (int lx = 0; lx < Chunk.CHUNK_TILES; lx++) {
                    assertEquals(baseline.getCachedVariantFrame(lx, ly), reloaded.getCachedVariantFrame(lx, ly));
                    assertEquals(baseline.getCachedTileTintRgba8888(lx, ly), reloaded.getCachedTileTintRgba8888(lx, ly));
                    assertEquals(baseline.getCachedGrassOverhangMask(lx, ly), reloaded.getCachedGrassOverhangMask(lx, ly));
                    assertEquals(baseline.getCachedShoreTransitionMask(lx, ly), reloaded.getCachedShoreTransitionMask(lx, ly));
                }
            }
        }
    }

    @Test
    @DisplayName("setLocalTile, applyDelta, and Autotiler identity changes invalidate and refresh render cache cleanly")
    public void testCacheInvalidationOnTileMutationDeltaAndAutotilerSwitch() {
        TerrainGenerator gen = new TerrainGenerator(PRIMARY_SEED);
        Autotiler autotiler1 = new Autotiler(gen);
        Autotiler autotiler2 = new Autotiler(gen);

        ChunkImpl chunk = new ChunkImpl(0, 0);
        // Set up controlled 3x3 grass patch around (10, 10)
        for (int ly = 8; ly <= 12; ly++) {
            for (int lx = 8; lx <= 12; lx++) {
                chunk.setLocalTile(lx, ly, TileType.GRASS);
            }
        }
        chunk.prepareRenderCache(autotiler1, null);
        assertTrue(chunk.isRenderCacheReady());
        assertEquals(0, chunk.getCachedGrassOverhangMask(10, 10));

        // 1. setLocalTile invalidates cache
        chunk.setLocalTile(10, 10, TileType.DIRT);
        assertFalse(chunk.isRenderCacheReady(), "setLocalTile must invalidate render cache");
        chunk.prepareRenderCache(autotiler1, null);
        assertTrue(chunk.isRenderCacheReady());
        assertEquals(Autotiler.DIR_N | Autotiler.DIR_E | Autotiler.DIR_S | Autotiler.DIR_W,
                chunk.getCachedGrassOverhangMask(10, 10));
        assertEquals(autotiler1.computeTileTintRgba8888(TileType.DIRT, 10, 10),
                chunk.getCachedTileTintRgba8888(10, 10));

        // 2. Empty/null deltas must not spuriously invalidate cache
        chunk.applyDelta(null);
        assertTrue(chunk.isRenderCacheReady());
        chunk.applyDelta(new ChunkDelta(chunk.getChunkKey()));
        assertTrue(chunk.isRenderCacheReady());

        // 3. applyDelta tile modification invalidates cache and updates tint/masks on refresh
        ChunkDelta delta = ChunkDelta.versioned(chunk.getChunkKey(), PRIMARY_SEED);
        delta.recordTileChange(10, 10, (byte) TileType.WATER.getId());
        chunk.applyDelta(delta);
        assertFalse(chunk.isRenderCacheReady(), "applyDelta with tile changes must invalidate render cache");

        chunk.prepareRenderCache(autotiler1, null);
        assertTrue(chunk.isRenderCacheReady());
        assertEquals(BiomeVisualProfile.WHITE_RGBA8888, chunk.getCachedTileTintRgba8888(10, 10));
        assertEquals(-1, chunk.getCachedVariantFrame(10, 10));
        assertEquals(0, chunk.getCachedGrassOverhangMask(10, 10));
        assertEquals(Autotiler.DIR_N | Autotiler.DIR_E | Autotiler.DIR_S | Autotiler.DIR_W,
                chunk.getCachedShoreTransitionMask(10, 10));

        // 4. Autotiler identity switch refreshes cleanly
        ChunkImpl otherChunk = new ChunkImpl(1, 0);
        gen.generateChunk(1, 0, otherChunk);
        otherChunk.prepareRenderCache(autotiler1, null);
        assertTrue(otherChunk.isRenderCacheReady());
        otherChunk.prepareRenderCache(autotiler2, null);
        assertTrue(otherChunk.isRenderCacheReady());
    }

    @Test
    @DisplayName("Once cached, repeated ChunkImpl.draw frames make zero noise and zero WorldGrid.getTile queries")
    public void testZeroPerFrameNoiseAndWorldQueriesOnceCached() {
        TextureManager tm = new TextureManager();
        tm.loadAll();

        AtomicInteger noiseQueries = new AtomicInteger(0);
        AtomicInteger tileQueries = new AtomicInteger(0);
        AtomicInteger worldGetTileQueries = new AtomicInteger(0);

        BiomeClassifier countingClassifier = new BiomeClassifier(PRIMARY_SEED) {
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
        TerrainGenerator baseGen = new TerrainGenerator(PRIMARY_SEED);
        TerrainGenerator countingGen = new TerrainGenerator(
                PRIMARY_SEED,
                countingClassifier,
                new com.spellstorm.world.noise.FractalNoise(PRIMARY_SEED ^ 0x52697665724E6F69L, 2, 0.5f, 2.0f, TerrainGenerator.DEFAULT_RIVER_SCALE),
                new com.spellstorm.world.noise.FractalNoise(PRIMARY_SEED ^ 0x4865696768744E6FL, 2, 0.5f, 2.0f, TerrainGenerator.DEFAULT_HEIGHT_SCALE)
        ) {
            @Override
            public TileType sampleTileType(int gx, int gy) {
                tileQueries.incrementAndGet();
                return super.sampleTileType(gx, gy);
            }
        };

        // Use chunk (8, 8) which contains roads/bridges/transitions
        ChunkImpl chunk = new ChunkImpl(8, 8);
        baseGen.generateChunk(8, 8, chunk);

        ClusterWorldGrid countingWorld = new ClusterWorldGrid() {
            @Override
            public TileType getTile(int tx, int ty) {
                worldGetTileQueries.incrementAndGet();
                return super.getTile(tx, ty);
            }
        };
        countingWorld.addChunk(chunk);

        Autotiler autotiler = new Autotiler(countingGen);
        RecordingSpriteBatch batch = RecordingSpriteBatch.create();
        try {
            // Frame 1: populates cache
            chunk.draw(batch, tm, 0.0f, 0.0f, 0.0f, autotiler, countingWorld);
            assertTrue(chunk.isRenderCacheReady());
            assertTrue(noiseQueries.get() > 0, "Initial cache population must query biome classifier");
            assertTrue(worldGetTileQueries.get() > 0, "Initial cache population must inspect border neighbors");
            int firstFrameDraws = batch.draws.size();
            assertTrue(firstFrameDraws >= Chunk.TILE_COUNT);

            // Reset counters for subsequent frames
            noiseQueries.set(0);
            tileQueries.set(0);
            worldGetTileQueries.set(0);
            batch.draws.clear();

            for (int frame = 0; frame < 10; frame++) {
                chunk.draw(batch, tm, 0.0f, 0.0f, frame * 0.16f, autotiler, countingWorld);
            }

            assertEquals(0, noiseQueries.get(), "Cached draws must perform 0 biome noise queries");
            assertEquals(0, tileQueries.get(), "Cached draws must perform 0 sampleTileType fallback queries");
            assertEquals(0, worldGetTileQueries.get(), "Cached draws must perform 0 WorldGrid.getTile queries");
            assertEquals(firstFrameDraws * 10, batch.draws.size());
            assertEquals(Color.WHITE, batch.getColor());
        } finally {
            batch.dispose();
            tm.dispose();
        }
    }

    @ParameterizedTest(name = "Dynamic zoom {0}: visible chunks render MA.3 biome atlases (untinted) and legacy D.1 fallback")
    @ValueSource(floats = {0.75f, 1.35f, 2.25f})
    public void testInfiniteWorldDynamicZoomCoverageAndRenderPipeline(float zoom) {
        // 1. Verify active MA.3 biome atlas path (Color.WHITE on baked biome art, zero dark tinting)
        TextureManager ma3Tm = new TextureManager();
        ma3Tm.loadAll();
        assertTrue(ma3Tm.hasBiomeAtlases());

        ChunkManagerImpl ma3Cm = new ChunkManagerImpl(PRIMARY_SEED, 64);
        InfiniteWorld ma3World = new InfiniteWorld(ma3Cm, new FloatingOriginManager());
        GameCamera ma3Cam = new GameCamera(1280.0f, 720.0f);
        ma3Cam.setClampingEnabled(false);
        ma3Cam.setZoom(zoom);
        Vector2D focus = new Vector2D(-16.0f, 0.0f);
        ma3Cam.snapTo(focus);
        ma3Cm.updateStreaming(focus, ma3Cam);

        RecordingSpriteBatch ma3Batch = RecordingSpriteBatch.create();
        try {
            ma3Batch.setColor(Color.RED);
            ma3World.drawTerrain(ma3Batch, ma3Tm, ma3Cam, 0.32f);
            assertEquals(Color.WHITE, ma3Batch.getColor(), "drawTerrain must restore Color.WHITE");

            List<Chunk> ma3Visible = ma3Cm.getVisibleChunks(ma3Cam);
            List<Chunk> ma3Preloaded = ma3Cm.getPreloadedChunks();
            assertFalse(ma3Visible.isEmpty());
            for (Chunk c : ma3Visible) {
                assertTrue(((ChunkImpl) c).isRenderCacheReady(),
                        "Visible chunk " + ChunkKey.toString(c.getChunkKey()) + " must be render-cached at zoom " + zoom);
            }
            for (Chunk c : ma3Preloaded) {
                assertFalse(((ChunkImpl) c).isRenderCacheReady(),
                        "Non-visible preloaded chunk " + ChunkKey.toString(c.getChunkKey()) + " must remain uncached");
            }

            java.util.Set<Texture> biomeAtlasTexSet = new java.util.HashSet<>();
            for (com.spellstorm.assets.BiomeArtRegistry.BiomeAtlasId id : com.spellstorm.assets.BiomeArtRegistry.BiomeAtlasId.values()) {
                biomeAtlasTexSet.add(ma3Tm.getBiomeAtlasTexture(id));
            }
            int biomeDrawCount = 0;
            for (DrawCall dc : ma3Batch.draws) {
                if (biomeAtlasTexSet.contains(dc.texture)) {
                    biomeDrawCount++;
                    assertEquals(BiomeVisualProfile.WHITE_RGBA8888, dc.rgba,
                            "MA.3 baked biome ground/motif/transition art must draw untinted (Color.WHITE)");
                }
            }
            assertTrue(biomeDrawCount >= ma3Visible.size() * 100,
                    "Expected substantial MA.3 biome atlas draws across visible chunks");
        } finally {
            ma3Batch.dispose();
            ma3Tm.dispose();
        }

        // 2. Verify legacy Phase D.1 canonical tinted fallback path when biome atlases are disabled
        TextureManager tm = new TextureManager();
        tm.setBiomeAtlasesEnabled(false);
        tm.loadAll();
        assertFalse(tm.hasBiomeAtlases());

        ChunkManagerImpl cm = new ChunkManagerImpl(PRIMARY_SEED, 64);
        FloatingOriginManager originManager = new FloatingOriginManager();
        InfiniteWorld world = new InfiniteWorld(cm, originManager);
        assertNotNull(world.getAutotiler());

        // Custom lambda ChunkManager derives null Autotiler
        InfiniteWorld customLambdaWorld = new InfiniteWorld(new ChunkManagerImpl((cx, cy) -> new ChunkImpl(cx, cy)));
        assertNull(customLambdaWorld.getAutotiler());

        // Explicit Autotiler constructor
        Autotiler explicitTiler = new Autotiler(cm.getTerrainGenerator());
        InfiniteWorld explicitWorld = new InfiniteWorld(cm, null, explicitTiler);
        assertSame(explicitTiler, explicitWorld.getAutotiler());

        GameCamera camera = new GameCamera(1280.0f, 720.0f);
        camera.setClampingEnabled(false);
        camera.setZoom(zoom);
        // Position spanning negative/positive chunk seam and E-W highway (gy=0)
        camera.snapTo(focus);
        cm.updateStreaming(focus, camera);

        List<Chunk> visible = cm.getVisibleChunks(camera);
        List<Chunk> preloaded = cm.getPreloadedChunks();
        assertFalse(visible.isEmpty());

        RecordingSpriteBatch batch = RecordingSpriteBatch.create();
        try {
            // Null safety
            assertDoesNotThrow(() -> world.drawTerrain(null, tm, camera, 0.0f));
            assertDoesNotThrow(() -> world.drawTerrain(batch, null, camera, 0.0f));

            // Dirty initial batch color must be restored to WHITE
            batch.setColor(Color.RED);
            world.drawTerrain(batch, tm, camera, 0.32f);
            assertEquals(Color.WHITE, batch.getColor(), "drawTerrain must restore Color.WHITE");

            for (Chunk c : visible) {
                assertTrue(((ChunkImpl) c).isRenderCacheReady(),
                        "Visible chunk " + ChunkKey.toString(c.getChunkKey()) + " must be render-cached at zoom " + zoom);
            }
            for (Chunk c : preloaded) {
                assertFalse(((ChunkImpl) c).isRenderCacheReady(),
                        "Non-visible preloaded chunk " + ChunkKey.toString(c.getChunkKey()) + " must remain uncached");
            }

            // Verify WATER/BRIDGE draw calls use canonical white, and transition overlays use neighbor tints
            Texture transitionsTex = tm.getExtendedTexture(CompleteSheetId.TERRAIN_TRANSITIONS);
            assertNotNull(transitionsTex);

            Map<Long, DrawCall> baseDrawsByGlobalTile = new HashMap<>();
            List<DrawCall> transitionDraws = new ArrayList<>();
            for (DrawCall dc : batch.draws) {
                if (dc.texture == transitionsTex) {
                    transitionDraws.add(dc);
                } else {
                    int gx = Math.round(dc.x / TileMap.TILE_SIZE);
                    int gy = Math.round(dc.y / TileMap.TILE_SIZE);
                    baseDrawsByGlobalTile.put(ChunkKey.of(gx, gy), dc);
                }
            }
            assertEquals(visible.size() * Chunk.TILE_COUNT, baseDrawsByGlobalTile.size());

            // Check WATER/BRIDGE canonical white & land tile exact tint parity
            for (Chunk c : visible) {
                ChunkImpl ci = (ChunkImpl) c;
                for (int ly = 0; ly < Chunk.CHUNK_TILES; ly++) {
                    for (int lx = 0; lx < Chunk.CHUNK_TILES; lx++) {
                        int gx = (int) ChunkKey.chunkLocalToGlobalTileX(ci.getChunkX(), lx);
                        int gy = (int) ChunkKey.chunkLocalToGlobalTileY(ci.getChunkY(), ly);
                        DrawCall dc = baseDrawsByGlobalTile.get(ChunkKey.of(gx, gy));
                        assertNotNull(dc);
                        TileType t = ci.getLocalTile(lx, ly);
                        if (t == TileType.WATER || t.isBridge()) {
                            assertEquals(BiomeVisualProfile.WHITE_RGBA8888, dc.rgba,
                                    t + " must be drawn with canonical white tint");
                        } else {
                            assertEquals(ci.getCachedTileTintRgba8888(lx, ly), dc.rgba,
                                    "Base ground draw tint must match cached RGBA8888 at (" + gx + "," + gy + ")");
                        }
                    }
                }
            }

            // Verify every drawn transition overlay matches the neighbor grass/land biome tint
            assertFalse(transitionDraws.isEmpty(), "Highway/river test region must exercise tinted transition overlays");
            Autotiler autotiler = world.getAutotiler();
            for (DrawCall dc : transitionDraws) {
                int gx = Math.round(dc.x / TileMap.TILE_SIZE);
                int gy = Math.round(dc.y / TileMap.TILE_SIZE);
                int frameIdx = dc.srcX / 32;
                int dir = frameIdx & 3;
                int nx = gx + (dir == 1 ? 1 : (dir == 3 ? -1 : 0));
                int ny = gy + (dir == 2 ? 1 : (dir == 0 ? -1 : 0));
                int expectedTint = (frameIdx < 4)
                        ? autotiler.computeGrassOverhangTintRgba8888(nx, ny)
                        : autotiler.computeShoreTintRgba8888(nx, ny);
                assertEquals(expectedTint, dc.rgba,
                        "Transition frame " + frameIdx + " at (" + gx + "," + gy + ") must match neighbor (" + nx + "," + ny + ")");
            }
        } finally {
            batch.dispose();
            tm.dispose();
        }
    }

    @Test
    @DisplayName("Floating-origin rebase shifts draw coordinates without invalidating chunk render caches or altering tints")
    public void testFloatingOriginRebasePreservesCachedTintsAndShiftsDrawPositions() {
        TextureManager tm = new TextureManager();
        tm.setBiomeAtlasesEnabled(false);
        tm.loadAll();

        ChunkManagerImpl cm = new ChunkManagerImpl(PRIMARY_SEED, 64);
        FloatingOriginManager originManager = new FloatingOriginManager();
        InfiniteWorld world = new InfiniteWorld(cm, originManager);

        GameCamera camera = new GameCamera(1280.0f, 720.0f);
        camera.setClampingEnabled(false);
        camera.setZoom(GameCamera.DEFAULT_ZOOM);
        Vector2D focus = new Vector2D(512.0f, 512.0f);
        camera.snapTo(focus);
        cm.updateStreaming(focus, camera);

        ChunkImpl centerChunk = (ChunkImpl) cm.getChunk(0, 0);
        RecordingSpriteBatch batch = RecordingSpriteBatch.create();
        try {
            world.drawTerrain(batch, tm, camera, 0.0f);
            assertTrue(centerChunk.isRenderCacheReady());
            int preRebaseTint = centerChunk.getCachedTileTintRgba8888(15, 15);
            int preRebaseVariant = centerChunk.getCachedVariantFrame(15, 15);

            // Rebase origin by (+1024, -1024)
            originManager.rebaseWorldOrigin(1024L, -1024L);
            camera.onOriginShift(1024L, -1024L);
            Vector2D rebasedFocus = new Vector2D(focus.x - 1024.0f, focus.y + 1024.0f);
            cm.updateStreaming(rebasedFocus, camera);

            batch.draws.clear();
            batch.setColor(Color.GREEN);
            world.drawTerrain(batch, tm, camera, 0.16f);
            assertEquals(Color.WHITE, batch.getColor());

            assertTrue(centerChunk.isRenderCacheReady(), "Floating-origin shift must not invalidate cached chunk tints");
            assertEquals(preRebaseTint, centerChunk.getCachedTileTintRgba8888(15, 15));
            assertEquals(preRebaseVariant, centerChunk.getCachedVariantFrame(15, 15));

            // Global tile (15, 15) must now draw at ((15 * 32) - 1024, (15 * 32) + 1024)
            float expectedX = 15 * TileMap.TILE_SIZE - 1024.0f;
            float expectedY = 15 * TileMap.TILE_SIZE + 1024.0f;
            Texture transitionsTex = tm.getExtendedTexture(CompleteSheetId.TERRAIN_TRANSITIONS);
            boolean foundShiftedBaseTile = false;
            for (DrawCall dc : batch.draws) {
                if (dc.texture != transitionsTex
                        && Math.abs(dc.x - expectedX) < 1e-3f
                        && Math.abs(dc.y - expectedY) < 1e-3f) {
                    assertEquals(preRebaseTint, dc.rgba);
                    foundShiftedBaseTile = true;
                    break;
                }
            }
            assertTrue(foundShiftedBaseTile, "Expected rebased draw coordinates for chunk (0,0) tile (15,15)");
        } finally {
            batch.dispose();
            tm.dispose();
        }
    }

    @Test
    @DisplayName("RT-005: Neighbor border setLocalTile and applyDelta invalidate adjacent chunk transition cache")
    public void testCrossChunkBorderCacheInvalidationOnNeighborSetLocalTileAndApplyDelta() {
        TerrainGenerator gen = new TerrainGenerator(PRIMARY_SEED);
        Autotiler tiler = new Autotiler(gen);
        ChunkManagerImpl manager = new ChunkManagerImpl((cx, cy) -> new ChunkImpl(cx, cy), 64);
        InfiniteWorld world = new InfiniteWorld(manager, null, tiler);

        ChunkImpl left = (ChunkImpl) manager.getChunk(0, 0);
        ChunkImpl right = (ChunkImpl) manager.getChunk(1, 0);

        // Configure deterministic interior/border neighborhood around left(31, 10)
        left.setLocalTile(31, 9, TileType.GRASS);
        left.setLocalTile(31, 10, TileType.DIRT);
        left.setLocalTile(31, 11, TileType.GRASS);
        left.setLocalTile(30, 10, TileType.GRASS);
        right.setLocalTile(0, 10, TileType.GRASS);

        left.prepareRenderCache(tiler, world);
        assertTrue(left.isRenderCacheReady());
        assertEquals(15, left.getCachedGrassOverhangMask(31, 10));
        assertEquals(0, left.getCachedShoreTransitionMask(31, 10));

        // Mutate adjacent border tile via setLocalTile: must invalidate left's cache on next prepare/draw
        right.setLocalTile(0, 10, TileType.WATER);
        assertFalse(left.isRenderCacheReady(), "Editing neighbor seam tile must mark adjacent render cache stale");

        left.prepareRenderCache(tiler, world);
        assertTrue(left.isRenderCacheReady());
        int expectedGrassMaskAfterWater = tiler.getGrassOverhangMask(left, 31, 10, world);
        int expectedShoreMaskAfterWater = tiler.getShoreTransitionMask(left, 31, 10, world);
        assertEquals(13, expectedGrassMaskAfterWater);
        assertEquals(expectedGrassMaskAfterWater, left.getCachedGrassOverhangMask(31, 10));
        assertEquals(expectedShoreMaskAfterWater, left.getCachedShoreTransitionMask(31, 10));

        // Mutate back via Chunk.applyDelta on neighbor border tile
        ChunkDelta delta = new ChunkDelta(right.getChunkKey());
        delta.recordTileChange(0, 10, (byte) TileType.GRASS.getId());
        right.applyDelta(delta);
        assertFalse(left.isRenderCacheReady(), "Neighbor applyDelta on seam tile must invalidate adjacent render cache");

        left.prepareRenderCache(tiler, world);
        assertTrue(left.isRenderCacheReady());
        assertEquals(15, left.getCachedGrassOverhangMask(31, 10));
        assertEquals(0, left.getCachedShoreTransitionMask(31, 10));
    }

    @Test
    @DisplayName("RT-005: All 4 cardinal edges and 4 chunk corners invalidate accurately across signed coordinates")
    public void testAllCardinalEdgesAndCornersAcrossSignedChunkCoordinates() {
        TerrainGenerator gen = new TerrainGenerator(PRIMARY_SEED);
        Autotiler tiler = new Autotiler(gen);
        ChunkManagerImpl manager = new ChunkManagerImpl((cx, cy) -> new ChunkImpl(cx, cy), 64);
        InfiniteWorld world = new InfiniteWorld(manager, null, tiler);

        // Signed boundary cluster centered on (-1, -1): E=(0,-1) and S=(-1,0) cross negative-to-zero seams
        ChunkImpl center = (ChunkImpl) manager.getChunk(-1, -1);
        ChunkImpl north = (ChunkImpl) manager.getChunk(-1, -2);
        ChunkImpl east = (ChunkImpl) manager.getChunk(0, -1);
        ChunkImpl south = (ChunkImpl) manager.getChunk(-1, 0);
        ChunkImpl west = (ChunkImpl) manager.getChunk(-2, -1);

        // Fill center with DIRT at top-left/top-right/edges and WATER at bottom-left/bottom-right/edge midpoints
        for (int ly = 0; ly < Chunk.CHUNK_TILES; ly++) {
            for (int lx = 0; lx < Chunk.CHUNK_TILES; lx++) {
                center.setLocalTile(lx, ly, TileType.GRASS);
            }
        }
        // Test cardinal midpoints + corners with both DIRT (grass overhang) and WATER (shore transition)
        int[][] probedLocalTiles = new int[][]{
                {15, 0},  // N edge mid (DIRT)
                {31, 15}, // E edge mid (DIRT)
                {15, 31}, // S edge mid (WATER)
                {0, 15},  // W edge mid (WATER)
                {0, 0},   // NW corner (DIRT)
                {31, 0},  // NE corner (DIRT)
                {31, 31}, // SE corner (WATER)
                {0, 31}   // SW corner (WATER)
        };
        center.setLocalTile(15, 0, TileType.DIRT);
        center.setLocalTile(31, 15, TileType.DIRT);
        center.setLocalTile(15, 31, TileType.WATER);
        center.setLocalTile(0, 15, TileType.WATER);
        center.setLocalTile(0, 0, TileType.DIRT);
        center.setLocalTile(31, 0, TileType.DIRT);
        center.setLocalTile(31, 31, TileType.WATER);
        center.setLocalTile(0, 31, TileType.WATER);

        // Initialize neighbor seam tiles to GRASS so initial masks are non-zero across all edges/corners
        for (int i = 0; i < Chunk.CHUNK_TILES; i++) {
            north.setLocalTile(i, 31, TileType.GRASS);
            east.setLocalTile(0, i, TileType.GRASS);
            south.setLocalTile(i, 0, TileType.GRASS);
            west.setLocalTile(31, i, TileType.GRASS);
        }

        center.prepareRenderCache(tiler, world);
        assertAllProbedMasksMatch(center, tiler, world, probedLocalTiles);

        // Step 1: N midpoint via setLocalTile (STONE removes N overhang bit)
        north.setLocalTile(15, 31, TileType.STONE);
        center.prepareRenderCache(tiler, world);
        assertAllProbedMasksMatch(center, tiler, world, probedLocalTiles);

        // Step 2: E midpoint via applyDelta (WATER removes E grass bit and sets shore if applicable)
        ChunkDelta eDelta = new ChunkDelta(east.getChunkKey());
        eDelta.recordTileChange(0, 15, (byte) TileType.WATER.getId());
        east.applyDelta(eDelta);
        center.prepareRenderCache(tiler, world);
        assertAllProbedMasksMatch(center, tiler, world, probedLocalTiles);

        // Step 3: S midpoint (WATER tile in center) toggles neighbor shore transition when S flips GRASS -> WATER -> GRASS
        south.setLocalTile(15, 0, TileType.WATER);
        center.prepareRenderCache(tiler, world);
        assertAllProbedMasksMatch(center, tiler, world, probedLocalTiles);
        south.setLocalTile(15, 0, TileType.GRASS);
        center.prepareRenderCache(tiler, world);
        assertAllProbedMasksMatch(center, tiler, world, probedLocalTiles);

        // Step 4: W midpoint via applyDelta (GRASS -> DIRT affects WATER shore transition on center(0,15))
        ChunkDelta wDelta = new ChunkDelta(west.getChunkKey());
        wDelta.recordTileChange(31, 15, (byte) TileType.DIRT.getId());
        west.applyDelta(wDelta);
        center.prepareRenderCache(tiler, world);
        assertAllProbedMasksMatch(center, tiler, world, probedLocalTiles);

        // Step 5: Corners — mutate each corner's TWO touching cardinal neighbors independently
        // NW corner (0,0): N neighbor (-1,-2).local(0,31), W neighbor (-2,-1).local(31,0)
        north.setLocalTile(0, 31, TileType.STONE);
        center.prepareRenderCache(tiler, world);
        assertAllProbedMasksMatch(center, tiler, world, probedLocalTiles);
        west.setLocalTile(31, 0, TileType.WATER);
        center.prepareRenderCache(tiler, world);
        assertAllProbedMasksMatch(center, tiler, world, probedLocalTiles);

        // NE corner (31,0): N neighbor (-1,-2).local(31,31), E neighbor (0,-1).local(0,0)
        north.setLocalTile(31, 31, TileType.WATER);
        center.prepareRenderCache(tiler, world);
        assertAllProbedMasksMatch(center, tiler, world, probedLocalTiles);
        east.setLocalTile(0, 0, TileType.STONE);
        center.prepareRenderCache(tiler, world);
        assertAllProbedMasksMatch(center, tiler, world, probedLocalTiles);

        // SE corner (31,31) [WATER]: E neighbor (0,-1).local(0,31), S neighbor (-1,0).local(31,0)
        east.setLocalTile(0, 31, TileType.WATER);
        center.prepareRenderCache(tiler, world);
        assertAllProbedMasksMatch(center, tiler, world, probedLocalTiles);
        ChunkDelta seSouthDelta = new ChunkDelta(south.getChunkKey());
        seSouthDelta.recordTileChange(31, 0, (byte) TileType.WATER.getId());
        south.applyDelta(seSouthDelta);
        center.prepareRenderCache(tiler, world);
        assertAllProbedMasksMatch(center, tiler, world, probedLocalTiles);

        // SW corner (0,31) [WATER]: S neighbor (-1,0).local(0,0), W neighbor (-2,-1).local(31,31)
        south.setLocalTile(0, 0, TileType.STONE);
        center.prepareRenderCache(tiler, world);
        assertAllProbedMasksMatch(center, tiler, world, probedLocalTiles);
        ChunkDelta swWestDelta = new ChunkDelta(west.getChunkKey());
        swWestDelta.recordTileChange(31, 31, (byte) TileType.WATER.getId());
        west.applyDelta(swWestDelta);
        center.prepareRenderCache(tiler, world);
        assertAllProbedMasksMatch(center, tiler, world, probedLocalTiles);
    }

    private static void assertAllProbedMasksMatch(ChunkImpl chunk, Autotiler tiler, WorldGrid world, int[][] coords) {
        for (int[] xy : coords) {
            int lx = xy[0];
            int ly = xy[1];
            assertEquals(tiler.getGrassOverhangMask(chunk, lx, ly, world),
                    chunk.getCachedGrassOverhangMask(lx, ly),
                    "Grass overhang cache mismatch at (" + chunk.getChunkX() + "," + chunk.getChunkY() + ") local(" + lx + "," + ly + ")");
            assertEquals(tiler.getShoreTransitionMask(chunk, lx, ly, world),
                    chunk.getCachedShoreTransitionMask(lx, ly),
                    "Shore transition cache mismatch at (" + chunk.getChunkX() + "," + chunk.getChunkY() + ") local(" + lx + "," + ly + ")");
        }
    }

    @Test
    @DisplayName("RT-005: Unloaded-then-loaded neighbor and LRU eviction/reload with ChunkDelta refresh border cache")
    public void testUnloadedThenLoadedNeighborAndLruEvictionReloadUpdatesBorderCache() {
        TerrainGenerator gen = new TerrainGenerator(PRIMARY_SEED);
        Autotiler tiler = new Autotiler(gen);

        // Part A: Unloaded neighbor later added to ClusterWorldGrid with different border tile than generator default
        ClusterWorldGrid cluster = new ClusterWorldGrid();
        ChunkImpl center = new ChunkImpl(0, 0);
        gen.generateChunk(0, 0, center);
        center.setLocalTile(31, 10, TileType.DIRT);
        cluster.addChunk(center);

        // Cache when East chunk (1,0) is unloaded (Autotiler falls back to TerrainGenerator sampleTileType)
        center.prepareRenderCache(tiler, cluster);
        int maskWithUnloadedEast = center.getCachedGrassOverhangMask(31, 10);

        // Now load East chunk (1,0) with (0,10) forced to the opposite overhang state (GRASS vs WATER)
        TileType generatorEastSample = gen.sampleTileType(32, 10);
        TileType overrideEast = (generatorEastSample == TileType.GRASS) ? TileType.WATER : TileType.GRASS;
        ChunkImpl east = new ChunkImpl(1, 0);
        gen.generateChunk(1, 0, east);
        east.setLocalTile(0, 10, overrideEast);
        cluster.addChunk(east);

        assertFalse(center.isRenderCacheReady(), "Loading a missing border neighbor must invalidate center cache");
        center.prepareRenderCache(tiler, cluster);
        int maskAfterEastLoaded = center.getCachedGrassOverhangMask(31, 10);
        assertNotEquals(maskWithUnloadedEast, maskAfterEastLoaded,
                "Center edge mask must change once loaded neighbor differs from unloaded fallback");
        assertEquals(tiler.getGrassOverhangMask(center, 31, 10, cluster), maskAfterEastLoaded);

        // Part B: LRU eviction & reload of neighbor while center chunk stays resident in ChunkManagerImpl cache
        ChunkManagerImpl manager = new ChunkManagerImpl((cx, cy) -> new ChunkImpl(cx, cy), 32);
        InfiniteWorld world = new InfiniteWorld(manager, null, tiler);
        ChunkImpl residentLeft = (ChunkImpl) manager.getChunk(0, 0);
        ChunkImpl evictableRight = (ChunkImpl) manager.getChunk(1, 0);
        residentLeft.setLocalTile(31, 10, TileType.DIRT);
        residentLeft.setLocalTile(31, 9, TileType.GRASS);
        residentLeft.setLocalTile(31, 11, TileType.GRASS);
        residentLeft.setLocalTile(30, 10, TileType.GRASS);
        evictableRight.setLocalTile(0, 10, TileType.GRASS);

        residentLeft.prepareRenderCache(tiler, world);
        assertEquals(15, residentLeft.getCachedGrassOverhangMask(31, 10));

        // Save persistent delta for right(1,0) modifying seam tile (0,10) -> WATER, then evict right while keeping left resident
        ChunkDelta persistedRightDelta = new ChunkDelta(ChunkKey.of(1, 0));
        persistedRightDelta.recordTileChange(0, 10, (byte) TileType.WATER.getId());
        manager.saveDelta(persistedRightDelta);

        for (int i = 100; i < 140; i++) {
            manager.getChunk(i, 100);
        }
        // Center simulation radius at chunk (-1, 0) so cx in [-2..0] stays protected (including left(0,0))
        // while (1,0) falls outside the active zone and is evicted by pruneInactiveChunks()
        manager.updateStreaming(new Vector2D(-512.0f, 512.0f), null);
        assertNull(manager.peekLoadedChunk(1, 0), "Neighbor chunk (1,0) must have been evicted by LRU capacity");
        assertSame(residentLeft, manager.peekLoadedChunk(0, 0), "Left chunk (0,0) must remain the same resident instance");

        // Reload right chunk (1,0) — ChunkManagerImpl reapplies persistedRightDelta automatically
        ChunkImpl reloadedRight = (ChunkImpl) manager.getChunk(1, 0);
        assertEquals(TileType.WATER, reloadedRight.getLocalTile(0, 10));
        assertFalse(residentLeft.isRenderCacheReady(),
                "Resident left chunk cache must invalidate after neighbor eviction + delta reload");

        residentLeft.prepareRenderCache(tiler, world);
        assertEquals(13, residentLeft.getCachedGrassOverhangMask(31, 10));
        assertEquals(tiler.getGrassOverhangMask(residentLeft, 31, 10, world),
                residentLeft.getCachedGrassOverhangMask(31, 10));
    }
}
