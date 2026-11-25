package com.spellstorm.core;

import com.badlogic.gdx.Game;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.glutils.ShapeRenderer;
import com.spellstorm.assets.FontManager;
import com.spellstorm.assets.TextureManager;
import com.spellstorm.camera.GameCamera;
import com.spellstorm.combat.Element;
import com.spellstorm.combat.SpellDefinition;
import com.spellstorm.combat.SpellRegistry;
import com.spellstorm.entities.BossEnemy;
import com.spellstorm.entities.Enemy;
import com.spellstorm.entities.MeleeEnemy;
import com.spellstorm.entities.Projectile;
import com.spellstorm.entities.ProjectileFaction;
import com.spellstorm.entities.RangedEnemy;
import com.spellstorm.entities.ShootingMode;
import com.spellstorm.entities.TankEnemy;
import com.spellstorm.math.Vector2D;
import com.spellstorm.systems.BalanceConfig;
import com.spellstorm.systems.PowerUpType;
import com.spellstorm.world.AncientRuinsLandmarkPlanner;
import com.spellstorm.world.BiomeType;
import com.spellstorm.world.Chunk;
import com.spellstorm.world.ChunkDelta;
import com.spellstorm.world.ChunkDeltaResult;
import com.spellstorm.world.ChunkKey;
import com.spellstorm.world.ChunkManager;
import com.spellstorm.world.ChunkManagerImpl;
import com.spellstorm.world.DecoType;
import com.spellstorm.world.InfiniteWorld;
import com.spellstorm.world.Obstacle;
import com.spellstorm.world.TerrainGenerator;
import com.spellstorm.world.TileMap;
import com.spellstorm.world.TileType;
import com.spellstorm.world.WorldGrid;

import java.util.Locale;
import java.util.function.LongSupplier;

/**
 * Main application coordinator extending LibGDX Game.
 * Manages global shared rendering contexts, Phase 2 session creation, CLI scenario
 * execution, screenshot timing, delta-time clamping, and active screen delegation.
 */
public class SpellStormGame extends Game {

    private static final long STALL_THRESHOLD_NANOS = 100_000_000L;

    private final EngineConfig config;
    private final LongSupplier nanoTimeSource;
    private SpriteBatch batch;
    private ShapeRenderer shapeRenderer;
    private TextureManager textureManager;
    private FontManager fontManager;
    private GameSession session;
    private float matchElapsedTime = 0f;
    private long renderedFrames = 0L;
    private long telemetryWindowStartNanos = -1L;
    private long lastActiveSampleNanos = -1L;
    private long pausedTotalNanos = 0L;
    private long pausedAtNanos = -1L;
    private long maxWallFrameNanos = 0L;
    private long stallOver100msCount = 0L;
    private boolean paused = false;
    private RuntimeTelemetrySnapshot lastTelemetrySnapshot = null;
    private PacingTraceRecorder pacingTrace = null;
    private Boolean pendingWindowFocused = null;
    private Boolean pendingWindowIconified = null;
    private boolean initialized = false;
    private boolean screenshotCaptured = false;

    public SpellStormGame() {
        this(new EngineConfig());
    }

    public SpellStormGame(String[] args) {
        this(EngineConfig.fromArgs(args));
    }

    public SpellStormGame(EngineConfig config) {
        this(config, System::nanoTime);
    }

    public SpellStormGame(EngineConfig config, LongSupplier nanoTimeSource) {
        this.config = config != null ? config : new EngineConfig();
        this.nanoTimeSource = nanoTimeSource != null ? nanoTimeSource : System::nanoTime;
    }

    @Override
    public void create() {
        if (Gdx.gl != null) {
            this.batch = new SpriteBatch();
            this.shapeRenderer = new ShapeRenderer();
            this.textureManager = new TextureManager();
            this.textureManager.loadAll();
            this.fontManager = new FontManager();
            this.fontManager.initialize();
            boolean isFiniteScenario = config.isTileMapMode()
                    || config.isScenarioM2Prototype()
                    || config.isScenarioM5Boss()
                    || config.isScenarioM5Elements()
                    || config.isTestBridge()
                    || config.isTestRuins()
                    || config.isTestCampsite()
                    || config.isTestBoss();

            if (isFiniteScenario) {
                this.session = GameSession.createPhase2Session(
                        SpellRegistry.createDefaultRegistry(),
                        config.getSeed(),
                        config.isDebugMode()
                );
            } else {
                this.session = GameSession.createInfiniteSession(
                        SpellRegistry.createDefaultRegistry(),
                        config.getSeed(),
                        config.isDebugMode()
                );
            }
            applyConfiguredScenarios(this.session, this.config);
            GameScreen gameScreen = new GameScreen(this, session, textureManager, fontManager);
            applyScreenScenarios(gameScreen, this.session, this.config);
            setScreen(gameScreen);
        }

        resetTelemetryState();
        this.initialized = true;

        GameSession.WorldMode resolvedMode = session != null
                ? session.getWorldMode()
                : (config.isTileMapMode() ? GameSession.WorldMode.TILE_MAP : GameSession.WorldMode.INFINITE_WORLD);

        System.out.println("[SpellStormGame] Application created with config: "
                + config.getWindowWidth() + "x" + config.getWindowHeight()
                + ", Title: " + config.getWindowTitle()
                + ", Headless: " + config.isHeadless()
                + ", Mode: " + resolvedMode
                + ", Seed: " + (session != null ? Long.valueOf(session.getSeed()) : config.getSeed())
                + ", Debug: " + config.isDebugMode()
                + ", Scenarios: " + config.getScenarios());
    }

