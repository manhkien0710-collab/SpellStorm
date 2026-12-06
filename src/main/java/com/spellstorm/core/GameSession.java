package com.spellstorm.core;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.math.Rectangle;
import com.spellstorm.audio.AudioEventListener;
import com.spellstorm.camera.GameCamera;
import com.spellstorm.combat.CombatSystem;
import com.spellstorm.combat.Element;
import com.spellstorm.combat.ProjectileProfile;
import com.spellstorm.combat.SpellDefinition;
import com.spellstorm.combat.SpellRegistry;
import com.spellstorm.entities.BossEnemy;
import com.spellstorm.entities.Enemy;
import com.spellstorm.entities.Player;
import com.spellstorm.entities.Projectile;
import com.spellstorm.entities.ProjectileFaction;
import com.spellstorm.entities.RangedEnemy;
import com.spellstorm.entities.ShootingMode;
import com.spellstorm.math.MathUtils;
import com.spellstorm.math.Vector2D;
import com.spellstorm.systems.BalanceConfig;
import com.spellstorm.systems.EnemySeparationSystem;
import com.spellstorm.systems.EnemySpawner;
import com.spellstorm.systems.ExperienceSystem;
import com.spellstorm.systems.PlayerProgression;
import com.spellstorm.systems.PowerUpManager;
import com.spellstorm.systems.UpgradeInfo;
import com.spellstorm.systems.UpgradeManager;
import com.spellstorm.ui.GameOverOverlay;
import com.spellstorm.ui.LevelUpOverlay;
import com.spellstorm.world.ChunkManagerImpl;
import com.spellstorm.world.FloatingOriginAware;
import com.spellstorm.world.FloatingOriginManager;
import com.spellstorm.world.InfiniteWorld;
import com.spellstorm.world.TerrainGenerator;
import com.spellstorm.world.TileMap;
import com.spellstorm.world.TileMapAdapter;
import com.spellstorm.world.WorldGrid;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Random;

/**
 * Primary game session coordinator orchestrating:
 * - Match state lifecycle (START, PLAYING, PAUSED, LEVEL_UP, GAME_OVER).
 * - Complete simulation freeze during START, PAUSED, modal overlays (LevelUpOverlay, GameOverOverlay, Codex, Settings).
 * - Player movement, camera tracking, and manual vs auto-shot targeting.
 * - Enemy spawning, AI steering, crowd separation, ranged attacks, and boss volleys.
 * - Combat projectile management, pierce falloff, and damage mitigation.
 * - Enemy defeat reward claiming, experience drops, and level-up queue.
 * - World power-up pickups, 5-second temporary ability lifecycle, and combat modifiers.
 * - Deterministic, idempotent match restart restoring all game state across match cycles.
 * - Dual-world mode support: bounded TileMap vs unbounded procedural InfiniteWorld.
 */
public class GameSession implements FloatingOriginAware {

    public static final float BASE_PLAYER_PROJECTILE_SPEED = 280.0f;
    public static final float FAR_ENEMY_LEASH_MIN_PX = com.spellstorm.systems.EnemySpawner.INFINITE_LEASH_MIN_PX;
    public static final float FAR_ENEMY_LEASH_SPAWN_BUFFER_PX = com.spellstorm.systems.EnemySpawner.INFINITE_LEASH_BUFFER_PX;
    public static final float FAR_ENEMY_CAMERA_MARGIN_PX = 96.0f;
    public static final float FAR_ENEMY_GRACE_SECONDS = 1.0f;
    public static final float BOSS_RELOCATE_RETRY_SECONDS = 1.5f;

    // Bounded bridge-pursuit leash exception constants (SS-061)
    public static final float BRIDGE_PURSUIT_MAX_CORRIDOR_EXTRA_PX = 2800.0f;
    public static final float BRIDGE_PURSUIT_HARD_CAP_DISTANCE_PX = 4800.0f;
    public static final float BRIDGE_PURSUIT_MAX_NO_PROGRESS_SECONDS = 3.5f;
    public static final float BRIDGE_PURSUIT_MAX_TARGET_DRIFT_PX = 640.0f;
    public static final float BRIDGE_PURSUIT_MIN_TTL_SECONDS = 12.0f;
    public static final float BRIDGE_PURSUIT_MAX_TTL_SECONDS = 125.0f;
    public static final int BRIDGE_PURSUIT_MAX_EXEMPT_NORMAL_ENEMIES = 6;

    public enum WorldMode {
        TILE_MAP,
        INFINITE_WORLD
    }

    private final WorldMode worldMode;
    private final WorldGrid worldGrid;
    private final TileMap tileMap;
    private final InfiniteWorld infiniteWorld;
    private final FloatingOriginManager originManager;
    private final Rectangle arenaBounds;
    private final SpellRegistry registry;
    private final Random rng;
    private final long seed;

    // Simulation subsystems
    private final Player player;
    private final GameCamera camera;
    private final List<Enemy> enemies = new ArrayList<>();
    private final List<Enemy> bridgePursuitEligibleNormals = new ArrayList<>(16);
    private final java.util.IdentityHashMap<Enemy, Boolean> bridgePursuitSelectedNormals = new java.util.IdentityHashMap<>(16);
    private final CombatSystem combatSystem;
    private final ExperienceSystem experienceSystem;
    private final PlayerProgression progression;
    private final UpgradeManager upgradeManager;
    private final PowerUpManager powerUpManager;
    private final EnemySpawner spawner;
    private final EnemySeparationSystem separationSystem;
    private final com.spellstorm.navigation.AStarPathfinder pathfinder;
    private AudioEventListener audioListener = AudioEventListener.NO_OP;

    // UI overlays
    private final LevelUpOverlay levelUpOverlay = new LevelUpOverlay();
    private final GameOverOverlay gameOverOverlay = new GameOverOverlay();

