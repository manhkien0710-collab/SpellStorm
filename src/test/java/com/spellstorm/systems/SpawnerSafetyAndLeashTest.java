package com.spellstorm.systems;

import com.spellstorm.HeadlessTestRunner;
import com.spellstorm.camera.GameCamera;
import com.spellstorm.combat.SpellRegistry;
import com.spellstorm.core.GameSession;
import com.spellstorm.core.GameState;
import com.spellstorm.entities.BossEnemy;
import com.spellstorm.entities.Enemy;
import com.spellstorm.entities.EnemyType;
import com.spellstorm.entities.Entity;
import com.spellstorm.entities.MeleeEnemy;
import com.spellstorm.math.Vector2D;
import com.spellstorm.world.ChunkImpl;
import com.spellstorm.world.ChunkManagerImpl;
import com.spellstorm.world.FloatingOriginManager;
import com.spellstorm.world.InfiniteWorld;
import com.spellstorm.world.TileMap;
import com.spellstorm.world.TileType;
import com.spellstorm.world.WorldGrid;
import com.spellstorm.world.WorldSaveSnapshot;
import com.spellstorm.world.WorldSaveStore;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Constructor;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("SS-054: Spawner Camera Safety (RT-011), Fail-Closed Fallback (RT-012) & InfiniteWorld Leash (RT-013)")
public class SpawnerSafetyAndLeashTest {

    @BeforeAll
    static void init() {
        HeadlessTestRunner.init();
    }

    @BeforeEach
    void resetIds() {
        Entity.resetIdCounter(1);
    }

    // -------------------------------------------------------------------------
    // RT-011: Off-screen dynamic placement
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("RT-011: InfiniteWorld and TileMap keep all normal and Boss spawns off-screen across zooms and aspects")
    void testOffscreenAcrossZoomsAndAspects() {
        float[] zooms = {0.75f, 1.35f, 2.25f};
        float[][] viewports = {{1280f, 720f}, {1680f, 720f}, {960f, 720f}};

        GameSession infSession = GameSession.createInfiniteSession(null, 42L, false);
        infSession.startMatch();
        verifyCameraMatrix(infSession, new Vector2D(0f, 0f), zooms, viewports);

        GameSession p2Session = GameSession.createPhase2Session(null, 42L, false);
        p2Session.startMatch();
        verifyCameraMatrix(p2Session, new Vector2D(2048f, 2048f), zooms, new float[][]{{1280f, 720f}});
    }

    private void verifyCameraMatrix(GameSession session, Vector2D playerPos, float[] zooms, float[][] viewports) {
        EnemySpawner spawner = session.getSpawner();
        GameCamera cam = session.getCamera();
        WorldGrid grid = session.getWorldGrid();
        int attempts = 0;
        int nonNull = 0;

        for (float[] vp : viewports) {
            for (float zoom : zooms) {
                cam.setViewportSize(vp[0], vp[1]);
                cam.setZoom(zoom);
                cam.setCenter(playerPos);
                for (int i = 0; i < 40; i++) {
                    attempts++;
                    Enemy e = spawner.spawnEnemy(playerPos);
                    if (e != null) {
                        nonNull++;
                        assertFalse(cam.isVisible(e.getPosition(), e.getRadius() + EnemySpawner.CAMERA_OFFSCREEN_PADDING_PX),
                                "Normal spawn leaked inside expanded viewport at zoom=" + zoom + " vp=" + vp[0] + "x" + vp[1]);
                        assertTrue(grid.isTraversable(e.getX(), e.getY(), e.getRadius()),
                                "Spawn not traversable");
                    }
                }
                attempts++;
                Enemy boss = spawner.spawnBoss(playerPos);
                if (boss != null) {
                    nonNull++;
                    assertFalse(cam.isVisible(boss.getPosition(), boss.getRadius() + EnemySpawner.CAMERA_OFFSCREEN_PADDING_PX),
                            "Boss spawn leaked inside expanded viewport at zoom=" + zoom);
                    assertTrue(grid.isTraversable(boss.getX(), boss.getY(), boss.getRadius()));
                }
            }
        }
        assertTrue(nonNull >= attempts * 0.90, "Expected >= 90% valid yield, got " + nonNull + "/" + attempts);
    }