    /**
     * Executes CLI scenario / autoplay flags onto a Phase 2 GameSession so
     * `--scenario <name>` and legacy `--test-*` flags drive real engine state.
     */
    public static void applyConfiguredScenarios(GameSession targetSession, EngineConfig cfg) {
        if (targetSession == null || cfg == null) {
            return;
        }

        boolean shouldStartMatch = cfg.isAutoplay();
        if (!shouldStartMatch) {
            for (String scenario : cfg.getScenarios()) {
                if (!EngineConfig.SCENARIO_TITLE.equals(scenario) && !EngineConfig.SCENARIO_SETTINGS.equals(scenario)) {
                    shouldStartMatch = true;
                    break;
                }
            }
        }
        if (shouldStartMatch) {
            targetSession.startMatch();
        }

        if (cfg.isTestAutoShot()) {
            targetSession.setShootingMode(ShootingMode.AUTO);
        }

        if (cfg.isTestBridge()) {
            movePlayerToTile(targetSession, TileType.BRIDGE_H, TileType.BRIDGE_V);
        } else if (cfg.isTestRuins()) {
            movePlayerToTile(targetSession, TileType.STONE, TileType.SAND);
        } else if (cfg.isTestCampsite()) {
            movePlayerToTile(targetSession, TileType.DIRT, TileType.GRASS);
        }

        if (cfg.isTestBoss()) {
            Vector2D bossPos = targetSession.getPlayer().getPosition().cpy().add(320.0f, 0.0f);
            BossEnemy boss = new BossEnemy(bossPos);
            BalanceConfig.defaults().applyToEnemy(boss);
            targetSession.addEnemy(boss);
        }

        if (cfg.isTestPowerup()) {
            Vector2D pickupPos = targetSession.getPlayer().getPosition().cpy().add(90.0f, 0.0f);
            targetSession.getPowerUpManager().spawnPickup(pickupPos, PowerUpType.ARCANE_OVERDRIVE);
            targetSession.getPowerUpManager().getActiveAbility().activate(PowerUpType.ARCANE_OVERDRIVE);
        }

        if (cfg.isTestShowcase()) {
            Vector2D p = targetSession.getPlayer().getPosition();
            Enemy melee = new MeleeEnemy(p.cpy().add(260.0f, -60.0f));
            Enemy ranged = new RangedEnemy(p.cpy().add(-280.0f, 80.0f));
            BalanceConfig.defaults().applyToEnemy(melee);
            BalanceConfig.defaults().applyToEnemy(ranged);
            targetSession.addEnemy(melee);
            targetSession.addEnemy(ranged);
            targetSession.getPowerUpManager().spawnPickup(p.cpy().add(120.0f, 40.0f), PowerUpType.ELEMENTAL_BURST);
        }

        if (cfg.isScenarioM2Prototype()) {
            setupM2PrototypeScenario(targetSession);
        }

        if (cfg.isScenarioM5Boss()) {
            setupM5BossScenario(targetSession);
        }

        if (cfg.isScenarioM5Elements()) {
            setupM5ElementsScenario(targetSession);
        }

        if (cfg.hasScenario("exploration-plains")) {
            setupExplorationPlainsScenario(targetSession);
        } else if (cfg.hasScenario("exploration-forest")) {
            setupExplorationForestScenario(targetSession);
        } else if (cfg.hasScenario("exploration-radar")) {
            setupExplorationRadarScenario(targetSession);
        } else if (cfg.hasScenario("debug-chunk-delta") || cfg.hasScenario("debug-chunk-delta-before")) {
            setupDebugChunkDeltaScenario(targetSession, cfg);
        } else if (cfg.hasScenario("exploration-ruins") || cfg.hasScenario("exploration-ruins-seam")) {
            setupExplorationRuinsScenario(targetSession, cfg);
        }

        if (cfg.isTestLevelUp()) {
            int needed = targetSession.getProgression().getExpForNextLevel();
            targetSession.getProgression().addExp(needed);
            targetSession.update(0.016f);
        }

        if (cfg.isTestGameOver()) {
            targetSession.triggerGameOver();
        }

        if (cfg.isTestRestartFlow()) {
            targetSession.triggerGameOver();
            targetSession.restartMatch();
        }

        if (cfg.isScenarioPause()) {
            targetSession.setPaused(true);
        }
    }

    /**
     * Applies UI-overlay scenario flags (--scenario title|pause|settings|codex)
     * onto the active GameScreen.
     */
    public static void applyScreenScenarios(GameScreen screen, GameSession targetSession, EngineConfig cfg) {
        if (screen == null || targetSession == null || cfg == null) {
            return;
        }
        if (cfg.isScenarioTitle()) {
            targetSession.returnToTitle();
        }
        if (cfg.isScenarioPause()) {
            targetSession.setPaused(true);
            screen.getPauseMenuOverlay().open();
        }
        if (cfg.isScenarioSettings()) {
            screen.getSettingsOverlay().open();
        }
        if (cfg.isScenarioCodex()) {
            screen.getCodexOverlay().setVisible(true);
        }
        if (cfg.isScenarioM5Boss() || cfg.isScenarioM5Elements()
                || cfg.hasScenario("exploration-ruins")
                || cfg.hasScenario("exploration-ruins-seam")
                || cfg.hasScenario("debug-chunk-delta")
                || cfg.hasScenario("debug-chunk-delta-before")
                || (cfg.getScreenshotPath() != null && (cfg.isScenarioM2Prototype() || cfg.isTestBridge()))) {
            screen.getTutorialOverlay().dismiss();
        }
    }

    private static void setupM2PrototypeScenario(GameSession targetSession) {
        TileMap map = targetSession.getTileMap();
        if (map != null) {
            // Stone shrine corner beside the central East-West / North-South dirt crossroads (79, 64)
            for (int ty = 60; ty <= 62; ty++) {
                for (int tx = 73; tx <= 76; tx++) {
                    map.setTile(tx, ty, TileType.STONE);
                }
            }
            map.addDecoration(DecoType.CAMPFIRE, map.tileToWorld(76, 62), true);
            map.addDecoration(DecoType.TREE_OAK, map.tileToWorld(74, 70), true);
            map.addDecoration(DecoType.TREE_OAK, map.tileToWorld(84, 69), true);
            map.addDecoration(DecoType.ROCK, map.tileToWorld(75, 67), true);
            map.addDecoration(DecoType.ROCK, map.tileToWorld(82, 61), true);
            map.addDecoration(DecoType.BUSH, map.tileToWorld(74, 65), false);
            map.addDecoration(DecoType.BUSH, map.tileToWorld(82, 67), false);
            map.addDecoration(DecoType.BUSH, map.tileToWorld(74, 61), false);
            map.sortObstaclesByDepth();

            Vector2D playerPos = map.tileToWorld(79, 64);
            targetSession.getPlayer().setPosition(playerPos);
            targetSession.getCamera().setCenter(playerPos.x, playerPos.y);
        }

        Vector2D p = targetSession.getPlayer().getPosition();
        Vector2D[] offsets = {
                new Vector2D(155.0f, -30.0f),
                new Vector2D(-210.0f, 55.0f),
                new Vector2D(120.0f, 205.0f)
        };
        BalanceConfig balance = BalanceConfig.defaults();
        for (Vector2D offset : offsets) {
            MeleeEnemy fiend = new MeleeEnemy(p.cpy().add(offset));
            balance.applyToEnemy(fiend);
            targetSession.addEnemy(fiend);
        }
    }

    private static void setupM5BossScenario(GameSession targetSession) {
        TileMap map = targetSession.getTileMap();
        Vector2D playerPos = (map != null)
                ? map.tileToWorld(87, 36)
                : targetSession.getPlayer().getPosition().cpy();
        targetSession.getPlayer().setPosition(playerPos);
        targetSession.getCamera().setCenter(playerPos.x, playerPos.y);

        targetSession.infuseElement(Element.FIRE);
        targetSession.infuseElement(Element.LIGHTNING);
        targetSession.getPowerUpManager().getActiveAbility().activate(PowerUpType.ARCANE_OVERDRIVE);

        BalanceConfig balance = BalanceConfig.defaults();
        BossEnemy boss = new BossEnemy(map != null ? map.tileToWorld(92, 34) : playerPos.cpy().add(160.0f, -64.0f));
        balance.applyToEnemy(boss);
        targetSession.addEnemy(boss);

        TankEnemy golemWest = new TankEnemy(map != null ? map.tileToWorld(82, 33) : playerPos.cpy().add(-160.0f, -96.0f));
        TankEnemy golemEast = new TankEnemy(map != null ? map.tileToWorld(92, 39) : playerPos.cpy().add(160.0f, 96.0f));
        RangedEnemy cultistNorth = new RangedEnemy(map != null ? map.tileToWorld(89, 31) : playerPos.cpy().add(64.0f, -160.0f));
        RangedEnemy cultistSouth = new RangedEnemy(map != null ? map.tileToWorld(83, 39) : playerPos.cpy().add(-128.0f, 96.0f));
        for (Enemy extra : new Enemy[]{golemWest, golemEast, cultistNorth, cultistSouth}) {
            balance.applyToEnemy(extra);
            targetSession.addEnemy(extra);
        }

        targetSession.getPowerUpManager().spawnPickup(
                map != null ? map.tileToWorld(84, 37) : playerPos.cpy().add(-96.0f, 32.0f),
                PowerUpType.PIERCING_SURGE);
        targetSession.getExperienceSystem().spawnPickup(playerPos.cpy().add(-185.0f, -45.0f), 40);
        targetSession.getExperienceSystem().spawnPickup(playerPos.cpy().add(175.0f, 120.0f), 20);
    }

