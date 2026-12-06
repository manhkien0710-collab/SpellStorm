package com.spellstorm.systems;

import com.badlogic.gdx.math.Rectangle;
import com.spellstorm.camera.GameCamera;
import com.spellstorm.entities.BossEnemy;
import com.spellstorm.entities.Enemy;
import com.spellstorm.entities.EnemyType;
import com.spellstorm.entities.MeleeEnemy;
import com.spellstorm.entities.RangedEnemy;
import com.spellstorm.entities.TankEnemy;
import com.spellstorm.math.MathUtils;
import com.spellstorm.math.Vector2D;
import com.spellstorm.world.TileMap;
import com.spellstorm.world.TileMapAdapter;
import com.spellstorm.world.WorldGrid;

import java.util.List;
import java.util.Random;

/**
 * Manages procedural enemy spawning in the arena over match progression.
 * Features:
 * - Deterministic pseudo-random placement.
 * - Dynamic difficulty scaling across match progression (0 to 120s or up to 15 min).
 * - Spawn interval tightening (2.2s -> 0.55s).
 * - Dynamic active enemy caps (20 -> 36).
 * - Camera-aware spawn ring placement outside player view with a safety margin (default 450-800px).
 * - Multi-phase traversability collision validation with TileMap (avoiding water and solid obstacles).
 */
public class EnemySpawner {

    public static final float DEFAULT_BASE_INTERVAL = 2.2f;
    public static final float DEFAULT_MIN_INTERVAL = 0.55f;
    public static final int DEFAULT_BASE_MAX_ENEMIES = 20;
    public static final int DEFAULT_MAX_ENEMIES_CAP = 36;
    public static final float DEFAULT_SCALING_DURATION = 120.0f; // 2 min (supports 900.0f / 15 min)
    public static final float CAMERA_OFFSCREEN_PADDING_PX = 24.0f;
    public static final float BOSS_FAILED_SPAWN_RETRY_SECONDS = 3.0f;
    public static final float INFINITE_LEASH_MIN_PX = 1800.0f;
    public static final float INFINITE_LEASH_BUFFER_PX = 384.0f;
    public static final float INFINITE_SPAWN_LEASH_MARGIN_PX = 128.0f;

    private final TileMap tileMap;
    private final WorldGrid worldGrid;
    private final Random rng;
    private BalanceConfig balanceConfig;
    private GameCamera camera;
    private Rectangle bounds;

    private float elapsedTime = 0.0f;
    private float spawnTimer = 1.5f; // Initial grace period before first spawn
    private float bossSpawnTimer = 60.0f; // Boss milestone encounter hook
    private boolean initialWaveSpawned = false;
    private float scalingDuration = DEFAULT_SCALING_DURATION;

    private float baseInterval = DEFAULT_BASE_INTERVAL;
    private float minInterval = DEFAULT_MIN_INTERVAL;
    private float currentInterval = DEFAULT_BASE_INTERVAL;

    private int baseMaxEnemies = DEFAULT_BASE_MAX_ENEMIES;
    private int maxEnemiesCap = DEFAULT_MAX_ENEMIES_CAP;
    private int maxEnemies = DEFAULT_BASE_MAX_ENEMIES;
    private float lastMaxSpawnFromPlayer = 0.0f;

    // =========================================================================
    // Constructors
    // =========================================================================

    public EnemySpawner(TileMap tileMap, Random rng, BalanceConfig balanceConfig) {
        this(tileMap, rng);
        setBalanceConfig(balanceConfig);
    }

    public EnemySpawner(TileMap tileMap, Random rng) {
        this.tileMap = tileMap;
        this.worldGrid = tileMap != null ? new TileMapAdapter(tileMap) : null;
        this.rng = rng != null ? rng : new Random();
        this.bounds = tileMap != null ? tileMap.getWorldBounds() : new Rectangle(0, 0, 4096, 4096);
    }

    public EnemySpawner(TileMap tileMap) {
        this(tileMap, new Random());
    }

    public EnemySpawner() {
        this(null, new Random());
    }

    private EnemySpawner(WorldGrid worldGrid, Random rng, BalanceConfig balanceConfig, boolean isGridFactory) {
        this.worldGrid = worldGrid;
        this.tileMap = (worldGrid instanceof TileMapAdapter)
                ? ((TileMapAdapter) worldGrid).getTileMap()
                : null;
        this.rng = rng != null ? rng : new Random();
        if (worldGrid != null) {
            this.bounds = (worldGrid.isBounded() && worldGrid.getWorldBounds() != null)
                    ? new Rectangle(worldGrid.getWorldBounds())
                    : null;
        } else {
            this.bounds = new Rectangle(0, 0, 4096, 4096);
        }
        if (balanceConfig != null) {
            setBalanceConfig(balanceConfig);
        }
    }

