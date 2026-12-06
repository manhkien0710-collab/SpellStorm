package com.spellstorm.core;

import com.spellstorm.desktop.DesktopLauncher;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;

/**
 * Bounded opt-in diagnostic recorder activated only by {@code --trace-pacing}
 * to separate raw delta, LibGDX delta, clamped simulation delta, monotonic wall-clock,
 * session PLAYING vs UI-freeze durations, phase timings, GC pauses, and window focus/iconify events
 * without altering normal game pacing or telemetry contracts.
 */
public final class PacingTraceRecorder {

    public enum SessionBucket {
        START,
        PLAYING,
        PAUSED,
        MODAL_BLOCKED,
        LEVEL_UP,
        GAME_OVER
    }

    private static final int MAX_SAMPLES = 16_384;
    private static final int MAX_EVENTS = 48;
    private static final double STALL_33MS = 100.0 / 3.0;
    private static final double STALL_50MS = 50.0;
    private static final double STALL_100MS = 100.0;
    private static final double STALL_250MS = 250.0;

    private final long windowStartNanos;
    private long prevFrameEndNanos;
    private long currentFrameStartNanos = -1L;

    // Phase breakdown accumulators inside active render frames
    private long currentUpdateNanos = 0L;
    private long currentWorldDrawNanos = 0L;
    private long currentUiDrawNanos = 0L;
    private boolean currentFramePhaseRecorded = false;

    private long frames = 0L;
    private double rawDeltaSumSec = 0.0;
    private double gdxDeltaSumSec = 0.0;
    private double appClampedDtSumSec = 0.0;
    private double clampedOverflowSec = 0.0;
    private long rawClampCount = 0L;
    private long gdxClampCount = 0L;
    private double firstFrameGapMs = -1.0;

    // Bounded step wall sample buffer (ms) for percentile analysis
    private final float[] stepWallSamplesMs = new float[MAX_SAMPLES];
    private int stepSampleCount = 0;

    // Foreground vs Background split
    private Boolean windowFocused = null;
    private Boolean windowIconified = null;
    private long focusLostCount = 0L;
    private long focusGainedCount = 0L;
    private long iconifyCount = 0L;
    private long restoreCount = 0L;
    private long appPauseCount = 0L;
    private long appResumeCount = 0L;

    private final BucketMetrics fgMetrics = new BucketMetrics();
    private final BucketMetrics bgMetrics = new BucketMetrics();
    private final BucketMetrics unknownMetrics = new BucketMetrics();

    // GameSession state breakdown & restart tracking
    private final EnumMap<SessionBucket, StateAccumulator> stateAccumulators = new EnumMap<>(SessionBucket.class);
    private SessionBucket lastBucket = null;
    private float prevSessionElapsed = 0.0f;
    private double cumulativeSessionPlayingSec = 0.0;
    private float lastSessionElapsed = 0.0f;
    private int restartCount = 0;
    private int levelUpEntries = 0;
    private int gameOverEntries = 0;
    private int pauseEntries = 0;

    // GC baseline
    private long startGcCount = 0L;
    private long startGcTimeMs = 0L;

    private final List<String> traceEvents = new ArrayList<>(MAX_EVENTS);
    private String worstStallDetail = "none";
    private double worstStepMs = 0.0;

    public PacingTraceRecorder(long startNanos) {
        this.windowStartNanos = startNanos;
        this.prevFrameEndNanos = startNanos;
        for (SessionBucket b : SessionBucket.values()) {
            stateAccumulators.put(b, new StateAccumulator());
        }
        GcTotals gc = readGcTotals();
        this.startGcCount = gc.count;
        this.startGcTimeMs = gc.timeMs;
    }

    public void setInitialWindowState(boolean focused, boolean iconified) {
        this.windowFocused = focused;
        this.windowIconified = iconified;
    }