    private static void setupM5ElementsScenario(GameSession targetSession) {
        TileMap map = targetSession.getTileMap();
        Vector2D playerPos = (map != null)
                ? map.tileToWorld(93, 89)
                : targetSession.getPlayer().getPosition().cpy();
        targetSession.getPlayer().setPosition(playerPos);
        targetSession.getCamera().setCenter(playerPos.x + 48.0f, playerPos.y - 24.0f);

        targetSession.infuseElement(Element.ICE);
        targetSession.infuseElement(Element.WIND);
        targetSession.getPowerUpManager().getActiveAbility().activate(PowerUpType.PIERCING_SURGE);

        BalanceConfig balance = BalanceConfig.defaults();
        MeleeEnemy fiend = new MeleeEnemy(playerPos.cpy().add(210.0f, -85.0f));
        RangedEnemy cultist = new RangedEnemy(playerPos.cpy().add(235.0f, 40.0f));
        TankEnemy golem = new TankEnemy(playerPos.cpy().add(170.0f, -150.0f));
        for (Enemy foe : new Enemy[]{fiend, cultist, golem}) {
            balance.applyToEnemy(foe);
            targetSession.addEnemy(foe);
        }

        // Showcase Cyan, Emerald, Gold XP gems and Burst world power-up outside magnet instant pull
        targetSession.getExperienceSystem().spawnPickup(playerPos.cpy().add(155.0f, 15.0f), 10);
        targetSession.getExperienceSystem().spawnPickup(playerPos.cpy().add(185.0f, 38.0f), 20);
        targetSession.getExperienceSystem().spawnPickup(playerPos.cpy().add(215.0f, 18.0f), 40);
        targetSession.getPowerUpManager().spawnPickup(playerPos.cpy().add(140.0f, 75.0f), PowerUpType.ELEMENTAL_BURST);

        // Launch multi-element spells across the campsite showcase clearing
        SpellRegistry reg = targetSession.getRegistry();
        Element[] elements = {Element.FIRE, Element.ICE, Element.LIGHTNING, Element.WIND, Element.EARTH};
        float[] angles = {-0.63f, -0.44f, -0.25f, -0.05f, 0.16f};
        for (int i = 0; i < elements.length; i++) {
            SpellDefinition spell = reg.baseSpell(elements[i]);
            if (spell == null) continue;
            Vector2D dir = Vector2D.fromAngle(angles[i]);
            Vector2D start = playerPos.cpy().mulAdd(dir, 36.0f + i * 14.0f);
            float projSpeed = Math.min(200.0f, 125.0f * spell.getProfile().getSpeedMultiplier());
            float projRadius = Math.max(spell.getProfile().getRadius(), 11.0f);
            float projDamage = 20.0f * spell.getProfile().getDamageMultiplier();
            targetSession.getCombatSystem().addProjectile(new Projectile(
                    start, dir, projSpeed, projRadius,
                    projDamage, 2.2f, 0, ProjectileFaction.PLAYER,
                    spell.getPrimaryColor(), spell.getSecondaryColor(), spell));
        }
        // Plus Player Arcane bolt & incoming Enemy Void bolt
        Vector2D arcDir = new Vector2D(0.95f, -0.31f).nor();
        targetSession.getCombatSystem().addProjectile(new Projectile(
                playerPos.cpy().mulAdd(arcDir, 52.0f), arcDir, 130.0f, 11.0f,
                16.0f, 2.2f, 0, ProjectileFaction.PLAYER,
                new com.badlogic.gdx.graphics.Color(0.55f, 0.85f, 1.0f, 1.0f),
                new com.badlogic.gdx.graphics.Color(0.9f, 0.96f, 1.0f, 1.0f), null));
        Vector2D enemyDir = Vector2D.sub(playerPos, cultist.getPosition()).nor();
        targetSession.getCombatSystem().addProjectile(new Projectile(
                cultist.getPosition().cpy().mulAdd(enemyDir, 24.0f), enemyDir, 120.0f, 10.0f,
                12.0f, 2.2f, 0, ProjectileFaction.ENEMY,
                new com.badlogic.gdx.graphics.Color(0.85f, 0.35f, 1.0f, 1.0f),
                new com.badlogic.gdx.graphics.Color(1.0f, 0.7f, 1.0f, 1.0f), null));
    }

    private static void setupExplorationPlainsScenario(GameSession targetSession) {
        WorldGrid worldGrid = targetSession.getWorldGrid();
        float targetX = 0.0f;
        float targetY = 0.0f;
        for (int r = 1; r < 80; r++) {
            for (int dx = -r; dx <= r; dx++) {
                int tx = dx;
                int ty = r;
                if (worldGrid.getTile(tx, ty) == TileType.GRASS &&
                        (worldGrid.getTile(tx + 2, ty) == TileType.WATER || worldGrid.getTile(tx - 2, ty) == TileType.WATER)) {
                    targetX = tx * 32.0f;
                    targetY = ty * 32.0f;
                    break;
                }
            }
            if (targetX != 0.0f || targetY != 0.0f) break;
        }

        Vector2D playerPos = new Vector2D(targetX, targetY);
        targetSession.getPlayer().setPosition(playerPos);
        targetSession.getCamera().setCenter(playerPos.x, playerPos.y);

        BalanceConfig balance = BalanceConfig.defaults();
        Vector2D fiendPos = findNearestTraversableSpawn(worldGrid, playerPos.cpy().add(180.0f, -40.0f), MeleeEnemy.DEFAULT_RADIUS);
        Vector2D cultistPos = findNearestTraversableSpawn(worldGrid, playerPos.cpy().add(-210.0f, 60.0f), RangedEnemy.DEFAULT_RADIUS);
        MeleeEnemy fiend = new MeleeEnemy(fiendPos);
        RangedEnemy cultist = new RangedEnemy(cultistPos);
        balance.applyToEnemy(fiend);
        balance.applyToEnemy(cultist);
        targetSession.addEnemy(fiend);
        targetSession.addEnemy(cultist);

        targetSession.getExperienceSystem().spawnPickup(playerPos.cpy().add(110.0f, 25.0f), 10);
        targetSession.getExperienceSystem().spawnPickup(playerPos.cpy().add(140.0f, -50.0f), 20);
        targetSession.getPowerUpManager().spawnPickup(playerPos.cpy().add(-110.0f, -45.0f), PowerUpType.ARCANE_OVERDRIVE);
    }