    public static EnemySpawner forWorldGrid(WorldGrid worldGrid, Random rng) {
        return new EnemySpawner(worldGrid, rng, null, true);
    }

    public static EnemySpawner forWorldGrid(WorldGrid worldGrid, Random rng, BalanceConfig balanceConfig) {
        return new EnemySpawner(worldGrid, rng, balanceConfig, true);
    }

    public WorldGrid getWorldGrid() {
        return worldGrid;
    }

    // =========================================================================
    // Configuration & Telemetry
    // =========================================================================

    public void setBalanceConfig(BalanceConfig config) {
        this.balanceConfig = config;
        if (config != null) {
            this.baseInterval = config.getBaseSpawnInterval();
            this.minInterval = config.getMinSpawnInterval();
            this.baseMaxEnemies = config.getBaseMaxEnemies();
            this.maxEnemiesCap = config.getMaxEnemiesCap();
            this.scalingDuration = config.getRampDurationSeconds();
            if (this.elapsedTime == 0.0f) {
                this.spawnTimer = config.getInitialSpawnDelay();
                this.currentInterval = config.computeSpawnInterval(0.0f);
                this.maxEnemies = config.computeMaxEnemies(0.0f);
                this.initialWaveSpawned = false;
            } else {
                this.currentInterval = config.computeSpawnInterval(this.elapsedTime);
                this.maxEnemies = config.computeMaxEnemies(this.elapsedTime);
            }
        } else {
            this.baseInterval = DEFAULT_BASE_INTERVAL;
            this.minInterval = DEFAULT_MIN_INTERVAL;
            this.baseMaxEnemies = DEFAULT_BASE_MAX_ENEMIES;
            this.maxEnemiesCap = DEFAULT_MAX_ENEMIES_CAP;
            this.scalingDuration = DEFAULT_SCALING_DURATION;
            if (this.elapsedTime == 0.0f) {
                this.spawnTimer = 1.5f;
                this.currentInterval = this.baseInterval;
                this.maxEnemies = this.baseMaxEnemies;
                this.initialWaveSpawned = false;
            }
        }
    }

    public BalanceConfig getBalanceConfig() {
        return balanceConfig;
    }

    public void setCamera(GameCamera camera) {
        this.camera = camera;
    }

    public GameCamera getCamera() {
        return camera;
    }

    public void setBounds(Rectangle bounds) {
        if (bounds != null) {
            this.bounds = new Rectangle(bounds);
        }
    }

    public Rectangle getBounds() {
        return bounds != null ? new Rectangle(bounds) : new Rectangle(0, 0, 4096, 4096);
    }

    public void setMaxEnemies(int maxEnemies) {
        this.baseMaxEnemies = maxEnemies;
        this.maxEnemiesCap = maxEnemies;
        this.maxEnemies = maxEnemies;
    }

    public void setDynamicEnemyCap(int baseCap, int maxCap) {
        this.baseMaxEnemies = baseCap;
        this.maxEnemiesCap = Math.max(baseCap, maxCap);
        this.maxEnemies = baseCap;
    }

    public void setMaxEnemiesCap(int cap) {
        this.maxEnemiesCap = cap;
        if (this.maxEnemies > this.maxEnemiesCap) {
            this.maxEnemies = this.maxEnemiesCap;
        }
    }

    public int getMaxEnemies() {
        return maxEnemies;
    }

    public int maxEnemies() {
        return maxEnemies;
    }

    public int getBaseMaxEnemies() {
        return baseMaxEnemies;
    }

    public int baseMaxEnemies() {
        return baseMaxEnemies;
    }

    public int getMaxEnemiesCap() {
        return maxEnemiesCap;
    }

    public int maxEnemiesCap() {
        return maxEnemiesCap;
    }

    public void setBaseInterval(float interval) {
        this.baseInterval = Math.max(0.1f, interval);
    }

    public float getBaseInterval() {
        return baseInterval;
    }

    public float baseInterval() {
        return baseInterval;
    }

    public float getMinInterval() {
        return minInterval;
    }

    public float minInterval() {
        return minInterval;
    }

    public float getCurrentInterval() {
        return currentInterval;
    }

