package com.spellstorm.ui;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.graphics.g2d.BitmapFont;
import com.badlogic.gdx.graphics.g2d.GlyphLayout;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.glutils.ShapeRenderer;
import com.badlogic.gdx.graphics.glutils.ShapeRenderer.ShapeType;
import com.spellstorm.HeadlessTestRunner;
import com.spellstorm.assets.FontManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

@DisplayName("UI Overlay Modal Z-Order and Controls Vertical Centering Regression Tests")
public class UiOverlayZOrderAndCenteringTest {

    @BeforeAll
    static void init() {
        HeadlessTestRunner.init();
    }

    private static <T> T withBufferSafeGl(java.util.function.Supplier<T> supplier) {
        GL20 prevGl = Gdx.gl;
        GL20 prevGl20 = Gdx.gl20;
        AtomicInteger bufIds = new AtomicInteger(2000);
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
            return supplier.get();
        } finally {
            Gdx.gl = prevGl;
            Gdx.gl20 = prevGl20;
        }
    }

    private static final class RecordingShapeRenderer extends ShapeRenderer {
        final List<String> events;

        RecordingShapeRenderer(List<String> events) {
            this.events = events;
        }

        static RecordingShapeRenderer create(List<String> events) {
            return withBufferSafeGl(() -> new RecordingShapeRenderer(events));
        }

        @Override public void begin(ShapeType type) { events.add("SR_BEGIN:" + type.name()); }
        @Override public void end() { events.add("SR_END"); }
        @Override public void setColor(Color color) {}
        @Override public void setColor(float r, float g, float b, float a) {}
        @Override public void rect(float x, float y, float width, float height) {}
        @Override public void rect(float x, float y, float width, float height, Color col1, Color col2, Color col3, Color col4) {}
    }

    private static final class RecordingSpriteBatch extends SpriteBatch {
        final List<String> events;

        RecordingSpriteBatch(List<String> events) {
            this.events = events;
        }

        static RecordingSpriteBatch create(List<String> events) {
            return withBufferSafeGl(() -> new RecordingSpriteBatch(events));
        }

        @Override public void begin() { events.add("BATCH_BEGIN"); }
        @Override public void end() { events.add("BATCH_END"); }
        @Override public void setColor(Color tint) {}
        @Override public void setColor(float r, float g, float b, float a) {}
    }

    private record DrawCall(String fontTag, String text, float x, float y) {}

    private static final class RecordingBitmapFont extends BitmapFont {
        final String tag;
        final List<DrawCall> draws;

        RecordingBitmapFont(String tag, List<DrawCall> draws) {
            this.tag = tag;
            this.draws = draws;
        }

        @Override public void setColor(Color color) {}
        @Override public void setColor(float r, float g, float b, float a) {}

        @Override
        public GlyphLayout draw(Batch batch, CharSequence str, float x, float y) {
            draws.add(new DrawCall(tag, str != null ? str.toString() : "", x, y));
            return new GlyphLayout();
        }
    }

    private static final class StubFontManager extends FontManager {
        final float measuredWidth;
        final float measuredHeight;
        final List<DrawCall> draws = new ArrayList<>();

        StubFontManager(float width, float height) {
            this.measuredWidth = width;
            this.measuredHeight = height;
            this.fontSmall = new RecordingBitmapFont("small", draws);
            this.fontVitals = new RecordingBitmapFont("vitals", draws);
            this.fontRegular = new RecordingBitmapFont("regular", draws);
            this.fontBoldSmall = new RecordingBitmapFont("boldSmall", draws);
            this.fontBoldRegular = new RecordingBitmapFont("boldRegular", draws);
            this.fontTitleMedium = new RecordingBitmapFont("titleMedium", draws);
            this.fontTitleLarge = new RecordingBitmapFont("titleLarge", draws);
            this.fontTitleHuge = new RecordingBitmapFont("titleHuge", draws);
        }

        @Override
        public GlyphLayout measure(BitmapFont font, CharSequence text) {
            GlyphLayout gl = new GlyphLayout();
            gl.width = measuredWidth;
            gl.height = measuredHeight;
            return gl;
        }
    }

    @Test
    @DisplayName("PauseMenuOverlay renders quit confirmation modal strictly after base panel and text")
    void testPauseMenuQuitModalRendersStrictlyOnTopOfBaseLayer() {
        PauseMenuOverlay overlay = new PauseMenuOverlay();
        overlay.open();
        overlay.setQuitConfirmOpen(true);

        List<String> events = new ArrayList<>();
        RecordingShapeRenderer sr = RecordingShapeRenderer.create(events);
        RecordingSpriteBatch batch = RecordingSpriteBatch.create(events);
        StubFontManager fm = new StubFontManager(60.0f, 10.0f);

        try {
            overlay.render(sr, batch, fm, 20261115L, 12.0f, 3, 2, 1280.0f, 720.0f);

            List<String> expectedOrder = List.of(
                    // Layer 1: Base pause panel, outlines, and text
                    "SR_BEGIN:Filled", "SR_END",
                    "SR_BEGIN:Line", "SR_END",
                    "BATCH_BEGIN", "BATCH_END",
                    // Layer 2: Confirmation modal drawn strictly on top
                    "SR_BEGIN:Filled", "SR_END",
                    "SR_BEGIN:Line", "SR_END",
                    "BATCH_BEGIN", "BATCH_END"
            );
            assertEquals(expectedOrder, events, "PauseMenuOverlay quit modal must execute completely after base layer");
        } finally {
            sr.dispose();
            batch.dispose();
        }
    }

    @Test
    @DisplayName("TitleScreen renders quit confirmation modal strictly after base card and text")
    void testTitleScreenQuitModalRendersStrictlyOnTopOfBaseLayer() {
        TitleScreen titleScreen = new TitleScreen();
        titleScreen.setQuitConfirmOpen(true);

        List<String> events = new ArrayList<>();
        RecordingShapeRenderer sr = RecordingShapeRenderer.create(events);
        RecordingSpriteBatch batch = RecordingSpriteBatch.create(events);
        StubFontManager fm = new StubFontManager(60.0f, 10.0f);

        try {
            titleScreen.render(sr, batch, fm, null, 20261115L, 0.80f, false, 1280.0f, 720.0f);

            List<String> expectedOrder = List.of(
                    // Layer 1: Base scrim, card, buttons, and text
                    "SR_BEGIN:Filled", "SR_END",
                    "SR_BEGIN:Line", "SR_END",
                    "BATCH_BEGIN", "BATCH_END",
                    // Layer 2: Confirmation modal drawn strictly on top
                    "SR_BEGIN:Filled", "SR_END",
                    "SR_BEGIN:Line", "SR_END",
                    "BATCH_BEGIN", "BATCH_END"
            );
            assertEquals(expectedOrder, events, "TitleScreen quit modal must execute completely after base card");
        } finally {
            sr.dispose();
            batch.dispose();
        }
    }

    @Test
    @DisplayName("ControlsOverlay vertically centers header, keycap pills, and descriptions in y-down coordinates")
    void testControlsOverlayVerticalCentering() {
        List<String> events = new ArrayList<>();
        RecordingShapeRenderer sr = RecordingShapeRenderer.create(events);
        RecordingSpriteBatch batch = RecordingSpriteBatch.create(events);
        final float textH = 10.0f;
        StubFontManager fm = new StubFontManager(60.0f, textH);

        final float x = 100.0f;
        final float y = 200.0f;
        final float width = 520.0f;
        final float height = 280.0f;

        try {
            ControlsOverlay.renderControlsList(sr, batch, fm, x, y, width, height);

            float headerH = Math.min(34.0f, height * 0.2f);
            float expectedHeaderY = y + (headerH - textH) * 0.5f;

            DrawCall headerCall = fm.draws.stream()
                    .filter(d -> "CONTROLS".equals(d.text()))
                    .findFirst()
                    .orElseThrow();
            assertEquals(expectedHeaderY, headerCall.y(), 0.01f, "Header CONTROLS must be vertically centered");

            List<String[]> bindings = ControlsOverlay.getControlBindings();
            float bodyY = y + headerH + 4.0f;
            float bodyH = Math.max(20.0f, height - headerH - 8.0f);
            float rowH = bodyH / bindings.size();
            float pillH = Math.max(14.0f, rowH - 6.0f);

            for (int i = 0; i < bindings.size(); i++) {
                String[] row = bindings.get(i);
                float ry = bodyY + i * rowH;
                float pillY = ry + (rowH - pillH) * 0.5f;

                float expectedKeyY = pillY + (pillH - textH) * 0.5f;
                float expectedDescY = ry + (rowH - textH) * 0.5f;

                DrawCall keyCall = fm.draws.stream()
                        .filter(d -> row[0].equals(d.text()))
                        .findFirst()
                        .orElseThrow();
                assertEquals(expectedKeyY, keyCall.y(), 0.01f,
                        "Keycap label '" + row[0] + "' must be vertically centered inside pill");

                DrawCall descCall = fm.draws.stream()
                        .filter(d -> row[1].equals(d.text()))
                        .findFirst()
                        .orElseThrow();
                assertEquals(expectedDescY, descCall.y(), 0.01f,
                        "Description '" + row[1] + "' must be vertically centered inside row");
            }
        } finally {
            sr.dispose();
            batch.dispose();
        }
    }
}