    public void beginFrame(long frameStartNanos) {
        this.currentFrameStartNanos = frameStartNanos;
        this.currentUpdateNanos = 0L;
        this.currentWorldDrawNanos = 0L;
        this.currentUiDrawNanos = 0L;
        this.currentFramePhaseRecorded = false;
    }

    public void recordScreenPhases(long updateNanos, long worldDrawNanos, long uiDrawNanos) {
        this.currentUpdateNanos = Math.max(0L, updateNanos);
        this.currentWorldDrawNanos = Math.max(0L, worldDrawNanos);
        this.currentUiDrawNanos = Math.max(0L, uiDrawNanos);
        this.currentFramePhaseRecorded = true;
    }

    public void endFrame(long frameEndNanos,
                         float rawDelta,
                         float gdxDelta,
                         float clampedDt,
                         long stepWallNanos,
                         GameSession session) {
        frames++;
        double stepWallMs = stepWallNanos / 1_000_000.0;
        double gapOutsideMs = (currentFrameStartNanos >= prevFrameEndNanos)
                ? (currentFrameStartNanos - prevFrameEndNanos) / 1_000_000.0
                : stepWallMs;
        double renderBodyMs = (currentFrameStartNanos >= 0L && frameEndNanos >= currentFrameStartNanos)
                ? (frameEndNanos - currentFrameStartNanos) / 1_000_000.0
                : 0.0;

        if (frames == 1L) {
            firstFrameGapMs = gapOutsideMs;
            addEvent(String.format(Locale.ROOT,
                    "first-frame: t=%.3fs gapOutside=%.2fms renderBody=%.2fms focused=%s iconified=%s",
                    relSec(frameEndNanos), gapOutsideMs, renderBodyMs, windowFocused, windowIconified));
        }

        double safeRaw = Math.max(0.0, rawDelta);
        double safeGdx = Math.max(0.0, gdxDelta);
        double safeClamped = Math.max(0.0, clampedDt);
        rawDeltaSumSec += safeRaw;
        gdxDeltaSumSec += safeGdx;
        appClampedDtSumSec += safeClamped;
        if (safeRaw > 0.100001) {
            rawClampCount++;
        }
        if (safeGdx > 0.100001) {
            gdxClampCount++;
            clampedOverflowSec += (safeGdx - safeClamped);
        }

        if (stepSampleCount < MAX_SAMPLES) {
            stepWallSamplesMs[stepSampleCount++] = (float) stepWallMs;
        }

        BucketMetrics focusBucket = (windowFocused == null)
                ? unknownMetrics
                : (windowFocused ? fgMetrics : bgMetrics);
        focusBucket.record(stepWallMs, gapOutsideMs, renderBodyMs);

        SessionBucket bucket = classifySession(session);
        if (bucket != lastBucket) {
            if (bucket == SessionBucket.LEVEL_UP) {
                levelUpEntries++;
            } else if (bucket == SessionBucket.GAME_OVER) {
                gameOverEntries++;
            } else if (bucket == SessionBucket.PAUSED || bucket == SessionBucket.MODAL_BLOCKED) {
                pauseEntries++;
            }
            addEvent(String.format(Locale.ROOT,
                    "state %s->%s at wall=%.3fs appDt=%.3fs sessionClock=%.3fs focused=%s",
                    lastBucket, bucket, relSec(frameEndNanos), appClampedDtSumSec,
                    session != null ? session.getMatchElapsed() : 0f, windowFocused));
            lastBucket = bucket;
        }

        if (session != null) {
            float curSess = session.getMatchElapsed();
            if (curSess + 1e-4f < prevSessionElapsed) {
                restartCount++;
                cumulativeSessionPlayingSec += curSess;
                addEvent(String.format(Locale.ROOT,
                        "restart #%d detected at wall=%.3fs (prevSession=%.3fs -> curSession=%.3fs)",
                        restartCount, relSec(frameEndNanos), prevSessionElapsed, curSess));
            } else if (curSess > prevSessionElapsed) {
                cumulativeSessionPlayingSec += (curSess - prevSessionElapsed);
            }
            prevSessionElapsed = curSess;
            lastSessionElapsed = curSess;
        }

        StateAccumulator acc = stateAccumulators.get(bucket);
        acc.frames++;
        acc.wallSec += (stepWallNanos / 1_000_000_000.0);
        acc.appDtSec += safeClamped;

        boolean notableSlowFrame = (Boolean.TRUE.equals(windowFocused) && stepWallMs > STALL_33MS)
                || stepWallMs > STALL_100MS;
        if (notableSlowFrame || stepWallMs > worstStepMs) {
            String detail = formatSlowFrameDetail(frames, frameEndNanos, stepWallMs, gapOutsideMs,
                    renderBodyMs, safeRaw * 1000.0, safeGdx * 1000.0, safeClamped * 1000.0, bucket);
            if (stepWallMs > worstStepMs) {
                worstStepMs = stepWallMs;
                worstStallDetail = detail;
            }
            if (notableSlowFrame) {
                addEvent(detail);
            }
        }

        this.prevFrameEndNanos = frameEndNanos;
    }

