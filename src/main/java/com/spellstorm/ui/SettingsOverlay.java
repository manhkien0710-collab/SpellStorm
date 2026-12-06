package com.spellstorm.ui;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input.Keys;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.g2d.BitmapFont;
import com.badlogic.gdx.graphics.g2d.GlyphLayout;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.glutils.ShapeRenderer;
import com.badlogic.gdx.math.Rectangle;
import com.spellstorm.assets.FontManager;
import com.spellstorm.math.Vector2D;

/**
 * Settings overlay reachable from TitleScreen and PauseMenuOverlay.
 * Provides Fullscreen toggle, Audio Mute & SFX Volume controls, ControlsOverlay reference list, and Back button.
 */
public class SettingsOverlay {

    public enum Action {
        NONE,
        TOGGLE_FULLSCREEN,
        TOGGLE_MUTE,
        VOLUME_DOWN,
        VOLUME_UP,
        BACK
    }

    public static final float PANEL_WIDTH = 640.0f;
    public static final float PANEL_HEIGHT = 560.0f;
    public static final float VOLUME_STEP = 0.10f;

    private boolean open = false;
    private boolean fullscreen = false;
    private float sfxVolume = 0.80f;
    private boolean muted = false;

    private boolean fullscreenHovered = false;
    private boolean muteHovered = false;
    private boolean volumeDownHovered = false;
    private boolean volumeUpHovered = false;
    private boolean backHovered = false;

    private final Rectangle panelBounds = new Rectangle();
    private final Rectangle fullscreenButtonBounds = new Rectangle();
    private final Rectangle muteButtonBounds = new Rectangle();
    private final Rectangle volumeDownButtonBounds = new Rectangle();
    private final Rectangle volumeBarBounds = new Rectangle();
    private final Rectangle volumeUpButtonBounds = new Rectangle();
    private final Rectangle controlsAreaBounds = new Rectangle();
    private final Rectangle backButtonBounds = new Rectangle();

    public SettingsOverlay() {
        updateLayout(ViewportManager.VIRTUAL_WIDTH, ViewportManager.VIRTUAL_HEIGHT);
    }

    public void open() {
        this.open = true;
        clearHover();
        updateLayout(ViewportManager.VIRTUAL_WIDTH, ViewportManager.VIRTUAL_HEIGHT);
    }

    public void close() {
        this.open = false;
        clearHover();
    }

    public boolean isOpen() {
        return open;
    }

    public boolean isFullscreen() {
        return fullscreen;
    }

    public void setFullscreen(boolean fullscreen) {
        this.fullscreen = fullscreen;
    }

    public void toggleFullscreen() {
        this.fullscreen = !this.fullscreen;
    }

    public void setAudioState(float sfxVolume, boolean muted) {
        this.sfxVolume = clampVolume(sfxVolume);
        this.muted = muted;
    }

    public float getSfxVolume() {
        return sfxVolume;
    }

    public boolean isMuted() {
        return muted;
    }

    private static float clampVolume(float value) {
        if (Float.isNaN(value)) {
            return 0.80f;
        }
        return Math.max(0.0f, Math.min(1.0f, value));
    }

    private void adjustSfxVolume(float delta) {
        float next = clampVolume(sfxVolume + delta);
        this.sfxVolume = Math.round(next * 100.0f) / 100.0f;
    }

    public void updateLayout(float viewW, float viewH) {
        float px = (viewW - PANEL_WIDTH) * 0.5f;
        float py = (viewH - PANEL_HEIGHT) * 0.5f;
        panelBounds.set(px, py, PANEL_WIDTH, PANEL_HEIGHT);

        float rowX = px + 60.0f;
        float rowW = PANEL_WIDTH - 120.0f;
        fullscreenButtonBounds.set(rowX, py + 74.0f, rowW, 42.0f);

        float audioY = py + 126.0f;
        float audioH = 42.0f;
        float muteW = 220.0f;
        float stepW = 42.0f;
        float gapAfterMute = 12.0f;
        float gapAroundBar = 8.0f;

        muteButtonBounds.set(rowX, audioY, muteW, audioH);
        volumeDownButtonBounds.set(rowX + muteW + gapAfterMute, audioY, stepW, audioH);
        volumeUpButtonBounds.set(rowX + rowW - stepW, audioY, stepW, audioH);

        float barX = volumeDownButtonBounds.x + stepW + gapAroundBar;
        float barW = Math.max(40.0f, volumeUpButtonBounds.x - gapAroundBar - barX);
        volumeBarBounds.set(barX, audioY, barW, audioH);

        controlsAreaBounds.set(px + 40.0f, py + 182.0f, PANEL_WIDTH - 80.0f, 296.0f);
        backButtonBounds.set((viewW - 220.0f) * 0.5f, py + PANEL_HEIGHT - 60.0f, 220.0f, 42.0f);
    }