    public float getSpawnInterval() {
        return currentInterval;
    }

    public float currentInterval() {
        return currentInterval;
    }

    public float getElapsedTime() {
        return elapsedTime;
    }

    public float elapsedTime() {
        return elapsedTime;
    }

    public float getSpawnTimer() {
        return spawnTimer;
    }

    public float spawnTimer() {
        return spawnTimer;
    }

    public float getBossSpawnTimer() {
        return bossSpawnTimer;
    }

    public float bossSpawnTimer() {
        return bossSpawnTimer;
    }

    public void setBossSpawnTimer(float timer) {
        this.bossSpawnTimer = timer;
    }

    public float getScalingDuration() {
        return scalingDuration;
    }

    public void setScalingDuration(float duration) {
        this.scalingDuration = Math.max(1.0f, duration);
    }

    // =========================================================================
    // Spawn Ring Positioning with Camera Safety Margin
    // =========================================================================

    /**
     * Calculates the minimum spawn distance outside the camera frustum with a safety margin (50px).
     */
    public float computeMinSpawnDistance(float fallbackMinDistance) {
        if (camera != null) {
            Rectangle vis = camera.getVisibleBounds();
            float halfW = vis.width * 0.5f;
            float halfH = vis.height * 0.5f;
            float halfDiag = (float) Math.hypot(halfW, halfH);
            return Math.max(fallbackMinDistance, halfDiag + 50.0f);
        }
        return Math.max(fallbackMinDistance, 450.0f);
    }

    /**
     * Checks whether a spawn position (x, y) for an entity of radius is legally traversable
     * (free of water, solid obstacles, and within bounds if bounded).
     */
    public boolean isLocationValid(float x, float y, float radius) {
        if (worldGrid != null) {
            return worldGrid.isTraversable(x, y, radius);
        }
        return bounds != null && bounds.contains(x, y);
    }

    public float getLastMaxSpawnFromPlayer() {
        return lastMaxSpawnFromPlayer;
    }

    /**
     * Estimates the effective outer spawn radius from playerPos for current camera/config state,
     * used by InfiniteWorld enemy leashing so fresh off-screen spawns are never immediately culled.
     * Recomputes dynamically from current zoom and camera offset without latching a high-water mark.
     */
    public float computeEffectiveMaxSpawnFromPlayer(Vector2D playerPos) {
        float cfgMax = (balanceConfig != null) ? balanceConfig.getMaxSpawnDistance() : 800.0f;
        if (camera == null) {
            return cfgMax;
        }
        Rectangle vis = camera.getVisibleBounds();
        float maxPad = BossEnemy.BOSS_RADIUS + CAMERA_OFFSCREEN_PADDING_PX;
        float halfDiagOut = (float) Math.hypot(vis.width * 0.5f + maxPad, vis.height * 0.5f + maxPad);
        float camOffset = (playerPos != null) ? camera.getCenter().dist(playerPos) : 0.0f;
        float cfgSpan = (balanceConfig != null)
                ? Math.max(0.0f, balanceConfig.getMaxSpawnDistance() - balanceConfig.getMinSpawnDistance())
                : 350.0f;
        float ringSpan = Math.max(140.0f, cfgSpan);
        return Math.max(cfgMax, camOffset + halfDiagOut + ringSpan);
    }

    /**
     * Computes the settled outer spawn radius assuming zero camera lag (camOffset == 0).
     */
    public float computeSettledMaxSpawnFromPlayer() {
        return computeEffectiveMaxSpawnFromPlayer(null);
    }

    /**
     * Single source of truth for the dynamic InfiniteWorld enemy leash radius.
     */
    public float computeInfiniteLeashRadius(Vector2D playerPos) {
        return Math.max(INFINITE_LEASH_MIN_PX,
                computeEffectiveMaxSpawnFromPlayer(playerPos) + INFINITE_LEASH_BUFFER_PX);
    }

    /**
     * Settled leash radius once camera lag finishes converging on a stationary player.
     */
    public float computeSettledInfiniteLeashRadius() {
        return Math.max(INFINITE_LEASH_MIN_PX,
                computeSettledMaxSpawnFromPlayer() + INFINITE_LEASH_BUFFER_PX);
    }

    /**
     * Maximum distance from playerPos allowed for any accepted unbounded spawn or Boss relocation.
     * Enforces an interior margin below settled leash so freshly placed enemies never die to leash
     * when the player stands still and camera lag settles.
     */
    public float computeMaxAcceptedUnboundedSpawnDistance() {
        return Math.max(0.0f, computeSettledInfiniteLeashRadius() - INFINITE_SPAWN_LEASH_MARGIN_PX);
    }