    @Test
    @DisplayName("RT-011: Handles camera lag offset and finite arena edge clamping without visible spawns")
    void testCameraLagAndFiniteEdgeClamping() {
        GameSession infSession = GameSession.createInfiniteSession(null, 20261115L, false);
        infSession.startMatch();
        GameCamera infCam = infSession.getCamera();
        infCam.setViewportSize(1280f, 720f);
        infCam.setZoom(0.75f);
        infCam.setCenter(180f, 110f);
        Vector2D laggedPlayer = new Vector2D(0f, 0f);
        for (int i = 0; i < 50; i++) {
            Enemy e = infSession.getSpawner().spawnEnemy(laggedPlayer);
            assertNotNull(e);
            assertFalse(infCam.isVisible(e.getPosition(), e.getRadius() + EnemySpawner.CAMERA_OFFSCREEN_PADDING_PX));
            assertTrue(e.getPosition().dist(laggedPlayer) >= 380f - 1e-2f);
        }

        GameSession p2Session = GameSession.createPhase2Session(null, 42L, false);
        p2Session.startMatch();
        GameCamera p2Cam = p2Session.getCamera();
        Vector2D cornerPlayer = new Vector2D(180f, 180f);
        for (float z : new float[]{0.75f, 1.35f}) {
            p2Cam.setZoom(z);
            p2Cam.setCenter(cornerPlayer);
            int nonNull = 0;
            for (int i = 0; i < 40; i++) {
                Enemy e = p2Session.getSpawner().spawnEnemy(cornerPlayer);
                if (e != null) {
                    nonNull++;
                    assertFalse(p2Cam.isVisible(e.getPosition(), e.getRadius() + EnemySpawner.CAMERA_OFFSCREEN_PADDING_PX));
                    assertTrue(p2Session.getWorldGrid().isTraversable(e.getX(), e.getY(), e.getRadius()));
                }
            }
            assertTrue(nonNull >= 36, "Expected >= 90% yield near finite clamped edge at zoom=" + z);
        }
    }

    // -------------------------------------------------------------------------
    // RT-012: Fail-closed fallback & retry cadence
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("RT-012: All-WATER, tiny island, and wholly-visible finite TileMap fail closed with null cleanly")
    void testFailClosedAllWaterTinyIslandAndWhollyVisible() {
        // 1. All water
        GameSession waterSess = GameSession.createPhase2Session(null, 42L, false);
        waterSess.startMatch();
        fillTileMap(waterSess.getTileMap(), TileType.WATER);
        Vector2D center = new Vector2D(2048f, 2048f);
        waterSess.getCamera().setCenter(center);
        assertNull(waterSess.getSpawner().spawnEnemy(center));
        assertNull(waterSess.getSpawner().spawnBoss(center));

        // 2. Tiny 3x3 island (no valid off-screen exterior tiles)
        fillTileMap(waterSess.getTileMap(), TileType.WATER);
        for (int ty = 63; ty <= 65; ty++) {
            for (int tx = 63; tx <= 65; tx++) {
                waterSess.getTileMap().setTile(tx, ty, TileType.GRASS);
            }
        }
        Vector2D islandCenter = waterSess.getTileMap().tileToWorld(64, 64);
        assertNull(waterSess.getSpawner().spawnEnemy(islandCenter));
        assertNull(waterSess.getSpawner().spawnBoss(islandCenter));

        // 3. Wholly-visible finite map (viewport exceeds entire 4096x4096 world)
        GameSession visSess = GameSession.createPhase2Session(null, 42L, false);
        visSess.startMatch();
        visSess.getCamera().setViewportSize(5000f, 5000f);
        visSess.getCamera().setZoom(1.0f);
        visSess.getCamera().setCenter(center);
        assertNull(visSess.getSpawner().spawnEnemy(center));
        assertNull(visSess.getSpawner().spawnBoss(center));
    }

