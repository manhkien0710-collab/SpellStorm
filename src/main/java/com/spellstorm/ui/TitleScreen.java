package com.spellstorm.ui;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input.Keys;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.BitmapFont;
import com.badlogic.gdx.graphics.g2d.GlyphLayout;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.glutils.ShapeRenderer;
import com.badlogic.gdx.math.Rectangle;
import com.spellstorm.assets.FontManager;
import com.spellstorm.math.Vector2D;

/**
 * Title screen rendered in virtual 1280x720 y-down UI coordinates when GameState == START.
 * Renders the full-bleed Option B HD pixel-art cover with a left-aligned translucent
 * glassmorphic menu card, audio mute pill, Run Seed display, and Quit confirmation modal.
 */
public class TitleScreen {

    public enum Action {
        NONE,
        PLAY,
        SETTINGS,
        QUIT,
        TOGGLE_MUTE
    }

    public static final float PANEL_X = 52.0f;
    public static final float PANEL_WIDTH = 380.0f;
    public static final float PANEL_HEIGHT = 504.0f;
    public static final float BTN_WIDTH = 292.0f;
    public static final float BTN_HEIGHT = 52.0f;
    public static final float BTN_SPACING = 18.0f;
    public static final float AUDIO_BADGE_HEIGHT = 38.0f;

    private static final float SCRIM_WIDTH = 560.0f;
    private static final float VIGNETTE_HEIGHT = 130.0f;

    private final Rectangle panelBounds = new Rectangle();
    private final Rectangle playButtonBounds = new Rectangle();
    private final Rectangle settingsButtonBounds = new Rectangle();
    private final Rectangle quitButtonBounds = new Rectangle();
    private final Rectangle audioBadgeBounds = new Rectangle();
    private final Rectangle confirmPanelBounds = new Rectangle();
    private final Rectangle confirmQuitButtonBounds = new Rectangle();
    private final Rectangle cancelQuitButtonBounds = new Rectangle();

    private boolean playHovered = false;
    private boolean settingsHovered = false;
    private boolean quitHovered = false;
    private boolean audioBadgeHovered = false;
    private boolean confirmHovered = false;
    private boolean cancelHovered = false;
    private boolean quitConfirmOpen = false;

    public TitleScreen() {
        updateLayout(ViewportManager.VIRTUAL_WIDTH, ViewportManager.VIRTUAL_HEIGHT);
    }

    public void updateLayout(float viewW, float viewH) {
        float panelW = Math.min(PANEL_WIDTH, Math.max(240.0f, viewW - 32.0f));
        float panelH = Math.min(PANEL_HEIGHT, Math.max(380.0f, viewH - 32.0f));
        float panelX = Math.max(16.0f, Math.min(PANEL_X, (viewW - panelW) * 0.5f));
        float panelY = Math.max(12.0f, (viewH - panelH) * 0.5f);
        panelBounds.set(panelX, panelY, panelW, panelH);

        float btnW = Math.min(BTN_WIDTH, panelW - 32.0f);
        float btnX = panelX + (panelW - btnW) * 0.5f;
        float startY = panelY + 178.0f;
        playButtonBounds.set(btnX, startY, btnW, BTN_HEIGHT);
        settingsButtonBounds.set(btnX, startY + BTN_HEIGHT + BTN_SPACING, btnW, BTN_HEIGHT);
        quitButtonBounds.set(btnX, startY + (BTN_HEIGHT + BTN_SPACING) * 2.0f, btnW, BTN_HEIGHT);

        float badgeW = btnW;
        float badgeX = panelX + (panelW - badgeW) * 0.5f;
        float badgeY = Math.max(
                quitButtonBounds.y + BTN_HEIGHT + 16.0f,
                panelY + panelH - 88.0f
        );
        audioBadgeBounds.set(badgeX, badgeY, badgeW, AUDIO_BADGE_HEIGHT);

        float cW = Math.min(420.0f, Math.max(280.0f, viewW - 32.0f));
        float cH = 190.0f;
        float cX = (viewW - cW) * 0.5f;
        float cY = (viewH - cH) * 0.5f;
        confirmPanelBounds.set(cX, cY, cW, cH);

        float cBtnW = 160.0f;
        float cBtnH = 44.0f;
        float cBtnGap = 24.0f;
        float cBtnStartX = cX + (cW - (cBtnW * 2.0f + cBtnGap)) * 0.5f;
        float cBtnY = cY + cH - 68.0f;
        confirmQuitButtonBounds.set(cBtnStartX, cBtnY, cBtnW, cBtnH);
        cancelQuitButtonBounds.set(cBtnStartX + cBtnW + cBtnGap, cBtnY, cBtnW, cBtnH);
    }