    private boolean isSpawnCandidateValid(float x, float y, Vector2D playerPos, float minPlayerDistSq,
                                          float maxPlayerDistSq, float entityRadius, boolean boundedWorld,
                                          float minX, float maxX, float minY, float maxY) {
        if (boundedWorld && (x < minX || x > maxX || y < minY || y > maxY)) {
            return false;
        }
        float dx = x - playerPos.x;
        float dy = y - playerPos.y;
        float distSq = dx * dx + dy * dy;
        if (distSq < minPlayerDistSq || distSq > maxPlayerDistSq) {
            return false;
        }
        if (camera != null && camera.isVisible(x, y, entityRadius + CAMERA_OFFSCREEN_PADDING_PX)) {
            return false;
        }
        return worldGrid == null ? (bounds != null && bounds.contains(x, y)) : isLocationValid(x, y, entityRadius);
    }

    private float computeRayMinRadiusFromCamera(Vector2D origin, float dirX, float dirY,
                                                Vector2D playerPos, float minPlayerDist,
                                                float halfViewW, float halfViewH, float expandedRadius) {
        float extX = halfViewW + expandedRadius;
        float extY = halfViewH + expandedRadius;
        float tx = Math.abs(dirX) > 1e-5f ? (extX / Math.abs(dirX)) : Float.MAX_VALUE;
        float ty = Math.abs(dirY) > 1e-5f ? (extY / Math.abs(dirY)) : Float.MAX_VALUE;
        float exitDist = Math.min(tx, ty) + 4.0f;

        if (minPlayerDist <= 0.0f) {
            return exitDist;
        }
        float vx = origin.x - playerPos.x;
        float vy = origin.y - playerPos.y;
        float b = vx * dirX + vy * dirY;
        float c = (vx * vx + vy * vy) - (minPlayerDist * minPlayerDist);
        float disc = b * b - c;
        if (disc > 0.0f) {
            float rPlayer = -b + (float) Math.sqrt(disc);
            if (rPlayer > exitDist) {
                return rPlayer + 2.0f;
            }
        }
        return exitDist;
    }

    /**
     * Generates a valid arena position outside the camera viewport (when attached) and at least
     * minDistance away from playerPos, verifying traversability and arena bounds. Returns null if
     * no valid position exists (fail-closed, never returns an unvalidated coordinate).
     */
    public Vector2D generateSpawnPosition(Vector2D playerPos, float minDistance, float entityRadius) {
        return generateSpawnPosition(playerPos, minDistance, entityRadius, null);
    }

