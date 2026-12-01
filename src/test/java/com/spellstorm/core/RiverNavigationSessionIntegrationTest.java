package com.spellstorm.core;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.GL20;
import com.spellstorm.HeadlessTestRunner;
import com.spellstorm.combat.SpellRegistry;
import com.spellstorm.entities.BossEnemy;
import com.spellstorm.entities.Enemy;
import com.spellstorm.entities.Entity;
import com.spellstorm.entities.MeleeEnemy;
import com.spellstorm.entities.TankEnemy;
import com.spellstorm.math.Vector2D;
import com.spellstorm.navigation.BridgeGuidance;
import com.spellstorm.systems.BalanceConfig;
import com.spellstorm.world.Chunk;
import com.spellstorm.world.ChunkDelta;
import com.spellstorm.world.ChunkKey;
import com.spellstorm.world.ChunkManagerImpl;
import com.spellstorm.world.FloatingOriginManager;
import com.spellstorm.world.InfiniteWorld;
import com.spellstorm.world.TerrainGenerator;
import com.spellstorm.world.TileType;
import com.spellstorm.world.WorldGrid;
import com.spellstorm.world.WorldSaveResult;
import com.spellstorm.world.WorldSaveSnapshot;
import com.spellstorm.world.WorldSaveStore;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("SS-061: River Navigation GameSession Leash, Real v1/v2 Crossing & Save Versioning Integration Tests")
public class RiverNavigationSessionIntegrationTest {

    private static final float DT = 1.0f / 60.0f;
    private static final String GOLDEN_SAVE_RESOURCE = "/v1_golden_world_save_seed42.json";
    private static final String GOLDEN_SAVE_SHA256 =
            "a087d250ac3e662a5ff75515411f5274d0ed936840a8f59e19c02f8970996755";

    private static byte[] readRequiredResourceBytes(String resourcePath) throws Exception {
        try (InputStream is = RiverNavigationSessionIntegrationTest.class.getResourceAsStream(resourcePath)) {
            assertNotNull(is, "Missing test classpath fixture resource: " + resourcePath);
            return is.readAllBytes();
        }
    }