    public void handleMouseMove(Vector2D uiMouse) {
        if (uiMouse == null) {
            clearHover();
            return;
        }
        if (quitConfirmOpen) {
            playHovered = false;
            settingsHovered = false;
            quitHovered = false;
            audioBadgeHovered = false;
            confirmHovered = confirmQuitButtonBounds.contains(uiMouse.x, uiMouse.y);
            cancelHovered = cancelQuitButtonBounds.contains(uiMouse.x, uiMouse.y);
        } else {
            playHovered = playButtonBounds.contains(uiMouse.x, uiMouse.y);
            settingsHovered = settingsButtonBounds.contains(uiMouse.x, uiMouse.y);
            quitHovered = quitButtonBounds.contains(uiMouse.x, uiMouse.y);
            audioBadgeHovered = audioBadgeBounds.contains(uiMouse.x, uiMouse.y);
            confirmHovered = false;
            cancelHovered = false;
        }
    }

    public Action handleMouseClick(Vector2D uiMouse) {
        if (uiMouse == null) {
            return Action.NONE;
        }
        if (quitConfirmOpen) {
            if (confirmQuitButtonBounds.contains(uiMouse.x, uiMouse.y)) {
                return Action.QUIT;
            }
            if (cancelQuitButtonBounds.contains(uiMouse.x, uiMouse.y)) {
                quitConfirmOpen = false;
                return Action.NONE;
            }
            return Action.NONE;
        }

        if (playButtonBounds.contains(uiMouse.x, uiMouse.y)) {
            return Action.PLAY;
        }
        if (settingsButtonBounds.contains(uiMouse.x, uiMouse.y)) {
            return Action.SETTINGS;
        }
        if (quitButtonBounds.contains(uiMouse.x, uiMouse.y)) {
            quitConfirmOpen = true;
            return Action.NONE;
        }
        if (audioBadgeBounds.contains(uiMouse.x, uiMouse.y)) {
            return Action.TOGGLE_MUTE;
        }
        return Action.NONE;
    }

    public Action handleKeyPress(int keycode) {
        if (quitConfirmOpen) {
            if (keycode == Keys.ENTER || keycode == Keys.Y) {
                return Action.QUIT;
            }
            if (keycode == Keys.ESCAPE || keycode == Keys.N) {
                quitConfirmOpen = false;
                return Action.NONE;
            }
            return Action.NONE;
        }

        if (keycode == Keys.ENTER || keycode == Keys.SPACE) {
            return Action.PLAY;
        }
        if (keycode == Keys.M) {
            return Action.TOGGLE_MUTE;
        }
        if (keycode == Keys.ESCAPE) {
            quitConfirmOpen = true;
            return Action.NONE;
        }
        return Action.NONE;
    }

    public void render(ShapeRenderer sr, SpriteBatch batch, FontManager fontManager,
                       long seed, float viewW, float viewH) {
        render(sr, batch, fontManager, null, seed, 0.80f, false, viewW, viewH);
    }