    public Vector2D generateSpawnPosition(Vector2D playerPos, float minDistance, float entityRadius,
                                          Vector2D preferredDirection) {
        Vector2D pPos = (playerPos != null) ? playerPos : new Vector2D(2048.0f, 2048.0f);

        boolean boundedWorld = bounds != null || (worldGrid != null && worldGrid.isBounded());
        Rectangle arenaRect = null;
        if (boundedWorld) {
            arenaRect = (bounds != null) ? bounds
                    : (worldGrid.getWorldBounds() != null ? worldGrid.getWorldBounds() : new Rectangle(0, 0, 4096, 4096));
        }

        float margin = boundedWorld ? Math.max(45.0f, entityRadius + 10.0f) : 0.0f;
        float minX = boundedWorld ? (arenaRect.x + margin) : -Float.MAX_VALUE;
        float maxX = boundedWorld ? (arenaRect.x + arenaRect.width - margin) : Float.MAX_VALUE;
        float minY = boundedWorld ? (arenaRect.y + margin) : -Float.MAX_VALUE;
        float maxY = boundedWorld ? (arenaRect.y + arenaRect.height - margin) : Float.MAX_VALUE;
        if (boundedWorld && (minX > maxX || minY > maxY)) {
            return null;
        }

        float expandedRadius = entityRadius + CAMERA_OFFSCREEN_PADDING_PX;
        if (camera != null && boundedWorld) {
            if (camera.isVisible(minX, minY, expandedRadius)
                    && camera.isVisible(maxX, minY, expandedRadius)
                    && camera.isVisible(minX, maxY, expandedRadius)
                    && camera.isVisible(maxX, maxY, expandedRadius)) {
                return null;
            }
        }

        float baseMinDist = (balanceConfig != null) ? balanceConfig.getMinSpawnDistance() : minDistance;
        float effectiveMinPlayerDist = (balanceConfig != null)
                ? ((camera != null) ? Math.max(baseMinDist, minDistance) : baseMinDist)
                : computeMinSpawnDistance(minDistance);
        float minPlayerDistSq = effectiveMinPlayerDist * effectiveMinPlayerDist;

        float maxAcceptedPlayerDist = boundedWorld ? Float.POSITIVE_INFINITY : computeMaxAcceptedUnboundedSpawnDistance();
        float maxPlayerDistSq = boundedWorld ? Float.POSITIVE_INFINITY : (maxAcceptedPlayerDist * maxAcceptedPlayerDist);
        if (!boundedWorld && effectiveMinPlayerDist > maxAcceptedPlayerDist) {
            return null;
        }

        float cfgSpan = (balanceConfig != null)
                ? Math.max(0.0f, balanceConfig.getMaxSpawnDistance() - balanceConfig.getMinSpawnDistance())
                : 350.0f;
        float ringSpan = (camera != null) ? Math.max(140.0f, cfgSpan) : cfgSpan;

        Vector2D ringOrigin;
        float halfViewW = 0.0f;
        float halfViewH = 0.0f;
        if (camera != null) {
            Rectangle vis = camera.getVisibleBounds();
            ringOrigin = new Vector2D(vis.x + vis.width * 0.5f, vis.y + vis.height * 0.5f);
            halfViewW = vis.width * 0.5f;
            halfViewH = vis.height * 0.5f;
        } else {
            ringOrigin = pPos;
        }

        boolean hasPref = preferredDirection != null && preferredDirection.len2() > 1e-4f;
        float prefAngle = hasPref ? preferredDirection.angleRad() : 0.0f;

        // Phase 1a (optional): directional cone bias when caller supplies preferredDirection (e.g. Boss ahead)
        if (hasPref) {
            float[] coneSpreads = {0.52f, 1.05f, 1.57f}; // ~30, ~60, ~90 degrees
            for (int attempt = 0; attempt < 24; attempt++) {
                float spread = coneSpreads[attempt / 8];
                float angle = prefAngle + (rng.nextFloat() * 2.0f - 1.0f) * spread;
                float dirX = (float) Math.cos(angle);
                float dirY = (float) Math.sin(angle);
                float rStart = (camera != null)
                        ? computeRayMinRadiusFromCamera(ringOrigin, dirX, dirY, pPos, effectiveMinPlayerDist, halfViewW, halfViewH, expandedRadius)
                        : effectiveMinPlayerDist;
                float dist = rStart + rng.nextFloat() * ringSpan;
                float cx = ringOrigin.x + dirX * dist;
                float cy = ringOrigin.y + dirY * dist;
                if (isSpawnCandidateValid(cx, cy, pPos, minPlayerDistSq, maxPlayerDistSq, entityRadius, boundedWorld, minX, maxX, minY, maxY)) {
                    Vector2D res = new Vector2D(cx, cy);
                    lastMaxSpawnFromPlayer = Math.max(lastMaxSpawnFromPlayer, res.dist(pPos));
                    return res;
                }
            }
        }

        // Phase 1b: Dynamic camera-aware engagement ring placement
        int ringAttempts = (balanceConfig != null || camera != null) ? 64 : 32;
        for (int attempt = 0; attempt < ringAttempts; attempt++) {
            float angle = rng.nextFloat() * MathUtils.TWO_PI;
            float dirX = (float) Math.cos(angle);
            float dirY = (float) Math.sin(angle);
            float rStart = (camera != null)
                    ? computeRayMinRadiusFromCamera(ringOrigin, dirX, dirY, pPos, effectiveMinPlayerDist, halfViewW, halfViewH, expandedRadius)
                    : effectiveMinPlayerDist;
            float dist = rStart + rng.nextFloat() * ringSpan;
            float cx = ringOrigin.x + dirX * dist;
            float cy = ringOrigin.y + dirY * dist;

            if (isSpawnCandidateValid(cx, cy, pPos, minPlayerDistSq, maxPlayerDistSq, entityRadius, boundedWorld, minX, maxX, minY, maxY)) {
                Vector2D res = new Vector2D(cx, cy);
                lastMaxSpawnFromPlayer = Math.max(lastMaxSpawnFromPlayer, res.dist(pPos));
                return res;
            }
        }

        // Phase 2: Bounded arena random sampling, or circular envelope annulus sampling for unbounded worlds
        if (boundedWorld) {
            for (int attempt = 0; attempt < 64; attempt++) {
                float x = minX + rng.nextFloat() * Math.max(0.0f, maxX - minX);
                float y = minY + rng.nextFloat() * Math.max(0.0f, maxY - minY);
                if (isSpawnCandidateValid(x, y, pPos, minPlayerDistSq, maxPlayerDistSq, entityRadius, true, minX, maxX, minY, maxY)) {
                    Vector2D res = new Vector2D(x, y);
                    lastMaxSpawnFromPlayer = Math.max(lastMaxSpawnFromPlayer, res.dist(pPos));
                    return res;
                }
            }
        } else {
            float rMinSq = effectiveMinPlayerDist * effectiveMinPlayerDist;
            float rMaxSq = maxAcceptedPlayerDist * maxAcceptedPlayerDist;
            for (int attempt = 0; attempt < 48; attempt++) {
                float angle = rng.nextFloat() * MathUtils.TWO_PI;
                float radius = (float) Math.sqrt(rMinSq + rng.nextFloat() * Math.max(0.0f, rMaxSq - rMinSq));
                float x = pPos.x + (float) Math.cos(angle) * radius;
                float y = pPos.y + (float) Math.sin(angle) * radius;
                if (isSpawnCandidateValid(x, y, pPos, minPlayerDistSq, maxPlayerDistSq, entityRadius, false, minX, maxX, minY, maxY)) {
                    Vector2D res = new Vector2D(x, y);
                    lastMaxSpawnFromPlayer = Math.max(lastMaxSpawnFromPlayer, res.dist(pPos));
                    return res;
                }
            }
        }

        // Phase 3: Deterministic validated search (never returns an invalid/visible/out-of-envelope fallback)
        if (boundedWorld) {
            Vector2D center = new Vector2D(arenaRect.x + arenaRect.width * 0.5f, arenaRect.y + arenaRect.height * 0.5f);
            Vector2D offset = Vector2D.sub(center, pPos);
            if (offset.len2() < 1e-4f) {
                offset = new Vector2D(1.0f, 0.0f);
            }
            Vector2D oppAnchor = center.cpy().mulAdd(offset.nor(), Math.min(arenaRect.width, arenaRect.height) * 0.35f);
            oppAnchor.x = MathUtils.clamp(oppAnchor.x, minX, maxX);
            oppAnchor.y = MathUtils.clamp(oppAnchor.y, minY, maxY);
            if (isSpawnCandidateValid(oppAnchor.x, oppAnchor.y, pPos, minPlayerDistSq, maxPlayerDistSq, entityRadius, true, minX, maxX, minY, maxY)) {
                lastMaxSpawnFromPlayer = Math.max(lastMaxSpawnFromPlayer, oppAnchor.dist(pPos));
                return oppAnchor;
            }
            for (float r = 32.0f; r <= 320.0f; r += 32.0f) {
                for (int a = 0; a < 8; a++) {
                    float ang = a * (MathUtils.TWO_PI / 8.0f);
                    float px = MathUtils.clamp(oppAnchor.x + (float) Math.cos(ang) * r, minX, maxX);
                    float py = MathUtils.clamp(oppAnchor.y + (float) Math.sin(ang) * r, minY, maxY);
                    if (isSpawnCandidateValid(px, py, pPos, minPlayerDistSq, maxPlayerDistSq, entityRadius, true, minX, maxX, minY, maxY)) {
                        Vector2D res = new Vector2D(px, py);
                        lastMaxSpawnFromPlayer = Math.max(lastMaxSpawnFromPlayer, res.dist(pPos));
                        return res;
                    }
                }
            }
            // Coarse validated arena sweep so valid pockets (e.g. clamped edge corner) are found reliably
            float step = 96.0f;
            for (float y = minY; y <= maxY; y += step) {
                for (float x = minX; x <= maxX; x += step) {
                    if (isSpawnCandidateValid(x, y, pPos, minPlayerDistSq, maxPlayerDistSq, entityRadius, true, minX, maxX, minY, maxY)) {
                        Vector2D res = new Vector2D(x, y);
                        lastMaxSpawnFromPlayer = Math.max(lastMaxSpawnFromPlayer, res.dist(pPos));
                        return res;
                    }
                }
            }
        } else {
            int spokes = 32;
            float baseAngle = hasPref ? prefAngle : 0.0f;
            float camShift = (camera != null) ? ringOrigin.dist(pPos) : 0.0f;
            float maxOriginRayDist = maxAcceptedPlayerDist + camShift;
            for (int band = 0; band < 32; band++) {
                float extraR = band * 64.0f;
                boolean anySpokeWithinEnvelope = false;
                for (int s = 0; s < spokes; s++) {
                    int offsetIdx = (s == 0) ? 0 : ((s % 2 == 1) ? ((s + 1) / 2) : -(s / 2));
                    float ang = baseAngle + offsetIdx * (MathUtils.TWO_PI / spokes);
                    float dirX = (float) Math.cos(ang);
                    float dirY = (float) Math.sin(ang);
                    float rStart = (camera != null)
                            ? computeRayMinRadiusFromCamera(ringOrigin, dirX, dirY, pPos, effectiveMinPlayerDist, halfViewW, halfViewH, expandedRadius)
                            : effectiveMinPlayerDist;
                    float dist = rStart + extraR + 16.0f;
                    if (dist > maxOriginRayDist) {
                        continue;
                    }
                    anySpokeWithinEnvelope = true;
                    float px = ringOrigin.x + dirX * dist;
                    float py = ringOrigin.y + dirY * dist;
                    if (isSpawnCandidateValid(px, py, pPos, minPlayerDistSq, maxPlayerDistSq, entityRadius, false, minX, maxX, minY, maxY)) {
                        Vector2D res = new Vector2D(px, py);
                        lastMaxSpawnFromPlayer = Math.max(lastMaxSpawnFromPlayer, res.dist(pPos));
                        return res;
                    }
                }
                if (!anySpokeWithinEnvelope) {
                    break;
                }
            }
        }

        return null;
    }

