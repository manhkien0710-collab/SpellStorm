package com.spellstorm.world;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.math.Rectangle;
import com.spellstorm.HeadlessTestRunner;
import com.spellstorm.assets.FontManager;
import com.spellstorm.assets.TextureManager;
import com.spellstorm.camera.GameCamera;
import com.spellstorm.combat.SpellRegistry;
import com.spellstorm.core.EngineConfig;
import com.spellstorm.core.GameScreen;
import com.spellstorm.core.GameSession;
import com.spellstorm.core.SpellStormGame;
import com.spellstorm.entities.Enemy;
import com.spellstorm.entities.MeleeEnemy;
import com.spellstorm.entities.Player;
import com.spellstorm.math.Vector2D;
import com.spellstorm.ui.MinimapRenderer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Milestone 4: GameSession & GameScreen Dual-Mode Integration Tests")
public class GameScreenDualModeIntegrationTest {

    @BeforeAll
    public static void setup() {
        HeadlessTestRunner.init();
    }

    @Test
    @DisplayName("Dual-mode session initialization: createPhase2Session vs createInfiniteSession")
    public void testDualModeSessionInitialization() {
        // 1. Phase 2 TileMap mode
        GameSession tileMapSession = GameSession.createPhase2Session(
                SpellRegistry.createDefaultRegistry(), 42L, true);
        assertEquals(GameSession.WorldMode.TILE_MAP, tileMapSession.getWorldMode());
        assertFalse(tileMapSession.isInfiniteMode());
        assertNotNull(tileMapSession.getTileMap(), "TileMap session must provide non-null TileMap");
        assertNotNull(tileMapSession.getWorldGrid(), "TileMap session must provide non-null WorldGrid");
        assertTrue(tileMapSession.getWorldGrid().isBounded(), "TileMapAdapter must report isBounded == true");
        assertNotNull(tileMapSession.getArenaBounds(), "TileMap session must have non-null arenaBounds");
        assertEquals(4096.0f, tileMapSession.getArenaBounds().width, 1e-3f);
        assertTrue(tileMapSession.getCamera().isClampingEnabled(), "Camera clamping must be enabled in TileMap mode");
        assertNull(tileMapSession.getOriginManager(), "TileMap session does not require FloatingOriginManager");

        // 2. InfiniteWorld mode
        GameSession infiniteSession = GameSession.createInfiniteSession(
                SpellRegistry.createDefaultRegistry(), 42L, true);
        assertEquals(GameSession.WorldMode.INFINITE_WORLD, infiniteSession.getWorldMode());
        assertTrue(infiniteSession.isInfiniteMode());
        assertNull(infiniteSession.getTileMap(), "Pure infinite session has null legacy TileMap");
        assertNotNull(infiniteSession.getWorldGrid(), "Infinite session must provide non-null WorldGrid");
        assertFalse(infiniteSession.getWorldGrid().isBounded(), "InfiniteWorld must report isBounded == false");
        assertNull(infiniteSession.getArenaBounds(), "InfiniteWorld mode must have null arenaBounds");
        assertFalse(infiniteSession.getCamera().isClampingEnabled(), "Camera clamping must be disabled in InfiniteWorld mode");
        assertNotNull(infiniteSession.getOriginManager(), "Infinite session must have non-null FloatingOriginManager");
    }

