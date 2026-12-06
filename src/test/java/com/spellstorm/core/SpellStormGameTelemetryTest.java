package com.spellstorm.core;

import com.badlogic.gdx.Application;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Graphics;
import com.badlogic.gdx.ScreenAdapter;
import com.badlogic.gdx.graphics.GL20;
import com.spellstorm.HeadlessTestRunner;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("RT-004 / SS-018: SpellStormGame Monotonic Wall-Clock Telemetry Tests")
public class SpellStormGameTelemetryTest {

    private GL20 savedGl;
    private GL20 savedGl20;
    private Graphics savedGraphics;
    private Application savedApp;

    private AtomicReference<Float> mockDelta;
    private AtomicInteger mockGdxFps;

    @BeforeAll
    static void initHeadless() {
        HeadlessTestRunner.init();
    }

    @BeforeEach
    void installMockGraphics() {
        savedGl = Gdx.gl;
        savedGl20 = Gdx.gl20;
        savedGraphics = Gdx.graphics;
        savedApp = Gdx.app;

        Gdx.gl = null;
        Gdx.gl20 = null;

        mockDelta = new AtomicReference<>(1.0f / 60.0f);
        mockGdxFps = new AtomicInteger(60);
        Gdx.graphics = (Graphics) Proxy.newProxyInstance(
                Graphics.class.getClassLoader(),
                new Class<?>[]{Graphics.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getDeltaTime":
                        case "getRawDeltaTime":
                            return mockDelta.get();
                        case "getFramesPerSecond":
                            return mockGdxFps.get();
                        case "getWidth":
                        case "getBackBufferWidth":
                            return 1280;
                        case "getHeight":
                        case "getBackBufferHeight":
                            return 720;
                        default:
                            Class<?> ret = method.getReturnType();
                            if (ret == boolean.class) return false;
                            if (ret == int.class) return 0;
                            if (ret == long.class) return 0L;
                            if (ret == float.class) return 0f;
                            if (ret == double.class) return 0d;
                            return null;
                    }
                }
        );
    }

    @AfterEach
    void restoreGdx() {
        Gdx.gl = savedGl;
        Gdx.gl20 = savedGl20;
        Gdx.graphics = savedGraphics;
        Gdx.app = savedApp;
    }

    @Test
    @DisplayName("Stall >100ms is reflected in wall-clock AvgWallFPS (~20.11 FPS) while simulation dt stays clamped at 0.1s")
    void testLongFrameStallDoesNotInflateAvgWallFps() {
        AtomicLong fakeClockNanos = new AtomicLong(1_000_000_000L);
        SpellStormGame game = new SpellStormGame(new EngineConfig(), fakeClockNanos::get);
        game.create();
        game.setScreen(new ScreenAdapter() {});

        for (int i = 0; i < 59; i++) {
            mockDelta.set(1.0f / 60.0f);
            fakeClockNanos.addAndGet(16_666_667L);
            game.render();
        }

        // Single 2.0-second frame stall (> 100ms sim clamp threshold)
        mockDelta.set(2.0f);
        mockGdxFps.set(20);
        fakeClockNanos.addAndGet(2_000_000_000L);
        game.render();

        ByteArrayOutputStream capturedOut = new ByteArrayOutputStream();
        PrintStream previousOut = System.out;
        try {
            System.setOut(new PrintStream(capturedOut, true, StandardCharsets.UTF_8));
            game.dispose();
        } finally {
            System.setOut(previousOut);
        }

        SpellStormGame.RuntimeTelemetrySnapshot snap = game.getRuntimeTelemetrySnapshot();
        assertFalse(game.isInitialized());
        assertEquals(60L, snap.getRenderedFrames());
        assertEquals(1.083333, snap.getSimElapsedSeconds(), 0.002,
                "Simulation elapsed time must preserve 0.1s max-delta clamping");
        assertEquals(2.983333, snap.getActiveWallSeconds(), 0.001,
                "Active wall-clock window must include full 2.0s stall");
        assertEquals(20.11, snap.getAvgWallFps(), 0.05,
                "AvgWallFPS must reflect ~20.11 FPS instead of clamped ~55.38 FPS");
        assertEquals(1L, snap.getStallsOver100ms());
        assertEquals(2000.0, snap.getMaxWallStepMs(), 0.5);
        assertEquals(20, snap.getLastGdxFps());
        assertTrue(snap.hasValidFpsRate());
        assertFalse(snap.isEmptyWindow());

        String stdout = capturedOut.toString(StandardCharsets.UTF_8);
        assertTrue(stdout.contains("AvgWallFPS=20.11"), "Stdout summary should report real 20.11 FPS: " + stdout);
        assertTrue(stdout.contains("StallsOver100ms=1"), "Stdout summary should report stall count: " + stdout);
        assertTrue(stdout.contains("SimElapsed=1.08s"), "Stdout summary should retain clamped SimElapsed: " + stdout);
        assertTrue(stdout.contains("WallActive=2.98s"), "Stdout summary should report full WallActive: " + stdout);
    }

    @Test
    @DisplayName("pause() and resume() exclude minimized duration without counting a false stall")
    void testPauseAndResumeExcludeInactiveDurationAndPreventFalseStall() {
        AtomicLong fakeClockNanos = new AtomicLong(5_000_000_000L);
        SpellStormGame game = new SpellStormGame(new EngineConfig(), fakeClockNanos::get);
        game.create();
        game.setScreen(new ScreenAdapter() {});

        for (int i = 0; i < 60; i++) {
            mockDelta.set(1.0f / 60.0f);
            fakeClockNanos.addAndGet(16_666_667L);
            game.render();
        }

        game.pause();
        assertTrue(game.isPaused());
        fakeClockNanos.addAndGet(10_000_000_000L); // 10 seconds minimized
        game.render(); // Any render tick arriving while paused must be ignored
        assertEquals(60L, game.getRenderedFrames());

        game.resume();
        assertFalse(game.isPaused());

        for (int i = 0; i < 60; i++) {
            mockDelta.set(1.0f / 60.0f);
            fakeClockNanos.addAndGet(16_666_667L);
            game.render();
        }

        // Pause again right before dispose and advance 4 more seconds while paused
        game.pause();
        fakeClockNanos.addAndGet(4_000_000_000L);
        game.dispose();

        SpellStormGame.RuntimeTelemetrySnapshot snap = game.getRuntimeTelemetrySnapshot();
        assertEquals(120L, snap.getRenderedFrames());
        assertEquals(2.0, snap.getActiveWallSeconds(), 0.002);
        assertEquals(14.0, snap.getPausedExcludedSeconds(), 0.002);
        assertEquals(16.0, snap.getTotalWallWindowSeconds(), 0.002);
        assertEquals(60.0, snap.getAvgWallFps(), 0.1);
        assertEquals(0L, snap.getStallsOver100ms(),
                "Resuming after long minimize must not count as a frame stall");
    }

    @Test
    @DisplayName("Empty (0-frame) and zero-duration telemetry windows are handled cleanly without division by zero")
    void testEmptyAndZeroDurationWindowsSafeWithoutNaNOrInfinity() {
        AtomicLong fakeClockNanos = new AtomicLong(100_000_000L);
        SpellStormGame emptyGame = new SpellStormGame(new EngineConfig(), fakeClockNanos::get);
        emptyGame.create();
        fakeClockNanos.addAndGet(500_000_000L);
        emptyGame.dispose();

        SpellStormGame.RuntimeTelemetrySnapshot emptySnap = emptyGame.getRuntimeTelemetrySnapshot();
        assertTrue(emptySnap.isEmptyWindow());
        assertFalse(emptySnap.hasValidFpsRate());
        assertTrue(Double.isFinite(emptySnap.getAvgWallFps()));
        assertEquals(0.0, emptySnap.getAvgWallFps(), 1e-9);
        assertEquals(0.5, emptySnap.getActiveWallSeconds(), 1e-6);
        assertTrue(emptySnap.formatSummaryLine().contains("AvgWallFPS=N/A"));
        assertTrue(emptySnap.formatSummaryLine().contains("(empty-window)"));

        // Zero-duration clock window with rendered frames > 0
        AtomicLong frozenClock = new AtomicLong(250_000_000L);
        SpellStormGame zeroGame = new SpellStormGame(new EngineConfig(), frozenClock::get);
        zeroGame.create();
        zeroGame.setScreen(new ScreenAdapter() {});
        for (int i = 0; i < 5; i++) {
            zeroGame.render();
        }
        zeroGame.dispose();

        SpellStormGame.RuntimeTelemetrySnapshot zeroSnap = zeroGame.getRuntimeTelemetrySnapshot();
        assertFalse(zeroSnap.isEmptyWindow());
        assertTrue(zeroSnap.isZeroDurationWindow());
        assertFalse(zeroSnap.hasValidFpsRate());
        assertTrue(Double.isFinite(zeroSnap.getAvgWallFps()));
        assertEquals(0.0, zeroSnap.getAvgWallFps(), 1e-9);
        assertTrue(zeroSnap.formatSummaryLine().contains("AvgWallFPS=N/A"));
        assertTrue(zeroSnap.formatSummaryLine().contains("(zero-duration)"));
    }

    @Test
    @DisplayName("Re-running create() after dispose() resets telemetry counters and lifecycle flags cleanly")
    void testLifecycleReCreateResetsTelemetry() {
        AtomicLong clock = new AtomicLong(1_000_000L);
        SpellStormGame game = new SpellStormGame(new EngineConfig(), clock::get);
        game.create();
        assertTrue(game.isInitialized());
        game.setScreen(new ScreenAdapter() {});
        clock.addAndGet(200_000_000L);
        mockDelta.set(0.2f);
        game.render();
        game.dispose();

        assertFalse(game.isInitialized());
        assertEquals(1L, game.getRuntimeTelemetrySnapshot().getStallsOver100ms());

        // Second lifecycle must start clean
        game.create();
        assertTrue(game.isInitialized());
        assertEquals(0L, game.getRenderedFrames());
        assertEquals(0f, game.getMatchElapsedTime(), 1e-6f);
        game.setScreen(new ScreenAdapter() {});
        clock.addAndGet(16_666_667L);
        mockDelta.set(1.0f / 60.0f);
        game.render();
        game.dispose();

        SpellStormGame.RuntimeTelemetrySnapshot secondSnap = game.getRuntimeTelemetrySnapshot();
        assertEquals(1L, secondSnap.getRenderedFrames());
        assertEquals(0L, secondSnap.getStallsOver100ms());
    }

    @Test
    @DisplayName("SS-028: PacingTraceRecorder separates raw/clamped/wall/PLAYING clocks, freezes, restart, and foreground/background")
    void testPacingTraceSeparatesClocksFreezesRestartsAndFocus() {
        long startNs = 10_000_000_000L;
        PacingTraceRecorder trace = new PacingTraceRecorder(startNs);
        trace.onWindowCreated(startNs + 1_000_000L, true, false);

        GameSession session = GameSession.createInfiniteSession(null, 42L, false);
        // 1. Title screen freeze (START): 5 frames * 16ms -> app dt advances, session PLAYING clock stays 0
        long t = startNs;
        for (int i = 0; i < 5; i++) {
            t += 16_000_000L;
            trace.beginFrame(t - 2_000_000L);
            trace.endFrame(t, 0.016f, 0.016f, 0.016f, 16_000_000L, session);
        }
        assertEquals(0.0f, session.getMatchElapsed(), 1e-6f);

        // 2. Playing + 250ms raw stall clamped to 100ms (foreground)
        session.startMatch();
        for (int i = 0; i < 10; i++) {
            t += 16_000_000L;
            trace.beginFrame(t - 2_000_000L);
            session.update(0.016f);
            trace.endFrame(t, 0.016f, 0.016f, 0.016f, 16_000_000L, session);
        }
        t += 250_000_000L;
        trace.beginFrame(t - 3_000_000L);
        session.update(0.1f);
        trace.endFrame(t, 0.250f, 0.250f, 0.100f, 250_000_000L, session);

        // 3. Paused freeze + Unfocused background tick
        session.setPaused(true);
        trace.onWindowFocusChanged(t + 1_000_000L, false);
        for (int i = 0; i < 3; i++) {
            t += 33_333_333L;
            trace.beginFrame(t - 1_000_000L);
            session.update(0.033f);
            trace.endFrame(t, 0.0333f, 0.0333f, 0.0333f, 33_333_333L, session);
        }

        // 4. Restart back to PLAYING
        trace.onWindowFocusChanged(t + 1_000_000L, true);
        session.restartMatch();
        for (int i = 0; i < 4; i++) {
            t += 16_000_000L;
            trace.beginFrame(t - 2_000_000L);
            session.update(0.016f);
            trace.endFrame(t, 0.016f, 0.016f, 0.016f, 16_000_000L, session);
        }

        SpellStormGame.RuntimeTelemetrySnapshot snap = new SpellStormGame.RuntimeTelemetrySnapshot(
                GameSession.WorldMode.INFINITE_WORLD, 23L, 0.48f,
                0.704, 0.704, 0.0, 32.67,
                false, false, true, 250.0, 1L, 60);
        String report = trace.formatReport(snap);
        assertTrue(report.contains("restarts=1"), "Must detect session restart: " + report);
        assertTrue(report.contains("rawClamps=1, gdxClamps=1"), "Must count >100ms delta clamp: " + report);
        assertTrue(report.contains("clampedOverflowLost=0.150s"), "Must measure lost 150ms from 250ms->100ms clamp: " + report);
        assertTrue(report.contains("Foreground(focused=true): frames=20"), "Must split FG frame count: " + report);
        assertTrue(report.contains("Background(focused=false): frames=3"), "Must split BG frame count: " + report);
        assertTrue(report.contains("START[frames=5"), "Must isolate START menu freeze: " + report);
        assertTrue(report.contains("PAUSED[frames=3"), "Must isolate PAUSED freeze: " + report);
        assertTrue(report.contains("PLAYING[frames=15"), "Must isolate PLAYING frames: " + report);
        assertTrue(report.contains("sessionPlayingCurrent=0.064s, sessionPlayingCumulative=0.324s"),
                "Must distinguish current vs cumulative session PLAYING clock across restart: " + report);
    }
}