    public void handleMouseMove(Vector2D uiMouse) {
        if (!open || uiMouse == null) {
            clearHover();
            return;
        }
        fullscreenHovered = fullscreenButtonBounds.contains(uiMouse.x, uiMouse.y);
        muteHovered = muteButtonBounds.contains(uiMouse.x, uiMouse.y);
        volumeDownHovered = volumeDownButtonBounds.contains(uiMouse.x, uiMouse.y);
        volumeUpHovered = volumeUpButtonBounds.contains(uiMouse.x, uiMouse.y);
        backHovered = backButtonBounds.contains(uiMouse.x, uiMouse.y);
    }

    public Action handleMouseClick(Vector2D uiMouse) {
        if (!open || uiMouse == null) {
            return Action.NONE;
        }
        if (fullscreenButtonBounds.contains(uiMouse.x, uiMouse.y)) {
            toggleFullscreen();
            return Action.TOGGLE_FULLSCREEN;
        }
        if (muteButtonBounds.contains(uiMouse.x, uiMouse.y)) {
            muted = !muted;
            return Action.TOGGLE_MUTE;
        }
        if (volumeDownButtonBounds.contains(uiMouse.x, uiMouse.y)) {
            adjustSfxVolume(-VOLUME_STEP);
            return Action.VOLUME_DOWN;
        }
        if (volumeUpButtonBounds.contains(uiMouse.x, uiMouse.y)) {
            adjustSfxVolume(VOLUME_STEP);
            return Action.VOLUME_UP;
        }
        if (backButtonBounds.contains(uiMouse.x, uiMouse.y)) {
            return Action.BACK;
        }
        return Action.NONE;
    }

    public Action handleKeyPress(int keycode) {
        if (!open) {
            return Action.NONE;
        }
        if (keycode == Keys.ESCAPE) {
            return Action.BACK;
        }
        if (keycode == Keys.F11) {
            toggleFullscreen();
            return Action.TOGGLE_FULLSCREEN;
        }
        if (keycode == Keys.M) {
            muted = !muted;
            return Action.TOGGLE_MUTE;
        }
        if (keycode == Keys.LEFT || keycode == Keys.MINUS) {
            adjustSfxVolume(-VOLUME_STEP);
            return Action.VOLUME_DOWN;
        }
        if (keycode == Keys.RIGHT || keycode == Keys.PLUS || keycode == Keys.EQUALS) {
            adjustSfxVolume(VOLUME_STEP);
            return Action.VOLUME_UP;
        }
        return Action.NONE;
    }