    // Match state and telemetry
    private GameState gameState = GameState.PLAYING;
    private boolean debugMode = true;
    private boolean externalOverlayBlocking = false;
    private float matchElapsed = 0.0f;
    private int enemiesDefeated = 0;
    private int normalDespawnedCount = 0;
    private int bossRelocatedCount = 0;
    private int bossRelocateDeferredCount = 0;
    private int bridgePursuitLeashExemptCount = 0;
    private float overlayAutoTimer = 0.0f;

    // Spell mixture and shooting mode
    private final List<Element> activeMix = new ArrayList<>();
    private SpellDefinition currentSpell;
    private ShootingMode shootingMode = ShootingMode.MANUAL;
    private boolean toggleKeyHeld = false;
    private float modeNotificationTimer = 0.0f;
    private String modeNotificationText = "";
    private boolean preserveWorldDeltasOnRestart = false;
    private final Vector2D lastPlayerPos = new Vector2D();
    private final Vector2D lastPlayerMoveDir = new Vector2D(1.0f, 0.0f);

    // =========================================================================
    // Constructors & Factories (Dual-Mode: TileMap vs InfiniteWorld)
    // =========================================================================

    private GameSession(WorldGrid worldGrid, TileMap tileMap, InfiniteWorld infiniteWorld,
                        SpellRegistry registry, long seed, boolean startInTitle,
                        boolean debugMode, boolean usePhase2Systems) {
        this.seed = seed;
        this.worldGrid = Objects.requireNonNull(worldGrid, "WorldGrid cannot be null");
        this.tileMap = tileMap;
        this.infiniteWorld = infiniteWorld;
        this.worldMode = (infiniteWorld != null) ? WorldMode.INFINITE_WORLD : WorldMode.TILE_MAP;
        this.originManager = (infiniteWorld != null) ? infiniteWorld.getOriginManager() : null;
        this.arenaBounds = (worldGrid.isBounded()) ? new Rectangle(worldGrid.getWorldBounds()) : null;
        this.registry = (registry != null) ? registry : SpellRegistry.createDefaultRegistry();
        this.rng = new Random(seed);
        this.debugMode = debugMode;

        Vector2D initialPlayerPos = (arenaBounds != null)
                ? new Vector2D(arenaBounds.x + arenaBounds.width * 0.5f, arenaBounds.y + arenaBounds.height * 0.5f)
                : new Vector2D(0.0f, 0.0f); // Crossroads of E-W Highway & N-S Trail
        this.player = new Player(initialPlayerPos);
        this.lastPlayerPos.set(initialPlayerPos);
        this.lastPlayerMoveDir.set(1.0f, 0.0f);
        this.camera = new GameCamera(1280.0f, 720.0f);
        if (arenaBounds != null) {
            this.camera.setWorldBounds(arenaBounds.x, arenaBounds.y, arenaBounds.width, arenaBounds.height);
            this.camera.setClampingEnabled(true);
        } else {
            this.camera.setWorldBounds(-50_000_000f, -50_000_000f, 100_000_000f, 100_000_000f);
            this.camera.setClampingEnabled(false);
        }

        Rectangle combatBounds = (arenaBounds != null)
                ? arenaBounds
                : new Rectangle(-50_000_000f, -50_000_000f, 100_000_000f, 100_000_000f);
        this.combatSystem = new CombatSystem(combatBounds);
        this.experienceSystem = new ExperienceSystem();
        this.progression = new PlayerProgression(1);
        this.upgradeManager = new UpgradeManager();
        this.powerUpManager = new PowerUpManager(combatBounds, rng);
        if (this.tileMap != null) {
            this.powerUpManager.setTileMap(this.tileMap);
        }

        if (usePhase2Systems) {
            this.spawner = EnemySpawner.forWorldGrid(this.worldGrid, rng, BalanceConfig.defaults());
            this.separationSystem = new EnemySeparationSystem();
        } else {
            this.spawner = EnemySpawner.forWorldGrid(this.worldGrid, rng);
            this.separationSystem = null;
        }
        this.spawner.setCamera(camera);
        this.pathfinder = com.spellstorm.navigation.AStarPathfinder.forWorldGrid(this.worldGrid);

        // Register FloatingOriginAware listeners
        if (this.originManager != null) {
            this.originManager.registerListener(this.player);
            this.originManager.registerListener(this.camera);
            this.originManager.registerListener(this.combatSystem);
            this.originManager.registerListener(this.experienceSystem);
            this.originManager.registerListener(this.powerUpManager);
            this.originManager.registerListener(this); // for active enemies
        }

        restartMatch();
        if (startInTitle) {
            this.gameState = GameState.START;
        }
    }

    public GameSession(TileMap tileMap, SpellRegistry registry, long seed) {
        this(new TileMapAdapter(tileMap != null ? tileMap : new TileMap(seed)),
             tileMap != null ? tileMap : new TileMap(seed), null, registry, seed, false, true, false);
    }

    public GameSession(Rectangle bounds, SpellRegistry registry, long seed) {
        this(new TileMap(seed), registry, seed);
    }

    public GameSession(Rectangle bounds, SpellRegistry registry) {
        this(bounds, registry, 42L);
    }

    public GameSession() {
        this(new TileMap(42L), SpellRegistry.createDefaultRegistry(), 42L);
    }

    /**
     * Creates a Phase 2 application session starting on the Title Screen (GameState.START)
     * with BalanceConfig.defaults(), EnemySeparationSystem, debug mode disabled by default,
     * and either an explicit seed or a fresh random seed when explicitSeed is null.
     */
    public static GameSession createPhase2Session(SpellRegistry registry, Long explicitSeed, boolean debugMode) {
        long resolvedSeed = (explicitSeed != null) ? explicitSeed : new Random().nextLong();
        TileMap map = new TileMap(resolvedSeed);
        return new GameSession(new TileMapAdapter(map), map, null, registry, resolvedSeed, true, debugMode, true);
    }

    public static GameSession createPhase2Session(SpellRegistry registry, Long explicitSeed) {
        return createPhase2Session(registry, explicitSeed, false);
    }

    public static GameSession createPhase2Session() {
        return createPhase2Session(null, null, false);
    }