    private static void setupExplorationForestScenario(GameSession targetSession) {
        float targetX = 1500.0f;
        float targetY = 1500.0f;
        if (targetSession.getInfiniteWorld() != null) {
            ChunkManager cm = targetSession.getInfiniteWorld().getChunkManager();
            for (int cy = 1; cy <= 12; cy++) {
                for (int cx = 1; cx <= 12; cx++) {
                    Chunk chunk = cm.getChunk(cx, cy);
                    if (chunk != null) {
                        boolean hasTrees = false;
                        for (int i = 0; i < chunk.getObstacleCount(); i++) {
                            Obstacle o = chunk.getObstacle(i);
                            if (o.getType() == DecoType.TREE_OAK || o.getType() == DecoType.TREE_PINE) {
                                hasTrees = true;
                                break;
                            }
                        }
                        if (hasTrees) {
                            targetX = cx * 1024.0f + 512.0f;
                            targetY = cy * 1024.0f + 512.0f;
                            break;
                        }
                    }
                }
                if (targetX != 1500.0f || targetY != 1500.0f) break;
            }
        }

        WorldGrid worldGrid = targetSession.getWorldGrid();
        Vector2D playerPos = new Vector2D(targetX, targetY);
        targetSession.getPlayer().setPosition(playerPos);
        targetSession.getCamera().setCenter(playerPos.x, playerPos.y);

        BalanceConfig balance = BalanceConfig.defaults();
        Vector2D fiendPos = findNearestTraversableSpawn(worldGrid, playerPos.cpy().add(170.0f, 80.0f), MeleeEnemy.DEFAULT_RADIUS);
        Vector2D golemPos = findNearestTraversableSpawn(worldGrid, playerPos.cpy().add(-200.0f, -60.0f), TankEnemy.DEFAULT_RADIUS);
        MeleeEnemy fiend = new MeleeEnemy(fiendPos);
        TankEnemy golem = new TankEnemy(golemPos);
        balance.applyToEnemy(fiend);
        balance.applyToEnemy(golem);
        targetSession.addEnemy(fiend);
        targetSession.addEnemy(golem);

        targetSession.getExperienceSystem().spawnPickup(playerPos.cpy().add(250.0f, -135.0f), 20);
        targetSession.getExperienceSystem().spawnPickup(playerPos.cpy().add(-280.0f, 155.0f), 40);
        targetSession.getPowerUpManager().spawnPickup(playerPos.cpy().add(180.0f, -120.0f), PowerUpType.ELEMENTAL_BURST);
    }

    private static void setupExplorationRadarScenario(GameSession targetSession) {
        WorldGrid worldGrid = targetSession.getWorldGrid();
        Vector2D playerPos = targetSession.getPlayer().getPosition();
        targetSession.getCamera().setCenter(playerPos.x, playerPos.y);

        BalanceConfig balance = BalanceConfig.defaults();
        for (int i = 0; i < 8; i++) {
            float ang = (float) (i * 2.0 * Math.PI / 8.0);
            float dist = 320.0f + (i % 3) * 120.0f;
            Vector2D rawPos = playerPos.cpy().add((float) Math.cos(ang) * dist, (float) Math.sin(ang) * dist);
            float radius = (i % 2 == 0) ? MeleeEnemy.DEFAULT_RADIUS : RangedEnemy.DEFAULT_RADIUS;
            Vector2D pos = findNearestTraversableSpawn(worldGrid, rawPos, radius);
            Enemy e = (i % 2 == 0) ? new MeleeEnemy(pos) : new RangedEnemy(pos);
            balance.applyToEnemy(e);
            targetSession.addEnemy(e);
        }
        Vector2D bossPos = findNearestTraversableSpawn(worldGrid, playerPos.cpy().add(600.0f, 350.0f), BossEnemy.BOSS_RADIUS);
        BossEnemy boss = new BossEnemy(bossPos);
        balance.applyToEnemy(boss);
        targetSession.addEnemy(boss);

        targetSession.getPowerUpManager().spawnPickup(playerPos.cpy().add(-280.0f, 220.0f), PowerUpType.PIERCING_SURGE);
        targetSession.getPowerUpManager().spawnPickup(playerPos.cpy().add(350.0f, -260.0f), PowerUpType.ARCANE_OVERDRIVE);
    }

    private static AncientRuinsLandmarkPlanner.LandmarkInstance findPreferredRuinsLandmark(
            TerrainGenerator gen, boolean preferNegativeSeam) {
        if (gen == null) {
            return null;
        }
        if (preferNegativeSeam) {
            AncientRuinsLandmarkPlanner.LandmarkInstance fallbackSeam = null;
            for (int ring = 0; ring <= 14; ring++) {
                for (int lmy = -1 - ring; lmy <= -1; lmy++) {
                    for (int lmx = -1 - ring; lmx <= -1; lmx++) {
                        AncientRuinsLandmarkPlanner.LandmarkInstance candidate =
                                AncientRuinsLandmarkPlanner.evaluateMacrocell(gen, lmx, lmy);
                        if (candidate != null && AncientRuinsLandmarkPlanner.spansMultipleChunks(candidate)) {
                            if (fallbackSeam == null) {
                                fallbackSeam = candidate;
                            }
                            if (spansRuinsPillarAcrossSeam(candidate)) {
                                return candidate;
                            }
                        }
                    }
                }
            }
            if (fallbackSeam != null) {
                return fallbackSeam;
            }
            return AncientRuinsLandmarkPlanner.findNearestLandmark(gen, -1, -1, 14);
        }
        return AncientRuinsLandmarkPlanner.findNearestLandmark(gen, 0, 0, 14);
    }