    public void render(ShapeRenderer sr, SpriteBatch batch, FontManager fontManager,
                       float viewW, float viewH) {
        if (!open) {
            return;
        }
        updateLayout(viewW, viewH);

        if (sr != null) {
            enableAlphaBlend();
            sr.begin(ShapeRenderer.ShapeType.Filled);
            sr.setColor(8f / 255f, 10f / 255f, 18f / 255f, 0.84f);
            sr.rect(0f, 0f, viewW, viewH);

            sr.setColor(20f / 255f, 24f / 255f, 38f / 255f, 0.98f);
            sr.rect(panelBounds.x, panelBounds.y, panelBounds.width, panelBounds.height);

            sr.setColor(90f / 255f, 175f / 255f, 255f / 255f, 1.0f);
            sr.rect(panelBounds.x, panelBounds.y, panelBounds.width, 6.0f);

            // Fullscreen toggle
            sr.setColor(fullscreenHovered
                    ? new Color(65f / 255f, 100f / 255f, 165f / 255f, 1f)
                    : new Color(42f / 255f, 62f / 255f, 104f / 255f, 1f));
            sr.rect(fullscreenButtonBounds.x, fullscreenButtonBounds.y,
                    fullscreenButtonBounds.width, fullscreenButtonBounds.height);

            // Mute toggle button
            if (muted) {
                sr.setColor(muteHovered
                        ? new Color(135f / 255f, 52f / 255f, 64f / 255f, 1f)
                        : new Color(96f / 255f, 36f / 255f, 46f / 255f, 1f));
            } else {
                sr.setColor(muteHovered
                        ? new Color(56f / 255f, 138f / 255f, 102f / 255f, 1f)
                        : new Color(36f / 255f, 96f / 255f, 74f / 255f, 1f));
            }
            sr.rect(muteButtonBounds.x, muteButtonBounds.y, muteButtonBounds.width, muteButtonBounds.height);

            // Volume - / + buttons
            sr.setColor(volumeDownHovered
                    ? new Color(65f / 255f, 95f / 255f, 155f / 255f, 1f)
                    : new Color(40f / 255f, 58f / 255f, 96f / 255f, 1f));
            sr.rect(volumeDownButtonBounds.x, volumeDownButtonBounds.y,
                    volumeDownButtonBounds.width, volumeDownButtonBounds.height);

            sr.setColor(volumeUpHovered
                    ? new Color(65f / 255f, 95f / 255f, 155f / 255f, 1f)
                    : new Color(40f / 255f, 58f / 255f, 96f / 255f, 1f));
            sr.rect(volumeUpButtonBounds.x, volumeUpButtonBounds.y,
                    volumeUpButtonBounds.width, volumeUpButtonBounds.height);

            // SFX volume bar container & fill
            sr.setColor(16f / 255f, 22f / 255f, 36f / 255f, 0.96f);
            sr.rect(volumeBarBounds.x, volumeBarBounds.y, volumeBarBounds.width, volumeBarBounds.height);

            float trackX = volumeBarBounds.x + 10.0f;
            float trackY = volumeBarBounds.y + 26.0f;
            float trackW = Math.max(10.0f, volumeBarBounds.width - 20.0f);
            float trackH = 8.0f;
            sr.setColor(28f / 255f, 36f / 255f, 58f / 255f, 1.0f);
            sr.rect(trackX, trackY, trackW, trackH);

            float fillRatio = clampVolume(sfxVolume);
            if (fillRatio > 0.0f) {
                sr.setColor(muted
                        ? new Color(110f / 255f, 120f / 255f, 140f / 255f, 0.85f)
                        : new Color(85f / 255f, 200f / 255f, 255f / 255f, 1.0f));
                sr.rect(trackX, trackY, trackW * fillRatio, trackH);
            }

            // Back button
            sr.setColor(backHovered
                    ? new Color(65f / 255f, 88f / 255f, 132f / 255f, 1f)
                    : new Color(42f / 255f, 55f / 255f, 84f / 255f, 1f));
            sr.rect(backButtonBounds.x, backButtonBounds.y,
                    backButtonBounds.width, backButtonBounds.height);
            sr.end();

            sr.begin(ShapeRenderer.ShapeType.Line);
            sr.setColor(100f / 255f, 155f / 255f, 235f / 255f, 0.95f);
            sr.rect(panelBounds.x, panelBounds.y, panelBounds.width, panelBounds.height);
            sr.setColor(135f / 255f, 185f / 255f, 255f / 255f, 1.0f);
            sr.rect(fullscreenButtonBounds.x, fullscreenButtonBounds.y,
                    fullscreenButtonBounds.width, fullscreenButtonBounds.height);

            sr.setColor(muted
                    ? new Color(225f / 255f, 105f / 255f, 120f / 255f, 1.0f)
                    : new Color(120f / 255f, 225f / 255f, 175f / 255f, 1.0f));
            sr.rect(muteButtonBounds.x, muteButtonBounds.y, muteButtonBounds.width, muteButtonBounds.height);

            sr.setColor(130f / 255f, 175f / 255f, 245f / 255f, 1.0f);
            sr.rect(volumeDownButtonBounds.x, volumeDownButtonBounds.y,
                    volumeDownButtonBounds.width, volumeDownButtonBounds.height);
            sr.rect(volumeUpButtonBounds.x, volumeUpButtonBounds.y,
                    volumeUpButtonBounds.width, volumeUpButtonBounds.height);

            sr.setColor(90f / 255f, 140f / 255f, 210f / 255f, 0.95f);
            sr.rect(volumeBarBounds.x, volumeBarBounds.y, volumeBarBounds.width, volumeBarBounds.height);

            sr.setColor(145f / 255f, 175f / 255f, 230f / 255f, 1.0f);
            sr.rect(backButtonBounds.x, backButtonBounds.y,
                    backButtonBounds.width, backButtonBounds.height);
            sr.end();
        }

        if (batch != null && fontManager != null) {
            batch.begin();
            BitmapFont titleFont = fontManager.fontTitleLarge != null ? fontManager.fontTitleLarge : fontManager.fontRegular;
            BitmapFont boldFont = fontManager.fontBoldRegular != null ? fontManager.fontBoldRegular : fontManager.fontRegular;
            BitmapFont boldSmallFont = fontManager.fontBoldSmall != null ? fontManager.fontBoldSmall : boldFont;

            float centerX = panelBounds.x + panelBounds.width * 0.5f;
            if (titleFont != null) {
                titleFont.setColor(125f / 255f, 210f / 255f, 255f / 255f, 1.0f);
                GlyphLayout gl = fontManager.measure(titleFont, "SETTINGS");
                float titleZoneTop = panelBounds.y + 6.0f;
                float titleZoneH = Math.max(24.0f, fullscreenButtonBounds.y - titleZoneTop);
                titleFont.draw(batch, "SETTINGS", centerX - gl.width * 0.5f,
                        titleZoneTop + (titleZoneH - gl.height) * 0.5f);
            }

            if (boldFont != null) {
                String fsText = "DISPLAY MODE: " + (fullscreen ? "FULLSCREEN [F11]" : "WINDOWED [F11]");
                boldFont.setColor(Color.WHITE);
                GlyphLayout glFs = fontManager.measure(boldFont, fsText);
                boldFont.draw(batch, fsText,
                        fullscreenButtonBounds.x + (fullscreenButtonBounds.width - glFs.width) * 0.5f,
                        fullscreenButtonBounds.y + (fullscreenButtonBounds.height - glFs.height) * 0.5f);

                String muteText = muted ? "SOUND: MUTED [M]" : "SOUND: ON [M]";
                BitmapFont muteFont = boldFont;
                GlyphLayout glMute = fontManager.measure(muteFont, muteText);
                if (glMute.width > muteButtonBounds.width - 14.0f && boldSmallFont != null) {
                    muteFont = boldSmallFont;
                    glMute = fontManager.measure(muteFont, muteText);
                }
                muteFont.setColor(Color.WHITE);
                muteFont.draw(batch, muteText,
                        muteButtonBounds.x + (muteButtonBounds.width - glMute.width) * 0.5f,
                        muteButtonBounds.y + (muteButtonBounds.height - glMute.height) * 0.5f);

                boldFont.setColor(Color.WHITE);
                GlyphLayout glMinus = fontManager.measure(boldFont, "-");
                boldFont.draw(batch, "-",
                        volumeDownButtonBounds.x + (volumeDownButtonBounds.width - glMinus.width) * 0.5f,
                        volumeDownButtonBounds.y + (volumeDownButtonBounds.height - glMinus.height) * 0.5f);

                GlyphLayout glPlus = fontManager.measure(boldFont, "+");
                boldFont.draw(batch, "+",
                        volumeUpButtonBounds.x + (volumeUpButtonBounds.width - glPlus.width) * 0.5f,
                        volumeUpButtonBounds.y + (volumeUpButtonBounds.height - glPlus.height) * 0.5f);

                String backText = "BACK  [ESC]";
                GlyphLayout glBack = fontManager.measure(boldFont, backText);
                boldFont.draw(batch, backText,
                        backButtonBounds.x + (backButtonBounds.width - glBack.width) * 0.5f,
                        backButtonBounds.y + (backButtonBounds.height - glBack.height) * 0.5f);
            }

            if (boldSmallFont != null) {
                int pct = Math.round(clampVolume(sfxVolume) * 100.0f);
                String volText = "SFX: " + pct + "%";
                boldSmallFont.setColor(muted
                        ? new Color(175f / 255f, 185f / 255f, 205f / 255f, 0.90f)
                        : new Color(215f / 255f, 240f / 255f, 255f / 255f, 1.0f));
                GlyphLayout glVol = fontManager.measure(boldSmallFont, volText);
                boldSmallFont.draw(batch, volText,
                        volumeBarBounds.x + (volumeBarBounds.width - glVol.width) * 0.5f,
                        volumeBarBounds.y + (26.0f - glVol.height) * 0.5f);
            }
            batch.end();
        }

        ControlsOverlay.renderControlsList(
                sr, batch, fontManager,
                controlsAreaBounds.x, controlsAreaBounds.y,
                controlsAreaBounds.width, controlsAreaBounds.height);
    }