    /**
     * Creates an InfiniteWorld application session starting on the Title Screen (GameState.START)
     * with chunk streaming, centralized floating origin manager, and unbounded exploration.
     */
    public static GameSession createInfiniteSession(SpellRegistry registry, Long explicitSeed, boolean debugMode) {
        return createInfiniteSession(registry, explicitSeed, debugMode, TerrainGenerator.LEGACY_GENERATION_VERSION_1);
    }

    /**
     * Creates an InfiniteWorld application session starting on the Title Screen (GameState.START)
     * with an explicit procedural generation version ({@code 1} for legacy saves, {@code 2} for new runtime worlds).
     */
    public static GameSession createInfiniteSession(SpellRegistry registry, Long explicitSeed,
                                                    boolean debugMode, int generationVersion) {
        long resolvedSeed = (explicitSeed != null) ? explicitSeed : new Random().nextLong();
        ChunkManagerImpl chunkManager = new ChunkManagerImpl(resolvedSeed, 64, generationVersion);
        FloatingOriginManager originMgr = new FloatingOriginManager();
        InfiniteWorld infiniteWorld = new InfiniteWorld(chunkManager, originMgr);
        return new GameSession(infiniteWorld, null, infiniteWorld, registry, resolvedSeed, true, debugMode, true);
    }

    public static GameSession createLatestInfiniteSession(SpellRegistry registry, Long explicitSeed, boolean debugMode) {
        return createInfiniteSession(registry, explicitSeed, debugMode, TerrainGenerator.LATEST_GENERATION_VERSION);
    }

    public static GameSession createInfiniteSession(SpellRegistry registry, Long explicitSeed) {
        return createInfiniteSession(registry, explicitSeed, false);
    }

    public static GameSession createInfiniteSession() {
        return createInfiniteSession(null, null, false);
    }

    // =========================================================================
    // Match Lifecycle Transitions
    // =========================================================================

    public void startMatch() {
        if (gameState == GameState.START) {
            gameState = GameState.PLAYING;
        }
    }

    public void returnToTitle() {
        restartMatch();
        gameState = GameState.START;
    }

    /**
     * Completely and deterministically restores all match state for a fresh game.
     */
    public void restartMatch() {
        Vector2D center = (arenaBounds != null)
                ? new Vector2D(arenaBounds.x + arenaBounds.width * 0.5f, arenaBounds.y + arenaBounds.height * 0.5f)
                : new Vector2D(0.0f, 0.0f);

        if (originManager != null) {
            originManager.reset();
        }

        // 1. Reset player vital statistics, modifiers, position, alive flag
        player.resetPlayer(center);
        camera.setZoom(GameCamera.DEFAULT_ZOOM);
        camera.setCenter(player.getPosition().x, player.getPosition().y);
        if (infiniteWorld != null) {
            infiniteWorld.clearCache();
            if (preserveWorldDeltasOnRestart) {
                infiniteWorld.getChunkManager().clear();
            } else {
                infiniteWorld.getChunkManager().resetSession();
            }
            infiniteWorld.getChunkManager().updateStreaming(player.getPosition(), camera);
        }

        // 2. Clear all active entities and missiles
        enemies.clear();
        combatSystem.clearProjectiles();
        experienceSystem.clear();
        powerUpManager.reset();

        // 3. Reset progression systems and spawner
        spawner.reset();
        upgradeManager.reset();
        progression.reset(1);

        // 4. Close any open overlays
        levelUpOverlay.close();
        gameOverOverlay.close();
        externalOverlayBlocking = false;

        // 5. Reset match timers and metrics
        matchElapsed = 0.0f;
        enemiesDefeated = 0;
        normalDespawnedCount = 0;
        bossRelocatedCount = 0;
        bossRelocateDeferredCount = 0;
        bridgePursuitLeashExemptCount = 0;
        bridgePursuitEligibleNormals.clear();
        bridgePursuitSelectedNormals.clear();
        overlayAutoTimer = 0.0f;
        lastPlayerPos.set(player.getPosition());
        lastPlayerMoveDir.set(1.0f, 0.0f);

        // 6. Reset active spell element mixture to base Fire
        activeMix.clear();
        activeMix.add(Element.FIRE);
        currentSpell = registry.resolve(activeMix);

        // 7. Reset shooting mode to default Manual
        shootingMode = ShootingMode.MANUAL;
        player.setShootingMode(ShootingMode.MANUAL);
        toggleKeyHeld = false;
        modeNotificationTimer = 0.0f;
        modeNotificationText = "";

        // 8. Update game state
        gameState = GameState.PLAYING;
    }

    // =========================================================================
    // Shooting Mode & Target Acquisition
    // =========================================================================

    public void toggleShootingMode() {
        if (!isPlaying()) {
            return;
        }
        if (shootingMode == ShootingMode.MANUAL) {
            shootingMode = ShootingMode.AUTO;
            player.setShootingMode(ShootingMode.AUTO);
            modeNotificationTimer = 1.8f;
            modeNotificationText = "AUTO-SHOT ACTIVATED [V]";
        } else {
            shootingMode = ShootingMode.MANUAL;
            player.setShootingMode(ShootingMode.MANUAL);
            modeNotificationTimer = 1.8f;
            modeNotificationText = "MANUAL SHOOTING ACTIVATED [V]";
        }
        audioListener.onShootingModeToggled();
    }

    public void setShootingMode(ShootingMode mode) {
        if (mode != null) {
            this.shootingMode = mode;
            this.player.setShootingMode(mode);
        }
    }

    public boolean isPreserveWorldDeltasOnRestart() {
        return preserveWorldDeltasOnRestart;
    }

    public void setPreserveWorldDeltasOnRestart(boolean preserve) {
        this.preserveWorldDeltasOnRestart = preserve;
    }

    public void showNotification(String text, float durationSeconds) {
        if (text != null && !text.isEmpty() && durationSeconds > 0.0f) {
            this.modeNotificationText = text;
            this.modeNotificationTimer = durationSeconds;
        }
    }