    @Test
    @DisplayName("RT-012: Null initial wave skips cleanly without late burst; failed Boss retries in 3.0s then 90.0s")
    void testNullSkipAntiBurstAndBossRetry3s() {
        GameSession sess = GameSession.createPhase2Session(null, 42L, false);
        sess.startMatch();
        TileMap map = sess.getTileMap();
        fillTileMap(map, TileType.WATER);
        for (int ty = 63; ty <= 65; ty++) {
            for (int tx = 63; tx <= 65; tx++) {
                map.setTile(tx, ty, TileType.GRASS);
            }
        }
        Vector2D pos = map.tileToWorld(64, 64);
        sess.getCamera().setCenter(pos);
        EnemySpawner spawner = sess.getSpawner();
        List<Enemy> active = new ArrayList<>();

        // Trigger initial wave while surrounded by water -> skipped cleanly, no nulls
        spawner.update(1.5f, pos, active);
        assertTrue(active.isEmpty());

        // Unlock exterior grass -> immediately advance small dt -> NO catch-up initial wave burst
        fillOuterRingGrass(map);
        spawner.update(0.2f, pos, active); // elapsed = 1.7s, below 2.2s normal interval
        assertTrue(active.isEmpty(), "Initial wave must not burst after prior fail-closed tick");

        // Re-flood exterior before 60s Boss milestone
        fillTileMap(map, TileType.WATER);
        for (int ty = 63; ty <= 65; ty++) {
            for (int tx = 63; tx <= 65; tx++) {
                map.setTile(tx, ty, TileType.GRASS);
            }
        }
        for (int i = 0; i < 116; i++) {
            spawner.update(0.5f, pos, active); // reaches 59.7s
        }
        assertEquals(0, countBosses(active));

        // Cross 60.0s while blocked -> fails cleanly and sets 3.0s retry timer
        spawner.update(0.5f, pos, active); // 60.2s
        assertEquals(0, countBosses(active));

        fillOuterRingGrass(map);
        spawner.update(2.0f, pos, active); // 62.2s (< 60.2 + 3.0s)
        assertEquals(0, countBosses(active), "Boss should wait full 3.0s retry delay");

        spawner.update(1.2f, pos, active); // 63.4s (>= 63.2s)
        assertEquals(1, countBosses(active), "Boss must spawn once after 3.0s retry succeeds");

        // After success, next Boss cadence waits 90s (or 10s check if active)
        for (int i = 0; i < 20; i++) {
            spawner.update(0.5f, pos, active);
        }
        assertEquals(1, countBosses(active));
    }