    public Vector2D generateSpawnPosition(Vector2D playerPos) {
        return generateSpawnPosition(playerPos, 220.0f, 16.0f, null);
    }

    // =========================================================================
    // Wave Generation & Scaling
    // =========================================================================

    public Enemy spawnEnemy(Vector2D playerPos, EnemyType typeOverride) {
        EnemyType chosenType = EnemyType.MELEE;

        if (typeOverride != null) {
            chosenType = typeOverride;
        } else {
            float roll = rng.nextFloat();
            if (elapsedTime < 25.0f) {
                // Early phase: 75% Melee, 25% Ranged
                chosenType = (roll < 0.75f) ? EnemyType.MELEE : EnemyType.RANGED;
            } else if (elapsedTime < 70.0f) {
                // Mid phase: 45% Melee, 40% Ranged, 15% Tank
                if (roll < 0.45f) {
                    chosenType = EnemyType.MELEE;
                } else if (roll < 0.85f) {
                    chosenType = EnemyType.RANGED;
                } else {
                    chosenType = EnemyType.TANK;
                }
            } else {
                // Late phase: 35% Melee, 45% Ranged, 20% Tank
                if (roll < 0.35f) {
                    chosenType = EnemyType.MELEE;
                } else if (roll < 0.80f) {
                    chosenType = EnemyType.RANGED;
                } else {
                    chosenType = EnemyType.TANK;
                }
            }
        }

        float entityRadius = chosenType.getDefaultRadius();
        float minDist = (chosenType == EnemyType.BOSS) ? 350.0f : 220.0f;
        Vector2D spawnPos = generateSpawnPosition(playerPos, minDist, entityRadius);
        if (spawnPos == null) {
            return null;
        }

        Enemy enemy;
        switch (chosenType) {
            case RANGED -> enemy = new RangedEnemy(spawnPos);
            case TANK -> enemy = new TankEnemy(spawnPos);
            case BOSS -> enemy = new BossEnemy(spawnPos);
            default -> enemy = new MeleeEnemy(spawnPos);
        }

        // Controlled, gradual health scaling for late-game challenge (max +25% after 50s, exempt for boss)
        if (elapsedTime > 50.0f && !enemy.isBoss()) {
            float hpScale = 1.0f + MathUtils.clamp((elapsedTime - 50.0f) / 600.0f, 0.0f, 0.25f);
            enemy.scaleMaxHealth(hpScale);
        }

        if (balanceConfig != null) {
            balanceConfig.applyToEnemy(enemy);
        }

        return enemy;
    }