    public ShootingMode shootingMode() {
        return shootingMode;
    }

    public ShootingMode getShootingMode() {
        return shootingMode;
    }

    /**
     * Finds the nearest living enemy to the player.
     * Tie-breaks equidistant candidates deterministically by lowest entity ID.
     */
    public Enemy findTargetEnemy() {
        Enemy best = null;
        float bestDistSq = Float.MAX_VALUE;
        Vector2D playerPos = player.getPosition();

        for (Enemy enemy : enemies) {
            if (enemy == null || !enemy.isAlive()) {
                continue;
            }
            float dx = enemy.getPosition().x - playerPos.x;
            float dy = enemy.getPosition().y - playerPos.y;
            float dSq = dx * dx + dy * dy;

            if (dSq < bestDistSq - 1e-4f) {
                bestDistSq = dSq;
                best = enemy;
            } else if (Math.abs(dSq - bestDistSq) <= 1e-4f) {
                // Deterministic tie-breaking by lower entity ID
                if (best == null || enemy.getId() < best.getId()) {
                    best = enemy;
                }
            }
        }
        return best;
    }

    // =========================================================================
    // Spellcasting & Infusion
    // =========================================================================

    public void infuseElement(Element element) {
        if (!isPlaying() || element == null) {
            return;
        }
        activeMix.add(element);
        if (activeMix.size() > 2) {
            activeMix.remove(0);
        }
        currentSpell = registry.resolve(activeMix);
        boolean formedCombo = activeMix.size() >= 2
                && registry.combination(activeMix.get(0), activeMix.get(1)) != null;
        audioListener.onElementInfused(element, formedCombo);
    }

    public void castSpell(Vector2D targetPos) {
        if (currentSpell == null || !player.canCast() || !player.isAlive() || !isPlaying()) {
            return;
        }

        Vector2D playerPos = player.getPosition();
        Vector2D toMouse = (targetPos != null) ? targetPos.cpy().sub(playerPos) : new Vector2D(1, 0);
        Vector2D baseDir = (toMouse.len2() > 1e-4f) ? toMouse.nor() : player.getAimDirection();

        ProjectileProfile profile = currentSpell.getProfile();
        float cdMultiplier = (profile != null) ? profile.getCooldownMultiplier() : 1.0f;
        player.triggerCast(cdMultiplier * powerUpManager.getCastCooldownMultiplier());

        final float damageBoost = powerUpManager.isElementalBurstActive() ? 1.35f : 1.0f;
        final float profDmg = (profile != null) ? profile.getDamageMultiplier() : 1.0f;
        final float baseDamage = 35.0f * profDmg * player.getDamageMultiplier() * damageBoost;

        final float profSpd = (profile != null) ? profile.getSpeedMultiplier() : 1.0f;
        final float baseSpeed = BASE_PLAYER_PROJECTILE_SPEED * profSpd * player.getProjectileSpeedMultiplier();

        final float profRad = (profile != null) ? profile.getRadius() : 9.0f;
        final float baseRadius = profRad + (powerUpManager.isElementalBurstActive() ? 3.0f : 0.0f);

        final float profLife = (profile != null) ? profile.getLifetime() : 1.2f;
        final float baseLifetime = profLife * player.getProjectileLifetimeMultiplier();

        final int profPierce = (profile != null) ? profile.getPierce() : 0;
        final int pierce = Math.min(Projectile.MAX_ALLOWED_PIERCE,
                profPierce + player.getBonusPierce() + powerUpManager.getBonusPierce());

        final int profExtra = (profile != null) ? profile.getExtraProjectiles() : 0;
        final int extra = profExtra + (powerUpManager.isElementalBurstActive() ? 1 : 0);

        Color primaryCol = currentSpell.getPrimaryColor();
        Color secondaryCol = currentSpell.getSecondaryColor();

        if (extra == 0) {
            Vector2D spawnPos = playerPos.cpy().mulAdd(baseDir, player.getRadius() + 4.0f);
            combatSystem.addProjectile(new Projectile(
                    spawnPos, baseDir, baseSpeed, baseRadius, baseDamage, baseLifetime, pierce,
                    ProjectileFaction.PLAYER, primaryCol, secondaryCol, currentSpell
            ));
        } else {
            float spreadDeg = (profile != null) ? profile.getSpreadDegrees() : 15.0f;
            float totalSpread = MathUtils.degToRad(spreadDeg * (float) extra);
            float startAngle = baseDir.angleRad() - totalSpread * 0.5f;
            float step = (extra > 0) ? (totalSpread / (float) extra) : 0.0f;

            for (int i = 0; i <= extra; i++) {
                float angle = startAngle + step * (float) i;
                Vector2D dir = Vector2D.fromAngle(angle);
                Vector2D spawnPos = playerPos.cpy().mulAdd(dir, player.getRadius() + 4.0f);
                combatSystem.addProjectile(new Projectile(
                        spawnPos, dir, baseSpeed, baseRadius, baseDamage, baseLifetime, pierce,
                        ProjectileFaction.PLAYER, primaryCol, secondaryCol, currentSpell
                ));
            }
        }
        audioListener.onSpellCast(currentSpell);
    }

    public void applySelectedLevelUpUpgrade() {
        UpgradeInfo selected = levelUpOverlay.selectedUpgrade();
        if (selected != null) {
            upgradeManager.applyUpgrade(selected.type, player);
            progression.consumeLevelUp();
            levelUpOverlay.close();
            audioListener.onUpgradeSelected();

            if (progression.hasPendingLevelUp()) {
                List<UpgradeInfo> nextChoices = upgradeManager.getAvailableUpgrades(3, rng);
                if (!nextChoices.isEmpty()) {
                    levelUpOverlay.open(nextChoices);
                    gameState = GameState.LEVEL_UP;
                    audioListener.onLevelUp(progression.getLevel());
                } else {
                    progression.consumeLevelUp();
                    gameState = GameState.PLAYING;
                }
            } else {
                gameState = GameState.PLAYING;
            }
        }
    }