    public void render(ShapeRenderer sr, SpriteBatch batch, FontManager fontManager,
                       Texture coverTexture, long seed, float sfxVolume, boolean muted,
                       float viewW, float viewH) {
        updateLayout(viewW, viewH);

        // 1. Full-bleed HD Pixel Art cover (flipY = true because uiCamera is Y-down)
        if (coverTexture != null && batch != null) {
            batch.begin();
            batch.setColor(Color.WHITE);
            batch.draw(coverTexture, 0f, 0f, viewW, viewH, 0, 0,
                    coverTexture.getWidth(), coverTexture.getHeight(), false, true);
            batch.end();
        }

        // 2 & 3. Layer 1: Scrim / fallback backdrop + left glassmorphic panel + buttons + base text
        if (sr != null) {
            enableAlphaBlend();
            sr.begin(ShapeRenderer.ShapeType.Filled);

            if (coverTexture != null) {
                Color cLeft = new Color(8f / 255f, 10f / 255f, 20f / 255f, 0.82f);
                Color cRight = new Color(8f / 255f, 10f / 255f, 20f / 255f, 0.0f);
                sr.rect(0f, 0f, Math.min(viewW, SCRIM_WIDTH), viewH, cLeft, cRight, cRight, cLeft);

                float vigH = Math.min(viewH, VIGNETTE_HEIGHT);
                float vigY = viewH - vigH;
                Color cTop = new Color(8f / 255f, 10f / 255f, 20f / 255f, 0.0f);
                Color cBottom = new Color(8f / 255f, 10f / 255f, 20f / 255f, 0.45f);
                sr.rect(0f, vigY, viewW, vigH, cTop, cTop, cBottom, cBottom);
            } else {
                // Graceful solid atmospheric backdrop when coverTexture is unavailable
                sr.setColor(8f / 255f, 10f / 255f, 18f / 255f, 0.88f);
                sr.rect(0f, 0f, viewW, viewH);
            }

            // Translucent dark arcane glassmorphic card
            sr.setColor(14f / 255f, 18f / 255f, 34f / 255f, 0.82f);
            sr.rect(panelBounds.x, panelBounds.y, panelBounds.width, panelBounds.height);

            // Top cyan accent bar
            sr.setColor(90f / 255f, 190f / 255f, 255f / 255f, 1.0f);
            sr.rect(panelBounds.x, panelBounds.y, panelBounds.width, 6.0f);

            // Subtle header divider
            sr.setColor(100f / 255f, 175f / 255f, 255f / 255f, 0.25f);
            sr.rect(panelBounds.x + 36.0f, playButtonBounds.y - 22.0f, panelBounds.width - 72.0f, 1.0f);

            // Primary buttons
            drawButtonFill(sr, playButtonBounds, playHovered,
                    new Color(40f / 255f, 145f / 255f, 92f / 255f, 0.96f),
                    new Color(62f / 255f, 185f / 255f, 118f / 255f, 1.0f));
            drawButtonFill(sr, settingsButtonBounds, settingsHovered,
                    new Color(38f / 255f, 58f / 255f, 102f / 255f, 0.96f),
                    new Color(58f / 255f, 88f / 255f, 148f / 255f, 1.0f));
            drawButtonFill(sr, quitButtonBounds, quitHovered,
                    new Color(108f / 255f, 34f / 255f, 46f / 255f, 0.96f),
                    new Color(152f / 255f, 50f / 255f, 66f / 255f, 1.0f));

            // Audio pill badge
            if (muted) {
                drawButtonFill(sr, audioBadgeBounds, audioBadgeHovered,
                        new Color(68f / 255f, 32f / 255f, 44f / 255f, 0.92f),
                        new Color(98f / 255f, 48f / 255f, 64f / 255f, 0.98f));
            } else {
                drawButtonFill(sr, audioBadgeBounds, audioBadgeHovered,
                        new Color(22f / 255f, 34f / 255f, 60f / 255f, 0.92f),
                        new Color(36f / 255f, 56f / 255f, 94f / 255f, 0.98f));
            }
            sr.end();

            sr.begin(ShapeRenderer.ShapeType.Line);
            sr.setColor(100f / 255f, 175f / 255f, 255f / 255f, 0.78f);
            sr.rect(panelBounds.x, panelBounds.y, panelBounds.width, panelBounds.height);
            sr.setColor(145f / 255f, 235f / 255f, 180f / 255f, 1f);
            sr.rect(playButtonBounds.x, playButtonBounds.y, playButtonBounds.width, playButtonBounds.height);
            sr.setColor(125f / 255f, 170f / 255f, 240f / 255f, 1f);
            sr.rect(settingsButtonBounds.x, settingsButtonBounds.y, settingsButtonBounds.width, settingsButtonBounds.height);
            sr.setColor(215f / 255f, 95f / 255f, 110f / 255f, 1f);
            sr.rect(quitButtonBounds.x, quitButtonBounds.y, quitButtonBounds.width, quitButtonBounds.height);

            if (muted) {
                sr.setColor(235f / 255f, 115f / 255f, 120f / 255f, 0.95f);
            } else {
                sr.setColor(95f / 255f, 185f / 255f, 245f / 255f, 0.92f);
            }
            sr.rect(audioBadgeBounds.x, audioBadgeBounds.y, audioBadgeBounds.width, audioBadgeBounds.height);
            sr.end();
        }

        BitmapFont titleFont = fontManager != null
                ? (fontManager.fontTitleHuge != null ? fontManager.fontTitleHuge : fontManager.fontRegular) : null;
        BitmapFont titleFallback = fontManager != null
                ? (fontManager.fontTitleLarge != null ? fontManager.fontTitleLarge : titleFont) : null;
        BitmapFont regularFont = fontManager != null
                ? (fontManager.fontRegular != null ? fontManager.fontRegular : fontManager.fontSmall) : null;
        BitmapFont boldFont = fontManager != null
                ? (fontManager.fontBoldRegular != null ? fontManager.fontBoldRegular : fontManager.fontRegular) : null;
        BitmapFont boldSmallFont = fontManager != null
                ? (fontManager.fontBoldSmall != null ? fontManager.fontBoldSmall : boldFont) : null;
        BitmapFont smallFont = fontManager != null
                ? (fontManager.fontSmall != null ? fontManager.fontSmall : fontManager.fontRegular) : null;

        if (batch != null && fontManager != null) {
            batch.begin();
            float centerX = panelBounds.x + panelBounds.width * 0.5f;

            if (titleFont != null) {
                GlyphLayout gl = fontManager.measure(titleFont, "SPELL STORM");
                if (gl.width > panelBounds.width - 28.0f && titleFallback != null && titleFallback != titleFont) {
                    titleFont = titleFallback;
                    gl = fontManager.measure(titleFont, "SPELL STORM");
                }
                float titleX = centerX - gl.width * 0.5f;
                float titleY = panelBounds.y + 36.0f;

                // Subtle dark drop shadow
                titleFont.setColor(4f / 255f, 6f / 255f, 14f / 255f, 0.92f);
                titleFont.draw(batch, "SPELL STORM", titleX + 2.0f, titleY + 2.0f);

                titleFont.setColor(135f / 255f, 215f / 255f, 255f / 255f, 1.0f);
                titleFont.draw(batch, "SPELL STORM", titleX, titleY);
            }

            if (regularFont != null) {
                regularFont.setColor(198f / 255f, 212f / 255f, 236f / 255f, 1.0f);
                String sub = "Elemental Arena Survivor";
                GlyphLayout gl = fontManager.measure(regularFont, sub);
                regularFont.draw(batch, sub, centerX - gl.width * 0.5f, panelBounds.y + 92.0f);
            }

            if (smallFont != null) {
                smallFont.setColor(150f / 255f, 180f / 255f, 222f / 255f, 1.0f);
                String seedText = "RUN SEED: " + seed;
                GlyphLayout gl = fontManager.measure(smallFont, seedText);
                smallFont.draw(batch, seedText, centerX - gl.width * 0.5f, panelBounds.y + 124.0f);
            }

            if (boldFont != null) {
                drawButtonLabel(batch, fontManager, boldFont, playButtonBounds, "PLAY  [ENTER]");
                drawButtonLabel(batch, fontManager, boldFont, settingsButtonBounds, "SETTINGS");
                drawButtonLabel(batch, fontManager, boldFont, quitButtonBounds, "QUIT");
            }

            if (boldSmallFont != null) {
                String audioText = formatAudioBadgeText(sfxVolume, muted);
                boldSmallFont.setColor(muted
                        ? new Color(255f / 255f, 185f / 255f, 185f / 255f, 1.0f)
                        : new Color(195f / 255f, 230f / 255f, 255f / 255f, 1.0f));
                GlyphLayout glAudio = fontManager.measure(boldSmallFont, audioText);
                boldSmallFont.draw(batch, audioText,
                        audioBadgeBounds.x + (audioBadgeBounds.width - glAudio.width) * 0.5f,
                        audioBadgeBounds.y + (audioBadgeBounds.height - glAudio.height) * 0.5f);
            }

            if (smallFont != null) {
                String hint = "ENTER Play  |  M Mute  |  ESC Quit";
                smallFont.setColor(145f / 255f, 165f / 255f, 200f / 255f, 0.90f);
                GlyphLayout glHint = fontManager.measure(smallFont, hint);
                smallFont.draw(batch, hint, centerX - glHint.width * 0.5f, panelBounds.y + panelBounds.height - 32.0f);
            }
            batch.end();
        }

        // 4. Layer 2: Confirmation Modal rendered strictly on top of the base card & cover
        if (quitConfirmOpen) {
            if (sr != null) {
                enableAlphaBlend();
                sr.begin(ShapeRenderer.ShapeType.Filled);
                sr.setColor(5f / 255f, 6f / 255f, 12f / 255f, 0.72f);
                sr.rect(0f, 0f, viewW, viewH);

                sr.setColor(24f / 255f, 26f / 255f, 40f / 255f, 0.98f);
                sr.rect(confirmPanelBounds.x, confirmPanelBounds.y, confirmPanelBounds.width, confirmPanelBounds.height);

                sr.setColor(225f / 255f, 85f / 255f, 95f / 255f, 1.0f);
                sr.rect(confirmPanelBounds.x, confirmPanelBounds.y, confirmPanelBounds.width, 4.0f);

                drawButtonFill(sr, confirmQuitButtonBounds, confirmHovered,
                        new Color(140f / 255f, 42f / 255f, 52f / 255f, 1f),
                        new Color(190f / 255f, 60f / 255f, 72f / 255f, 1f));
                drawButtonFill(sr, cancelQuitButtonBounds, cancelHovered,
                        new Color(48f / 255f, 58f / 255f, 82f / 255f, 1f),
                        new Color(72f / 255f, 88f / 255f, 122f / 255f, 1f));
                sr.end();

                sr.begin(ShapeRenderer.ShapeType.Line);
                sr.setColor(225f / 255f, 85f / 255f, 95f / 255f, 1f);
                sr.rect(confirmPanelBounds.x, confirmPanelBounds.y, confirmPanelBounds.width, confirmPanelBounds.height);
                sr.setColor(255f / 255f, 150f / 255f, 160f / 255f, 1f);
                sr.rect(confirmQuitButtonBounds.x, confirmQuitButtonBounds.y, confirmQuitButtonBounds.width, confirmQuitButtonBounds.height);
                sr.setColor(160f / 255f, 185f / 255f, 225f / 255f, 1f);
                sr.rect(cancelQuitButtonBounds.x, cancelQuitButtonBounds.y, cancelQuitButtonBounds.width, cancelQuitButtonBounds.height);
                sr.end();
            }

            if (batch != null && fontManager != null) {
                batch.begin();
                float cCenterX = confirmPanelBounds.x + confirmPanelBounds.width * 0.5f;
                if (boldFont != null) {
                    boldFont.setColor(Color.WHITE);
                    String prompt = "QUIT SPELL STORM?";
                    GlyphLayout glP = fontManager.measure(boldFont, prompt);
                    boldFont.draw(batch, prompt, cCenterX - glP.width * 0.5f, confirmPanelBounds.y + 32.0f);
                }

                if (regularFont != null) {
                    regularFont.setColor(185f / 255f, 195f / 255f, 215f / 255f, 1.0f);
                    String note = "Are you sure you want to exit?";
                    GlyphLayout glN = fontManager.measure(regularFont, note);
                    regularFont.draw(batch, note, cCenterX - glN.width * 0.5f, confirmPanelBounds.y + 68.0f);
                }

                if (boldFont != null) {
                    drawButtonLabel(batch, fontManager, boldFont, confirmQuitButtonBounds, "CONFIRM");
                    drawButtonLabel(batch, fontManager, boldFont, cancelQuitButtonBounds, "CANCEL");
                }
                batch.end();
            }
        }
    }

