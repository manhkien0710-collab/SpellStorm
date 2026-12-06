package com.spellstorm.ui;

import com.badlogic.gdx.Input.Keys;
import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.Texture.TextureFilter;
import com.badlogic.gdx.graphics.Texture.TextureWrap;
import com.badlogic.gdx.graphics.g2d.GlyphLayout;
import com.badlogic.gdx.math.Rectangle;
import com.spellstorm.HeadlessTestRunner;
import com.spellstorm.assets.AssetRegistry;
import com.spellstorm.assets.AssetRegistry.TextureId;
import com.spellstorm.assets.FontManager;
import com.spellstorm.assets.TextureManager;
import com.spellstorm.math.Vector2D;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Title Cover Art, TextureManager Cover Loading, TitleScreen & SettingsOverlay Audio UI")
public class TitleScreenCoverTest {

    @BeforeAll
    static void init() {
        HeadlessTestRunner.init();
    }

    private static void assertInsideScreen(Rectangle r, float viewW, float viewH, String label) {
        assertTrue(r.width > 0.0f && r.height > 0.0f, label + " must have positive size");
        assertTrue(r.x >= 0.0f && r.y >= 0.0f, label + " top-left must be >= 0: " + r);
        assertTrue(r.x + r.width <= viewW + 1e-3f && r.y + r.height <= viewH + 1e-3f,
                label + " must fit inside " + viewW + "x" + viewH + ": " + r);
    }

    private static void assertNoOverlap(Rectangle[] rects, String[] names) {
        for (int i = 0; i < rects.length; i++) {
            for (int j = i + 1; j < rects.length; j++) {
                assertFalse(rects[i].overlaps(rects[j]),
                        names[i] + " " + rects[i] + " must not overlap " + names[j] + " " + rects[j]);
            }
        }
    }

    @Test
    @DisplayName("title_cover.png exists as exact 1280x720 PNG and canonical TextureId count remains 36")
    void testTitleCoverAssetDimensionsAndRegistryInvariant() {
        assertEquals(36, TextureId.values().length, "Canonical TextureId count must stay strictly at 36");
        assertEquals("ui/title_cover.png", TextureManager.TITLE_COVER_SUBPATH);

        FileHandle resolved = AssetRegistry.resolveFile("textures", TextureManager.TITLE_COVER_SUBPATH);
        assertNotNull(resolved);
        assertTrue(resolved.exists(), "assets/textures/ui/title_cover.png must exist");

        Pixmap pixmap = new Pixmap(resolved);
        try {
            assertEquals(1280, pixmap.getWidth(), "title_cover.png width must be 1280");
            assertEquals(720, pixmap.getHeight(), "title_cover.png height must be 720");
        } finally {
            pixmap.dispose();
        }
    }

    @Test
    @DisplayName("TextureManager loads titleCoverTexture with Linear filter and ClampToEdge wrap and disposes cleanly")
    void testTextureManagerLoadsAndDisposesTitleCover() {
        TextureManager tm = new TextureManager();
        try {
            assertFalse(tm.hasTitleCoverTexture());
            assertNull(tm.getTitleCoverTexture());

            assertTrue(tm.loadTitleCover(), "loadTitleCover() must succeed");
            assertTrue(tm.loadTitleCover(), "loadTitleCover() must be idempotent");
            assertTrue(tm.hasTitleCoverTexture());

            Texture cover = tm.getTitleCoverTexture();
            assertNotNull(cover);
            assertEquals(1280, cover.getWidth());
            assertEquals(720, cover.getHeight());
            assertEquals(TextureFilter.Linear, cover.getMinFilter());
            assertEquals(TextureFilter.Linear, cover.getMagFilter());
            assertEquals(TextureWrap.ClampToEdge, cover.getUWrap());
            assertEquals(TextureWrap.ClampToEdge, cover.getVWrap());
        } finally {
            tm.dispose();
        }

        assertFalse(tm.hasTitleCoverTexture(), "hasTitleCoverTexture() must be false after dispose");
        assertNull(tm.getTitleCoverTexture(), "getTitleCoverTexture() must be null after dispose");
        assertDoesNotThrow(tm::dispose, "TextureManager.dispose() must remain idempotent");

        // Also verify loadAll() automatically loads titleCoverTexture
        TextureManager fullTm = new TextureManager();
        try {
            fullTm.loadAll();
            assertTrue(fullTm.hasTitleCoverTexture(), "loadAll() must load title_cover.png");
            assertNotNull(fullTm.getTitleCoverTexture());
            assertEquals(1280, fullTm.getTitleCoverTexture().getWidth());
            assertEquals(720, fullTm.getTitleCoverTexture().getHeight());
        } finally {
            fullTm.dispose();
        }
    }