    public Enemy spawnEnemy(Vector2D playerPos) {
        return spawnEnemy(playerPos, null);
    }

    /**
     * Spawns a BossEnemy at an off-screen traversable location at least 350px away from the player.
     *
     * @param playerPos current player position
     * @return newly instantiated BossEnemy
     */
    public Enemy spawnBoss(Vector2D playerPos) {
        float minDist = (balanceConfig != null) ? Math.max(350.0f, balanceConfig.getMinSpawnDistance()) : 350.0f;
        Vector2D spawnPos = generateSpawnPosition(playerPos, minDist, BossEnemy.BOSS_RADIUS);
        if (spawnPos == null) {
            return null;
        }
        BossEnemy boss = new BossEnemy(spawnPos);
        if (balanceConfig != null) {
            balanceConfig.applyToEnemy(boss);
        }
        return boss;
    }

    // =========================================================================
    // Simulation Lifecycle
    // =========================================================================

    public void update(float dt, Vector2D playerPos, List<Enemy> activeEnemies) {
        elapsedTime += dt;

        if (balanceConfig != null) {
            currentInterval = balanceConfig.computeSpawnInterval(elapsedTime);
            maxEnemies = balanceConfig.computeMaxEnemies(elapsedTime);
        } else {
            // Difficulty scaling: spawn interval gradually tightens from base to min
            float progress = MathUtils.clamp(elapsedTime / scalingDuration, 0.0f, 1.0f);
            currentInterval = baseInterval - progress * (baseInterval - minInterval);

            // Active enemy cap scales progressively from baseMaxEnemies up to maxEnemiesCap
            if (maxEnemiesCap > baseMaxEnemies) {
                maxEnemies = (int) (baseMaxEnemies + progress * (maxEnemiesCap - baseMaxEnemies));
            } else {
                maxEnemies = baseMaxEnemies;
            }
        }

        spawnTimer -= dt;

        if (spawnTimer <= 0.0f) {
            spawnTimer = currentInterval;

            int spawnCount;
            if (balanceConfig != null && !initialWaveSpawned) {
                initialWaveSpawned = true;
                int minWave = balanceConfig.getInitialWaveMin();
                int maxWave = Math.max(minWave, balanceConfig.getInitialWaveMax());
                spawnCount = minWave + rng.nextInt(maxWave - minWave + 1);
            } else {
                // In late game, occasionally spawn a pair of enemies
                spawnCount = (elapsedTime > 60.0f && rng.nextFloat() < 0.35f) ? 2 : 1;
            }

            if (activeEnemies != null) {
                for (int i = 0; i < spawnCount; i++) {
                    if (activeEnemies.size() < maxEnemies) {
                        Enemy enemy = spawnEnemy(playerPos, null);
                        if (enemy != null) {
                            activeEnemies.add(enemy);
                        }
                    }
                }
            }
        }

        // Periodic Boss encounter: spawns at 60s milestone if no boss is active
        bossSpawnTimer -= dt;
        if (bossSpawnTimer <= 0.0f && activeEnemies != null) {
            boolean bossPresent = false;
            for (Enemy e : activeEnemies) {
                if (e != null && e.isAlive() && e.isBoss()) {
                    bossPresent = true;
                    break;
                }
            }
            if (!bossPresent) {
                Enemy boss = spawnBoss(playerPos);
                if (boss != null) {
                    activeEnemies.add(boss);
                    bossSpawnTimer = 90.0f; // Next boss wave in 90 seconds
                } else {
                    bossSpawnTimer = BOSS_FAILED_SPAWN_RETRY_SECONDS; // Fail-closed retry in 3.0s
                }
            } else {
                bossSpawnTimer = 10.0f; // Retry check in 10s if previous boss is still fighting
            }
        }
    }

    public void reset() {
        elapsedTime = 0.0f;
        bossSpawnTimer = 60.0f;
        initialWaveSpawned = false;
        lastMaxSpawnFromPlayer = 0.0f;
        if (balanceConfig != null) {
            spawnTimer = balanceConfig.getInitialSpawnDelay();
            baseInterval = balanceConfig.getBaseSpawnInterval();
            minInterval = balanceConfig.getMinSpawnInterval();
            baseMaxEnemies = balanceConfig.getBaseMaxEnemies();
            maxEnemiesCap = balanceConfig.getMaxEnemiesCap();
            scalingDuration = balanceConfig.getRampDurationSeconds();
            currentInterval = balanceConfig.computeSpawnInterval(0.0f);
            maxEnemies = balanceConfig.computeMaxEnemies(0.0f);
        } else {
            spawnTimer = 1.5f;
            currentInterval = baseInterval;
            maxEnemies = baseMaxEnemies;
        }
    }
}