    // -------------------------------------------------------------------------
    // RT-013: InfiniteWorld normal leash, cap freedom, Boss relocation & pause
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("RT-013: Far normal enemies despawn after 1.0s grace with zero rewards/XP, keeping cap free; TILE_MAP unaffected")
    void testNormalLeashZeroRewardCapFreedomAndTileMapNegative() {
        // 1. InfiniteWorld: grace timing + visible exclusion + zero rewards
        GameSession infSess = GameSession.createInfiniteSession(null, 20261115L, false);
        infSess.startMatch();
        Vector2D p = infSess.getPlayer().getPosition();
        Enemy farNormal = new MeleeEnemy(new Vector2D(p.x - 2400.0f, p.y));
        BalanceConfig.defaults().applyToEnemy(farNormal);
        infSess.addEnemy(farNormal);

        // Near visible enemy stays safe indefinitely
        Enemy nearNormal = new MeleeEnemy(new Vector2D(p.x + 120.0f, p.y));
        BalanceConfig.defaults().applyToEnemy(nearNormal);
        infSess.addEnemy(nearNormal);

        float dt = 1.0f / 60.0f;
        // Advance 0.6s (< 1.0s grace) -> farNormal must still exist
        for (int i = 0; i < 36; i++) {
            infSess.update(dt, new Vector2D(p.x + 200f, p.y));
            infSess.getPlayer().heal(500f);
        }
        assertTrue(infSess.getEnemies().contains(farNormal), "Grace window should keep enemy before 1.0s");

        // Cross 1.0s grace -> farNormal despawns cleanly with zero rewards/XP
        for (int i = 0; i < 30; i++) {
            infSess.update(dt, new Vector2D(p.x + 200f, p.y));
            infSess.getPlayer().heal(500f);
        }
        assertFalse(infSess.getEnemies().contains(farNormal), "Far off-screen normal enemy must despawn after 1.0s");
        assertTrue(infSess.getEnemies().contains(nearNormal), "Visible enemy must never be culled");
        assertEquals(0, infSess.getEnemiesDefeated(), "Leash despawn must never increment kill count");
        assertEquals(0, infSess.getExperienceSystem().getPickupCount(), "Leash despawn must never drop XP gems");
        assertTrue(infSess.getNormalDespawnedCount() >= 1);

        // 2. 75s East sprint keeps max distance bounded & forces LRU chunk eviction (> 64 capacity)
        GameSession sprint = GameSession.createInfiniteSession(null, 20261115L, false);
        sprint.startMatch();
        for (int i = 0; i < 75 * 60; i++) {
            sprint.getPlayer().handleMovementInputGrid(false, false, false, true, dt, sprint.getWorldGrid());
            sprint.update(dt, new Vector2D(sprint.getPlayer().getX() + 200f, sprint.getPlayer().getY()));
            sprint.getPlayer().heal(500f);
        }
        Vector2D finalP = sprint.getPlayer().getPosition();
        float maxD = 0f;
        for (Enemy e : sprint.getEnemies()) {
            maxD = Math.max(maxD, e.getPosition().dist(finalP));
        }
        assertTrue(maxD <= sprint.getEffectiveLeashRadius() + 100f,
                "Expected leashed maxDist <= leash, got " + maxD);
        assertEquals(0, sprint.getEnemiesDefeated());
        assertEquals(0, sprint.getExperienceSystem().getPickupCount());
        ChunkManagerImpl cm = (ChunkManagerImpl) sprint.getInfiniteWorld().getChunkManager();
        assertTrue(cm.getTotalChunksEvicted() > 0L, "Expected streaming eviction during 45s sprint");

        // 3. Negative check: TILE_MAP never leashes far enemies
        GameSession tileSess = GameSession.createPhase2Session(null, 42L, false);
        tileSess.startMatch();
        tileSess.getPlayer().setPosition(200f, 200f);
        Enemy farTile = new MeleeEnemy(new Vector2D(3800f, 3800f));
        BalanceConfig.defaults().applyToEnemy(farTile);
        tileSess.addEnemy(farTile);
        for (int i = 0; i < 180; i++) {
            tileSess.getPlayer().setPosition(200f, 200f);
            tileSess.update(dt, new Vector2D(400f, 200f));
            tileSess.getPlayer().heal(500f);
        }
        assertTrue(farTile.isAlive() && tileSess.getEnemies().contains(farTile));
    }