    public void onWindowCreated(long nowNanos, boolean focused, boolean iconified) {
        this.windowFocused = focused;
        this.windowIconified = iconified;
        addEvent(String.format(Locale.ROOT,
                "window-created at wall=%.3fs focused=%s iconified=%s",
                relSec(nowNanos), focused, iconified));
    }

    public void onWindowFocusChanged(long nowNanos, boolean focused) {
        this.windowFocused = focused;
        if (focused) {
            focusGainedCount++;
        } else {
            focusLostCount++;
        }
        addEvent(String.format(Locale.ROOT,
                "window-focus=%s at wall=%.3fs (frame=%d)", focused, relSec(nowNanos), frames));
    }

    public void onWindowIconified(long nowNanos, boolean iconified) {
        this.windowIconified = iconified;
        if (iconified) {
            iconifyCount++;
        } else {
            restoreCount++;
        }
        addEvent(String.format(Locale.ROOT,
                "window-iconified=%s at wall=%.3fs (frame=%d)", iconified, relSec(nowNanos), frames));
    }

    public void onAppPause(long nowNanos) {
        appPauseCount++;
        addEvent(String.format(Locale.ROOT,
                "app-pause at wall=%.3fs (frame=%d focused=%s iconified=%s)",
                relSec(nowNanos), frames, windowFocused, windowIconified));
    }

    public void onAppResume(long nowNanos, double pausedSegmentSec) {
        appResumeCount++;
        addEvent(String.format(Locale.ROOT,
                "app-resume at wall=%.3fs (pausedFor=%.3fs, frame=%d)",
                relSec(nowNanos), pausedSegmentSec, frames));
    }