    private static void enableAlphaBlend() {
        if (Gdx.gl != null) {
            Gdx.gl.glEnable(GL20.GL_BLEND);
            Gdx.gl.glBlendFuncSeparate(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA,
                    GL20.GL_ONE, GL20.GL_ONE_MINUS_SRC_ALPHA);
        }
    }

    private void clearHover() {
        fullscreenHovered = false;
        muteHovered = false;
        volumeDownHovered = false;
        volumeUpHovered = false;
        backHovered = false;
    }

    public Rectangle getPanelBounds() { return new Rectangle(panelBounds); }
    public Rectangle getFullscreenButtonBounds() { return new Rectangle(fullscreenButtonBounds); }
    public Rectangle getMuteButtonBounds() { return new Rectangle(muteButtonBounds); }
    public Rectangle getVolumeDownButtonBounds() { return new Rectangle(volumeDownButtonBounds); }
    public Rectangle getVolumeBarBounds() { return new Rectangle(volumeBarBounds); }
    public Rectangle getVolumeUpButtonBounds() { return new Rectangle(volumeUpButtonBounds); }
    public Rectangle getControlsAreaBounds() { return new Rectangle(controlsAreaBounds); }
    public Rectangle getBackButtonBounds() { return new Rectangle(backButtonBounds); }
}