    @Test
    @DisplayName("RT-013: Injured Boss relocates same instance preserving ID/HP/cooldowns, or pauses cleanly when awaiting")
    void testBossSameInstanceRelocationAndAwaitingState() {
        GameSession sess = GameSession.createInfiniteSession(null, 42L, false);
        sess.startMatch();
        Enemy spawned = sess.getSpawner().spawnBoss(sess.getPlayer().getPosition());
        assertNotNull(spawned);
        BossEnemy boss = assertInstanceOf(BossEnemy.class, spawned);
        sess.addEnemy(boss);

        int bossId = boss.getId();
        boss.takeDamage(boss.getMaxHealth() * 0.45f, true);
        float expectedHp = boss.getHealth();
        boss.setVolleyTimer(2.5f);
        float dt = 1.0f / 60.0f;

        // Sprint East for 18s -> Boss relocated same instance off-screen near player
        int prevReloc = sess.getBossRelocatedCount();
        for (int i = 0; i < 18 * 60; i++) {
            sess.getPlayer().handleMovementInputGrid(false, false, false, true, dt, sess.getWorldGrid());
            sess.update(dt, new Vector2D(sess.getPlayer().getX() + 200f, sess.getPlayer().getY()));
            sess.getPlayer().heal(500f);
            if (sess.getBossRelocatedCount() > prevReloc) {
                assertFalse(sess.getCamera().isVisible(boss.getPosition(), boss.getRadius()),
                        "Boss relocation must place Boss off-screen");
                prevReloc = sess.getBossRelocatedCount();
            }
        }

        assertTrue(sess.getEnemies().contains(boss));
        BossEnemy found = null;
        for (Enemy e : sess.getEnemies()) {
            if (e == boss) {
                found = (BossEnemy) e;
            }
        }
        assertSame(boss, found);
        assertEquals(bossId, found.getId());
        assertEquals(expectedHp, found.getHealth(), 0.01f);
        assertTrue(sess.getBossRelocatedCount() >= 1);
        assertTrue(found.getPosition().dist(sess.getPlayer().getPosition()) <= 1800f);

        // Verify awaitingRelocation state pauses AI/contact/volley & clears on return
        GameSession pauseSess = GameSession.createInfiniteSession(null, 42L, false);
        pauseSess.startMatch();
        pauseSess.getCamera().setViewportSize(1280f, 720f);
        BossEnemy awaitingBoss = new BossEnemy(new Vector2D(-3000f, 0f));
        BalanceConfig.defaults().applyToEnemy(awaitingBoss);
        awaitingBoss.setAwaitingRelocation(true);
        awaitingBoss.setRelocateRetryTimer(GameSession.BOSS_RELOCATE_RETRY_SECONDS);
        awaitingBoss.setVelocity(100f, 100f);
        pauseSess.addEnemy(awaitingBoss);

        Vector2D frozenPos = awaitingBoss.getPosition().cpy();
        pauseSess.update(dt, new Vector2D(200f, 0f));
        assertEquals(frozenPos.x, awaitingBoss.getX(), 1e-3f);
        assertEquals(frozenPos.y, awaitingBoss.getY(), 1e-3f);
        assertEquals(0.0f, awaitingBoss.getVelocity().len(), 1e-3f);

        // Moving player back next to Boss clears awaitingRelocation immediately
        pauseSess.getPlayer().setPosition(awaitingBoss.getPosition());
        pauseSess.update(dt, awaitingBoss.getPosition());
        assertFalse(awaitingBoss.isAwaitingRelocation());

        // Zero remote chunk generation while awaitingRelocation during retry cooldown (< 1.5s)
        pauseSess.getPlayer().setPosition(0f, 0f);
        pauseSess.getCamera().setCenter(0f, 0f);
        pauseSess.getInfiniteWorld().getChunkManager().updateStreaming(
                pauseSess.getPlayer().getPosition(), pauseSess.getCamera());
        awaitingBoss.relocateTo(new Vector2D(-4000f, 0f));
        awaitingBoss.setAwaitingRelocation(true);
        awaitingBoss.setRelocateRetryTimer(GameSession.BOSS_RELOCATE_RETRY_SECONDS);
        ChunkManagerImpl pauseCm = (ChunkManagerImpl) pauseSess.getInfiniteWorld().getChunkManager();
        long genBefore = pauseCm.getTotalChunksGenerated();
        for (int i = 0; i < 50; i++) { // 0.83s < 1.2s initial wave & < 1.5s retry cooldown
            pauseSess.update(dt, new Vector2D(200f, 0f));
        }
        assertEquals(genBefore, pauseCm.getTotalChunksGenerated(),
                "Boss in awaitingRelocation cooldown must not trigger remote chunk generation");

        // Zoom out -> leash expands; zoom back in -> leash shrinks back cleanly to 1800px
        pauseSess.getCamera().setViewportSize(1680f, 720f);
        pauseSess.getCamera().setZoom(0.75f);
        pauseSess.getCamera().setCenter(pauseSess.getPlayer().getPosition());
        float zoomedOutLeash = pauseSess.getEffectiveLeashRadius();
        assertTrue(zoomedOutLeash > GameSession.FAR_ENEMY_LEASH_MIN_PX,
                "Zoomed-out 21:9 leash must scale above 1800px, got " + zoomedOutLeash);
        pauseSess.getCamera().setViewportSize(1280f, 720f);
        pauseSess.getCamera().setZoom(1.35f);
        assertEquals(GameSession.FAR_ENEMY_LEASH_MIN_PX, pauseSess.getEffectiveLeashRadius(), 1e-2f);

        // Reset counters clean on restartMatch
        sess.restartMatch();
        assertEquals(0, sess.getNormalDespawnedCount());
        assertEquals(0, sess.getBossRelocatedCount());
        assertEquals(0, sess.getBossRelocateDeferredCount());
    }