    public void triggerGameOver() {
        if (gameOverOverlay.isOpen()) {
            return; // Idempotent guard
        }

        if (player.isAlive()) {
            player.destroy();
        }
        levelUpOverlay.close();
        gameOverOverlay.open(matchElapsed, enemiesDefeated, progression.getLevel());
        gameState = GameState.GAME_OVER;
        audioListener.onGameOver();
    }

    // =========================================================================
    // Simulation Update Tick
    // =========================================================================

    public void update(float dt, Vector2D worldMousePos, Vector2D uiMousePos, boolean autoplay) {
        Vector2D safeWorldMouse = (worldMousePos != null) ? worldMousePos : player.getPosition();
        Vector2D safeUiMouse = (uiMousePos != null) ? uiMousePos : safeWorldMouse;

        // 0. If Title Screen is active, simulation remains completely frozen
        if (gameState == GameState.START) {
            return;
        }

        // 1. If Game Over is active, gameplay simulation remains completely frozen
        if (gameOverOverlay.isOpen()) {
            gameOverOverlay.handleMouseMove(safeUiMouse);
            gameOverOverlay.update(dt);
            gameState = GameState.GAME_OVER;
            return;
        }

        // 2. Check if player has died
        if (!player.isAlive() || player.getHealth() <= 0.0f) {
            triggerGameOver();
            return;
        }

        // 3. If Level-Up modal is open, gameplay simulation remains frozen
        if (levelUpOverlay.isOpen()) {
            levelUpOverlay.handleMouseMove(safeUiMouse);
            levelUpOverlay.update(dt);
            gameState = GameState.LEVEL_UP;

            if (autoplay && !levelUpOverlay.getOptions().isEmpty()) {
                if (levelUpOverlay.getSelectedIndex() < 0) {
                    levelUpOverlay.selectCard(0);
                }
                overlayAutoTimer += dt;
                if (overlayAutoTimer >= 0.8f && levelUpOverlay.tryConfirm()) {
                    overlayAutoTimer = 0.0f;
                    applySelectedLevelUpUpgrade();
                }
            }
            return;
        }

        // 3b. If session is manually paused or blocked by an external modal (Codex/Settings), simulation remains frozen
        if (gameState == GameState.PAUSED || externalOverlayBlocking) {
            return;
        }

        // 4. Normal gameplay simulation tick
        gameState = GameState.PLAYING;
        matchElapsed += dt;

        if (modeNotificationTimer > 0.0f) {
            modeNotificationTimer = Math.max(0.0f, modeNotificationTimer - dt);
        }

        // 1. Centralized atomic origin check and chunk streaming
        if (originManager != null && infiniteWorld != null) {
            originManager.checkAndRebase(player.getPosition());
            infiniteWorld.getChunkManager().updateStreaming(player.getPosition(), camera);
        }

        // Player update, sliding collision resolution, and boundary clamping
        player.handleInput(dt, worldGrid);
        player.update(dt);
        if (arenaBounds != null) {
            constrainEntityToBounds(player);
        }
        float moveDx = player.getX() - lastPlayerPos.x;
        float moveDy = player.getY() - lastPlayerPos.y;
        if (moveDx * moveDx + moveDy * moveDy > 1e-4f) {
            lastPlayerMoveDir.set(moveDx, moveDy).nor();
        }
        lastPlayerPos.set(player.getPosition());

        // Camera smoothly follows player
        camera.update(player.getPosition().x, player.getPosition().y, dt);

        // Shooting execution based on active shooting mode
        if (autoplay) {
            Enemy target = findTargetEnemy();
            if (target != null) {
                player.setAimTarget(target.getPosition());
                if (player.canCast()) {
                    castSpell(target.getPosition());
                }
            } else {
                player.setAimTarget(safeWorldMouse);
            }
        } else if (shootingMode == ShootingMode.AUTO) {
            player.setAimTarget(safeWorldMouse);
            if (player.canCast()) {
                castSpell(safeWorldMouse);
            }
        } else {
            player.setAimTarget(safeWorldMouse);
        }

        // Enforce InfiniteWorld enemy leash/relocation before spawning so freed cap slots can replenish
        enforceInfiniteWorldEnemyLeash(dt);

        // Update enemy spawner and notify on newly spawned BossEnemy
        int prevEnemyCount = enemies.size();
        spawner.update(dt, player.getPosition(), enemies);
        for (int i = prevEnemyCount; i < enemies.size(); i++) {
            Enemy added = enemies.get(i);
            if (added != null && added.isBoss()) {
                audioListener.onBossSpawned();
            }
        }

        // Update enemies: AI steering & boundaries
        for (Enemy enemy : enemies) {
            if (!enemy.isAlive() || enemy.isAwaitingRelocation()) {
                continue;
            }
            enemy.updateAIWithGrid(dt, player.getPosition(), worldGrid, pathfinder);
            enemy.update(dt);
            if (arenaBounds != null) {
                constrainEntityToBounds(enemy);
            }
        }

        // Crowd separation pass (Phase 2)
        if (separationSystem != null) {
            separationSystem.separateWithGrid(enemies, worldGrid, arenaBounds, dt);
        }

        // Contact damage, ranged attacks, and boss volleys
        for (Enemy enemy : enemies) {
            if (!enemy.isAlive() || enemy.isAwaitingRelocation()) {
                continue;
            }

            if (player.isAlive() && enemy.canAttack()) {
                float distSq = enemy.getPosition().cpy().sub(player.getPosition()).len2();
                float hitDist = enemy.getRadius() + player.getRadius();
                if (distSq <= hitDist * hitDist) {
                    player.takeDamage(enemy.getContactDamage());
                    enemy.resetAttackCooldown();
                    audioListener.onPlayerDamaged(enemy.getContactDamage());
                }
            }

            if (enemy instanceof RangedEnemy ranged) {
                if (ranged.canShoot() && player.isAlive()) {
                    Projectile enemyProj = ranged.shoot(player.getPosition());
                    if (enemyProj != null) {
                        combatSystem.addProjectile(enemyProj);
                        audioListener.onEnemyRangedCast();
                    }
                }
            }

            if (enemy instanceof BossEnemy boss) {
                if (boss.canFireVolley() && player.isAlive()) {
                    List<Projectile> bossProj = boss.fireVolley(player.getPosition());
                    if (bossProj != null) {
                        for (Projectile p : bossProj) {
                            combatSystem.addProjectile(p);
                        }
                        if (!bossProj.isEmpty()) {
                            audioListener.onBossVolley();
                        }
                    }
                }
            }
        }

        // Update combat system
        combatSystem.update(dt, player, enemies);

        // Process defeated enemies: idempotent reward claiming, drop experience gems, increment metrics
        for (Enemy enemy : enemies) {
            if (!enemy.isAlive()) {
                if (!enemy.isRewardClaimed()) {
                    int reward = enemy.claimReward();
                    experienceSystem.spawnPickup(enemy.getPosition(), reward);
                    enemiesDefeated++;
                    audioListener.onEnemyDefeated(enemy.isBoss());
                }
            }
        }
        enemies.removeIf(e -> !e.isAlive());

        // Update experience pickups
        experienceSystem.update(dt, player, progression);

        // Update power-up pickups & active temporary ability (unpaused)
        powerUpManager.update(dt, player, false);

        // Check player death from combat
        if (!player.isAlive() || player.getHealth() <= 0.0f) {
            triggerGameOver();
            return;
        }

        // Check if level up occurred
        if (progression.hasPendingLevelUp()) {
            List<UpgradeInfo> choices = upgradeManager.getAvailableUpgrades(3, rng);
            if (!choices.isEmpty()) {
                levelUpOverlay.open(choices);
                gameState = GameState.LEVEL_UP;
                audioListener.onLevelUp(progression.getLevel());
            } else {
                progression.consumeLevelUp();
            }
        }
    }