    @Test
    @DisplayName("TitleScreen layout fits left panel, keeps right 65% unobstructed, and handles audio pill + hover")
    void testTitleScreenLayoutBoundsAndAudioInteraction() {
        TitleScreen title = new TitleScreen();
        assertEquals(292.0f, TitleScreen.BTN_WIDTH, 1e-4f);
        assertEquals(52.0f, TitleScreen.BTN_HEIGHT, 1e-4f);
        assertEquals(18.0f, TitleScreen.BTN_SPACING, 1e-4f);

        Rectangle panel = title.getPanelBounds();
        assertEquals(52.0f, panel.x, 1e-4f);
        assertEquals(108.0f, panel.y, 1e-4f);
        assertEquals(380.0f, panel.width, 1e-4f);
        assertEquals(504.0f, panel.height, 1e-4f);
        assertTrue(panel.x + panel.width <= 1280.0f * 0.35f,
                "Left panel must keep at least the right 65% of the cover unobstructed");

        Rectangle play = title.getPlayButtonBounds();
        Rectangle settings = title.getSettingsButtonBounds();
        Rectangle quit = title.getQuitButtonBounds();
        Rectangle audio = title.getAudioBadgeBounds();
        Rectangle confirm = title.getConfirmQuitButtonBounds();
        Rectangle cancel = title.getCancelQuitButtonBounds();

        assertInsideScreen(panel, 1280f, 720f, "Title panel");
        assertTrue(panel.contains(play), "Play button must sit inside panel");
        assertTrue(panel.contains(settings), "Settings button must sit inside panel");
        assertTrue(panel.contains(quit), "Quit button must sit inside panel");
        assertTrue(panel.contains(audio), "Audio pill badge must sit inside panel");
        assertInsideScreen(confirm, 1280f, 720f, "Confirm quit button");
        assertInsideScreen(cancel, 1280f, 720f, "Cancel quit button");

        assertNoOverlap(
                new Rectangle[]{play, settings, quit, audio},
                new String[]{"playButton", "settingsButton", "quitButton", "audioBadge"}
        );
        assertFalse(confirm.overlaps(cancel), "Quit confirm and cancel buttons must not overlap");

        // Audio pill click and hover
        Vector2D audioCenter = new Vector2D(audio.x + audio.width * 0.5f, audio.y + audio.height * 0.5f);
        assertDoesNotThrow(() -> title.handleMouseMove(audioCenter));
        assertDoesNotThrow(() -> title.handleMouseMove(null));
        assertEquals(TitleScreen.Action.TOGGLE_MUTE, title.handleMouseClick(audioCenter));
        assertEquals(TitleScreen.Action.TOGGLE_MUTE, title.handleKeyPress(Keys.M));

        // Modal dialog blocks audio pill click / M shortcut
        title.setQuitConfirmOpen(true);
        assertEquals(TitleScreen.Action.NONE, title.handleMouseClick(audioCenter));
        assertEquals(TitleScreen.Action.NONE, title.handleKeyPress(Keys.M));
        assertDoesNotThrow(() -> title.handleMouseMove(audioCenter));
        title.setQuitConfirmOpen(false);

        // Verify audio badge text & title fit and renderable glyphs in FontManager
        FontManager fm = new FontManager();
        TextureManager tm = new TextureManager();
        try {
            fm.initialize();
            tm.loadTitleCover();

            String unmutedText = TitleScreen.formatAudioBadgeText(0.80f, false);
            String mutedText = TitleScreen.formatAudioBadgeText(0.80f, true);
            assertEquals("SOUND: MUTED  [M]", mutedText);
            assertTrue(unmutedText.contains("SFX: 80%") && unmutedText.contains("[M] MUTE"),
                    "Unexpected unmuted badge text: " + unmutedText);

            for (int i = 0; i < unmutedText.length(); i++) {
                char c = unmutedText.charAt(i);
                assertNotNull(fm.fontBoldSmall.getData().getGlyph(c),
                        "Missing glyph in fontBoldSmall for audio badge char: '" + c + "' (U+"
                                + Integer.toHexString(c) + ")");
            }

            GlyphLayout titleMeasure = fm.measure(fm.fontTitleHuge, "SPELL STORM");
            assertTrue(titleMeasure.width < panel.width,
                    "Title 'SPELL STORM' should fit panel width cleanly");

            // Headless render with null cover fallback and with loaded coverTexture
            assertDoesNotThrow(() -> title.render(null, null, fm, 42L, 1280f, 720f));
            assertDoesNotThrow(() -> title.render(null, null, fm, tm.getTitleCoverTexture(),
                    42L, 0.80f, false, 1280f, 720f));
            assertDoesNotThrow(() -> title.render(null, null, fm, tm.getTitleCoverTexture(),
                    42L, 0.0f, true, 1280f, 720f));
        } finally {
            tm.dispose();
            fm.dispose();
        }
    }