    @Test
    @DisplayName("RT-011/F.2: Respects negative chunks, floating-origin rebasing, and persisted F.2 water edits")
    void testNegativeChunksRebaseAndF2TileEditParity(@TempDir Path tempDir) {
        long seed = 20261115L;
        ChunkManagerImpl cmW = new ChunkManagerImpl(seed, 64);
        InfiniteWorld wW = new InfiniteWorld(cmW, new FloatingOriginManager());
        int editTx = -40;
        int editTy = -40;
        for (int dy = -2; dy <= 2; dy++) {
            for (int dx = -2; dx <= 2; dx++) {
                assertTrue(wW.recordTileEdit(editTx + dx, editTy + dy, TileType.WATER).isAccepted());
            }
        }
        Path saveFile = tempDir.resolve("f2_water_edit.json");
        WorldSaveStore store = new WorldSaveStore();
        assertTrue(store.save(saveFile, wW.exportWorldSaveSnapshot()).isSuccess());

        ChunkManagerImpl cmR = new ChunkManagerImpl(seed, 64);
        FloatingOriginManager fomR = new FloatingOriginManager();
        InfiniteWorld wR = new InfiniteWorld(cmR, fomR);
        WorldSaveSnapshot loaded = store.load(saveFile).getSnapshot();
        assertNotNull(loaded);
        assertTrue(wR.importWorldSaveSnapshot(loaded).isSuccess());

        fomR.rebaseWorldOrigin(-2048L, -2048L);
        EnemySpawner spawner = EnemySpawner.forWorldGrid(wR, new Random(77L), BalanceConfig.defaults());
        GameCamera cam = new GameCamera(1280f, 720f);
        cam.setClampingEnabled(false);
        Vector2D negAnchor = new Vector2D(wR.tileToWorldX(-10), wR.tileToWorldY(-10));
        cam.setCenter(negAnchor);
        spawner.setCamera(cam);

        for (int i = 0; i < 60; i++) {
            Enemy e = spawner.spawnEnemy(negAnchor);
            assertNotNull(e);
            assertFalse(cam.isVisible(e.getPosition(), e.getRadius() + EnemySpawner.CAMERA_OFFSCREEN_PADDING_PX));
            assertTrue(wR.isTraversable(e.getX(), e.getY(), e.getRadius()),
                    "Spawned enemy must respect loaded F.2 WATER edits after negative-chunk rebase");
        }
    }

    // -------------------------------------------------------------------------
    // RT-014: Shared fallback/relocation/leash distance envelope contract
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("RT-014: Distant island beyond envelope is rejected for spawn & Boss relocation without thrashing")
    void testDistantIslandBeyondEnvelopeRejectedAndBossDefersCleanly() throws Exception {
        GameSession sess = createSyntheticInfiniteSession(33L,
                (gx, gy) -> (gx >= -3 && gx <= 3 && gy >= -3 && gy <= 3)
                        || (gx >= 42 && gx <= 50 && gy >= 42 && gy <= 50));
        sess.startMatch();
        sess.getCamera().setViewportSize(1280f, 720f);
        sess.getCamera().setZoom(0.75f);
        sess.getCamera().setCenter(0f, 0f);

        for (int i = 0; i < 64; i++) {
            assertNull(sess.getSpawner().spawnEnemy(sess.getPlayer().getPosition(), EnemyType.MELEE));
            assertNull(sess.getSpawner().spawnBoss(sess.getPlayer().getPosition()));
        }

        // Stranded Boss tries to relocate -> farIsland [42..50] exceeds envelope -> defers cleanly with 1.5s retry
        BossEnemy boss = new BossEnemy(new Vector2D(-4000f, 0f));
        BalanceConfig.defaults().applyToEnemy(boss);
        sess.addEnemy(boss);
        float dt = 1.0f / 60.0f;
        for (int i = 0; i < 180; i++) { // 3.0s stationary
            sess.update(dt, new Vector2D(0f, 0f));
            sess.getPlayer().heal(500f);
        }
        assertTrue(boss.isAwaitingRelocation(), "Unreachable-envelope Boss must pause in awaitingRelocation");
        assertEquals(0, sess.getBossRelocatedCount(), "Out-of-envelope island must not trigger Boss relocation thrash");
        assertTrue(sess.getBossRelocateDeferredCount() >= 2, "Expected 1.5s deferred retry cadence");
        assertEquals(0, sess.getEnemiesDefeated());
        assertEquals(0, sess.getExperienceSystem().getPickupCount());
    }