    public void update(float dt, Vector2D worldMousePos, Vector2D uiMousePos) {
        update(dt, worldMousePos, uiMousePos, false);
    }

    public void update(float dt, Vector2D worldMousePos) {
        update(dt, worldMousePos, worldMousePos, false);
    }

    public void update(float dt) {
        update(dt, player.getPosition(), player.getPosition(), false);
    }

    @Override
    public void onOriginShift(long deltaX, long deltaY) {
        lastPlayerPos.sub((float) deltaX, (float) deltaY);
        for (int i = 0; i < enemies.size(); i++) {
            Enemy enemy = enemies.get(i);
            if (enemy != null && enemy.isAlive()) {
                enemy.applyOriginDelta((float) deltaX, (float) deltaY);
            }
        }
    }

    private void constrainEntityToBounds(com.spellstorm.entities.Entity e) {
        if (e == null || arenaBounds == null) return;
        Vector2D pos = e.getPosition();
        float r = e.getRadius();
        float minX = arenaBounds.x + r;
        float maxX = arenaBounds.x + arenaBounds.width - r;
        float minY = arenaBounds.y + r;
        float maxY = arenaBounds.y + arenaBounds.height - r;
        pos.x = MathUtils.clamp(pos.x, minX, maxX);
        pos.y = MathUtils.clamp(pos.y, minY, maxY);
    }

    // =========================================================================
    // State Queries & Accessors
    // =========================================================================

    public boolean isPlaying() {
        return gameState == GameState.PLAYING
                && !isGameOver()
                && !isLevelUpOpen()
                && !externalOverlayBlocking;
    }

    public boolean isStartScreen() {
        return gameState == GameState.START;
    }

    public boolean isGameOver() {
        return gameOverOverlay.isOpen();
    }

    public boolean isLevelUpOpen() {
        return levelUpOverlay.isOpen();
    }

    public boolean isPaused() {
        return gameState == GameState.PAUSED;
    }

    public void setPaused(boolean paused) {
        if (paused && gameState == GameState.PLAYING && !isGameOver() && !isLevelUpOpen()) {
            gameState = GameState.PAUSED;
        } else if (!paused && isPaused()) {
            gameState = GameState.PLAYING;
        }
    }

    public GameState getGameState() {
        return gameState;
    }

    public long getSeed() {
        return seed;
    }

    public SpellRegistry getRegistry() {
        return registry;
    }

    public boolean isDebugMode() {
        return debugMode;
    }

    public void setDebugMode(boolean debugMode) {
        this.debugMode = debugMode;
    }

    public boolean isExternalOverlayBlocking() {
        return externalOverlayBlocking;
    }

    public void setExternalOverlayBlocking(boolean externalOverlayBlocking) {
        this.externalOverlayBlocking = externalOverlayBlocking;
    }

    public void setAudioEventListener(AudioEventListener listener) {
        this.audioListener = (listener != null) ? listener : AudioEventListener.NO_OP;
        this.combatSystem.setAudioEventListener(this.audioListener);
        this.experienceSystem.setAudioEventListener(this.audioListener);
        this.powerUpManager.setAudioEventListener(this.audioListener);
    }

    public AudioEventListener getAudioEventListener() {
        return audioListener;
    }

    public EnemySeparationSystem getSeparationSystem() {
        return separationSystem;
    }

    public com.spellstorm.navigation.AStarPathfinder getPathfinder() {
        return pathfinder;
    }

    public Player getPlayer() { return player; }
    public Player player() { return player; }

    public GameCamera getCamera() { return camera; }
    public GameCamera camera() { return camera; }

    public TileMap getTileMap() { return tileMap; }
    public Rectangle getArenaBounds() { return arenaBounds != null ? new Rectangle(arenaBounds) : null; }
    public WorldGrid getWorldGrid() { return worldGrid; }
    public InfiniteWorld getInfiniteWorld() { return infiniteWorld; }
    public FloatingOriginManager getOriginManager() { return originManager; }
    public WorldMode getWorldMode() { return worldMode; }
    public boolean isInfiniteMode() { return worldMode == WorldMode.INFINITE_WORLD; }