    public String formatReport(SpellStormGame.RuntimeTelemetrySnapshot snap) {
        GcTotals endGc = readGcTotals();
        long gcDeltaCount = Math.max(0L, endGc.count - startGcCount);
        long gcDeltaTimeMs = Math.max(0L, endGc.timeMs - startGcTimeMs);
        Runtime rt = Runtime.getRuntime();
        double heapUsedMb = (rt.totalMemory() - rt.freeMemory()) / (1024.0 * 1024.0);

        double p50 = percentile(50.0);
        double p95 = percentile(95.0);
        double p99 = percentile(99.0);
        double pMax = percentile(100.0);

        StringBuilder sb = new StringBuilder(1024);
        sb.append("[PacingTrace] ===== SS-028 Diagnostic Trace =====\n");
        sb.append(String.format(Locale.ROOT,
                "[PacingTrace] WindowEnv: foregroundTargetFPS=%d, idleFPS=30, vsync=config | focusLost=%d focusGained=%d iconify=%d restore=%d appPause=%d appResume=%d finalFocused=%s finalIconified=%s firstFrameGapMs=%.2f\n",
                DesktopLauncher.TARGET_FPS, focusLostCount, focusGainedCount, iconifyCount, restoreCount,
                appPauseCount, appResumeCount, windowFocused, windowIconified, firstFrameGapMs));
        sb.append(String.format(Locale.ROOT,
                "[PacingTrace] Clocks: frames=%d, rawDeltaSum=%.3fs, gdxDeltaSum=%.3fs, appClampedDtSum=%.3fs, sessionPlayingCurrent=%.3fs, sessionPlayingCumulative=%.3fs, clampedOverflowLost=%.3fs (rawClamps=%d, gdxClamps=%d), wallActive=%.3fs, pausedExcluded=%.3fs, wallTotal=%.3fs\n",
                frames, rawDeltaSumSec, gdxDeltaSumSec, appClampedDtSumSec,
                lastSessionElapsed, cumulativeSessionPlayingSec, clampedOverflowSec,
                rawClampCount, gdxClampCount,
                snap.getActiveWallSeconds(), snap.getPausedExcludedSeconds(), snap.getTotalWallWindowSeconds()));
        sb.append(String.format(Locale.ROOT,
                "[PacingTrace] StepWallMs (n=%d sampled): p50=%.2fms, p95=%.2fms, p99=%.2fms, max=%.2fms | worst=(%s)\n",
                stepSampleCount, p50, p95, p99, pMax, worstStallDetail));
        sb.append(String.format(Locale.ROOT,
                "[PacingTrace] Foreground(focused=true): %s\n", fgMetrics.format()));
        sb.append(String.format(Locale.ROOT,
                "[PacingTrace] Background(focused=false): %s\n", bgMetrics.format()));
        if (unknownMetrics.frames > 0L) {
            sb.append(String.format(Locale.ROOT,
                    "[PacingTrace] FocusUnknown: %s\n", unknownMetrics.format()));
        }
        sb.append(String.format(Locale.ROOT,
                "[PacingTrace] SessionStates: levelUpEntries=%d, gameOverEntries=%d, pauseEntries=%d, restarts=%d | ",
                levelUpEntries, gameOverEntries, pauseEntries, restartCount));
        boolean first = true;
        for (SessionBucket b : SessionBucket.values()) {
            StateAccumulator acc = stateAccumulators.get(b);
            if (!first) {
                sb.append(", ");
            }
            first = false;
            sb.append(String.format(Locale.ROOT, "%s[frames=%d wall=%.3fs dt=%.3fs]",
                    b.name(), acc.frames, acc.wallSec, acc.appDtSec));
        }
        sb.append('\n');
        sb.append(String.format(Locale.ROOT,
                "[PacingTrace] JVM GC: countDelta=%d, gcTimeDelta=%dms, currentHeapUsed=%.1fMB\n",
                gcDeltaCount, gcDeltaTimeMs, heapUsedMb));
        sb.append("[PacingTrace] Events (").append(traceEvents.size()).append("):\n");
        for (String ev : traceEvents) {
            sb.append("  - ").append(ev).append('\n');
        }
        sb.append("[PacingTrace] ===================================");
        return sb.toString();
    }

    private String formatSlowFrameDetail(long frameIdx,
                                         long frameEndNanos,
                                         double stepWallMs,
                                         double gapOutsideMs,
                                         double renderBodyMs,
                                         double rawMs,
                                         double gdxMs,
                                         double clampedMs,
                                         SessionBucket bucket) {
        String phasePart = currentFramePhaseRecorded
                ? String.format(Locale.ROOT, "gapOut=%.2fms body=%.2fms(upd=%.2fms world=%.2fms ui=%.2fms)",
                        gapOutsideMs, renderBodyMs,
                        currentUpdateNanos / 1_000_000.0,
                        currentWorldDrawNanos / 1_000_000.0,
                        currentUiDrawNanos / 1_000_000.0)
                : String.format(Locale.ROOT, "gapOut=%.2fms body=%.2fms", gapOutsideMs, renderBodyMs);
        return String.format(Locale.ROOT,
                "slow frame=%d t=%.3fs stepWall=%.2fms [%s] rawDt=%.2fms gdxDt=%.2fms clamped=%.2fms state=%s focused=%s iconified=%s",
                frameIdx, relSec(frameEndNanos), stepWallMs, phasePart,
                rawMs, gdxMs, clampedMs, bucket, windowFocused, windowIconified);
    }