    private static void setupExplorationRuinsScenario(GameSession targetSession, EngineConfig cfg) {
        if (targetSession.getInfiniteWorld() == null) {
            return;
        }
        ChunkManager cm = targetSession.getInfiniteWorld().getChunkManager();
        TerrainGenerator gen = (cm instanceof ChunkManagerImpl cmi && cmi.getTerrainGenerator() != null)
                ? cmi.getTerrainGenerator()
                : new TerrainGenerator(targetSession.getSeed());

        boolean preferNegativeSeam = cfg != null && cfg.hasScenario("exploration-ruins-seam");
        AncientRuinsLandmarkPlanner.LandmarkInstance target = findPreferredRuinsLandmark(gen, preferNegativeSeam);

        if (target == null) {
            return;
        }

        long originX = cm.getOriginShiftX();
        long originY = cm.getOriginShiftY();
        float ax = (float) (target.getAnchorGlobalPxX() - originX);
        float ay = (float) (target.getAnchorGlobalPxY() - originY);

        Vector2D playerPos;
        Vector2D cameraCenter;
        if (cfg != null && cfg.hasScenario("ruins-walk-inside")) {
            playerPos = new Vector2D(ax, ay);
            cameraCenter = new Vector2D(ax, ay);
        } else if (cfg != null && cfg.hasScenario("ruins-behind-pillar")) {
            // Stand directly north (behind) the NW RUINS pillar (ax - 56, ay - 46) cleanly outside colRadius
            playerPos = new Vector2D(ax - 56.0f, ay - 88.0f);
            cameraCenter = new Vector2D(ax - 24.0f, ay - 40.0f);
        } else if (cfg != null && cfg.hasScenario("ruins-front-pillar")) {
            // Stand directly south (in front) of the NW RUINS pillar (ax - 56, ay - 46) cleanly outside colRadius
            playerPos = new Vector2D(ax - 56.0f, ay - 22.0f);
            cameraCenter = new Vector2D(ax - 24.0f, ay - 20.0f);
        } else {
            // South entrance approach overlooking the entire runic dais & corner pillars
            playerPos = new Vector2D(ax, ay + 96.0f);
            cameraCenter = new Vector2D(ax, ay + 24.0f);
        }

        System.out.printf(
                "[ExplorationRuins] landmarkId=0x%016X seed=%d anchorGlobal=(%d,%d) ownerChunk=(%d,%d) crossSeam=%s biome=%s variant=%d%n",
                target.getLandmarkId(),
                targetSession.getSeed(),
                target.getAnchorGlobalPxX(),
                target.getAnchorGlobalPxY(),
                target.getFloorDecal().getOwnerChunkX(),
                target.getFloorDecal().getOwnerChunkY(),
                AncientRuinsLandmarkPlanner.spansMultipleChunks(target),
                target.getBiome(),
                target.getVariant()
        );

        GameCamera camera = targetSession.getCamera();
        if (cfg != null && cfg.hasScenario("ruins-zoom-min")) {
            camera.setZoom(GameCamera.MIN_ZOOM);
        } else if (cfg != null && cfg.hasScenario("ruins-zoom-max")) {
            camera.setZoom(GameCamera.MAX_ZOOM);
        } else {
            camera.setZoom(GameCamera.DEFAULT_ZOOM);
        }

        WorldGrid worldGrid = targetSession.getWorldGrid();
        targetSession.getPlayer().setPosition(playerPos);
        camera.setCenter(cameraCenter.x, cameraCenter.y);
        cm.updateStreaming(targetSession.getPlayer().getPosition(), camera);

        BalanceConfig balance = BalanceConfig.defaults();
        if (cfg != null && cfg.hasScenario("ruins-combat-nav")) {
            Vector2D meleePos = findNearestTraversableSpawn(worldGrid, new Vector2D(ax - 120.0f, ay - 96.0f), MeleeEnemy.DEFAULT_RADIUS);
            Vector2D rangedPos = findNearestTraversableSpawn(worldGrid, new Vector2D(ax + 128.0f, ay - 12.0f), RangedEnemy.DEFAULT_RADIUS);
            Vector2D tankPos = findNearestTraversableSpawn(worldGrid, new Vector2D(ax, ay - 140.0f), TankEnemy.DEFAULT_RADIUS);
            MeleeEnemy fiend = new MeleeEnemy(meleePos);
            RangedEnemy cultist = new RangedEnemy(rangedPos);
            TankEnemy golem = new TankEnemy(tankPos);
            balance.applyToEnemy(fiend);
            balance.applyToEnemy(cultist);
            balance.applyToEnemy(golem);
            targetSession.addEnemy(fiend);
            targetSession.addEnemy(cultist);
            targetSession.addEnemy(golem);
        } else {
            Vector2D fiendPos = findNearestTraversableSpawn(worldGrid, new Vector2D(ax - 148.0f, ay - 110.0f), MeleeEnemy.DEFAULT_RADIUS);
            Vector2D cultistPos = findNearestTraversableSpawn(worldGrid, new Vector2D(ax + 152.0f, ay + 18.0f), RangedEnemy.DEFAULT_RADIUS);
            MeleeEnemy fiend = new MeleeEnemy(fiendPos);
            RangedEnemy cultist = new RangedEnemy(cultistPos);
            balance.applyToEnemy(fiend);
            balance.applyToEnemy(cultist);
            targetSession.addEnemy(fiend);
            targetSession.addEnemy(cultist);
        }
        if (cfg == null || !cfg.hasScenario("ruins-combat-nav")) {
            targetSession.getExperienceSystem().spawnPickup(new Vector2D(ax + 150.0f, ay + 135.0f), 10);
            targetSession.getPowerUpManager().spawnPickup(new Vector2D(ax + 116.0f, ay - 112.0f), PowerUpType.ARCANE_OVERDRIVE);
        }
    }