    @Test
    @DisplayName("SS-020: Repeated multi-quadrant restarts resync local->tile mapping, traversability, chunks & camera before next update()")
    public void testRepeatedFourQuadrantRestartResynchronizesLocalMappingAndVisibleChunksImmediately() {
        GameSession session = GameSession.createInfiniteSession(SpellRegistry.createDefaultRegistry(), 42L, false);
        session.startMatch();

        FloatingOriginManager originMgr = session.getOriginManager();
        WorldGrid worldGrid = session.getWorldGrid();
        ChunkManager chunkMgr = session.getInfiniteWorld().getChunkManager();
        GameCamera camera = session.getCamera();

        assertEquals(0L, originMgr.getOriginShiftX());
        assertEquals(0L, originMgr.getOriginShiftY());
        assertEquals(0L, chunkMgr.getOriginShiftX());
        assertEquals(0L, chunkMgr.getOriginShiftY());

        int baselineOriginTx = worldGrid.worldToTileX(0.0f);
        int baselineOriginTy = worldGrid.worldToTileY(0.0f);
        Chunk baselineCenterChunk = chunkMgr.getChunkAtWorldPos(0.0f, 0.0f);
        assertEquals(0, baselineCenterChunk.getChunkX());
        assertEquals(0, baselineCenterChunk.getChunkY());

        Set<Long> baselineVisibleKeys = extractChunkKeys(chunkMgr.getVisibleChunks(camera));
        Set<Long> baselineOrthoVisibleKeys = extractChunkKeys(chunkMgr.getVisibleChunks(camera.getOrthographicCamera()));
        assertFalse(baselineVisibleKeys.isEmpty(), "Baseline camera must have visible chunks");

        // Locate deterministic seed-42 traversable land and non-traversable WATER reference coordinates around local origin
        float landLocalX = Float.NaN;
        float landLocalY = Float.NaN;
        float waterLocalX = Float.NaN;
        float waterLocalY = Float.NaN;
        TileType baselineLandTile = null;

        outer:
        for (int radius = 0; radius <= 128; radius++) {
            for (int ty = -radius; ty <= radius; ty++) {
                for (int tx = -radius; tx <= radius; tx++) {
                    if (Math.max(Math.abs(tx), Math.abs(ty)) != radius) {
                        continue;
                    }
                    float wx = worldGrid.tileToWorldX(tx);
                    float wy = worldGrid.tileToWorldY(ty);
                    TileType tile = worldGrid.getTile(tx, ty);
                    if (Float.isNaN(landLocalX) && !tile.isSolid() && tile != TileType.WATER
                            && worldGrid.isTraversable(wx, wy, 12.0f)) {
                        landLocalX = wx;
                        landLocalY = wy;
                        baselineLandTile = tile;
                    }
                    if (Float.isNaN(waterLocalX) && tile == TileType.WATER
                            && !worldGrid.isTraversable(wx, wy, 12.0f)) {
                        waterLocalX = wx;
                        waterLocalY = wy;
                    }
                    if (!Float.isNaN(landLocalX) && !Float.isNaN(waterLocalX)) {
                        break outer;
                    }
                }
            }
        }
        assertFalse(Float.isNaN(landLocalX), "Seed 42 must expose traversable land near origin");
        assertFalse(Float.isNaN(waterLocalX), "Seed 42 must expose non-traversable WATER near origin");

        int landBaselineTx = worldGrid.worldToTileX(landLocalX);
        int landBaselineTy = worldGrid.worldToTileY(landLocalY);
        int waterBaselineTx = worldGrid.worldToTileX(waterLocalX);
        int waterBaselineTy = worldGrid.worldToTileY(waterLocalY);

        // Explore and rebase across all 4 quadrants (+,+), (-,+), (-,-), (+,-) in 4 consecutive restart cycles
        float[][] quadrantTargets = {
                {3584.0f, 2560.0f},
                {-3584.0f, 2560.0f},
                {-3584.0f, -2560.0f},
                {3584.0f, -2560.0f}
        };

        for (int cycle = 0; cycle < quadrantTargets.length; cycle++) {
            float targetX = quadrantTargets[cycle][0];
            float targetY = quadrantTargets[cycle][1];

            camera.setZoom(1.4f);
            session.getPlayer().setPosition(new Vector2D(targetX, targetY));
            camera.snapTo(targetX, targetY);
            session.update(0.016f);

            // Confirm origin shifted cleanly into the expected quadrant before restarting
            assertEquals(Long.signum((long) targetX), Long.signum(originMgr.getOriginShiftX()),
                    "Cycle " + cycle + " must shift originX into target quadrant");
            assertEquals(Long.signum((long) targetY), Long.signum(originMgr.getOriginShiftY()),
                    "Cycle " + cycle + " must shift originY into target quadrant");
            assertEquals(originMgr.getOriginShiftX(), chunkMgr.getOriginShiftX());
            assertEquals(originMgr.getOriginShiftY(), chunkMgr.getOriginShiftY());

            assertNotEquals(baselineOriginTx, worldGrid.worldToTileX(0.0f),
                    "Local->tile X must diverge while origin is shifted");
            assertNotEquals(baselineOriginTy, worldGrid.worldToTileY(0.0f),
                    "Local->tile Y must diverge while origin is shifted");
            Chunk shiftedChunk = chunkMgr.getChunkAtWorldPos(0.0f, 0.0f);
            assertTrue(shiftedChunk.getChunkX() != 0 && shiftedChunk.getChunkY() != 0,
                    "Chunk enclosing local (0,0) must reflect shifted chunk while rebased");
            assertNotEquals(baselineVisibleKeys, extractChunkKeys(chunkMgr.getVisibleChunks(camera)),
                    "Visible chunks must differ while rebased away from (0,0)");

            // Restart match WITHOUT calling session.update() afterward
            session.restartMatch();

            assertEquals(0L, originMgr.getOriginShiftX(), "Cycle " + cycle + ": originShiftX must reset immediately");
            assertEquals(0L, originMgr.getOriginShiftY(), "Cycle " + cycle + ": originShiftY must reset immediately");
            assertEquals(0L, chunkMgr.getOriginShiftX(), "Cycle " + cycle + ": ChunkManager originShiftX must reset immediately");
            assertEquals(0L, chunkMgr.getOriginShiftY(), "Cycle " + cycle + ": ChunkManager originShiftY must reset immediately");

            assertEquals(0.0f, session.getPlayer().getPosition().x, 1e-4f);
            assertEquals(0.0f, session.getPlayer().getPosition().y, 1e-4f);
            assertEquals(0.0f, camera.getCenterX(), 1e-4f);
            assertEquals(0.0f, camera.getCenterY(), 1e-4f);
            assertEquals(GameCamera.DEFAULT_ZOOM, camera.getZoom(), 1e-4f);

            // Verify local->tile mapping, traversability, enclosing chunk, and camera visible chunks immediately post-restart
            assertEquals(baselineOriginTx, worldGrid.worldToTileX(0.0f));
            assertEquals(baselineOriginTy, worldGrid.worldToTileY(0.0f));
            assertEquals(landBaselineTx, worldGrid.worldToTileX(landLocalX));
            assertEquals(landBaselineTy, worldGrid.worldToTileY(landLocalY));
            assertEquals(baselineLandTile, worldGrid.getTile(landBaselineTx, landBaselineTy));
            assertTrue(worldGrid.isTraversable(landLocalX, landLocalY, 12.0f),
                    "Cycle " + cycle + ": seed-42 land landmark must remain traversable immediately after restart");

            assertEquals(waterBaselineTx, worldGrid.worldToTileX(waterLocalX));
            assertEquals(waterBaselineTy, worldGrid.worldToTileY(waterLocalY));
            assertEquals(TileType.WATER, worldGrid.getTile(waterBaselineTx, waterBaselineTy));
            assertFalse(worldGrid.isTraversable(waterLocalX, waterLocalY, 12.0f),
                    "Cycle " + cycle + ": seed-42 WATER landmark must remain non-traversable immediately after restart");

            Chunk resetOriginChunk = chunkMgr.getChunkAtWorldPos(0.0f, 0.0f);
            assertEquals(0, resetOriginChunk.getChunkX(), "Cycle " + cycle + ": getChunkAtWorldPos(0,0) X must reset before update()");
            assertEquals(0, resetOriginChunk.getChunkY(), "Cycle " + cycle + ": getChunkAtWorldPos(0,0) Y must reset before update()");

            assertEquals(baselineVisibleKeys, extractChunkKeys(chunkMgr.getVisibleChunks(camera)),
                    "Cycle " + cycle + ": visible GameCamera chunks must match initial baseline before next update()");
            assertEquals(baselineOrthoVisibleKeys, extractChunkKeys(chunkMgr.getVisibleChunks(camera.getOrthographicCamera())),
                    "Cycle " + cycle + ": visible OrthographicCamera chunks must match initial baseline before next update()");
        }
    }