    public List<Enemy> getEnemies() { return Collections.unmodifiableList(enemies); }
    public List<Enemy> enemies() { return Collections.unmodifiableList(enemies); }

    public void addEnemy(Enemy enemy) {
        if (enemy != null) {
            enemy.setActiveWorldGrid(worldGrid);
            enemies.add(enemy);
        }
    }

    public CombatSystem getCombatSystem() { return combatSystem; }
    public CombatSystem combatSystem() { return combatSystem; }

    public ExperienceSystem getExperienceSystem() { return experienceSystem; }
    public ExperienceSystem experienceSystem() { return experienceSystem; }

    public PlayerProgression getProgression() { return progression; }
    public PlayerProgression progression() { return progression; }

    public UpgradeManager getUpgradeManager() { return upgradeManager; }
    public UpgradeManager upgradeManager() { return upgradeManager; }

    public PowerUpManager getPowerUpManager() { return powerUpManager; }
    public PowerUpManager powerUpManager() { return powerUpManager; }

    public EnemySpawner getSpawner() { return spawner; }
    public EnemySpawner spawner() { return spawner; }

    public LevelUpOverlay getLevelUpOverlay() { return levelUpOverlay; }
    public LevelUpOverlay levelUpOverlay() { return levelUpOverlay; }

    public GameOverOverlay getGameOverOverlay() { return gameOverOverlay; }
    public GameOverOverlay gameOverOverlay() { return gameOverOverlay; }

    public float getMatchElapsed() { return matchElapsed; }
    public float matchElapsed() { return matchElapsed; }

    public int getEnemiesDefeated() { return enemiesDefeated; }
    public int enemiesDefeated() { return enemiesDefeated; }

    public SpellDefinition getCurrentSpell() { return currentSpell; }
    public SpellDefinition currentSpell() { return currentSpell; }

    public List<Element> getActiveMix() { return Collections.unmodifiableList(activeMix); }
    public List<Element> activeMix() { return Collections.unmodifiableList(activeMix); }

    /**
     * Enforces distance leashing in INFINITE_WORLD only:
     * - Far off-screen normal enemies beyond max(1800px, effectiveMaxSpawn + 384px) for >= 1.0s
     *   despawn silently without reward or XP drops, freeing spawner cap slots.
     * - Far off-screen Boss instances relocate off-screen ahead with full HP/ID/cooldown preservation,
     *   or suspend AI/combat (awaitingRelocation) with 1.5s retry until a valid land tile opens.
     */
    private boolean isEligibleForBridgePursuitLeashException(Enemy enemy, Vector2D playerPos,
                                                             float distPx, float leashRadius) {
        if (enemy == null || !enemy.hasActiveBridgePursuit() || enemy.getBridgePursuitStage() <= 0) {
            return false;
        }
        float estRoutePx = enemy.getBridgePursuitEstimatedTotalRoutePx();
        if (estRoutePx <= 0.0f) {
            return false;
        }
        float allowedCorridorDist = Math.min(
                BRIDGE_PURSUIT_HARD_CAP_DISTANCE_PX,
                Math.min(leashRadius + BRIDGE_PURSUIT_MAX_CORRIDOR_EXTRA_PX,
                        Math.max(leashRadius, estRoutePx * 0.75f + 640.0f)));
        if (distPx > allowedCorridorDist) {
            return false;
        }
        if (enemy.getBridgePursuitNoProgressSeconds() > BRIDGE_PURSUIT_MAX_NO_PROGRESS_SECONDS) {
            return false;
        }
        if (enemy.getBridgePursuitTargetDriftPx(playerPos) > BRIDGE_PURSUIT_MAX_TARGET_DRIFT_PX) {
            return false;
        }
        float ttl = Math.max(
                BRIDGE_PURSUIT_MIN_TTL_SECONDS,
                Math.min(BRIDGE_PURSUIT_MAX_TTL_SECONDS,
                        (estRoutePx / Math.max(40.0f, enemy.getCurrentMoveSpeed())) * 1.85f + 10.0f));
        return enemy.getBridgePursuitElapsedSeconds() <= ttl;
    }