    private static String sha256Hex(byte[] bytes) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            sb.append(String.format("%02x", b & 0xFF));
        }
        return sb.toString();
    }

    @BeforeAll
    static void initHeadless() {
        HeadlessTestRunner.init();
    }

    @BeforeEach
    void resetState() {
        Entity.resetIdCounter(1);
        BridgeGuidance.resetMetrics();
    }

    private static void stabilizeSessionAroundPlayer(GameSession session, Vector2D playerPos, float zoom) {
        session.getPlayer().setPosition(playerPos);
        session.getCamera().setViewportSize(1280.0f, 720.0f);
        session.getCamera().setZoom(zoom);
        session.getCamera().setCenter(playerPos.x, playerPos.y);
        session.getSpawner().setMaxEnemiesCap(0);
        session.getSpawner().setBaseInterval(99999.0f);
        session.getSpawner().setBossSpawnTimer(99999.0f);
        if (session.getInfiniteWorld() != null) {
            session.getInfiniteWorld().getChunkManager().updateStreaming(playerPos, session.getCamera());
        }
    }

    private static Vector2D findNearestTraversableTile(WorldGrid wg, int baseGx, int baseGy, float radius, int maxRing) {
        for (int r = 0; r <= maxRing; r++) {
            for (int dy = -r; dy <= r; dy++) {
                for (int dx = -r; dx <= r; dx++) {
                    if (r > 0 && Math.abs(dx) != r && Math.abs(dy) != r) {
                        continue;
                    }
                    int gx = baseGx + dx;
                    int gy = baseGy + dy;
                    TileType t = wg.getTile(gx, gy);
                    if (t == null || !t.isWalkable() || t.isWater()) {
                        continue;
                    }
                    Vector2D pos = wg.tileToWorld(gx, gy);
                    if (wg.isTraversable(pos.x, pos.y, radius)) {
                        return pos;
                    }
                }
            }
        }
        return null;
    }

    private static int[] findFirstBridgeSegment(TerrainGenerator gen, boolean vertical, int roadCoord,
                                                int minScan, int maxScan) {
        for (int c = minScan; c <= maxScan; c++) {
            TileType target = vertical ? TileType.BRIDGE_V : TileType.BRIDGE_H;
            TileType t = vertical ? gen.sampleTileType(roadCoord, c) : gen.sampleTileType(c, roadCoord);
            if (t == target) {
                int start = c;
                int end = c;
                while ((vertical ? gen.sampleTileType(roadCoord, start - 1) : gen.sampleTileType(start - 1, roadCoord)) == target) {
                    start--;
                }
                while ((vertical ? gen.sampleTileType(roadCoord, end + 1) : gen.sampleTileType(end + 1, roadCoord)) == target) {
                    end++;
                }
                if ((end - start + 1) >= 2) {
                    return new int[] { roadCoord, start, end };
                }
                c = end;
            }
        }
        return null;
    }

    private static Enemy spawnConfigured(int archetype, Vector2D pos) {
        Enemy e = switch (archetype) {
            case 0 -> new MeleeEnemy(pos);
            case 1 -> new TankEnemy(pos);
            default -> new BossEnemy(pos);
        };
        BalanceConfig.defaults().applyToEnemy(e);
        return e;
    }

    @Test
    @DisplayName("1. Codex seed=42 (157,-340) -> bridge (156,-258) dist=2624 > leash=1800 finishes in GameSession for r=16/26/50 without cull/teleport")
    void testCodexLeashBridgeRouteAcrossArchetypes() {
        for (int archetype = 0; archetype < 3; archetype++) {
            Entity.resetIdCounter(1);
            GameSession session = GameSession.createLatestInfiniteSession(
                    SpellRegistry.createDefaultRegistry(), 42L, false);
            session.startMatch();
            WorldGrid wg = session.getWorldGrid();

            // Stabilize player around (157, -340), trigger initial rebase, then spawn enemy across river at global (125, -240)
            Vector2D playerInit = findNearestTraversableTile(wg, 157, -340, session.getPlayer().getRadius(), 4);
            assertNotNull(playerInit);
            stabilizeSessionAroundPlayer(session, playerInit, 1.35f);
            session.getOriginManager().checkAndRebase(session.getPlayer().getPosition());
            Vector2D playerPos = session.getPlayer().getPosition().cpy();

            float leash = session.getEffectiveLeashRadius();
            assertEquals(1800.0f, leash, 1.0f);

            float r = (archetype == 0) ? MeleeEnemy.DEFAULT_RADIUS
                    : (archetype == 1) ? TankEnemy.DEFAULT_RADIUS : BossEnemy.BOSS_RADIUS;
            Vector2D startPos = findNearestTraversableTile(wg, 125, -240, r, 6);
            assertNotNull(startPos, "Expected walkable opposite-bank start");
            assertTrue(startPos.dist(playerPos) > leash,
                    "Expected initial separation beyond leash 1800px, got " + startPos.dist(playerPos));

            // Confirm baseline direct path is blocked/partial across river so BridgeGuidance activates
            session.getPathfinder().findPath(startPos, playerPos, r);
            assertFalse(session.getPathfinder().didLastSearchReachGoal(),
                    "Expected direct local search across wide river to start partial");

            Enemy enemy = spawnConfigured(archetype, startPos);
            int expectedId = enemy.getId();
            session.addEnemy(enemy);

            boolean sawBridgePursuit = false;
            boolean sawLeashExemptBeyondLeash = false;
            boolean crossedBridgeTile = false;
            boolean reachedPlayer = false;

            int maxTicks = 70 * 60;
            for (int tick = 0; tick < maxTicks; tick++) {
                Vector2D curPlayer = session.getPlayer().getPosition();
                session.update(DT, curPlayer);
                session.getPlayer().heal(500.0f);
                curPlayer = session.getPlayer().getPosition();

                assertTrue(session.getEnemies().contains(enemy) && enemy.isAlive(),
                        "Bridge-pursuing enemy must not be culled by leash at tick=" + tick + " arch=" + archetype);
                assertEquals(expectedId, enemy.getId());
                assertEquals(0, session.getBossRelocatedCount(), "Boss must not teleport/relocate during active bridge route");

                assertTrue(wg.isTraversable(enemy.getX(), enemy.getY(), enemy.getRadius()),
                        "Enemy non-traversable at tick=" + tick + " pos=" + enemy.getPosition());

                if (enemy.hasActiveBridgePursuit()) {
                    sawBridgePursuit = true;
                    if (enemy.getPosition().dist(curPlayer) > leash && session.getBridgePursuitLeashExemptCount() >= 1) {
                        sawLeashExemptBeyondLeash = true;
                    }
                }
                int gx = wg.worldToTileX(enemy.getX());
                int gy = wg.worldToTileY(enemy.getY());
                TileType currentTile = wg.getTile(gx, gy);
                if (currentTile != null && currentTile.isBridge()) {
                    crossedBridgeTile = true;
                }
                if (enemy.getPosition().dist(curPlayer) <= 130.0f) {
                    reachedPlayer = true;
                    break;
                }
            }

            assertTrue(sawBridgePursuit, "Expected BridgeGuidance activation for arch=" + archetype);
            assertTrue(sawLeashExemptBeyondLeash, "Expected GameSession leash exemption beyond 1800px for arch=" + archetype);
            assertTrue(crossedBridgeTile, "Expected actual bridge tile crossing for arch=" + archetype);
            assertTrue(reachedPlayer, "Expected enemy arch=" + archetype + " to reach player via GameSession");
        }
    }

    @Test
    @DisplayName("2. Real v2 BRIDGE_V allows Boss (r=50) without clipping; v1 BRIDGE_V rejects Boss r=50 while smaller radii/detours hold")
    void testProceduralV2BossBridgeVCrossingAndV1Rejection() {
        // V2: Boss (r=50) crosses a real 160px BRIDGE_V end-to-end inside GameSession
        GameSession v2Session = GameSession.createLatestInfiniteSession(
                SpellRegistry.createDefaultRegistry(), 42L, false);
        v2Session.startMatch();
        assertEquals(2, v2Session.getActiveGenerationVersion());
        assertEquals(50.0f, BossEnemy.BOSS_RADIUS, 0.001f);

        ChunkManagerImpl cm2 = (ChunkManagerImpl) v2Session.getInfiniteWorld().getChunkManager();
        int[] bv2 = findFirstBridgeSegment(cm2.getTerrainGenerator(), true, 0, -400, 400);
        assertNotNull(bv2, "Expected real BRIDGE_V on seed=42 v2");

        WorldGrid wg2 = v2Session.getWorldGrid();
        Vector2D pRaw2 = findNearestTraversableTile(wg2, bv2[0], bv2[1] - 6, v2Session.getPlayer().getRadius(), 5);
        assertNotNull(pRaw2);
        stabilizeSessionAroundPlayer(v2Session, pRaw2, 1.0f);
        v2Session.getOriginManager().checkAndRebase(v2Session.getPlayer().getPosition());
        Vector2D playerPos2 = v2Session.getPlayer().getPosition().cpy();
        Vector2D bossStart2 = findNearestTraversableTile(wg2, bv2[0], bv2[2] + 6, BossEnemy.BOSS_RADIUS, 5);
        assertNotNull(bossStart2);

        BossEnemy boss2 = new BossEnemy(bossStart2);
        BalanceConfig.defaults().applyToEnemy(boss2);
        v2Session.addEnemy(boss2);

        boolean bossCrossedV2 = false;
        boolean bossReachedV2 = false;
        for (int tick = 0; tick < 30 * 60; tick++) {
            Vector2D curP = v2Session.getPlayer().getPosition();
            v2Session.update(DT, curP);
            v2Session.getPlayer().heal(500.0f);
            curP = v2Session.getPlayer().getPosition();
            assertTrue(wg2.isTraversable(boss2.getX(), boss2.getY(), BossEnemy.BOSS_RADIUS),
                    "Boss v2 BRIDGE_V traversal must remain collision-valid at tick=" + tick);
            assertEquals(0, v2Session.getBossRelocatedCount());
            int gx = wg2.worldToTileX(boss2.getX());
            int gy = wg2.worldToTileY(boss2.getY());
            if (wg2.getTile(gx, gy) == TileType.BRIDGE_V) {
                bossCrossedV2 = true;
            }
            if (boss2.getPosition().dist(curP) <= 135.0f) {
                bossReachedV2 = true;
                break;
            }
        }
        assertTrue(bossCrossedV2, "Boss must traverse real v2 160px BRIDGE_V");
        assertTrue(bossReachedV2, "Boss must reach player across v2 BRIDGE_V");

        // V1: Boss r=50 is rejected by v1 96px BRIDGE_V clearance (no clipping!)
        GameSession v1Session = GameSession.createInfiniteSession(
                SpellRegistry.createDefaultRegistry(), 42L, false, TerrainGenerator.LEGACY_GENERATION_VERSION_1);
        v1Session.startMatch();
        assertEquals(1, v1Session.getActiveGenerationVersion());
        ChunkManagerImpl cm1 = (ChunkManagerImpl) v1Session.getInfiniteWorld().getChunkManager();
        int[] bv1 = findFirstBridgeSegment(cm1.getTerrainGenerator(), true, 0, -400, 400);
        assertNotNull(bv1);
        WorldGrid wg1 = v1Session.getWorldGrid();
        int midGy = (bv1[1] + bv1[2]) / 2;
        Vector2D bv1Center = wg1.tileToWorld(bv1[0], midGy);
        assertFalse(wg1.isTraversable(bv1Center.x, bv1Center.y, BossEnemy.BOSS_RADIUS),
                "v1 96px BRIDGE_V must still collide/reject Boss r=50");
        assertTrue(wg1.isTraversable(bv1Center.x, bv1Center.y, MeleeEnemy.DEFAULT_RADIUS),
                "v1 96px BRIDGE_V must still admit Melee r=16");
        List<BridgeGuidance.BridgeCandidate> candidatesV1Boss = BridgeGuidance.findTopBridgeCandidates(
                wg1,
                wg1.tileToWorld(bv1[0], bv1[2] + 5),
                wg1.tileToWorld(bv1[0], bv1[1] - 5),
                BossEnemy.BOSS_RADIUS, 8);
        long packedV1Key = BridgeGuidance.packTileKey(bv1[0], bv1[1] + (bv1[2] - bv1[1] + 1) / 2);
        for (BridgeGuidance.BridgeCandidate c : candidatesV1Boss) {
            assertNotEquals(packedV1Key, c.getBridgeKey(),
                    "v1 BRIDGE_V must never be recommended for Boss r=50");
        }
    }

    @Test
    @DisplayName("3. Leash revokes cleanly on target drift >640px, F.2 WATER cut, and normal exemption cap (<=6); invariants hold")
    void testLeashRevocationCapsWaterCutAndSessionInvariants() {
        // 3a. Target drift > 640px revokes bridge-pursuit exemption (normal despawns 0 kill / 0 XP)
        GameSession driftSession = GameSession.createLatestInfiniteSession(
                SpellRegistry.createDefaultRegistry(), 42L, false);
        driftSession.startMatch();
        WorldGrid wgDrift = driftSession.getWorldGrid();
        Vector2D pInitDrift = findNearestTraversableTile(wgDrift, 157, -340, driftSession.getPlayer().getRadius(), 4);
        assertNotNull(pInitDrift);
        stabilizeSessionAroundPlayer(driftSession, pInitDrift, 1.35f);
        driftSession.getOriginManager().checkAndRebase(driftSession.getPlayer().getPosition());
        Vector2D playerStart = driftSession.getPlayer().getPosition().cpy();
        Vector2D enemyStart = findNearestTraversableTile(wgDrift, 125, -240, MeleeEnemy.DEFAULT_RADIUS, 6);
        assertNotNull(enemyStart);

        MeleeEnemy pursuingNormal = new MeleeEnemy(enemyStart);
        BalanceConfig.defaults().applyToEnemy(pursuingNormal);
        driftSession.addEnemy(pursuingNormal);
        for (int i = 0; i < 60; i++) {
            driftSession.update(DT, driftSession.getPlayer().getPosition());
            driftSession.getPlayer().heal(500.0f);
        }
        assertTrue(pursuingNormal.hasActiveBridgePursuit());

        // Move player > 2500px East away from bridge anchor (exceeds targetDrift & corridor budget even on repath)
        Vector2D driftedPlayer = findNearestTraversableTile(wgDrift, 250, -340,
                driftSession.getPlayer().getRadius(), 8);
        assertNotNull(driftedPlayer);
        assertTrue(driftedPlayer.dist(playerStart) > GameSession.BRIDGE_PURSUIT_MAX_TARGET_DRIFT_PX);
        driftSession.getPlayer().setPosition(driftedPlayer);
        driftSession.getCamera().setCenter(driftedPlayer);

        for (int i = 0; i < 120; i++) {
            Vector2D curDrifted = driftSession.getPlayer().getPosition();
            driftSession.update(DT, curDrifted);
            driftSession.getPlayer().heal(500.0f);
        }
        assertFalse(driftSession.getEnemies().contains(pursuingNormal),
                "Drifted (>640px) normal bridge pursuer must lose exemption and despawn");
        assertTrue(driftSession.getNormalDespawnedCount() >= 1);
        assertEquals(0, driftSession.getEnemiesDefeated(), "Leash despawn must award 0 kills");
        assertEquals(0, driftSession.getExperienceSystem().getPickupCount(), "Leash despawn must drop 0 XP gems");

        // 3b. F.2 WATER cut invalidates active bridge plan via terrainEditEpoch
        GameSession cutSession = GameSession.createLatestInfiniteSession(
                SpellRegistry.createDefaultRegistry(), 42L, false);
        cutSession.startMatch();
        WorldGrid wgCut = cutSession.getWorldGrid();
        stabilizeSessionAroundPlayer(cutSession, findNearestTraversableTile(wgCut, 157, -340, cutSession.getPlayer().getRadius(), 4), 1.35f);
        cutSession.getOriginManager().checkAndRebase(cutSession.getPlayer().getPosition());
        BossEnemy cutBoss = new BossEnemy(findNearestTraversableTile(wgCut, 125, -240, BossEnemy.BOSS_RADIUS, 6));
        BalanceConfig.defaults().applyToEnemy(cutBoss);
        cutSession.addEnemy(cutBoss);
        for (int i = 0; i < 30; i++) {
            cutSession.update(DT, cutSession.getPlayer().getPosition());
            cutSession.getPlayer().heal(500.0f);
        }
        assertTrue(cutBoss.hasActiveBridgePursuit());
        long epochBefore = wgCut.getTerrainEditEpoch();
        // Cut row gy=-256 across the BRIDGE_H highway (global x 152..165)
        for (int gxGlobal = 152; gxGlobal <= 165; gxGlobal++) {
            cutSession.getInfiniteWorld().recordTileEdit(gxGlobal, -256, TileType.WATER);
        }
        assertTrue(wgCut.getTerrainEditEpoch() > epochBefore);
        cutSession.update(DT, cutSession.getPlayer().getPosition());
        // Active plan touching the cut bridge must not keep invalid bridge target stale
        if (cutBoss.hasActiveBridgePursuit()) {
            // Re-discovery must not pick a severed 1-row cut as valid Boss r=50 span
            List<BridgeGuidance.BridgeCandidate> check = BridgeGuidance.findTopBridgeCandidates(
                    wgCut, cutBoss.getPosition(), cutSession.getPlayer().getPosition(), BossEnemy.BOSS_RADIUS, 8);
            long severedKey = BridgeGuidance.packTileKey(158, -256);
            for (BridgeGuidance.BridgeCandidate c : check) {
                assertNotEquals(severedKey, c.getBridgeKey(), "Cut bridge must be rejected after WATER edit");
            }
        }

        // 3c. Normal bridge-pursuit cap <= 6 concurrent exemptions + pause/overlay/level-up/restart/rebase invariants
        GameSession capSession = GameSession.createLatestInfiniteSession(
                SpellRegistry.createDefaultRegistry(), 42L, false);
        capSession.getSpawner().setMaxEnemiesCap(0);
        capSession.getSpawner().setBossSpawnTimer(99999.0f);
        capSession.startMatch();
        WorldGrid wgCap = capSession.getWorldGrid();
        stabilizeSessionAroundPlayer(capSession, findNearestTraversableTile(wgCap, 157, -340, capSession.getPlayer().getRadius(), 4), 1.35f);
        capSession.getOriginManager().checkAndRebase(capSession.getPlayer().getPosition());
        Vector2D mobStart = findNearestTraversableTile(wgCap, 125, -240, MeleeEnemy.DEFAULT_RADIUS, 6);
        assertNotNull(mobStart);
        List<MeleeEnemy> pack = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            MeleeEnemy m = new MeleeEnemy(mobStart.cpy().add((i % 3) * 8.0f, (i / 3) * 8.0f));
            BalanceConfig.defaults().applyToEnemy(m);
            capSession.addEnemy(m);
            pack.add(m);
        }
        // Step 1.5s so bridgePlan activates and farOffscreenTimer expires for un-exempted normal enemies (>6)
        for (int i = 0; i < 90; i++) {
            capSession.update(DT, capSession.getPlayer().getPosition());
            capSession.getPlayer().heal(500.0f);
        }
        int survivingPack = 0;
        for (MeleeEnemy m : pack) {
            if (capSession.getEnemies().contains(m)) {
                survivingPack++;
            }
        }
        assertTrue(capSession.getBridgePursuitLeashExemptCount() <= GameSession.BRIDGE_PURSUIT_MAX_EXEMPT_NORMAL_ENEMIES,
                "Exempt normal pursuers must never exceed cap " + GameSession.BRIDGE_PURSUIT_MAX_EXEMPT_NORMAL_ENEMIES);
        assertTrue(survivingPack <= GameSession.BRIDGE_PURSUIT_MAX_EXEMPT_NORMAL_ENEMIES,
                "Surviving pack size must obey cap <= 6, got " + survivingPack);
        assertEquals(10 - survivingPack, capSession.getNormalDespawnedCount());

        // Pause invariant: AI and leash freeze while paused
        int aliveBeforePause = capSession.getEnemies().size();
        Vector2D sampleBeforePause = capSession.getEnemies().get(0).getPosition().cpy();
        capSession.setPaused(true);
        for (int i = 0; i < 20; i++) {
            capSession.update(DT, capSession.getPlayer().getPosition());
        }
        assertEquals(aliveBeforePause, capSession.getEnemies().size());
        assertEquals(sampleBeforePause.x, capSession.getEnemies().get(0).getX(), 0.001f);
        assertEquals(sampleBeforePause.y, capSession.getEnemies().get(0).getY(), 0.001f);

        // External overlay blocking & Level-Up invariant
        capSession.setPaused(false);
        capSession.setExternalOverlayBlocking(true);
        for (int i = 0; i < 15; i++) {
            capSession.update(DT, capSession.getPlayer().getPosition());
        }
        assertEquals(sampleBeforePause.x, capSession.getEnemies().get(0).getX(), 0.001f);
        capSession.setExternalOverlayBlocking(false);

        int xpNeeded = capSession.getProgression().getExpForNextLevel();
        capSession.getProgression().addExp(xpNeeded);
        capSession.update(DT, capSession.getPlayer().getPosition());
        assertTrue(capSession.isLevelUpOpen());
        Vector2D levelUpPos = capSession.getEnemies().get(0).getPosition().cpy();
        for (int i = 0; i < 15; i++) {
            capSession.update(DT, capSession.getPlayer().getPosition());
        }
        assertEquals(levelUpPos.x, capSession.getEnemies().get(0).getX(), 0.001f);
        capSession.getLevelUpOverlay().close();
        capSession.setPaused(false);
        // Trigger rebase check
        FloatingOriginManager originMgr = capSession.getOriginManager();
        Vector2D rebasedPos = new Vector2D(3000.0f, 0.0f);
        capSession.getPlayer().setPosition(rebasedPos);
        boolean rebased = originMgr.checkAndRebase(rebasedPos);
        assertTrue(rebased);
        assertTrue(originMgr.getOriginShiftX() != 0L);

        // Restart clears leash telemetry and enemies cleanly
        capSession.restartMatch();
        assertEquals(0, capSession.getBridgePursuitLeashExemptCount());
        assertEquals(0, capSession.getNormalDespawnedCount());
        assertEquals(0, capSession.getBossRelocatedCount());
    }

    @Test
    @DisplayName("4. SpellStormGame fresh world creates genVer=2 while loading frozen v1 golden save stays genVer=1 after edits")
    void testSpellStormGameFreshV2AndGoldenV1SavePreservation(@TempDir Path tempDir) throws Exception {
        GL20 savedGl = Gdx.gl;
        GL20 savedGl20 = Gdx.gl20;
        Gdx.gl = null;
        Gdx.gl20 = null;
        try {
            // 4a. Fresh InfiniteWorld -> active generationVersion == 2
            EngineConfig freshCfg = new EngineConfig.Builder()
                    .mode(EngineConfig.MODE_INFINITE)
                    .seed(42L)
                    .build();
            SpellStormGame freshGame = new SpellStormGame(freshCfg);
            freshGame.create();
            try {
                assertNotNull(freshGame.getSession());
                assertEquals(TerrainGenerator.LATEST_GENERATION_VERSION,
                        freshGame.getSession().getActiveGenerationVersion());
                assertEquals(2, freshGame.getSession().getInfiniteWorld().exportWorldSaveSnapshot().getGenerationVersion());
            } finally {
                freshGame.dispose();
            }

            // 4b. Load frozen v1 golden save copy -> active genVer == 1; record new edit -> re-save keeps genVer == 1
            byte[] goldenOriginalBytes = readRequiredResourceBytes(GOLDEN_SAVE_RESOURCE);
            assertEquals(GOLDEN_SAVE_SHA256, sha256Hex(goldenOriginalBytes),
                    "Golden v1 fixture SHA-256 mismatch");
            Path v1Copy = tempDir.resolve("v1_golden_copy.json");
            Files.write(v1Copy, goldenOriginalBytes);

            EngineConfig loadV1Cfg = new EngineConfig.Builder()
                    .mode(EngineConfig.MODE_INFINITE)
                    .worldSavePath(v1Copy.toString())
                    .build();
            SpellStormGame v1Game = new SpellStormGame(loadV1Cfg);
            v1Game.create();
            try {
                GameSession s = v1Game.getSession();
                assertNotNull(s);
                assertEquals(1, s.getActiveGenerationVersion());
                InfiniteWorld world = s.getInfiniteWorld();
                assertEquals(1, world.getChunkManager().getActiveGenerationVersion());

                // Verify deltas persisted from v1_golden_world_save_seed42 ((1,0)=GRASS and (-5,-5)=STONE)
                assertEquals(TileType.GRASS, world.getTile(1, 0));
                assertEquals(TileType.STONE, world.getTile(-5, -5));
                // Apply an interactive F.2 tile edit in live v1 session & save checkpoint
                assertTrue(world.recordTileEdit(-4, -4, TileType.DIRT).isAccepted());
                WorldSaveResult saveRes = v1Game.saveWorldSaveCheckpoint();
                assertTrue(saveRes.isSuccess(), "Save checkpoint failed: " + saveRes.getMessage());
            } finally {
                v1Game.dispose();
            }

            // Reload in fresh WorldSaveStore/GameSession: generationVersion must remain 1 and edit persisted
            WorldSaveResult reloaded = new WorldSaveStore().load(v1Copy);
            assertTrue(reloaded.isSuccess());
            WorldSaveSnapshot snap = reloaded.getSnapshot();
            assertEquals(1, snap.getGenerationVersion(), "Re-saved v1 save must stay generationVersion=1");
            assertEquals(42L, snap.getWorldSeed());

            SpellStormGame v1ReloadGame = new SpellStormGame(new EngineConfig.Builder()
                    .mode(EngineConfig.MODE_INFINITE)
                    .worldSavePath(v1Copy.toString())
                    .build());
            v1ReloadGame.create();
            try {
                assertEquals(1, v1ReloadGame.getSession().getActiveGenerationVersion());
                assertEquals(TileType.DIRT, v1ReloadGame.getSession().getInfiniteWorld().getTile(-4, -4));
                assertEquals(TileType.STONE, v1ReloadGame.getSession().getInfiniteWorld().getTile(-5, -5));
                assertEquals(TileType.GRASS, v1ReloadGame.getSession().getInfiniteWorld().getTile(1, 0));
            } finally {
                v1ReloadGame.dispose();
            }

            assertArrayEquals(goldenOriginalBytes, readRequiredResourceBytes(GOLDEN_SAVE_RESOURCE),
                    "Original golden v1 save fixture must remain untouched");
        } finally {
            Gdx.gl = savedGl;
            Gdx.gl20 = savedGl20;
        }
    }

    @Test
    @DisplayName("5. Committed veteran bridge pursuer at head of enemies list keeps exemption over 10 newer tail pursuers")
    void testAntiLifoBridgePursuitPriorityRetention() {
        GameSession session = GameSession.createLatestInfiniteSession(
                SpellRegistry.createDefaultRegistry(), 42L, false);
        session.startMatch();
        session.getSpawner().setMaxEnemiesCap(0);
        session.getSpawner().setBaseInterval(99999.0f);
        session.getSpawner().setBossSpawnTimer(99999.0f);
        for (Enemy existing : new ArrayList<>(session.getEnemies())) {
            existing.takeDamage(999999.0f, true);
        }
        session.update(DT, session.getPlayer().getPosition());

        WorldGrid wg = session.getWorldGrid();
        Vector2D playerPos = findNearestTraversableTile(wg, 157, -340, session.getPlayer().getRadius(), 4);
        assertNotNull(playerPos);
        stabilizeSessionAroundPlayer(session, playerPos, 1.35f);
        session.getOriginManager().checkAndRebase(session.getPlayer().getPosition());
        Vector2D pCur = session.getPlayer().getPosition().cpy();

        // Advance veteran pursuer (at index 0) onto/near bridge STAGE_CROSS or longer elapsed time
        Vector2D veteranStart = findNearestTraversableTile(wg, 125, -240, MeleeEnemy.DEFAULT_RADIUS, 6);
        assertNotNull(veteranStart);
        MeleeEnemy veteran = new MeleeEnemy(veteranStart);
        BalanceConfig.defaults().applyToEnemy(veteran);
        session.addEnemy(veteran);
        for (int i = 0; i < 6 * 60; i++) {
            pCur = session.getPlayer().getPosition();
            session.update(DT, pCur);
            session.getPlayer().heal(500.0f);
        }
        assertTrue(session.getEnemies().contains(veteran));
        assertTrue(veteran.hasActiveBridgePursuit());

        // Append 10 newer far-bank STAGE_APPROACH pursuers AFTER veteran in the enemies list
        Vector2D tailStart = findNearestTraversableTile(wg, 118, -238, MeleeEnemy.DEFAULT_RADIUS, 6);
        assertNotNull(tailStart);
        for (int i = 0; i < 10; i++) {
            MeleeEnemy newcomer = new MeleeEnemy(tailStart.cpy().add((i % 3) * 8.0f, (i / 3) * 8.0f));
            BalanceConfig.defaults().applyToEnemy(newcomer);
            session.addEnemy(newcomer);
        }

        // Advance 2.5s: excess normal enemies beyond cap=6 despawn (0 kill / 0 XP), while veteran at index 0 survives
        for (int i = 0; i < 150; i++) {
            pCur = session.getPlayer().getPosition();
            session.update(DT, pCur);
            session.getPlayer().heal(500.0f);
        }

        assertTrue(session.getEnemies().contains(veteran),
                "Committed veteran bridge pursuer at head of enemies list must not be evicted by newer tail pursuers");
        assertTrue(session.getBridgePursuitLeashExemptCount() <= GameSession.BRIDGE_PURSUIT_MAX_EXEMPT_NORMAL_ENEMIES);
        assertEquals(0, session.getEnemiesDefeated(), "Capped despawns must grant 0 kills");
        assertEquals(0, session.getExperienceSystem().getPickupCount(), "Capped despawns must drop 0 XP");
    }
}