    @Test
    @DisplayName("RT-014: Near-envelope diagonal & negative-seam islands survive stationary grace and relocate Boss once")
    void testNearEnvelopeDiagonalAndNegativeSeamSurviveStationaryGrace() throws Exception {
        for (boolean negativeSeam : new boolean[]{false, true}) {
            GameSession sess = createSyntheticInfiniteSession(77L, (gx, gy) -> {
                if (gx >= -3 && gx <= 3 && gy >= -3 && gy <= 3) {
                    return true;
                }
                if (negativeSeam) {
                    return gx >= -36 && gx <= -32 && gy >= -36 && gy <= -32;
                }
                return gx >= 32 && gx <= 36 && gy >= 32 && gy <= 36;
            });
            sess.startMatch();
            sess.getCamera().setViewportSize(1280f, 720f);
            sess.getCamera().setZoom(0.75f);
            sess.getCamera().setCenter(0f, 0f);

            Enemy normal = null;
            for (int i = 0; i < 16 && normal == null; i++) {
                normal = sess.getSpawner().spawnEnemy(sess.getPlayer().getPosition(), EnemyType.MELEE);
            }
            assertNotNull(normal, "Near-envelope diagonal island inside <= settledLeash-128 must be found");
            float normDist = normal.getPosition().dist(sess.getPlayer().getPosition());
            assertTrue(normDist <= sess.getSpawner().computeMaxAcceptedUnboundedSpawnDistance() + 1e-2f);
            assertTrue(normDist < sess.getEffectiveLeashRadius());
            assertFalse(sess.getCamera().isVisible(normal.getPosition(), normal.getRadius() + EnemySpawner.CAMERA_OFFSCREEN_PADDING_PX));
            sess.addEnemy(normal);

            BossEnemy boss = new BossEnemy(new Vector2D(negativeSeam ? 4500f : -4500f, 0f));
            BalanceConfig.defaults().applyToEnemy(boss);
            int bossId = boss.getId();
            boss.takeDamage(boss.getMaxHealth() * 0.40f, true);
            float expectedHp = boss.getHealth();
            boss.setVolleyTimer(2.75f);
            sess.addEnemy(boss);

            float dt = 1.0f / 60.0f;
            // Stand still for 3.0s (> 1.0s grace) -> normal survives, Boss relocates ONCE cleanly without repeat teleports
            for (int i = 0; i < 180; i++) {
                sess.update(dt, new Vector2D(0f, 0f));
                sess.getPlayer().heal(500f);
            }
            assertTrue(normal.isAlive());
            assertTrue(sess.getEnemies().contains(normal), "Freshly spawned fallback enemy must not be culled while stationary");
            assertEquals(0, sess.getNormalDespawnedCount());

            assertTrue(sess.getEnemies().contains(boss));
            assertEquals(bossId, boss.getId());
            assertEquals(expectedHp, boss.getHealth(), 0.01f);
            assertFalse(boss.isAwaitingRelocation());
            assertEquals(1, sess.getBossRelocatedCount(), "Boss must relocate once onto valid envelope island without thrash");
            assertTrue(boss.getPosition().dist(sess.getPlayer().getPosition()) < sess.getEffectiveLeashRadius());

            // Pause freezes leash/spawner counters; restart clears cleanly
            sess.setPaused(true);
            sess.update(2.0f, new Vector2D(0f, 0f));
            assertEquals(GameState.PAUSED, sess.getGameState());
            assertEquals(1, sess.getBossRelocatedCount());
            sess.restartMatch();
            assertEquals(0, sess.getNormalDespawnedCount());
            assertEquals(0, sess.getBossRelocatedCount());
            assertEquals(0, sess.getBossRelocateDeferredCount());
        }
    }