    @Test
    @DisplayName("SettingsOverlay layout fits 1280x720 without overlap and handles audio mute & SFX volume")
    void testSettingsOverlayLayoutAndAudioControls() {
        assertEquals(640.0f, SettingsOverlay.PANEL_WIDTH, 1e-4f);
        assertEquals(560.0f, SettingsOverlay.PANEL_HEIGHT, 1e-4f);
        assertEquals(7, ControlsOverlay.getControlBindings().size(), "ControlsOverlay bindings must remain 7");

        SettingsOverlay settings = new SettingsOverlay();
        Rectangle panel = settings.getPanelBounds();
        assertEquals(320.0f, panel.x, 1e-4f);
        assertEquals(80.0f, panel.y, 1e-4f);
        assertEquals(640.0f, panel.width, 1e-4f);
        assertEquals(560.0f, panel.height, 1e-4f);

        Rectangle fs = settings.getFullscreenButtonBounds();
        Rectangle mute = settings.getMuteButtonBounds();
        Rectangle volDown = settings.getVolumeDownButtonBounds();
        Rectangle volBar = settings.getVolumeBarBounds();
        Rectangle volUp = settings.getVolumeUpButtonBounds();
        Rectangle controls = settings.getControlsAreaBounds();
        Rectangle back = settings.getBackButtonBounds();

        assertEquals(panel.y + 74.0f, fs.y, 1e-4f);
        assertEquals(42.0f, fs.height, 1e-4f);
        assertEquals(panel.y + 126.0f, mute.y, 1e-4f);
        assertEquals(42.0f, mute.height, 1e-4f);
        assertEquals(42.0f, volDown.width, 1e-4f);
        assertEquals(42.0f, volDown.height, 1e-4f);
        assertEquals(42.0f, volUp.width, 1e-4f);
        assertEquals(42.0f, volUp.height, 1e-4f);
        assertEquals(panel.y + 182.0f, controls.y, 1e-4f);
        assertEquals(296.0f, controls.height, 1e-4f);
        assertEquals(panel.y + SettingsOverlay.PANEL_HEIGHT - 60.0f, back.y, 1e-4f);
        assertEquals(42.0f, back.height, 1e-4f);

        assertInsideScreen(panel, 1280f, 720f, "Settings panel");
        Rectangle[] children = {fs, mute, volDown, volBar, volUp, controls, back};
        String[] names = {"fullscreen", "mute", "volumeDown", "volumeBar", "volumeUp", "controls", "back"};
        for (int i = 0; i < children.length; i++) {
            assertTrue(panel.contains(children[i]), names[i] + " must lie inside Settings panel");
        }
        assertNoOverlap(children, names);

        // Closed overlay ignores input
        assertEquals(SettingsOverlay.Action.NONE, settings.handleKeyPress(Keys.M));
        assertEquals(SettingsOverlay.Action.NONE,
                settings.handleMouseClick(new Vector2D(mute.x + 10f, mute.y + 10f)));

        settings.open();
        settings.setAudioState(0.80f, false);
        assertEquals(0.80f, settings.getSfxVolume(), 1e-4f);
        assertFalse(settings.isMuted());

        // Click mute toggles mute
        assertEquals(SettingsOverlay.Action.TOGGLE_MUTE,
                settings.handleMouseClick(new Vector2D(mute.x + mute.width * 0.5f, mute.y + mute.height * 0.5f)));
        assertTrue(settings.isMuted());

        // Key M toggles mute back off
        assertEquals(SettingsOverlay.Action.TOGGLE_MUTE, settings.handleKeyPress(Keys.M));
        assertFalse(settings.isMuted());

        // Click volume down and up
        assertEquals(SettingsOverlay.Action.VOLUME_DOWN,
                settings.handleMouseClick(new Vector2D(volDown.x + 21f, volDown.y + 21f)));
        assertEquals(0.70f, settings.getSfxVolume(), 1e-4f);

        assertEquals(SettingsOverlay.Action.VOLUME_UP,
                settings.handleMouseClick(new Vector2D(volUp.x + 21f, volUp.y + 21f)));
        assertEquals(0.80f, settings.getSfxVolume(), 1e-4f);

        // Keyboard volume controls and clamping
        assertEquals(SettingsOverlay.Action.VOLUME_DOWN, settings.handleKeyPress(Keys.LEFT));
        assertEquals(0.70f, settings.getSfxVolume(), 1e-4f);
        assertEquals(SettingsOverlay.Action.VOLUME_DOWN, settings.handleKeyPress(Keys.MINUS));
        assertEquals(0.60f, settings.getSfxVolume(), 1e-4f);

        assertEquals(SettingsOverlay.Action.VOLUME_UP, settings.handleKeyPress(Keys.RIGHT));
        assertEquals(0.70f, settings.getSfxVolume(), 1e-4f);
        assertEquals(SettingsOverlay.Action.VOLUME_UP, settings.handleKeyPress(Keys.PLUS));
        assertEquals(0.80f, settings.getSfxVolume(), 1e-4f);
        assertEquals(SettingsOverlay.Action.VOLUME_UP, settings.handleKeyPress(Keys.EQUALS));
        assertEquals(0.90f, settings.getSfxVolume(), 1e-4f);
        assertEquals(SettingsOverlay.Action.VOLUME_UP, settings.handleKeyPress(Keys.EQUALS));
        assertEquals(1.00f, settings.getSfxVolume(), 1e-4f);
        assertEquals(SettingsOverlay.Action.VOLUME_UP, settings.handleKeyPress(Keys.EQUALS));
        assertEquals(1.00f, settings.getSfxVolume(), 1e-4f, "Volume must clamp at 1.0");

        settings.setAudioState(-0.5f, false);
        assertEquals(0.0f, settings.getSfxVolume(), 1e-4f);
        assertEquals(SettingsOverlay.Action.VOLUME_DOWN, settings.handleKeyPress(Keys.MINUS));
        assertEquals(0.0f, settings.getSfxVolume(), 1e-4f, "Volume must clamp at 0.0");

        // Preserved ESC & F11 behavior
        assertEquals(SettingsOverlay.Action.TOGGLE_FULLSCREEN, settings.handleKeyPress(Keys.F11));
        assertTrue(settings.isFullscreen());
        assertEquals(SettingsOverlay.Action.BACK, settings.handleKeyPress(Keys.ESCAPE));

        // Hover and headless render safety
        assertDoesNotThrow(() -> settings.handleMouseMove(new Vector2D(volDown.x + 10f, volDown.y + 10f)));
        assertDoesNotThrow(() -> settings.handleMouseMove(null));
        FontManager fm = new FontManager();
        try {
            fm.initialize();
            assertDoesNotThrow(() -> settings.render(null, null, fm, 1280f, 720f));
        } finally {
            fm.dispose();
        }
    }
}