    /** Formats the audio pill label using characters guaranteed in FreeTypeFontGenerator.DEFAULT_CHARS. */
    public static String formatAudioBadgeText(float sfxVolume, boolean muted) {
        if (muted) {
            return "SOUND: MUTED  [M]";
        }
        float clamped = Math.max(0.0f, Math.min(1.0f, Float.isNaN(sfxVolume) ? 0.80f : sfxVolume));
        int pct = Math.round(clamped * 100.0f);
        return "SFX: " + pct + "%  \u00b7  [M] MUTE";
    }

    private static void enableAlphaBlend() {
        if (Gdx.gl != null) {
            Gdx.gl.glEnable(GL20.GL_BLEND);
            Gdx.gl.glBlendFuncSeparate(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA,
                    GL20.GL_ONE, GL20.GL_ONE_MINUS_SRC_ALPHA);
        }
    }

    private void drawButtonFill(ShapeRenderer sr, Rectangle r, boolean hovered, Color normal, Color hover) {
        sr.setColor(hovered ? hover : normal);
        sr.rect(r.x, r.y, r.width, r.height);
    }

    private void drawButtonLabel(SpriteBatch batch, FontManager fm, BitmapFont font, Rectangle bounds, String text) {
        font.setColor(Color.WHITE);
        GlyphLayout gl = fm.measure(font, text);
        font.draw(batch, text, bounds.x + (bounds.width - gl.width) * 0.5f, bounds.y + (bounds.height - gl.height) * 0.5f);
    }

    private void clearHover() {
        playHovered = false;
        settingsHovered = false;
        quitHovered = false;
        audioBadgeHovered = false;
        confirmHovered = false;
        cancelHovered = false;
    }

    public boolean isQuitConfirmOpen() {
        return quitConfirmOpen;
    }

    public void setQuitConfirmOpen(boolean quitConfirmOpen) {
        this.quitConfirmOpen = quitConfirmOpen;
    }

    public Rectangle getPanelBounds() { return new Rectangle(panelBounds); }
    public Rectangle getPlayButtonBounds() { return new Rectangle(playButtonBounds); }
    public Rectangle getSettingsButtonBounds() { return new Rectangle(settingsButtonBounds); }
    public Rectangle getQuitButtonBounds() { return new Rectangle(quitButtonBounds); }
    public Rectangle getAudioBadgeBounds() { return new Rectangle(audioBadgeBounds); }
    public Rectangle getConfirmQuitButtonBounds() { return new Rectangle(confirmQuitButtonBounds); }
    public Rectangle getCancelQuitButtonBounds() { return new Rectangle(cancelQuitButtonBounds); }
}