    @Test
    @DisplayName("RT-014: Fresh spawns with initial camera lag survive 3.0s stationary as camera settles to player")
    void testCameraLagSettlementPreservesFreshSpawnsWhileStationary() {
        for (float[] vp : new float[][]{{1280f, 720f}, {1680f, 720f}}) {
            GameSession sess = GameSession.createInfiniteSession(null, 20261115L, false);
            sess.startMatch();
            sess.getCamera().setViewportSize(vp[0], vp[1]);
            sess.getCamera().setZoom(0.75f);
            sess.getPlayer().setPosition(0f, 0f);
            sess.getCamera().setCenter(180f, 110f);

            List<Enemy> spawned = new ArrayList<>();
            for (int i = 0; i < 12; i++) {
                Enemy e = sess.getSpawner().spawnEnemy(sess.getPlayer().getPosition());
                assertNotNull(e);
                assertFalse(sess.getCamera().isVisible(e.getPosition(), e.getRadius() + EnemySpawner.CAMERA_OFFSCREEN_PADDING_PX));
                assertTrue(e.getPosition().dist(sess.getPlayer().getPosition())
                        <= sess.getSpawner().computeMaxAcceptedUnboundedSpawnDistance() + 1e-2f);
                sess.addEnemy(e);
                spawned.add(e);
            }

            float dt = 1.0f / 60.0f;
            for (int i = 0; i < 180; i++) { // 3.0s camera settles onto (0,0), player stays stationary
                sess.getPlayer().setPosition(0f, 0f);
                sess.update(dt, new Vector2D(0f, 0f));
                sess.getPlayer().heal(500f);
            }
            for (Enemy e : spawned) {
                assertTrue(sess.getEnemies().contains(e), "Fresh spawn under camera lag must survive stationary grace");
            }
            assertEquals(0, sess.getNormalDespawnedCount());
        }
    }

    @FunctionalInterface
    private interface TilePredicate {
        boolean isLand(int gx, int gy);
    }

    private static GameSession createSyntheticInfiniteSession(long seed, TilePredicate pred) throws Exception {
        ChunkManagerImpl manager = new ChunkManagerImpl((cx, cy) -> {
            ChunkImpl chunk = new ChunkImpl(cx, cy);
            for (int y = 0; y < 32; y++) {
                for (int x = 0; x < 32; x++) {
                    int gx = cx * 32 + x;
                    int gy = cy * 32 + y;
                    chunk.setLocalTile(x, y, pred.isLand(gx, gy) ? TileType.GRASS : TileType.WATER);
                }
            }
            return chunk;
        }, 64);
        InfiniteWorld world = new InfiniteWorld(manager, new FloatingOriginManager());
        Constructor<GameSession> ctor = GameSession.class.getDeclaredConstructor(
                WorldGrid.class, TileMap.class, InfiniteWorld.class, SpellRegistry.class,
                long.class, boolean.class, boolean.class, boolean.class);
        ctor.setAccessible(true);
        return ctor.newInstance(world, null, world, null, seed, false, false, true);
    }

    private static void fillTileMap(TileMap map, TileType type) {
        for (int ty = 0; ty < TileMap.HEIGHT; ty++) {
            for (int tx = 0; tx < TileMap.WIDTH; tx++) {
                map.setTile(tx, ty, type);
            }
        }
    }

    private static void fillOuterRingGrass(TileMap map) {
        for (int ty = 0; ty < TileMap.HEIGHT; ty++) {
            for (int tx = 0; tx < TileMap.WIDTH; tx++) {
                if (tx < 62 || tx > 66 || ty < 62 || ty > 66) {
                    map.setTile(tx, ty, TileType.GRASS);
                }
            }
        }
    }

    private static int countBosses(List<Enemy> list) {
        int c = 0;
        for (Enemy e : list) {
            if (e != null && e.isBoss() && e.isAlive()) {
                c++;
            }
        }
        return c;
    }
}