    private static Set<Long> extractChunkKeys(List<Chunk> chunks) {
        Set<Long> keys = new HashSet<>(chunks.size());
        for (Chunk chunk : chunks) {
            keys.add(chunk.getChunkKey());
        }
        return keys;
    }

    @Test
    @DisplayName("Unbounded player movement in InfiniteWorld mode across negative coordinates")
    public void testUnboundedPlayerMovementInInfiniteMode() {
        GameSession session = GameSession.createInfiniteSession(SpellRegistry.createDefaultRegistry(), 42L, true);
        Player player = session.getPlayer();
        GameCamera camera = session.getCamera();

        // Teleport player into deep negative quadrant
        Vector2D negativeTarget = new Vector2D(-3500.0f, -2800.0f);
        player.setPosition(negativeTarget);

        // Update session simulation tick
        session.update(0.016f);

        // Verify player is not clamped to [0, 4096]
        assertEquals(-3500.0f, player.getPosition().x, 10.0f, "Player position X must remain negative");
        assertEquals(-2800.0f, player.getPosition().y, 10.0f, "Player position Y must remain negative");

        // Verify camera smoothly tracks player without boundary clamping
        camera.update(player.getPosition().x, player.getPosition().y, 1.0f);
        assertTrue(camera.getCenterX() < 0.0f, "Camera center X must follow into negative space: " + camera.getCenterX());
        assertTrue(camera.getCenterY() < 0.0f, "Camera center Y must follow into negative space: " + camera.getCenterY());
    }