    /**
     * Phase F.1 opt-in debug verification scenario: removes one SW RUINS pillar by procedural stableId,
     * edits its underlying tile to STONE across a negative seam chunk, forces real LRU chunk eviction,
     * reloads the chunk, and places the player to inspect and traverse the persisted gap cleanly.
     */
    private static void setupDebugChunkDeltaScenario(GameSession targetSession, EngineConfig cfg) {
        InfiniteWorld world = targetSession.getInfiniteWorld();
        if (world == null) {
            return;
        }
        ChunkManager cm = world.getChunkManager();
        TerrainGenerator gen = (cm instanceof ChunkManagerImpl cmi && cmi.getTerrainGenerator() != null)
                ? cmi.getTerrainGenerator()
                : new TerrainGenerator(targetSession.getSeed());

        AncientRuinsLandmarkPlanner.LandmarkInstance target = findPreferredRuinsLandmark(gen, true);
        if (target == null) {
            return;
        }

        AncientRuinsLandmarkPlanner.LandmarkProp swPillar = null;
        AncientRuinsLandmarkPlanner.LandmarkProp nwPillar = null;
        for (AncientRuinsLandmarkPlanner.LandmarkProp p : target.getProps()) {
            if ("pillar_sw".equals(p.getSlotKey())) {
                swPillar = p;
            } else if ("pillar_nw".equals(p.getSlotKey())) {
                nwPillar = p;
            }
        }
        if (swPillar == null) {
            return;
        }

        long originX = cm.getOriginShiftX();
        long originY = cm.getOriginShiftY();
        float ax = (float) (target.getAnchorGlobalPxX() - originX);
        float ay = (float) (target.getAnchorGlobalPxY() - originY);
        float swWorldX = (float) (swPillar.getGlobalPxX() - originX);
        float swWorldY = (float) (swPillar.getGlobalPxY() - originY);
        int swCx = swPillar.getOwnerChunkX();
        int swCy = swPillar.getOwnerChunkY();
        int tileGx = Math.floorDiv((int) swPillar.getGlobalPxX(), (int) TileMap.TILE_SIZE);
        int tileGy = Math.floorDiv((int) swPillar.getGlobalPxY(), (int) TileMap.TILE_SIZE);

        GameCamera camera = targetSession.getCamera();
        camera.setZoom(cfg != null && cfg.hasScenario("ruins-zoom-min")
                ? GameCamera.MIN_ZOOM
                : (cfg != null && cfg.hasScenario("ruins-zoom-max") ? GameCamera.MAX_ZOOM : GameCamera.DEFAULT_ZOOM));

        if (cfg != null && cfg.hasScenario("debug-chunk-delta-before")) {
            targetSession.getPlayer().setPosition(new Vector2D(ax - 12.0f, ay + 96.0f));
            camera.setCenter(ax - 24.0f, ay + 16.0f);
            cm.updateStreaming(targetSession.getPlayer().getPosition(), camera);
            System.out.printf(
                    "[DebugChunkDelta] BEFORE seed=%d landmark=0x%016X targetProp=0x%016X chunk=(%d,%d) tile=(%d,%d)=%s blocked=%s%n",
                    targetSession.getSeed(), target.getLandmarkId(), swPillar.getStableId(),
                    swCx, swCy, tileGx, tileGy, world.getTile(tileGx, tileGy),
                    !world.isTraversable(swWorldX, swWorldY - 10.0f, 12.0f));
            return;
        }

        // 1. Load target chunk, verify pre-mutation state & apply F.1 stable-ID removal + tracked STONE tile edit
        Chunk initialChunk = cm.getChunk(swCx, swCy);
        int beforeCount = initialChunk.getObstacleCount();
        long swId = swPillar.getStableId();
        long nwId = nwPillar != null ? nwPillar.getStableId() : Obstacle.NO_STABLE_ID;
        Obstacle swObs = initialChunk.getObstacleByStableId(swId);

        ChunkDeltaResult rem1 = world.recordObstacleRemoval(swObs);
        ChunkDeltaResult rem2 = cm.recordObstacleRemoval(ChunkKey.of(swCx, swCy), swId); // idempotent repeat
        ChunkDeltaResult tileRes = world.recordTileEdit(tileGx, tileGy, TileType.STONE);
        int afterImmediateCount = initialChunk.getObstacleCount();

        // 2. Evict chunk from bounded LRU cache by streaming distant coordinates past capacity
        for (int step = 1; step <= 8 && cm.peekLoadedChunk(swCx, swCy) != null; step++) {
            float farX = step * 16_384.0f;
            float farY = step * 16_384.0f;
            camera.setCenter(farX, farY);
            cm.updateStreaming(new Vector2D(farX, farY), camera);
        }
        boolean evicted = (cm.peekLoadedChunk(swCx, swCy) == null);

        // 3. Reload chunk by streaming back to courtyard and inspect persisted post-reload state
        boolean stepOntoGap = cfg != null && cfg.hasScenario("debug-chunk-delta-walk");
        Vector2D playerPos = stepOntoGap
                ? new Vector2D(swWorldX, swWorldY - 10.0f)
                : new Vector2D(ax - 12.0f, ay + 96.0f);
        targetSession.getPlayer().setPosition(playerPos);
        camera.setCenter(ax - 24.0f, ay + 16.0f);
        cm.updateStreaming(playerPos, camera);

        Chunk reloadedChunk = cm.getChunk(swCx, swCy);
        int reloadedCount = reloadedChunk.getObstacleCount();
        boolean targetAbsent = (reloadedChunk.getObstacleByStableId(swId) == null);
        boolean nwIntact = (nwId == Obstacle.NO_STABLE_ID || reloadedChunk.getObstacleByStableId(nwId) != null);
        TileType reloadedTile = world.getTile(tileGx, tileGy);
        boolean gapTraversable = world.isTraversable(swWorldX, swWorldY - 10.0f, 12.0f);

        System.out.printf(
                "[DebugChunkDelta] seed=%d landmark=0x%016X targetSlot=%s stableId=0x%016X nwStableId=0x%016X chunk=(%d,%d) "
                        + "tile=(%d,%d)->%s remStatus=%s/%s tileStatus=%s counts=%d->%d(reloaded=%d) evicted=%s "
                        + "targetAbsent=%s nwIntact=%s gapTraversable=%s deltas=%d%n",
                targetSession.getSeed(), target.getLandmarkId(), swPillar.getSlotKey(), swId, nwId,
                swCx, swCy, tileGx, tileGy, reloadedTile,
                rem1.getStatus(), rem2.getStatus(), tileRes.getStatus(),
                beforeCount, afterImmediateCount, reloadedCount,
                evicted, targetAbsent, nwIntact, gapTraversable, cm.getDeltaCount());

        if (cfg != null && cfg.hasScenario("debug-chunk-delta-restore")) {
            // Optional RT-007 live verification: empty snapshot replace immediately restores resident pillar & tile without eviction
            ChunkDeltaResult restoreRes = cm.saveDeltaWithResult(
                    ChunkDelta.versioned(ChunkKey.of(swCx, swCy), targetSession.getSeed()));
            boolean targetRestored = (reloadedChunk.getObstacleByStableId(swId) != null);
            TileType tileAfterRestore = world.getTile(tileGx, tileGy);
            boolean gapBlockedAfterRestore = !world.isTraversable(swWorldX, swWorldY - 10.0f, 12.0f);
            System.out.printf(
                    "[DebugChunkDelta] RESTORE status=%s liveCount=%d targetRestored=%s tile=%s gapBlockedAfterRestore=%s deltas=%d%n",
                    restoreRes.getStatus(), reloadedChunk.getObstacleCount(), targetRestored,
                    tileAfterRestore, gapBlockedAfterRestore, cm.getDeltaCount());
        }
    }

    private static boolean spansRuinsPillarAcrossSeam(AncientRuinsLandmarkPlanner.LandmarkInstance landmark) {
        if (landmark == null) {
            return false;
        }
        Integer baseCx = null;
        Integer baseCy = null;
        for (AncientRuinsLandmarkPlanner.LandmarkProp prop : landmark.getProps()) {
            if (prop.getType() != DecoType.RUINS) {
                continue;
            }
            int cx = prop.getOwnerChunkX();
            int cy = prop.getOwnerChunkY();
            if (baseCx == null) {
                baseCx = cx;
                baseCy = cy;
            } else if (cx != baseCx || cy != baseCy) {
                return true;
            }
        }
        return false;
    }

    private static Vector2D findNearestTraversableSpawn(WorldGrid worldGrid, Vector2D desiredPos, float radius) {
        if (desiredPos == null) {
            return new Vector2D();
        }
        if (worldGrid == null || worldGrid.isTraversable(desiredPos.x, desiredPos.y, radius)) {
            return desiredPos.cpy();
        }

        int baseTx = worldGrid.worldToTileX(desiredPos.x);
        int baseTy = worldGrid.worldToTileY(desiredPos.y);
        Vector2D bestLand = null;
        float bestLandDistSq = Float.MAX_VALUE;

        for (int ring = 1; ring <= 24; ring++) {
            for (int dy = -ring; dy <= ring; dy++) {
                for (int dx = -ring; dx <= ring; dx++) {
                    if (Math.abs(dx) != ring && Math.abs(dy) != ring) {
                        continue;
                    }
                    int tx = baseTx + dx;
                    int ty = baseTy + dy;
                    TileType tile = worldGrid.getTile(tx, ty);
                    if (tile == null || !tile.isWalkable() || tile.isWater()) {
                        continue;
                    }
                    float wx = worldGrid.tileToWorldX(tx);
                    float wy = worldGrid.tileToWorldY(ty);
                    if (!worldGrid.isTraversable(wx, wy, radius)) {
                        continue;
                    }
                    float ddx = wx - desiredPos.x;
                    float ddy = wy - desiredPos.y;
                    float dSq = ddx * ddx + ddy * ddy;
                    if (dSq < bestLandDistSq) {
                        bestLandDistSq = dSq;
                        bestLand = new Vector2D(wx, wy);
                    }
                }
            }
            if (bestLand != null) {
                return bestLand;
            }
        }

        return desiredPos.cpy();
    }

    private static void movePlayerToTile(GameSession targetSession, TileType primary, TileType fallback) {
        TileMap map = targetSession.getTileMap();
        if (map == null) return;
        int w = map.getWidth();
        int h = map.getHeight();
        float ts = map.getTileSize();
        for (int y = 4; y < h - 4; y++) {
            for (int x = 4; x < w - 4; x++) {
                TileType t = map.tileAt(x, y);
                if ((t == primary || t == fallback) && map.isTraversable((x + 0.5f) * ts, (y + 0.5f) * ts, 16.0f)) {
                    Vector2D targetPos = new Vector2D((x + 0.5f) * ts, (y + 0.5f) * ts);
                    targetSession.getPlayer().setPosition(targetPos);
                    targetSession.getCamera().setCenter(targetPos.x, targetPos.y);
                    return;
                }
            }
        }
    }

