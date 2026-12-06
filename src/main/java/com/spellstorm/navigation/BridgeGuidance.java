package com.spellstorm.navigation;

import com.spellstorm.math.CollisionUtils;
import com.spellstorm.math.Vector2D;
import com.spellstorm.world.TileMap;
import com.spellstorm.world.TileType;
import com.spellstorm.world.WorldGrid;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Non-loading effective-world arterial bridge guidance and 3-stage pursuit planner (SS-059).
 *
 * <p>Contract highlights:
 * <ul>
 *   <li>Strictly guarded by {@link WorldGrid#supportsArterialBridgeHints()} and {@code !worldGrid.isBounded()}.</li>
 *   <li>Reads ONLY {@link WorldGrid#peekEffectiveGlobalTile(int, int)} during arterial hint scans — never loads chunks.</li>
 *   <li>Validates entity radius clearance across {@code [-3..+3]} perpendicular tiles using
 *       {@link CollisionUtils#checkCircleVsAABB} so narrow bridges (e.g. v1 96px BRIDGE_V for Boss r=50)
 *       and F.2 WATER cuts/narrowings are accurately rejected.</li>
 *   <li>Tracks global tile anchors and global target coordinates to remain invariant under floating-origin rebasing.</li>
 * </ul>
 */
public final class BridgeGuidance {

    public static final int STAGE_INACTIVE = 0;
    public static final int STAGE_APPROACH = 1;
    public static final int STAGE_CROSS = 2;
    public static final int STAGE_EXIT_TO_PLAYER = 3;

    public static final int HINT_SCAN_RADIUS_TILES = 192;
    public static final int RUN_EXTENSION_LIMIT_TILES = 32;
    public static final int MIN_BRIDGE_SPAN_TILES = 2;
    public static final int LATERAL_CLEARANCE_HALF_BAND = 3;

    public static final int APPROACH_SUBGOAL_MAX_TILES = 52;
    public static final int SOLID_SUBGOAL_NUDGE_RADIUS_TILES = 5;
    public static final float STAGE_ARRIVAL_TILES = 4.5f;
    public static final float APPROACH_ARRIVAL_TILES = 2.2f;
    public static final float EXIT_ARRIVAL_TILES = 1.6f;

    public static final float MAX_TARGET_DRIFT_PX = 640.0f;
    public static final float NO_PROGRESS_TIMEOUT_SECONDS = 3.5f;
    public static final float SCAN_COOLDOWN_SECONDS = 1.2f;
    public static final float DIRECT_RECHECK_INTERVAL_SECONDS = 1.5f;
    public static final float MIN_PLAN_DURATION_SECONDS = 15.0f;
    public static final float MAX_PLAN_DURATION_SECONDS = 125.0f;
    public static final int MAX_RANKED_CANDIDATES = 4;
    public static final int REJECTED_RING_SIZE = 4;

    public static final int COARSE_STEP_TILES = 4;
    public static final int COARSE_GRID_SIZE = 96;
    public static final int COARSE_GRID_HALF = 48;
    public static final int COARSE_MAX_EXPANSIONS_PER_SIDE = 3600;
    public static final int COARSE_WAYPOINT_STRIDE_CELLS = 8;
    public static final float WAYPOINT_ADVANCE_TILES = 6.0f;
    public static final float TIER1_START_ONLY_PENALTY_PX = 250_000.0f;
    public static final float TIER2_UNCONNECTED_PENALTY_PX = 500_000.0f;

    private static final int[] LANDING_LATERAL_OFFSETS = { 0, 1, -1, 2, -2 };
    private static final int[] COARSE_DX = { 1, -1, 0, 0 };
    private static final int[] COARSE_DY = { 0, 0, 1, -1 };
    private static final int[] EMPTY_INT_ARRAY = new int[0];

    private static final ThreadLocal<CoarseWorkspace> COARSE_WORKSPACE =
            ThreadLocal.withInitial(CoarseWorkspace::new);

    private static final AtomicLong totalHintScans = new AtomicLong(0L);
    private static final AtomicLong totalHintTilePeeks = new AtomicLong(0L);

    private BridgeGuidance() {
    }

    public static long getTotalHintScans() {
        return totalHintScans.get();
    }

    public static long getTotalHintTilePeeks() {
        return totalHintTilePeeks.get();
    }

    public static void resetMetrics() {
        totalHintScans.set(0L);
        totalHintTilePeeks.set(0L);
    }

    public static long packTileKey(int gx, int gy) {
        return (((long) gx) << 32) | (gy & 0xFFFFFFFFL);
    }

    private static TileType peekTile(WorldGrid worldGrid, int gx, int gy) {
        totalHintTilePeeks.incrementAndGet();
        return worldGrid.peekEffectiveGlobalTile(gx, gy);
    }

    /**
     * Immutable ranked arterial bridge candidate in global tile coordinates.
     */
    public static final class BridgeCandidate {
        private final int approachGx;
        private final int approachGy;
        private final int bridgeCenterGx;
        private final int bridgeCenterGy;
        private final int exitGx;
        private final int exitGy;
        private final long bridgeKey;
        private final float spanPx;
        private final float estimatedTotalRoutePx;
        private final float rankScorePx;
        private final boolean horizontal;
        private final int[] approachWpGx;
        private final int[] approachWpGy;
        private final int[] exitWpGx;
        private final int[] exitWpGy;

        public BridgeCandidate(int approachGx, int approachGy,
                               int bridgeCenterGx, int bridgeCenterGy,
                               int exitGx, int exitGy,
                               float spanPx, float estimatedTotalRoutePx, boolean horizontal) {
            this(approachGx, approachGy, bridgeCenterGx, bridgeCenterGy, exitGx, exitGy,
                    spanPx, estimatedTotalRoutePx, estimatedTotalRoutePx, horizontal,
                    EMPTY_INT_ARRAY, EMPTY_INT_ARRAY, EMPTY_INT_ARRAY, EMPTY_INT_ARRAY);
        }

        public BridgeCandidate(int approachGx, int approachGy,
                               int bridgeCenterGx, int bridgeCenterGy,
                               int exitGx, int exitGy,
                               float spanPx, float estimatedTotalRoutePx,
                               float rankScorePx, boolean horizontal) {
            this(approachGx, approachGy, bridgeCenterGx, bridgeCenterGy, exitGx, exitGy,
                    spanPx, estimatedTotalRoutePx, rankScorePx, horizontal,
                    EMPTY_INT_ARRAY, EMPTY_INT_ARRAY, EMPTY_INT_ARRAY, EMPTY_INT_ARRAY);
        }

        public BridgeCandidate(int approachGx, int approachGy,
                               int bridgeCenterGx, int bridgeCenterGy,
                               int exitGx, int exitGy,
                               float spanPx, float estimatedTotalRoutePx,
                               float rankScorePx, boolean horizontal,
                               int[] approachWpGx, int[] approachWpGy,
                               int[] exitWpGx, int[] exitWpGy) {
            this.approachGx = approachGx;
            this.approachGy = approachGy;
            this.bridgeCenterGx = bridgeCenterGx;
            this.bridgeCenterGy = bridgeCenterGy;
            this.exitGx = exitGx;
            this.exitGy = exitGy;
            this.bridgeKey = packTileKey(bridgeCenterGx, bridgeCenterGy);
            this.spanPx = spanPx;
            this.estimatedTotalRoutePx = estimatedTotalRoutePx;
            this.rankScorePx = rankScorePx;
            this.horizontal = horizontal;
            this.approachWpGx = (approachWpGx != null && approachWpGx.length > 0) ? approachWpGx.clone() : EMPTY_INT_ARRAY;
            this.approachWpGy = (approachWpGy != null && approachWpGy.length > 0) ? approachWpGy.clone() : EMPTY_INT_ARRAY;
            this.exitWpGx = (exitWpGx != null && exitWpGx.length > 0) ? exitWpGx.clone() : EMPTY_INT_ARRAY;
            this.exitWpGy = (exitWpGy != null && exitWpGy.length > 0) ? exitWpGy.clone() : EMPTY_INT_ARRAY;
        }

        public int getApproachGx() { return approachGx; }
        public int getApproachGy() { return approachGy; }
        public int getBridgeCenterGx() { return bridgeCenterGx; }
        public int getBridgeCenterGy() { return bridgeCenterGy; }
        public int getExitGx() { return exitGx; }
        public int getExitGy() { return exitGy; }
        public long getBridgeKey() { return bridgeKey; }
        public float getSpanPx() { return spanPx; }
        public float getEstimatedTotalRoutePx() { return estimatedTotalRoutePx; }
        public float getRankScorePx() { return rankScorePx; }
        public boolean isHorizontal() { return horizontal; }
        public int getApproachWaypointCount() { return approachWpGx.length; }
        public int getExitWaypointCount() { return exitWpGx.length; }
        public int[] getApproachWpGx() { return approachWpGx.clone(); }
        public int[] getApproachWpGy() { return approachWpGy.clone(); }
        public int[] getExitWpGx() { return exitWpGx.clone(); }
        public int[] getExitWpGy() { return exitWpGy.clone(); }
    }

    /**
     * Mutable per-enemy 3-stage bridge pursuit state and invalidation/budget tracker.
     */
    public static final class BridgePlan {
        private boolean active = false;
        private int stage = STAGE_INACTIVE;
        private int approachGx;
        private int approachGy;
        private int bridgeCenterGx;
        private int bridgeCenterGy;
        private int exitGx;
        private int exitGy;
        private long bridgeKey = 0L;
        private long terrainEditEpoch = 0L;
        private double anchorTargetGlobalX = 0.0;
        private double anchorTargetGlobalY = 0.0;
        private float elapsedSeconds = 0.0f;
        private float noProgressSeconds = 0.0f;
        private float bestRemainingToStagePx = Float.MAX_VALUE;
        private float estimatedTotalRoutePx = 0.0f;
        private float maxDistanceBudgetPx = 0.0f;
        private float maxPlanDurationSeconds = MAX_PLAN_DURATION_SECONDS;
        private float scanCooldownTimer = 0.0f;
        private float directRecheckTimer = DIRECT_RECHECK_INTERVAL_SECONDS;
        private int consecutiveSubgoalFailures = 0;
        private boolean stageChanged = false;
        private boolean directGoalReachable = false;
        private int[] approachWpGx = EMPTY_INT_ARRAY;
        private int[] approachWpGy = EMPTY_INT_ARRAY;
        private int approachWpIndex = 0;
        private int[] exitWpGx = EMPTY_INT_ARRAY;
        private int[] exitWpGy = EMPTY_INT_ARRAY;
        private int exitWpIndex = 0;

        private final long[] rejectedBridgeKeys = new long[REJECTED_RING_SIZE];
        private final boolean[] rejectedSlotsUsed = new boolean[REJECTED_RING_SIZE];
        private int rejectedWriteIdx = 0;

        public boolean isActive() {
            return active;
        }

        public int getStage() {
            return active ? stage : STAGE_INACTIVE;
        }

        public int getApproachGx() { return approachGx; }
        public int getApproachGy() { return approachGy; }
        public int getBridgeCenterGx() { return bridgeCenterGx; }
        public int getBridgeCenterGy() { return bridgeCenterGy; }
        public int getExitGx() { return exitGx; }
        public int getExitGy() { return exitGy; }
        public long getBridgeKey() { return bridgeKey; }
        public long getTerrainEditEpoch() { return terrainEditEpoch; }
        public float getElapsedSeconds() { return active ? elapsedSeconds : 0.0f; }
        public float getNoProgressSeconds() { return active ? noProgressSeconds : 0.0f; }
        public float getEstimatedTotalRoutePx() { return active ? estimatedTotalRoutePx : 0.0f; }
        public float getMaxDistanceBudgetPx() { return active ? maxDistanceBudgetPx : 0.0f; }
        public float getMaxPlanDurationSeconds() { return active ? maxPlanDurationSeconds : 0.0f; }
        public float getScanCooldownTimer() { return scanCooldownTimer; }

        public boolean canScan() {
            return scanCooldownTimer <= 0.0f;
        }

        public void setScanCooldown(float seconds) {
            this.scanCooldownTimer = Math.max(0.0f, seconds);
        }

        public boolean consumeStageChanged() {
            boolean changed = stageChanged;
            stageChanged = false;
            return changed;
        }

        public boolean isBridgeRejected(long key) {
            for (int i = 0; i < REJECTED_RING_SIZE; i++) {
                if (rejectedSlotsUsed[i] && rejectedBridgeKeys[i] == key) {
                    return true;
                }
            }
            return false;
        }

        public void rejectKey(long key) {
            if (isBridgeRejected(key)) {
                return;
            }
            rejectedBridgeKeys[rejectedWriteIdx] = key;
            rejectedSlotsUsed[rejectedWriteIdx] = true;
            rejectedWriteIdx = (rejectedWriteIdx + 1) % REJECTED_RING_SIZE;
        }

        public void rejectCurrentBridgeAndClear() {
            if (active) {
                rejectKey(bridgeKey);
            }
            clear();
        }

        public void clear() {
            active = false;
            stage = STAGE_INACTIVE;
            elapsedSeconds = 0.0f;
            noProgressSeconds = 0.0f;
            bestRemainingToStagePx = Float.MAX_VALUE;
            estimatedTotalRoutePx = 0.0f;
            maxDistanceBudgetPx = 0.0f;
            directRecheckTimer = DIRECT_RECHECK_INTERVAL_SECONDS;
            consecutiveSubgoalFailures = 0;
            stageChanged = false;
            directGoalReachable = false;
            approachWpGx = EMPTY_INT_ARRAY;
            approachWpGy = EMPTY_INT_ARRAY;
            approachWpIndex = 0;
            exitWpGx = EMPTY_INT_ARRAY;
            exitWpGy = EMPTY_INT_ARRAY;
            exitWpIndex = 0;
        }

        public void markDirectGoalReachable() {
            if (active) {
                this.directGoalReachable = true;
                this.bestRemainingToStagePx = Float.MAX_VALUE;
                this.noProgressSeconds = 0.0f;
            }
        }

        public boolean isDirectGoalReachable() {
            return active && directGoalReachable;
        }

        public int getApproachWpIndex() { return approachWpIndex; }
        public int getApproachWaypointCount() { return approachWpGx.length; }
        public int getExitWpIndex() { return exitWpIndex; }
        public int getExitWaypointCount() { return exitWpGx.length; }

        public void resetCooldownAndRejections() {
            scanCooldownTimer = 0.0f;
            for (int i = 0; i < REJECTED_RING_SIZE; i++) {
                rejectedSlotsUsed[i] = false;
                rejectedBridgeKeys[i] = 0L;
            }
            rejectedWriteIdx = 0;
        }

        public void activate(BridgeCandidate candidate, WorldGrid worldGrid, Vector2D targetLocalPos, float moveSpeed) {
            this.active = true;
            this.stage = STAGE_APPROACH;
            this.approachGx = candidate.approachGx;
            this.approachGy = candidate.approachGy;
            this.bridgeCenterGx = candidate.bridgeCenterGx;
            this.bridgeCenterGy = candidate.bridgeCenterGy;
            this.exitGx = candidate.exitGx;
            this.exitGy = candidate.exitGy;
            this.bridgeKey = candidate.bridgeKey;
            this.terrainEditEpoch = worldGrid.getTerrainEditEpoch();
            this.anchorTargetGlobalX = (double) targetLocalPos.x + worldGrid.getOriginShiftX();
            this.anchorTargetGlobalY = (double) targetLocalPos.y + worldGrid.getOriginShiftY();
            this.elapsedSeconds = 0.0f;
            this.noProgressSeconds = 0.0f;
            this.bestRemainingToStagePx = Float.MAX_VALUE;
            this.estimatedTotalRoutePx = candidate.estimatedTotalRoutePx;
            initBudgets(candidate.estimatedTotalRoutePx, moveSpeed);
            this.scanCooldownTimer = 0.0f;
            this.directRecheckTimer = DIRECT_RECHECK_INTERVAL_SECONDS;
            this.consecutiveSubgoalFailures = 0;
            this.stageChanged = true;
            this.directGoalReachable = false;
            this.approachWpGx = (candidate.approachWpGx.length > 0) ? candidate.approachWpGx.clone() : EMPTY_INT_ARRAY;
            this.approachWpGy = (candidate.approachWpGy.length > 0) ? candidate.approachWpGy.clone() : EMPTY_INT_ARRAY;
            this.approachWpIndex = 0;
            this.exitWpGx = (candidate.exitWpGx.length > 0) ? candidate.exitWpGx.clone() : EMPTY_INT_ARRAY;
            this.exitWpGy = (candidate.exitWpGy.length > 0) ? candidate.exitWpGy.clone() : EMPTY_INT_ARRAY;
            this.exitWpIndex = 0;
        }

        public void activateDirectBridgeDetour(WorldGrid worldGrid, Vector2D targetLocalPos,
                                               int approachGx, int approachGy,
                                               int bridgeCenterGx, int bridgeCenterGy,
                                               int exitGx, int exitGy,
                                               float estimatedPathPx, float moveSpeed) {
            this.active = true;
            this.stage = STAGE_APPROACH;
            this.approachGx = approachGx;
            this.approachGy = approachGy;
            this.bridgeCenterGx = bridgeCenterGx;
            this.bridgeCenterGy = bridgeCenterGy;
            this.exitGx = exitGx;
            this.exitGy = exitGy;
            this.bridgeKey = packTileKey(bridgeCenterGx, bridgeCenterGy);
            this.terrainEditEpoch = worldGrid.getTerrainEditEpoch();
            this.anchorTargetGlobalX = (double) targetLocalPos.x + worldGrid.getOriginShiftX();
            this.anchorTargetGlobalY = (double) targetLocalPos.y + worldGrid.getOriginShiftY();
            this.elapsedSeconds = 0.0f;
            this.noProgressSeconds = 0.0f;
            this.bestRemainingToStagePx = Float.MAX_VALUE;
            this.estimatedTotalRoutePx = estimatedPathPx;
            initBudgets(estimatedPathPx, moveSpeed);
            this.scanCooldownTimer = 0.0f;
            this.directRecheckTimer = DIRECT_RECHECK_INTERVAL_SECONDS;
            this.consecutiveSubgoalFailures = 0;
            this.stageChanged = false;
            this.directGoalReachable = true;
            this.approachWpGx = EMPTY_INT_ARRAY;
            this.approachWpGy = EMPTY_INT_ARRAY;
            this.approachWpIndex = 0;
            this.exitWpGx = EMPTY_INT_ARRAY;
            this.exitWpGy = EMPTY_INT_ARRAY;
            this.exitWpIndex = 0;
        }

        private void initBudgets(float routePx, float moveSpeed) {
            this.maxDistanceBudgetPx = Math.min(12000.0f,
                    Math.max(2400.0f, routePx * 1.6f + 640.0f));
            float effectiveSpeed = Math.max(40.0f, moveSpeed);
            float rawDuration = (routePx / effectiveSpeed) * 2.2f + 10.0f;
            this.maxPlanDurationSeconds = Math.max(MIN_PLAN_DURATION_SECONDS,
                    Math.min(MAX_PLAN_DURATION_SECONDS, rawDuration));
        }

        public void updateTimers(float dt) {
            if (dt <= 0.0f) {
                return;
            }
            if (scanCooldownTimer > 0.0f) {
                scanCooldownTimer = Math.max(0.0f, scanCooldownTimer - dt);
            }
            if (active) {
                elapsedSeconds += dt;
                if (directRecheckTimer > 0.0f) {
                    directRecheckTimer = Math.max(0.0f, directRecheckTimer - dt);
                }
            }
        }

        public float getTargetDriftPx(WorldGrid worldGrid, Vector2D currentTargetPos) {
            if (!active || worldGrid == null || currentTargetPos == null) {
                return 0.0f;
            }
            double curGlobalX = (double) currentTargetPos.x + worldGrid.getOriginShiftX();
            double curGlobalY = (double) currentTargetPos.y + worldGrid.getOriginShiftY();
            return (float) Math.hypot(curGlobalX - anchorTargetGlobalX, curGlobalY - anchorTargetGlobalY);
        }

        public boolean isReadyForDirectRecheck(WorldGrid worldGrid, Vector2D enemyPos) {
            if (!active || worldGrid == null || enemyPos == null || directRecheckTimer > 0.0f) {
                return false;
            }
            return stage == STAGE_EXIT_TO_PLAYER && !directGoalReachable;
        }

        public void resetDirectRecheckTimer() {
            this.directRecheckTimer = DIRECT_RECHECK_INTERVAL_SECONDS;
        }

        /**
         * Validates terrain edit epoch, target drift, TTL, and progress; advances stages when reached.
         *
         * @return {@code true} if plan remains active, {@code false} if cleared/invalidated.
         */
        public boolean updateAndValidate(WorldGrid worldGrid, Vector2D enemyPos, Vector2D targetPos, float dt) {
            if (!active) {
                return false;
            }
            if (worldGrid == null || worldGrid.isBounded() || !worldGrid.supportsArterialBridgeHints()
                    || enemyPos == null || targetPos == null) {
                clear();
                return false;
            }
            if (worldGrid.getTerrainEditEpoch() != terrainEditEpoch) {
                clear();
                return false;
            }
            if (getTargetDriftPx(worldGrid, targetPos) > MAX_TARGET_DRIFT_PX) {
                clear();
                return false;
            }
            if (elapsedSeconds > maxPlanDurationSeconds) {
                clear();
                return false;
            }

            if (stage == STAGE_APPROACH) {
                if (!directGoalReachable && approachWpIndex < approachWpGx.length) {
                    float wpAdvancePx = WAYPOINT_ADVANCE_TILES * TileMap.TILE_SIZE;
                    float wpAdvanceSq = wpAdvancePx * wpAdvancePx;
                    while (approachWpIndex < approachWpGx.length) {
                        Vector2D wpPos = worldGrid.tileToWorld(approachWpGx[approachWpIndex], approachWpGy[approachWpIndex]);
                        if (enemyPos.dist2(wpPos) <= wpAdvanceSq) {
                            approachWpIndex++;
                            bestRemainingToStagePx = Float.MAX_VALUE;
                            noProgressSeconds = 0.0f;
                            consecutiveSubgoalFailures = 0;
                            stageChanged = true;
                        } else {
                            break;
                        }
                    }
                }
                float approachArrivalPx = APPROACH_ARRIVAL_TILES * TileMap.TILE_SIZE;
                float approachArrivalSq = approachArrivalPx * approachArrivalPx;
                Vector2D approachPos = worldGrid.tileToWorld(approachGx, approachGy);
                boolean nearApproach = enemyPos.dist2(approachPos) <= approachArrivalSq;
                boolean onBridge = false;
                if (!nearApproach) {
                    int gx = worldGrid.worldToTileX(enemyPos.x);
                    int gy = worldGrid.worldToTileY(enemyPos.y);
                    TileType curTile = worldGrid.peekEffectiveGlobalTile(gx, gy);
                    if (curTile != null && curTile.isBridge()) {
                        Vector2D centerPos = worldGrid.tileToWorld(bridgeCenterGx, bridgeCenterGy);
                        onBridge = enemyPos.dist2(centerPos) <= approachPos.dist2(centerPos) + (128.0f * 128.0f);
                    }
                }
                if (nearApproach || onBridge) {
                    stage = STAGE_CROSS;
                    approachWpIndex = approachWpGx.length;
                    bestRemainingToStagePx = Float.MAX_VALUE;
                    noProgressSeconds = 0.0f;
                    consecutiveSubgoalFailures = 0;
                    directRecheckTimer = 0.35f;
                    stageChanged = true;
                }
            } else if (stage == STAGE_CROSS) {
                float exitArrivalPx = EXIT_ARRIVAL_TILES * TileMap.TILE_SIZE;
                float exitArrivalSq = exitArrivalPx * exitArrivalPx;
                Vector2D exitPos = worldGrid.tileToWorld(exitGx, exitGy);
                if (enemyPos.dist2(exitPos) <= exitArrivalSq) {
                    int gx = worldGrid.worldToTileX(enemyPos.x);
                    int gy = worldGrid.worldToTileY(enemyPos.y);
                    TileType cur = worldGrid.peekEffectiveGlobalTile(gx, gy);
                    if (cur != null && !cur.isBridge() && !cur.isSolid()) {
                        stage = STAGE_EXIT_TO_PLAYER;
                        bestRemainingToStagePx = Float.MAX_VALUE;
                        noProgressSeconds = 0.0f;
                        consecutiveSubgoalFailures = 0;
                        directRecheckTimer = 0.0f;
                        stageChanged = true;
                    }
                }
            } else if (stage == STAGE_EXIT_TO_PLAYER && !directGoalReachable && exitWpIndex < exitWpGx.length) {
                float wpAdvancePx = WAYPOINT_ADVANCE_TILES * TileMap.TILE_SIZE;
                float wpAdvanceSq = wpAdvancePx * wpAdvancePx;
                while (exitWpIndex < exitWpGx.length) {
                    Vector2D wpPos = worldGrid.tileToWorld(exitWpGx[exitWpIndex], exitWpGy[exitWpIndex]);
                    if (enemyPos.dist2(wpPos) <= wpAdvanceSq) {
                        exitWpIndex++;
                        bestRemainingToStagePx = Float.MAX_VALUE;
                        noProgressSeconds = 0.0f;
                        consecutiveSubgoalFailures = 0;
                        stageChanged = true;
                    } else {
                        break;
                    }
                }
            }

            Vector2D currentAnchor = getActiveProgressAnchorPos(worldGrid, targetPos);
            float remainingPx = enemyPos.dist(currentAnchor);
            if (remainingPx < bestRemainingToStagePx - 4.0f) {
                bestRemainingToStagePx = remainingPx;
                noProgressSeconds = 0.0f;
            } else if (dt > 0.0f) {
                noProgressSeconds += dt;
            }

            if (noProgressSeconds > NO_PROGRESS_TIMEOUT_SECONDS) {
                rejectCurrentBridgeAndClear();
                return false;
            }
            return true;
        }

        public Vector2D getStageAnchorPos(WorldGrid worldGrid, Vector2D targetPos) {
            if (stage == STAGE_APPROACH) {
                return worldGrid.tileToWorld(approachGx, approachGy);
            }
            if (stage == STAGE_CROSS) {
                return worldGrid.tileToWorld(exitGx, exitGy);
            }
            return targetPos;
        }

        public Vector2D getActiveProgressAnchorPos(WorldGrid worldGrid, Vector2D targetPos) {
            if (!directGoalReachable) {
                if (stage == STAGE_APPROACH && approachWpIndex < approachWpGx.length) {
                    return worldGrid.tileToWorld(approachWpGx[approachWpIndex], approachWpGy[approachWpIndex]);
                }
                if (stage == STAGE_EXIT_TO_PLAYER && exitWpIndex < exitWpGx.length) {
                    return worldGrid.tileToWorld(exitWpGx[exitWpIndex], exitWpGy[exitWpIndex]);
                }
            }
            return getStageAnchorPos(worldGrid, targetPos);
        }

        /**
         * Computes the bounded local steering target for the active stage.
         */
        public Vector2D computeStageGoal(WorldGrid worldGrid, Vector2D enemyPos, Vector2D targetPos) {
            if (!active || worldGrid == null || enemyPos == null) {
                return targetPos;
            }
            if (directGoalReachable) {
                return targetPos;
            }

            Vector2D anchorPos = getActiveProgressAnchorPos(worldGrid, targetPos);
            float dx = anchorPos.x - enemyPos.x;
            float dy = anchorPos.y - enemyPos.y;
            float dist = (float) Math.hypot(dx, dy);
            float maxSubgoalPx = APPROACH_SUBGOAL_MAX_TILES * TileMap.TILE_SIZE;

            if (dist <= maxSubgoalPx || dist < 1e-3f) {
                return anchorPos;
            }

            float scale = maxSubgoalPx / dist;
            float subX = enemyPos.x + dx * scale;
            float subY = enemyPos.y + dy * scale;
            int subGx = worldGrid.worldToTileX(subX);
            int subGy = worldGrid.worldToTileY(subY);

            TileType tile = worldGrid.peekEffectiveGlobalTile(subGx, subGy);
            if (tile != null && !tile.isSolid()) {
                return worldGrid.tileToWorld(subGx, subGy);
            }

            // Clamped subgoal landed in water/solid: scan nearby non-solid tiles within 5 tiles
            int bestGx = subGx;
            int bestGy = subGy;
            float bestScore = Float.MAX_VALUE;
            boolean found = false;
            for (int r = 1; r <= SOLID_SUBGOAL_NUDGE_RADIUS_TILES; r++) {
                for (int oy = -r; oy <= r; oy++) {
                    for (int ox = -r; ox <= r; ox++) {
                        if (Math.max(Math.abs(ox), Math.abs(oy)) != r) {
                            continue;
                        }
                        int cgx = subGx + ox;
                        int cgy = subGy + oy;
                        TileType cand = worldGrid.peekEffectiveGlobalTile(cgx, cgy);
                        if (cand != null && !cand.isSolid()) {
                            float score = (float) (ox * ox + oy * oy);
                            if (score < bestScore) {
                                bestScore = score;
                                bestGx = cgx;
                                bestGy = cgy;
                                found = true;
                            }
                        }
                    }
                }
                if (found) {
                    break;
                }
            }
            return worldGrid.tileToWorld(bestGx, bestGy);
        }

        /**
         * Records whether local A* reached the current stage subgoal; rejects candidate if persistently blocked.
         *
         * @return {@code true} if the plan was rejected/cleared due to persistent failure.
         */
        public boolean recordSubgoalSearchResult(boolean reachedSubgoal) {
            if (!active) {
                return false;
            }
            if (reachedSubgoal) {
                consecutiveSubgoalFailures = 0;
                return false;
            }
            consecutiveSubgoalFailures++;
            if ((stage == STAGE_CROSS && consecutiveSubgoalFailures >= 4)
                    || (stage == STAGE_EXIT_TO_PLAYER && consecutiveSubgoalFailures >= 4 && noProgressSeconds > 1.0f)
                    || (consecutiveSubgoalFailures >= 5 && noProgressSeconds > 1.0f)) {
                rejectCurrentBridgeAndClear();
                return true;
            }
            return false;
        }
    }

    /**
     * Discovers and activates the best non-rejected arterial bridge plan for the given world/entity.
     *
     * @return {@code true} if a valid bridge plan was found and activated on {@code plan}.
     */
    public static boolean discoverBestPlan(WorldGrid worldGrid, Vector2D startLocalPos, Vector2D goalLocalPos,
                                           float entityRadius, float moveSpeed, BridgePlan plan) {
        if (plan == null) {
            return false;
        }
        List<BridgeCandidate> candidates = findTopBridgeCandidates(
                worldGrid, startLocalPos, goalLocalPos, entityRadius, MAX_RANKED_CANDIDATES, plan);
        if (candidates.isEmpty()) {
            return false;
        }
        plan.activate(candidates.get(0), worldGrid, goalLocalPos, moveSpeed);
        return true;
    }

    public static List<BridgeCandidate> findTopBridgeCandidates(WorldGrid worldGrid,
                                                                Vector2D startLocalPos,
                                                                Vector2D goalLocalPos,
                                                                float entityRadius,
                                                                int maxCandidates) {
        return findTopBridgeCandidates(worldGrid, startLocalPos, goalLocalPos, entityRadius, maxCandidates, null);
    }

    private static final class RawSpan {
        int endAGx;
        int endAGy;
        int endBGx;
        int endBGy;
        int centerGx;
        int centerGy;
        float spanPx;
        int spanTiles;
        boolean horizontal;
    }

    private static final class CoarseWorkspace {
        static final int CELLS = COARSE_GRID_SIZE * COARSE_GRID_SIZE;
        static final int MAX_SPANS = 32;

        final int[] distS = new int[CELLS];
        final int[] distG = new int[CELLS];
        final int[] parS = new int[CELLS];
        final int[] parG = new int[CELLS];
        final int[] qS = new int[CELLS];
        final int[] qG = new int[CELLS];
        final byte[] cellLand = new byte[CELLS];
        final byte[] edgeH = new byte[CELLS];
        final byte[] edgeV = new byte[CELLS];
        final int[] tmpPathCells = new int[CELLS];
        final List<RawSpan> rawSpans = new ArrayList<>(16);
        final int[] anchorA = new int[MAX_SPANS];
        final int[] anchorB = new int[MAX_SPANS];

        void reset() {
            Arrays.fill(distS, -1);
            Arrays.fill(distG, -1);
            Arrays.fill(parS, -1);
            Arrays.fill(parG, -1);
            Arrays.fill(cellLand, (byte) 0);
            Arrays.fill(edgeH, (byte) 0);
            Arrays.fill(edgeV, (byte) 0);
            rawSpans.clear();
        }
    }

    private static List<BridgeCandidate> findTopBridgeCandidates(WorldGrid worldGrid,
                                                                 Vector2D startLocalPos,
                                                                 Vector2D goalLocalPos,
                                                                 float entityRadius,
                                                                 int maxCandidates,
                                                                 BridgePlan rejectionFilter) {
        if (worldGrid == null || worldGrid.isBounded() || !worldGrid.supportsArterialBridgeHints()
                || startLocalPos == null || goalLocalPos == null || maxCandidates <= 0) {
            return Collections.emptyList();
        }

        totalHintScans.incrementAndGet();

        int startGx = worldGrid.worldToTileX(startLocalPos.x);
        int startGy = worldGrid.worldToTileY(startLocalPos.y);
        int goalGx = worldGrid.worldToTileX(goalLocalPos.x);
        int goalGy = worldGrid.worldToTileY(goalLocalPos.y);

        int midGx = (int) Math.floorDiv((long) startGx + (long) goalGx, 2L);
        int midGy = (int) Math.floorDiv((long) startGy + (long) goalGy, 2L);
        int roadPeriod = Math.max(16, worldGrid.getArterialRoadPeriod());

        CoarseWorkspace ws = COARSE_WORKSPACE.get();
        ws.reset();

        // 1. Scan nearest East-West arterial highways (centerline gy = k * roadPeriod)
        int minKy = Math.floorDiv(midGy - HINT_SCAN_RADIUS_TILES, roadPeriod) - 1;
        int maxKy = Math.floorDiv(midGy + HINT_SCAN_RADIUS_TILES, roadPeriod) + 1;
        for (int ky = minKy; ky <= maxKy; ky++) {
            int hy = ky * roadPeriod;
            if (Math.abs(hy - midGy) > HINT_SCAN_RADIUS_TILES) {
                continue;
            }
            scanArterialLine(worldGrid, true, hy, midGx, entityRadius, rejectionFilter, ws.rawSpans);
        }

        // 2. Scan nearest North-South arterial trails (centerline gx = k * roadPeriod)
        int minKx = Math.floorDiv(midGx - HINT_SCAN_RADIUS_TILES, roadPeriod) - 1;
        int maxKx = Math.floorDiv(midGx + HINT_SCAN_RADIUS_TILES, roadPeriod) + 1;
        for (int kx = minKx; kx <= maxKx; kx++) {
            int hx = kx * roadPeriod;
            if (Math.abs(hx - midGx) > HINT_SCAN_RADIUS_TILES) {
                continue;
            }
            scanArterialLine(worldGrid, false, hx, midGy, entityRadius, rejectionFilter, ws.rawSpans);
        }

        int spanCount = Math.min(ws.rawSpans.size(), CoarseWorkspace.MAX_SPANS);
        if (spanCount == 0) {
            return Collections.emptyList();
        }

        int ox = Math.floorDiv(midGx, COARSE_STEP_TILES) - COARSE_GRID_HALF;
        int oy = Math.floorDiv(midGy, COARSE_STEP_TILES) - COARSE_GRID_HALF;

        int seedS = snapToCoarseLattice(worldGrid, startGx, startGy, ox, oy, ws.cellLand);
        int seedG = snapToCoarseLattice(worldGrid, goalGx, goalGy, ox, oy, ws.cellLand);

        for (int c = 0; c < spanCount; c++) {
            RawSpan rs = ws.rawSpans.get(c);
            ws.anchorA[c] = snapToCoarseLattice(worldGrid, rs.endAGx, rs.endAGy, ox, oy, ws.cellLand);
            ws.anchorB[c] = snapToCoarseLattice(worldGrid, rs.endBGx, rs.endBGy, ox, oy, ws.cellLand);
        }

        runCoarseAlternatingBfs(worldGrid, ox, oy, seedS, seedG, spanCount, ws);

        List<BridgeCandidate> candidates = new ArrayList<>(spanCount);
        for (int c = 0; c < spanCount; c++) {
            RawSpan rs = ws.rawSpans.get(c);
            int cellA = ws.anchorA[c];
            int cellB = ws.anchorB[c];

            Vector2D posA = worldGrid.tileToWorld(rs.endAGx, rs.endAGy);
            Vector2D posB = worldGrid.tileToWorld(rs.endBGx, rs.endBGy);

            BridgeCandidate candAtoB = buildScoredCandidate(
                    ox, oy, seedS, seedG,
                    rs.endAGx, rs.endAGy, rs.endBGx, rs.endBGy,
                    cellA, cellB, posA, posB,
                    startLocalPos, goalLocalPos, rs, ws);
            BridgeCandidate candBtoA = buildScoredCandidate(
                    ox, oy, seedS, seedG,
                    rs.endBGx, rs.endBGy, rs.endAGx, rs.endAGy,
                    cellB, cellA, posB, posA,
                    startLocalPos, goalLocalPos, rs, ws);

            candidates.add((candAtoB.rankScorePx <= candBtoA.rankScorePx) ? candAtoB : candBtoA);
        }

        candidates.sort(Comparator.comparingDouble(BridgeCandidate::getRankScorePx));
        if (candidates.size() > maxCandidates) {
            return new ArrayList<>(candidates.subList(0, maxCandidates));
        }
        return candidates;
    }

    private static BridgeCandidate buildScoredCandidate(int ox, int oy, int seedS, int seedG,
                                                        int appGx, int appGy, int exGx, int exGy,
                                                        int appCell, int exCell,
                                                        Vector2D appPos, Vector2D exPos,
                                                        Vector2D startLocalPos, Vector2D goalLocalPos,
                                                        RawSpan rs, CoarseWorkspace ws) {
        float estEuclidean = startLocalPos.dist(appPos) + rs.spanPx + exPos.dist(goalLocalPos);
        int distApp = (appCell >= 0) ? ws.distS[appCell] : -1;
        int distEx = (exCell >= 0) ? ws.distG[exCell] : -1;

        if (distApp >= 0 && distEx >= 0) {
            float coarseRoutePx = (distApp + distEx + rs.spanTiles) * TileMap.TILE_SIZE;
            float estRoutePx = Math.max(estEuclidean, coarseRoutePx * 0.85f);
            int[] appWp = extractApproachWaypoints(ox, oy, seedS, appCell, ws);
            int[] exWp = extractExitWaypoints(ox, oy, seedG, exCell, ws);
            int appCount = appWp.length / 2;
            int exCount = exWp.length / 2;
            return new BridgeCandidate(
                    appGx, appGy, rs.centerGx, rs.centerGy, exGx, exGy,
                    rs.spanPx, estRoutePx, coarseRoutePx, rs.horizontal,
                    sliceEven(appWp, appCount), sliceOdd(appWp, appCount),
                    sliceEven(exWp, exCount), sliceOdd(exWp, exCount));
        }

        if (distApp >= 0) {
            float rankScorePx = TIER1_START_ONLY_PENALTY_PX
                    + distApp * TileMap.TILE_SIZE + rs.spanPx + exPos.dist(goalLocalPos);
            float estRoutePx = Math.max(estEuclidean,
                    (distApp + rs.spanTiles) * TileMap.TILE_SIZE + exPos.dist(goalLocalPos));
            int[] appWp = extractApproachWaypoints(ox, oy, seedS, appCell, ws);
            int appCount = appWp.length / 2;
            return new BridgeCandidate(
                    appGx, appGy, rs.centerGx, rs.centerGy, exGx, exGy,
                    rs.spanPx, estRoutePx, rankScorePx, rs.horizontal,
                    sliceEven(appWp, appCount), sliceOdd(appWp, appCount),
                    EMPTY_INT_ARRAY, EMPTY_INT_ARRAY);
        }

        return new BridgeCandidate(
                appGx, appGy, rs.centerGx, rs.centerGy, exGx, exGy,
                rs.spanPx, estEuclidean, TIER2_UNCONNECTED_PENALTY_PX + estEuclidean, rs.horizontal);
    }

    private static int[] sliceEven(int[] interleaved, int count) {
        if (count <= 0) return EMPTY_INT_ARRAY;
        int[] out = new int[count];
        for (int i = 0; i < count; i++) out[i] = interleaved[i * 2];
        return out;
    }

    private static int[] sliceOdd(int[] interleaved, int count) {
        if (count <= 0) return EMPTY_INT_ARRAY;
        int[] out = new int[count];
        for (int i = 0; i < count; i++) out[i] = interleaved[i * 2 + 1];
        return out;
    }

    private static int[] extractApproachWaypoints(int ox, int oy, int seedS, int appCell, CoarseWorkspace ws) {
        if (seedS < 0 || appCell < 0 || seedS == appCell) {
            return EMPTY_INT_ARRAY;
        }
        int len = 0;
        int curr = appCell;
        while (curr >= 0 && len < CoarseWorkspace.CELLS) {
            ws.tmpPathCells[len++] = curr;
            if (curr == seedS) {
                break;
            }
            curr = ws.parS[curr];
        }
        if (curr != seedS || len <= 2) {
            return EMPTY_INT_ARRAY;
        }
        // Reverse in place to Start -> Approach order
        for (int i = 0, j = len - 1; i < j; i++, j--) {
            int tmp = ws.tmpPathCells[i];
            ws.tmpPathCells[i] = ws.tmpPathCells[j];
            ws.tmpPathCells[j] = tmp;
        }
        return sampleIntermediateLatticeWaypoints(ox, oy, ws.tmpPathCells, len);
    }

    private static int[] extractExitWaypoints(int ox, int oy, int seedG, int exCell, CoarseWorkspace ws) {
        if (seedG < 0 || exCell < 0 || seedG == exCell) {
            return EMPTY_INT_ARRAY;
        }
        // parG parents step from exCell directly toward seedG (Exit -> Goal order without reversing)
        int len = 0;
        int curr = exCell;
        while (curr >= 0 && len < CoarseWorkspace.CELLS) {
            ws.tmpPathCells[len++] = curr;
            if (curr == seedG) {
                break;
            }
            curr = ws.parG[curr];
        }
        if (curr != seedG || len <= 2) {
            return EMPTY_INT_ARRAY;
        }
        return sampleIntermediateLatticeWaypoints(ox, oy, ws.tmpPathCells, len);
    }

    private static int[] sampleIntermediateLatticeWaypoints(int ox, int oy, int[] cells, int len) {
        int count = (len - 2) / COARSE_WAYPOINT_STRIDE_CELLS;
        if (count <= 0) {
            return EMPTY_INT_ARRAY;
        }
        int[] interleaved = new int[count * 2];
        int outIdx = 0;
        for (int i = COARSE_WAYPOINT_STRIDE_CELLS; i < len - 1 && outIdx < count; i += COARSE_WAYPOINT_STRIDE_CELLS) {
            int cell = cells[i];
            int cx = cell % COARSE_GRID_SIZE;
            int cy = cell / COARSE_GRID_SIZE;
            interleaved[outIdx * 2] = (ox + cx) * COARSE_STEP_TILES;
            interleaved[outIdx * 2 + 1] = (oy + cy) * COARSE_STEP_TILES;
            outIdx++;
        }
        return (outIdx == count) ? interleaved : Arrays.copyOf(interleaved, outIdx * 2);
    }

    private static void runCoarseAlternatingBfs(WorldGrid worldGrid, int ox, int oy,
                                                int seedS, int seedG, int spanCount, CoarseWorkspace ws) {
        int hS = 0, tS = 0;
        int hG = 0, tG = 0;
        if (seedS >= 0) {
            ws.distS[seedS] = 0;
            ws.parS[seedS] = seedS;
            ws.qS[tS++] = seedS;
        }
        if (seedG >= 0) {
            ws.distG[seedG] = 0;
            ws.parG[seedG] = seedG;
            ws.qG[tG++] = seedG;
        }

        int expS = 0;
        int expG = 0;
        int totalExp = 0;
        int bestTier0CostTiles = Integer.MAX_VALUE;

        while ((hS < tS && expS < COARSE_MAX_EXPANSIONS_PER_SIDE)
                || (hG < tG && expG < COARSE_MAX_EXPANSIONS_PER_SIDE)) {
            int frontS = (hS < tS && expS < COARSE_MAX_EXPANSIONS_PER_SIDE)
                    ? ws.distS[ws.qS[hS]] : Integer.MAX_VALUE;
            int frontG = (hG < tG && expG < COARSE_MAX_EXPANSIONS_PER_SIDE)
                    ? ws.distG[ws.qG[hG]] : Integer.MAX_VALUE;

            if (frontS >= bestTier0CostTiles && frontG >= bestTier0CostTiles) {
                break;
            }

            if (frontS <= frontG) {
                int u = ws.qS[hS++];
                expS++;
                tS = expandCoarseNode(worldGrid, ox, oy, u, ws.distS, ws.parS, ws.qS, tS, ws);
            } else {
                int u = ws.qG[hG++];
                expG++;
                tG = expandCoarseNode(worldGrid, ox, oy, u, ws.distG, ws.parG, ws.qG, tG, ws);
            }

            totalExp++;
            if ((totalExp & 31) == 0) {
                bestTier0CostTiles = computeBestTier0CostTiles(bestTier0CostTiles, spanCount, ws);
            }
        }
    }

    private static int expandCoarseNode(WorldGrid worldGrid, int ox, int oy, int u,
                                        int[] dist, int[] par, int[] q, int tail, CoarseWorkspace ws) {
        int du = dist[u];
        int ux = u % COARSE_GRID_SIZE;
        int uy = u / COARSE_GRID_SIZE;

        for (int dir = 0; dir < 4; dir++) {
            int vx = ux + COARSE_DX[dir];
            int vy = uy + COARSE_DY[dir];
            if (vx < 0 || vx >= COARSE_GRID_SIZE || vy < 0 || vy >= COARSE_GRID_SIZE) {
                continue;
            }
            int v = vy * COARSE_GRID_SIZE + vx;
            if (dist[v] != -1) {
                continue;
            }
            if (!isCoarseEdgeOpen(worldGrid, ox, oy, ux, uy, vx, vy, ws.cellLand, ws.edgeH, ws.edgeV)) {
                continue;
            }
            dist[v] = du + COARSE_STEP_TILES;
            par[v] = u;
            q[tail++] = v;
        }
        return tail;
    }

    private static int computeBestTier0CostTiles(int currentBest, int spanCount, CoarseWorkspace ws) {
        int best = currentBest;
        for (int c = 0; c < spanCount; c++) {
            int cellA = ws.anchorA[c];
            int cellB = ws.anchorB[c];
            if (cellA < 0 || cellB < 0) {
                continue;
            }
            int spanTiles = ws.rawSpans.get(c).spanTiles;
            int dSA = ws.distS[cellA];
            int dGB = ws.distG[cellB];
            if (dSA >= 0 && dGB >= 0) {
                int cost = dSA + dGB + spanTiles;
                if (cost < best) {
                    best = cost;
                }
            }
            int dSB = ws.distS[cellB];
            int dGA = ws.distG[cellA];
            if (dSB >= 0 && dGA >= 0) {
                int cost = dSB + dGA + spanTiles;
                if (cost < best) {
                    best = cost;
                }
            }
        }
        return best;
    }

    private static boolean isCoarseLandTile(WorldGrid worldGrid, int gx, int gy) {
        TileType tile = peekTile(worldGrid, gx, gy);
        return tile != null && !tile.isSolid() && !tile.isBridge();
    }

    private static boolean isLatticeCellLand(WorldGrid worldGrid, int ox, int oy,
                                             int cx, int cy, byte[] cellLand) {
        if (cx < 0 || cx >= COARSE_GRID_SIZE || cy < 0 || cy >= COARSE_GRID_SIZE) {
            return false;
        }
        int idx = cy * COARSE_GRID_SIZE + cx;
        byte cached = cellLand[idx];
        if (cached != 0) {
            return cached == 2;
        }
        int gx = (ox + cx) * COARSE_STEP_TILES;
        int gy = (oy + cy) * COARSE_STEP_TILES;
        boolean land = isCoarseLandTile(worldGrid, gx, gy);
        cellLand[idx] = (byte) (land ? 2 : 1);
        return land;
    }

    private static boolean isCoarseEdgeOpen(WorldGrid worldGrid, int ox, int oy,
                                            int ux, int uy, int vx, int vy,
                                            byte[] cellLand, byte[] edgeH, byte[] edgeV) {
        if (!isLatticeCellLand(worldGrid, ox, oy, vx, vy, cellLand)) {
            return false;
        }
        if (uy == vy) {
            int minCx = Math.min(ux, vx);
            int eIdx = uy * COARSE_GRID_SIZE + minCx;
            byte cached = edgeH[eIdx];
            if (cached != 0) {
                return cached == 2;
            }
            int baseGx = (ox + minCx) * COARSE_STEP_TILES;
            int gy = (oy + uy) * COARSE_STEP_TILES;
            boolean open = true;
            for (int step = 1; step < COARSE_STEP_TILES; step++) {
                if (!isCoarseLandTile(worldGrid, baseGx + step, gy)) {
                    open = false;
                    break;
                }
            }
            edgeH[eIdx] = (byte) (open ? 2 : 1);
            return open;
        } else {
            int minCy = Math.min(uy, vy);
            int eIdx = minCy * COARSE_GRID_SIZE + ux;
            byte cached = edgeV[eIdx];
            if (cached != 0) {
                return cached == 2;
            }
            int gx = (ox + ux) * COARSE_STEP_TILES;
            int baseGy = (oy + minCy) * COARSE_STEP_TILES;
            boolean open = true;
            for (int step = 1; step < COARSE_STEP_TILES; step++) {
                if (!isCoarseLandTile(worldGrid, gx, baseGy + step)) {
                    open = false;
                    break;
                }
            }
            edgeV[eIdx] = (byte) (open ? 2 : 1);
            return open;
        }
    }

    private static int snapToCoarseLattice(WorldGrid worldGrid, int gx, int gy,
                                           int ox, int oy, byte[] cellLand) {
        int baseCx = Math.floorDiv(gx, COARSE_STEP_TILES) - ox;
        int baseCy = Math.floorDiv(gy, COARSE_STEP_TILES) - oy;

        int bestCell = -1;
        int bestDistSq = Integer.MAX_VALUE;

        // First test the 4 enclosing lattice corners dx in [0..1], dy in [0..1]
        for (int dy = 0; dy <= 1; dy++) {
            for (int dx = 0; dx <= 1; dx++) {
                int cx = baseCx + dx;
                int cy = baseCy + dy;
                if (!isLatticeCellLand(worldGrid, ox, oy, cx, cy, cellLand)) {
                    continue;
                }
                int lx = (ox + cx) * COARSE_STEP_TILES;
                int ly = (oy + cy) * COARSE_STEP_TILES;
                int dSq = (lx - gx) * (lx - gx) + (ly - gy) * (ly - gy);
                if (dSq < bestDistSq && isLSegmentLand(worldGrid, gx, gy, lx, ly)) {
                    bestDistSq = dSq;
                    bestCell = cy * COARSE_GRID_SIZE + cx;
                }
            }
        }
        if (bestCell >= 0) {
            return bestCell;
        }

        // Fallback ring [-1..2] around the enclosing cell
        for (int dy = -1; dy <= 2; dy++) {
            for (int dx = -1; dx <= 2; dx++) {
                if (dx >= 0 && dx <= 1 && dy >= 0 && dy <= 1) {
                    continue;
                }
                int cx = baseCx + dx;
                int cy = baseCy + dy;
                if (!isLatticeCellLand(worldGrid, ox, oy, cx, cy, cellLand)) {
                    continue;
                }
                int lx = (ox + cx) * COARSE_STEP_TILES;
                int ly = (oy + cy) * COARSE_STEP_TILES;
                int dSq = (lx - gx) * (lx - gx) + (ly - gy) * (ly - gy);
                if (dSq < bestDistSq && isLSegmentLand(worldGrid, gx, gy, lx, ly)) {
                    bestDistSq = dSq;
                    bestCell = cy * COARSE_GRID_SIZE + cx;
                }
            }
        }
        return bestCell;
    }

    private static boolean isLSegmentLand(WorldGrid worldGrid, int x0, int y0, int x1, int y1) {
        if (isAxisSegmentLand(worldGrid, x0, y0, x1, y0)
                && isAxisSegmentLand(worldGrid, x1, y0, x1, y1)) {
            return true;
        }
        return isAxisSegmentLand(worldGrid, x0, y0, x0, y1)
                && isAxisSegmentLand(worldGrid, x0, y1, x1, y1);
    }

    private static boolean isAxisSegmentLand(WorldGrid worldGrid, int x0, int y0, int x1, int y1) {
        int stepX = Integer.compare(x1, x0);
        int stepY = Integer.compare(y1, y0);
        int x = x0;
        int y = y0;
        while (true) {
            if (!isCoarseLandTile(worldGrid, x, y)) {
                return false;
            }
            if (x == x1 && y == y1) {
                return true;
            }
            x += stepX;
            y += stepY;
        }
    }

    private static void scanArterialLine(WorldGrid worldGrid, boolean horizontal, int fixedCoord, int midCoord,
                                         float entityRadius, BridgePlan rejectionFilter,
                                         List<RawSpan> out) {
        int scanMin = midCoord - HINT_SCAN_RADIUS_TILES;
        int scanMax = midCoord + HINT_SCAN_RADIUS_TILES;

        int cursor = scanMin;
        while (cursor <= scanMax) {
            TileType tile = horizontal
                    ? peekTile(worldGrid, cursor, fixedCoord)
                    : peekTile(worldGrid, fixedCoord, cursor);
            if (tile == null || !tile.isBridge()) {
                cursor++;
                continue;
            }

            int runStart = cursor;
            int runEnd = cursor;

            // If bridge starts at scan boundary, extend backward to capture complete span
            if (runStart == scanMin) {
                for (int ext = 1; ext <= RUN_EXTENSION_LIMIT_TILES; ext++) {
                    TileType prev = horizontal
                            ? peekTile(worldGrid, runStart - 1, fixedCoord)
                            : peekTile(worldGrid, fixedCoord, runStart - 1);
                    if (prev != null && prev.isBridge()) {
                        runStart--;
                    } else {
                        break;
                    }
                }
            }

            // Advance forward through contiguous bridge tiles (extending past scanMax if needed)
            int forwardLimit = scanMax + RUN_EXTENSION_LIMIT_TILES;
            while (runEnd + 1 <= forwardLimit) {
                TileType next = horizontal
                        ? peekTile(worldGrid, runEnd + 1, fixedCoord)
                        : peekTile(worldGrid, fixedCoord, runEnd + 1);
                if (next != null && next.isBridge()) {
                    runEnd++;
                } else {
                    break;
                }
            }

            cursor = runEnd + 1;

            int runLen = runEnd - runStart + 1;
            if (runLen < MIN_BRIDGE_SPAN_TILES) {
                continue;
            }

            int centerCoord = runStart + (runLen / 2);
            int centerGx = horizontal ? centerCoord : fixedCoord;
            int centerGy = horizontal ? fixedCoord : centerCoord;
            long bridgeKey = packTileKey(centerGx, centerGy);
            if (rejectionFilter != null && rejectionFilter.isBridgeRejected(bridgeKey)) {
                continue;
            }

            if (!hasBridgeSpanClearance(worldGrid, horizontal, fixedCoord, runStart, runEnd, entityRadius)) {
                continue;
            }

            int[] endA = findLandingAnchor(worldGrid, horizontal, fixedCoord, runStart - 1, -1, entityRadius);
            if (endA == null) {
                continue;
            }
            int[] endB = findLandingAnchor(worldGrid, horizontal, fixedCoord, runEnd + 1, 1, entityRadius);
            if (endB == null) {
                continue;
            }

            if (out.size() >= CoarseWorkspace.MAX_SPANS) {
                return;
            }
            Vector2D posA = worldGrid.tileToWorld(endA[0], endA[1]);
            Vector2D posB = worldGrid.tileToWorld(endB[0], endB[1]);
            float spanPx = posA.dist(posB);

            RawSpan rs = new RawSpan();
            rs.endAGx = endA[0];
            rs.endAGy = endA[1];
            rs.endBGx = endB[0];
            rs.endBGy = endB[1];
            rs.centerGx = centerGx;
            rs.centerGy = centerGy;
            rs.spanPx = spanPx;
            rs.spanTiles = Math.max(MIN_BRIDGE_SPAN_TILES, Math.round(spanPx / TileMap.TILE_SIZE));
            rs.horizontal = horizontal;
            out.add(rs);
        }
    }

    /**
     * Checks full lateral band [-3..+3] perpendicular tiles around the bridge centerline
     * along every bridge tile using {@link CollisionUtils#checkCircleVsAABB}.
     */
    private static boolean hasBridgeSpanClearance(WorldGrid worldGrid, boolean horizontal, int fixedCoord,
                                                  int runStart, int runEnd, float entityRadius) {
        for (int c = runStart; c <= runEnd; c++) {
            int gx = horizontal ? c : fixedCoord;
            int gy = horizontal ? fixedCoord : c;
            if (!hasLaneClearanceAtTile(worldGrid, horizontal, gx, gy, entityRadius)) {
                return false;
            }
        }
        return true;
    }

    private static boolean hasLaneClearanceAtTile(WorldGrid worldGrid, boolean horizontal,
                                                  int centerGx, int centerGy, float entityRadius) {
        float tileSize = TileMap.TILE_SIZE;
        float circleX = centerGx * tileSize + (tileSize * 0.5f);
        float circleY = centerGy * tileSize + (tileSize * 0.5f);

        for (int offset = -LATERAL_CLEARANCE_HALF_BAND; offset <= LATERAL_CLEARANCE_HALF_BAND; offset++) {
            int tx = horizontal ? centerGx : (centerGx + offset);
            int ty = horizontal ? (centerGy + offset) : centerGy;
            TileType tile = peekTile(worldGrid, tx, ty);
            if (tile == null || tile.isSolid()) {
                float rectX = tx * tileSize;
                float rectY = ty * tileSize;
                if (CollisionUtils.checkCircleVsAABB(circleX, circleY, entityRadius,
                        rectX, rectY, tileSize, tileSize)) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * Verifies a walkable non-bridge land anchor immediately off a bridge end.
     * Checks lateral offsets on the centerline landing if blocked, and rejects severed ends terminating in water.
     */
    private static int[] findLandingAnchor(WorldGrid worldGrid, boolean horizontal, int fixedCoord,
                                           int primaryCoord, int outwardStep, float entityRadius) {
        boolean anyWalkableLandAtPrimary = false;
        for (int latOffset : LANDING_LATERAL_OFFSETS) {
            int gx = horizontal ? primaryCoord : (fixedCoord + latOffset);
            int gy = horizontal ? (fixedCoord + latOffset) : primaryCoord;
            TileType tile = peekTile(worldGrid, gx, gy);
            if (tile != null && !tile.isSolid() && !tile.isBridge()) {
                anyWalkableLandAtPrimary = true;
                if (hasLaneClearanceAtTile(worldGrid, horizontal, gx, gy, entityRadius)) {
                    return new int[]{ gx, gy };
                }
            }
        }
        // Only step one tile further onto bank if primaryCoord itself had non-solid land (never jump over a water cut)
        if (!anyWalkableLandAtPrimary) {
            return null;
        }
        int secondaryCoord = primaryCoord + outwardStep;
        for (int latOffset : LANDING_LATERAL_OFFSETS) {
            int gx = horizontal ? secondaryCoord : (fixedCoord + latOffset);
            int gy = horizontal ? (fixedCoord + latOffset) : secondaryCoord;
            TileType tile = peekTile(worldGrid, gx, gy);
            if (tile != null && !tile.isSolid() && !tile.isBridge()) {
                if (hasLaneClearanceAtTile(worldGrid, horizontal, gx, gy, entityRadius)) {
                    return new int[]{ gx, gy };
                }
            }
        }
        return null;
    }
}