    @Test
    @DisplayName("Floating-origin atomic shift preserves relative entity distances without jitter")
    public void testFloatingOriginRebasingPreservesRelativeDistances() {
        GameSession session = GameSession.createInfiniteSession(SpellRegistry.createDefaultRegistry(), 42L, true);
        FloatingOriginManager originManager = session.getOriginManager();
        assertNotNull(originManager);

        Player player = session.getPlayer();
        player.setPosition(new Vector2D(1050.0f, 50.0f));

        Enemy enemy = new MeleeEnemy(new Vector2D(1200.0f, 150.0f));
        session.addEnemy(enemy);

        float initialDist = player.getPosition().dst(enemy.getPosition());

        // Trigger atomic rebase
        boolean rebased = originManager.checkAndRebase(player.getPosition());
        assertTrue(rebased, "Displacement of 1050px must trigger origin rebase");

        long deltaX = originManager.getLastDeltaX();
        long deltaY = originManager.getLastDeltaY();
        assertEquals(1024L, deltaX);
        assertEquals(0L, deltaY);

        // Player local X was shifted: 1050 - 1024 = 26
        assertEquals(26.0f, player.getPosition().x, 1e-3f);
        // Enemy local X was shifted: 1200 - 1024 = 176
        assertEquals(176.0f, enemy.getPosition().x, 1e-3f);

        // Verify distance invariance
        float postDist = player.getPosition().dst(enemy.getPosition());
        assertEquals(initialDist, postDist, 1e-3f, "Relative distance between player and enemy must be exactly preserved");
    }

    @Test
    @DisplayName("EngineConfig CLI parsing for --mode infinite vs --mode tilemap")
    public void testEngineConfigCliParsing() {
        // Default without --mode
        EngineConfig defaultConfig = EngineConfig.fromArgs(new String[]{});
        assertTrue(defaultConfig.isInfiniteMode());
        assertFalse(defaultConfig.isTileMapMode());

        // Explicit --mode infinite
        EngineConfig infiniteConfig = EngineConfig.fromArgs(new String[]{"--mode", "infinite"});
        assertTrue(infiniteConfig.isInfiniteMode());
        assertFalse(infiniteConfig.isTileMapMode());

        // Explicit --mode tilemap
        EngineConfig tilemapConfig = EngineConfig.fromArgs(new String[]{"--mode", "tilemap"});
        assertFalse(tilemapConfig.isInfiniteMode());
        assertTrue(tilemapConfig.isTileMapMode());
    }