    private void enforceInfiniteWorldEnemyLeash(float dt) {
        if (worldMode != WorldMode.INFINITE_WORLD || infiniteWorld == null || dt <= 0.0f) {
            return;
        }
        float leashRadius = getEffectiveLeashRadius();
        float leashRadiusSq = leashRadius * leashRadius;
        Vector2D pPos = player.getPosition();
        bridgePursuitEligibleNormals.clear();
        bridgePursuitSelectedNormals.clear();

        // Pre-select up to BRIDGE_PURSUIT_MAX_EXEMPT_NORMAL_ENEMIES normal pursuers by progress priority
        // (stage 3 > stage 2 > stage 1, closer to player, then older committed pursuer) so newer far
        // bank spawns never evict mid-crossing veterans via LIFO iteration order.
        for (int i = 0; i < enemies.size(); i++) {
            Enemy enemy = enemies.get(i);
            if (enemy == null || !enemy.isAlive() || enemy.isBoss()) {
                continue;
            }
            boolean outsideCameraWithMargin = !camera.isVisible(
                    enemy.getPosition(), enemy.getRadius() + FAR_ENEMY_CAMERA_MARGIN_PX);
            if (!outsideCameraWithMargin) {
                continue;
            }
            float dx = enemy.getX() - pPos.x;
            float dy = enemy.getY() - pPos.y;
            float distSq = dx * dx + dy * dy;
            if (distSq <= leashRadiusSq) {
                continue;
            }
            float distPx = (float) Math.sqrt(distSq);
            if (isEligibleForBridgePursuitLeashException(enemy, pPos, distPx, leashRadius)) {
                bridgePursuitEligibleNormals.add(enemy);
            }
        }
        if (bridgePursuitEligibleNormals.size() > BRIDGE_PURSUIT_MAX_EXEMPT_NORMAL_ENEMIES) {
            bridgePursuitEligibleNormals.sort((a, b) -> {
                int stageCmp = Integer.compare(b.getBridgePursuitStage(), a.getBridgePursuitStage());
                if (stageCmp != 0) {
                    return stageCmp;
                }
                int distCmp = Float.compare(a.getPosition().dist2(pPos), b.getPosition().dist2(pPos));
                if (distCmp != 0) {
                    return distCmp;
                }
                return Float.compare(b.getBridgePursuitElapsedSeconds(), a.getBridgePursuitElapsedSeconds());
            });
        }
        int selectLimit = Math.min(BRIDGE_PURSUIT_MAX_EXEMPT_NORMAL_ENEMIES, bridgePursuitEligibleNormals.size());
        for (int i = 0; i < selectLimit; i++) {
            bridgePursuitSelectedNormals.put(bridgePursuitEligibleNormals.get(i), Boolean.TRUE);
        }

        int exemptTotal = 0;
        for (int i = enemies.size() - 1; i >= 0; i--) {
            Enemy enemy = enemies.get(i);
            if (enemy == null || !enemy.isAlive()) {
                continue;
            }
            boolean outsideCameraWithMargin = !camera.isVisible(
                    enemy.getPosition(), enemy.getRadius() + FAR_ENEMY_CAMERA_MARGIN_PX);
            float dx = enemy.getX() - pPos.x;
            float dy = enemy.getY() - pPos.y;
            float distSq = dx * dx + dy * dy;
            boolean beyondLeash = distSq > leashRadiusSq;

            if (enemy.isBoss()) {
                if (!outsideCameraWithMargin || !beyondLeash) {
                    enemy.resetFarOffscreenTimer();
                    enemy.setRelocateRetryTimer(0.0f);
                    enemy.setAwaitingRelocation(false);
                    continue;
                }
                float distPx = (float) Math.sqrt(distSq);
                if (isEligibleForBridgePursuitLeashException(enemy, pPos, distPx, leashRadius)) {
                    exemptTotal++;
                    enemy.resetFarOffscreenTimer();
                    enemy.setRelocateRetryTimer(0.0f);
                    enemy.setAwaitingRelocation(false);
                    continue;
                }
                if (enemy.hasActiveBridgePursuit()) {
                    enemy.revokeBridgePursuitWithCooldown();
                }
                if (!enemy.isAwaitingRelocation()) {
                    enemy.incrementFarOffscreenTimer(dt);
                    if (enemy.getFarOffscreenTimer() >= FAR_ENEMY_GRACE_SECONDS) {
                        if (!tryRelocateBoss(enemy)) {
                            enemy.setAwaitingRelocation(true);
                            enemy.setVelocity(0.0f, 0.0f);
                            enemy.setRelocateRetryTimer(BOSS_RELOCATE_RETRY_SECONDS);
                            bossRelocateDeferredCount++;
                        }
                    }
                } else {
                    enemy.setVelocity(0.0f, 0.0f);
                    enemy.decrementRelocateRetryTimer(dt);
                    if (enemy.getRelocateRetryTimer() <= 0.0f) {
                        if (!tryRelocateBoss(enemy)) {
                            enemy.setRelocateRetryTimer(BOSS_RELOCATE_RETRY_SECONDS);
                            bossRelocateDeferredCount++;
                        }
                    }
                }
            } else {
                if (outsideCameraWithMargin && beyondLeash) {
                    if (bridgePursuitSelectedNormals.containsKey(enemy)) {
                        exemptTotal++;
                        enemy.resetFarOffscreenTimer();
                        continue;
                    }
                    if (enemy.hasActiveBridgePursuit()) {
                        enemy.revokeBridgePursuitWithCooldown();
                    }
                    enemy.incrementFarOffscreenTimer(dt);
                    if (enemy.getFarOffscreenTimer() >= FAR_ENEMY_GRACE_SECONDS) {
                        enemies.remove(i);
                        normalDespawnedCount++;
                    }
                } else {
                    enemy.resetFarOffscreenTimer();
                }
            }
        }
        bridgePursuitEligibleNormals.clear();
        bridgePursuitSelectedNormals.clear();
        this.bridgePursuitLeashExemptCount = exemptTotal;
    }

    private boolean tryRelocateBoss(Enemy boss) {
        Vector2D pPos = player.getPosition();
        Vector2D vel = player.getVelocity();
        Vector2D preferredDir;
        if (vel != null && vel.len2() > 1e-4f) {
            preferredDir = vel.cpy().nor();
        } else if (lastPlayerMoveDir.len2() > 1e-4f) {
            preferredDir = lastPlayerMoveDir.cpy().nor();
        } else {
            Vector2D delta = Vector2D.sub(pPos, boss.getPosition());
            preferredDir = (delta.len2() > 1e-4f) ? delta.nor() : new Vector2D(1.0f, 0.0f);
        }
        Vector2D target = spawner.generateSpawnPosition(pPos, 350.0f, boss.getRadius(), preferredDir);
        if (target == null) {
            return false;
        }
        boss.relocateTo(target);
        bossRelocatedCount++;
        return true;
    }

    public float getEffectiveLeashRadius() {
        return spawner.computeInfiniteLeashRadius(player.getPosition());
    }

    public int getActiveGenerationVersion() {
        return (infiniteWorld != null && infiniteWorld.getChunkManager() != null)
                ? infiniteWorld.getChunkManager().getActiveGenerationVersion()
                : com.spellstorm.world.TerrainGenerator.LEGACY_GENERATION_VERSION_1;
    }

    public int getBridgePursuitLeashExemptCount() {
        return bridgePursuitLeashExemptCount;
    }

    public int getNormalDespawnedCount() {
        return normalDespawnedCount;
    }

    public int getBossRelocatedCount() {
        return bossRelocatedCount;
    }

    public int getBossRelocateDeferredCount() {
        return bossRelocateDeferredCount;
    }

    public float getModeNotificationTimer() { return modeNotificationTimer; }
    public String getModeNotificationText() { return modeNotificationText; }
}