    @Override
    public void render() {
        if (paused) {
            return;
        }

        long traceFrameStartNanos = pacingTrace != null ? nanoTimeSource.getAsLong() : 0L;
        if (pacingTrace != null) {
            pacingTrace.beginFrame(traceFrameStartNanos);
        }

        // Simulation loop preserves the max 100ms delta clamp for physics stability;
        // FPS / elapsed telemetry uses the independent monotonic wall-clock below.
        float rawDelta = Gdx.graphics != null ? Gdx.graphics.getDeltaTime() : (1f / 60f);
        float trueRawDelta = Gdx.graphics != null ? Gdx.graphics.getRawDeltaTime() : rawDelta;
        float dt = Math.min(Math.max(rawDelta, 0.0f), 0.1f);
        this.matchElapsedTime += dt;

        // Auto-quit timer check for automated testing / headless runs
        if (config.getQuitAfterSeconds() > 0 && matchElapsedTime >= config.getQuitAfterSeconds()) {
            System.out.println("[SpellStormGame] Quit-after time reached (" + config.getQuitAfterSeconds() + "s), exiting.");
            if (Gdx.app != null) {
                Gdx.app.exit();
            }
            return;
        }

        if (getScreen() != null) {
            super.render();
            if (Gdx.graphics != null) {
                this.renderedFrames++;
                if (!paused && telemetryWindowStartNanos >= 0L) {
                    long nowNanos = nanoTimeSource.getAsLong();
                    long stepWallNanos = Math.max(0L, nowNanos - lastActiveSampleNanos);
                    lastActiveSampleNanos = nowNanos;
                    if (stepWallNanos > maxWallFrameNanos) {
                        maxWallFrameNanos = stepWallNanos;
                    }
                    if (stepWallNanos > STALL_THRESHOLD_NANOS) {
                        stallOver100msCount++;
                    }
                    if (pacingTrace != null) {
                        pacingTrace.endFrame(nowNanos, trueRawDelta, rawDelta, dt, stepWallNanos, session);
                    }
                }
            }

            float screenshotTargetTime = config.getScreenshotAtSeconds() >= 0.0f
                    ? config.getScreenshotAtSeconds()
                    : 0.5f;
            if (config.getScreenshotPath() != null && !screenshotCaptured && matchElapsedTime >= screenshotTargetTime) {
                screenshotCaptured = true;
                try {
                    int w = Gdx.graphics.getBackBufferWidth();
                    int h = Gdx.graphics.getBackBufferHeight();
                    byte[] pixels = com.badlogic.gdx.utils.ScreenUtils.getFrameBufferPixels(0, 0, w, h, true);
                    com.badlogic.gdx.graphics.Pixmap pixmap = new com.badlogic.gdx.graphics.Pixmap(w, h, com.badlogic.gdx.graphics.Pixmap.Format.RGBA8888);
                    com.badlogic.gdx.utils.BufferUtils.copy(pixels, 0, pixmap.getPixels(), pixels.length);
                    com.badlogic.gdx.files.FileHandle outFile = new com.badlogic.gdx.files.FileHandle(config.getScreenshotPath());
                    if (outFile.parent() != null) {
                        outFile.parent().mkdirs();
                    }
                    com.badlogic.gdx.graphics.PixmapIO.writePNG(outFile, pixmap);
                    pixmap.dispose();
                    System.out.println("[SpellStormGame] Screenshot saved to: " + config.getScreenshotPath());
                } catch (Exception e) {
                    System.err.println("[SpellStormGame] Failed to capture screenshot: " + e.getMessage());
                }
            }
        } else if (Gdx.gl != null) {
            Gdx.gl.glClearColor(0.0f, 0.0f, 0.0f, 1.0f);
            Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT);
        }
    }

    @Override
    public void resize(int width, int height) {
        super.resize(width, height);
    }

    @Override
    public void pause() {
        if (!paused) {
            paused = true;
            if (telemetryWindowStartNanos >= 0L) {
                pausedAtNanos = nanoTimeSource.getAsLong();
                if (pacingTrace != null) {
                    pacingTrace.onAppPause(pausedAtNanos);
                }
            }
        }
        super.pause();
    }

    @Override
    public void resume() {
        super.resume();
        if (paused) {
            long nowNanos = nanoTimeSource.getAsLong();
            if (telemetryWindowStartNanos >= 0L && pausedAtNanos >= 0L) {
                long seg = Math.max(0L, nowNanos - pausedAtNanos);
                pausedTotalNanos += seg;
                if (pacingTrace != null) {
                    pacingTrace.onAppResume(nowNanos, seg / 1_000_000_000.0);
                }
            }
            pausedAtNanos = -1L;
            paused = false;
            if (telemetryWindowStartNanos >= 0L) {
                lastActiveSampleNanos = nowNanos;
            }
        }
    }

    public void onWindowCreated(boolean focused, boolean iconified) {
        this.pendingWindowFocused = focused;
        this.pendingWindowIconified = iconified;
        if (pacingTrace != null) {
            pacingTrace.onWindowCreated(nanoTimeSource.getAsLong(), focused, iconified);
        }
    }

    public void onWindowFocusChanged(boolean focused) {
        this.pendingWindowFocused = focused;
        if (pacingTrace != null) {
            pacingTrace.onWindowFocusChanged(nanoTimeSource.getAsLong(), focused);
        }
    }

    public void onWindowIconified(boolean iconified) {
        this.pendingWindowIconified = iconified;
        if (pacingTrace != null) {
            pacingTrace.onWindowIconified(nanoTimeSource.getAsLong(), iconified);
        }
    }

    public PacingTraceRecorder getPacingTrace() {
        return pacingTrace;
    }

    @Override
    public void dispose() {
        if (telemetryWindowStartNanos >= 0L) {
            long disposeNanos = nanoTimeSource.getAsLong();
            this.lastTelemetrySnapshot = buildTelemetrySnapshot(disposeNanos);
        } else {
            this.lastTelemetrySnapshot = buildTelemetrySnapshot(-1L);
        }

        super.dispose();

        if (getScreen() != null) {
            getScreen().dispose();
            setScreen(null);
        }
        if (textureManager != null) {
            textureManager.dispose();
            textureManager = null;
        }
        if (fontManager != null) {
            fontManager.dispose();
            fontManager = null;
        }
        if (batch != null) {
            batch.dispose();
            batch = null;
        }
        if (shapeRenderer != null) {
            shapeRenderer.dispose();
            shapeRenderer = null;
        }

        if (telemetryWindowStartNanos >= 0L && lastTelemetrySnapshot != null) {
            System.out.println(lastTelemetrySnapshot.formatSummaryLine());
            if (pacingTrace != null) {
                System.out.println(pacingTrace.formatReport(lastTelemetrySnapshot));
            }
        }

        this.paused = false;
        this.pausedAtNanos = -1L;
        this.initialized = false;
        System.out.println("[SpellStormGame] Application disposed cleanly.");
    }

    private void resetTelemetryState() {
        long nowNanos = nanoTimeSource.getAsLong();
        this.matchElapsedTime = 0f;
        this.renderedFrames = 0L;
        this.telemetryWindowStartNanos = nowNanos;
        this.lastActiveSampleNanos = nowNanos;
        this.pausedTotalNanos = 0L;
        this.pausedAtNanos = -1L;
        this.maxWallFrameNanos = 0L;
        this.stallOver100msCount = 0L;
        this.paused = false;
        this.lastTelemetrySnapshot = null;
        this.pacingTrace = config.isTracePacing() ? new PacingTraceRecorder(nowNanos) : null;
        if (this.pacingTrace != null && (pendingWindowFocused != null || pendingWindowIconified != null)) {
            this.pacingTrace.setInitialWindowState(
                    Boolean.TRUE.equals(pendingWindowFocused),
                    Boolean.TRUE.equals(pendingWindowIconified));
        }
    }

    private RuntimeTelemetrySnapshot buildTelemetrySnapshot(long windowEndNanos) {
        GameSession.WorldMode resolvedMode = session != null
                ? session.getWorldMode()
                : (config.isTileMapMode() ? GameSession.WorldMode.TILE_MAP : GameSession.WorldMode.INFINITE_WORLD);
        int reportedFps = Gdx.graphics != null ? Gdx.graphics.getFramesPerSecond() : -1;

        if (telemetryWindowStartNanos < 0L || windowEndNanos < telemetryWindowStartNanos) {
            return new RuntimeTelemetrySnapshot(
                    resolvedMode, renderedFrames, matchElapsedTime,
                    0.0, 0.0, 0.0, 0.0,
                    renderedFrames == 0L, true, false,
                    0.0, stallOver100msCount, reportedFps
            );
        }

        long rawWindowNanos = Math.max(0L, windowEndNanos - telemetryWindowStartNanos);
        long trailingPausedNanos = (paused && pausedAtNanos >= 0L)
                ? Math.max(0L, windowEndNanos - pausedAtNanos)
                : 0L;
        long totalPausedNanos = Math.min(rawWindowNanos, pausedTotalNanos + trailingPausedNanos);
        long activeNanos = Math.max(0L, rawWindowNanos - totalPausedNanos);

        double activeWallSeconds = activeNanos / 1_000_000_000.0;
        double totalWindowSeconds = rawWindowNanos / 1_000_000_000.0;
        double pausedExcludedSeconds = totalPausedNanos / 1_000_000_000.0;
        boolean emptyWindow = renderedFrames == 0L;
        boolean zeroDuration = activeNanos <= 0L;
        boolean validRate = !emptyWindow && !zeroDuration;
        double avgWallFps = validRate ? (renderedFrames / activeWallSeconds) : 0.0;
        double maxWallStepMs = maxWallFrameNanos / 1_000_000.0;

        return new RuntimeTelemetrySnapshot(
                resolvedMode,
                renderedFrames,
                matchElapsedTime,
                activeWallSeconds,
                totalWindowSeconds,
                pausedExcludedSeconds,
                avgWallFps,
                emptyWindow,
                zeroDuration,
                validRate,
                maxWallStepMs,
                stallOver100msCount,
                reportedFps
        );
    }

    public RuntimeTelemetrySnapshot getRuntimeTelemetrySnapshot() {
        if (!initialized && lastTelemetrySnapshot != null) {
            return lastTelemetrySnapshot;
        }
        return buildTelemetrySnapshot(nanoTimeSource.getAsLong());
    }

    /**
     * Monotonic wall-clock telemetry snapshot for a SpellStormGame lifecycle window
     * spanning create() completion through dispose() (or inspection time), excluding
     * explicit pause()/minimize intervals.
     */
    public static final class RuntimeTelemetrySnapshot {
        private final GameSession.WorldMode mode;
        private final long renderedFrames;
        private final double simElapsedSeconds;
        private final double activeWallSeconds;
        private final double totalWallWindowSeconds;
        private final double pausedExcludedSeconds;
        private final double avgWallFps;
        private final boolean emptyWindow;
        private final boolean zeroDurationWindow;
        private final boolean validFpsRate;
        private final double maxWallStepMs;
        private final long stallsOver100ms;
        private final int lastGdxFps;

        public RuntimeTelemetrySnapshot(GameSession.WorldMode mode,
                                        long renderedFrames,
                                        double simElapsedSeconds,
                                        double activeWallSeconds,
                                        double totalWallWindowSeconds,
                                        double pausedExcludedSeconds,
                                        double avgWallFps,
                                        boolean emptyWindow,
                                        boolean zeroDurationWindow,
                                        boolean validFpsRate,
                                        double maxWallStepMs,
                                        long stallsOver100ms,
                                        int lastGdxFps) {
            this.mode = mode;
            this.renderedFrames = renderedFrames;
            this.simElapsedSeconds = simElapsedSeconds;
            this.activeWallSeconds = activeWallSeconds;
            this.totalWallWindowSeconds = totalWallWindowSeconds;
            this.pausedExcludedSeconds = pausedExcludedSeconds;
            this.avgWallFps = avgWallFps;
            this.emptyWindow = emptyWindow;
            this.zeroDurationWindow = zeroDurationWindow;
            this.validFpsRate = validFpsRate;
            this.maxWallStepMs = maxWallStepMs;
            this.stallsOver100ms = stallsOver100ms;
            this.lastGdxFps = lastGdxFps;
        }

        public GameSession.WorldMode getMode() { return mode; }
        public long getRenderedFrames() { return renderedFrames; }
        public double getSimElapsedSeconds() { return simElapsedSeconds; }
        public double getActiveWallSeconds() { return activeWallSeconds; }
        public double getTotalWallWindowSeconds() { return totalWallWindowSeconds; }
        public double getPausedExcludedSeconds() { return pausedExcludedSeconds; }
        public double getAvgWallFps() { return avgWallFps; }
        public boolean isEmptyWindow() { return emptyWindow; }
        public boolean isZeroDurationWindow() { return zeroDurationWindow; }
        public boolean hasValidFpsRate() { return validFpsRate; }
        public double getMaxWallStepMs() { return maxWallStepMs; }
        public long getStallsOver100ms() { return stallsOver100ms; }
        public int getLastGdxFps() { return lastGdxFps; }

        public String formatSummaryLine() {
            String fpsText = validFpsRate ? String.format(Locale.ROOT, "%.2f", avgWallFps) : "N/A";
            String statusNote = emptyWindow
                    ? " (empty-window)"
                    : (zeroDurationWindow ? " (zero-duration)" : "");
            return String.format(Locale.ROOT,
                    "[SpellStormGame] Runtime summary: Mode=%s, Frames=%d, SimElapsed=%.2fs, WallActive=%.2fs, PausedExcluded=%.2fs, AvgWallFPS=%s, MaxWallStepMs=%.1f, StallsOver100ms=%d, LastGdxFPS=%d%s",
                    mode, renderedFrames, simElapsedSeconds, activeWallSeconds, pausedExcludedSeconds,
                    fpsText, maxWallStepMs, stallsOver100ms, lastGdxFps, statusNote);
        }
    }

    public EngineConfig getConfig() { return config; }
    public SpriteBatch getBatch() { return batch; }
    public ShapeRenderer getShapeRenderer() { return shapeRenderer; }
    public TextureManager getTextureManager() { return textureManager; }
    public FontManager getFontManager() { return fontManager; }
    public GameSession getSession() { return session; }
    public float getMatchElapsedTime() { return matchElapsedTime; }
    public long getRenderedFrames() { return renderedFrames; }
    public boolean isPaused() { return paused; }
    public boolean isInitialized() { return initialized; }
}