    private static SessionBucket classifySession(GameSession session) {
        if (session == null) {
            return SessionBucket.START;
        }
        if (session.isStartScreen()) {
            return SessionBucket.START;
        }
        if (session.isGameOver()) {
            return SessionBucket.GAME_OVER;
        }
        if (session.isLevelUpOpen()) {
            return SessionBucket.LEVEL_UP;
        }
        if (session.isPaused()) {
            return SessionBucket.PAUSED;
        }
        if (session.isExternalOverlayBlocking()) {
            return SessionBucket.MODAL_BLOCKED;
        }
        return SessionBucket.PLAYING;
    }

    private double relSec(long nanos) {
        return Math.max(0L, nanos - windowStartNanos) / 1_000_000_000.0;
    }

    private void addEvent(String line) {
        if (traceEvents.size() < MAX_EVENTS) {
            traceEvents.add(line);
        }
    }

    private double percentile(double p) {
        if (stepSampleCount <= 0) {
            return 0.0;
        }
        float[] copy = Arrays.copyOf(stepWallSamplesMs, stepSampleCount);
        Arrays.sort(copy);
        if (p >= 100.0) {
            return copy[copy.length - 1];
        }
        int idx = (int) Math.min(copy.length - 1, Math.max(0, Math.floor((p / 100.0) * (copy.length - 1))));
        return copy[idx];
    }

    private static GcTotals readGcTotals() {
        long count = 0L;
        long time = 0L;
        try {
            for (GarbageCollectorMXBean bean : ManagementFactory.getGarbageCollectorMXBeans()) {
                long c = bean.getCollectionCount();
                long t = bean.getCollectionTime();
                if (c > 0) {
                    count += c;
                }
                if (t > 0) {
                    time += t;
                }
            }
        } catch (Throwable ignored) {
        }
        return new GcTotals(count, time);
    }

    private record GcTotals(long count, long timeMs) {}

    private static final class StateAccumulator {
        long frames;
        double wallSec;
        double appDtSec;
    }

    private static final class BucketMetrics {
        long frames;
        double wallSec;
        double gapOutsideSumMs;
        double renderBodySumMs;
        double maxStepMs;
        long over33ms;
        long over50ms;
        long over100ms;
        long over250ms;

        void record(double stepMs, double gapOutsideMs, double renderBodyMs) {
            frames++;
            wallSec += (stepMs / 1000.0);
            gapOutsideSumMs += gapOutsideMs;
            renderBodySumMs += renderBodyMs;
            if (stepMs > maxStepMs) {
                maxStepMs = stepMs;
            }
            if (stepMs > STALL_33MS) {
                over33ms++;
            }
            if (stepMs > STALL_50MS) {
                over50ms++;
            }
            if (stepMs > STALL_100MS) {
                over100ms++;
            }
            if (stepMs > STALL_250MS) {
                over250ms++;
            }
        }

        String format() {
            double avgFps = (wallSec > 0.0) ? (frames / wallSec) : 0.0;
            double avgGap = (frames > 0L) ? (gapOutsideSumMs / frames) : 0.0;
            double avgBody = (frames > 0L) ? (renderBodySumMs / frames) : 0.0;
            return String.format(Locale.ROOT,
                    "frames=%d wall=%.3fs avgFPS=%.2f maxStep=%.2fms avgGapOut=%.2fms avgBody=%.2fms stalls[>33.3ms=%d, >50ms=%d, >100ms=%d, >250ms=%d]",
                    frames, wallSec, avgFps, maxStepMs, avgGap, avgBody,
                    over33ms, over50ms, over100ms, over250ms);
        }
    }
}