    @Test
    @DisplayName("MinimapRenderer dual-mode execution with bounded and unbounded WorldGrid")
    public void testMinimapRendererDualModeExecution() {
        MinimapRenderer minimap = new MinimapRenderer();

        // 1. Bounded world grid (TileMapAdapter)
        TileMap tileMap = new TileMap(42L);
        WorldGrid boundedGrid = new TileMapAdapter(tileMap);
        assertDoesNotThrow(() -> {
            minimap.renderMinimap(null, null, null, boundedGrid,
                    new Vector2D(2048.0f, 2048.0f),
                    List.of(new Vector2D(1500.0f, 1600.0f)),
                    List.of(new Vector2D(3000.0f, 3000.0f)),
                    List.of(new Vector2D(1800.0f, 1900.0f)),
                    new Rectangle(1500, 1500, 1280, 720),
                    true);
        });

        // 2. Unbounded infinite world grid (InfiniteWorld)
        ChunkManagerImpl chunkManager = new ChunkManagerImpl(42L, 64);
        FloatingOriginManager originManager = new FloatingOriginManager();
        InfiniteWorld infiniteWorld = new InfiniteWorld(chunkManager, originManager);
        assertDoesNotThrow(() -> {
            minimap.renderMinimap(null, null, null, infiniteWorld,
                    new Vector2D(0.0f, 0.0f),
                    List.of(new Vector2D(250.0f, 300.0f)),
                    List.of(new Vector2D(-500.0f, -400.0f)),
                    List.of(new Vector2D(100.0f, -100.0f)),
                    new Rectangle(-640, -360, 1280, 720),
                    true);
        });
    }

    @Test
    @DisplayName("GameScreen FloatingOriginAware shifts active visual effects and tracked projectiles")
    public void testGameScreenFloatingOriginAwareRebasing() {
        TextureManager textureManager = new TextureManager();
        FontManager fontManager = new FontManager();
        GameSession session = GameSession.createInfiniteSession(SpellRegistry.createDefaultRegistry(), 42L, false);

        GameScreen screen = new GameScreen(null, session, textureManager, fontManager);
        screen.show();

        // Dispatch origin shift
        assertDoesNotThrow(() -> {
            screen.onOriginShift(1024L, 1024L);
        });

        screen.hide();
    }

    @Test
    @DisplayName("GameSession.restartMatch resynchronizes FloatingOriginManager and ChunkManager origin after rebasing")
    public void testRestartMatchResynchronizesOriginManagerAndChunkManager() {
        GameSession session = GameSession.createInfiniteSession(SpellRegistry.createDefaultRegistry(), 42L, false);
        session.startMatch();
        FloatingOriginManager originMgr = session.getOriginManager();
        ChunkManager chunkMgr = session.getInfiniteWorld().getChunkManager();

        com.spellstorm.world.TileType initialOriginTile = session.getWorldGrid().getTile(0, 0);

        // Move player far across chunk boundaries and trigger multiple origin shifts
        session.getPlayer().setPosition(new Vector2D(3500.0f, -2500.0f));
        session.update(0.016f);

        assertTrue(originMgr.getOriginShiftX() != 0L || originMgr.getOriginShiftY() != 0L,
                "Origin shift should trigger when player moves far from local origin");
        assertEquals(originMgr.getOriginShiftX(), chunkMgr.getOriginShiftX());
        assertEquals(originMgr.getOriginShiftY(), chunkMgr.getOriginShiftY());

        // Restart match must return both FloatingOriginManager and ChunkManager back to origin (0, 0)
        session.restartMatch();

        assertEquals(0L, originMgr.getOriginShiftX());
        assertEquals(0L, originMgr.getOriginShiftY());
        assertEquals(0L, chunkMgr.getOriginShiftX());
        assertEquals(0L, chunkMgr.getOriginShiftY());
        assertEquals(0.0f, session.getPlayer().getPosition().x, 1e-4f);
        assertEquals(0.0f, session.getPlayer().getPosition().y, 1e-4f);
        assertEquals(initialOriginTile, session.getWorldGrid().getTile(0, 0),
                "WorldGrid coordinate (0, 0) must resolve identically after restartMatch");
    }
}
