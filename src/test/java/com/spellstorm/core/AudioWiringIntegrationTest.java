package com.spellstorm.core;

import com.badlogic.gdx.Audio;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.Input.Buttons;
import com.badlogic.gdx.Input.Keys;
import com.badlogic.gdx.audio.AudioDevice;
import com.badlogic.gdx.audio.AudioRecorder;
import com.badlogic.gdx.audio.Music;
import com.badlogic.gdx.audio.Sound;
import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.math.Rectangle;
import com.spellstorm.HeadlessTestRunner;
import com.spellstorm.assets.AssetRegistry;
import com.spellstorm.assets.AssetRegistry.FontId;
import com.spellstorm.assets.AssetRegistry.TextureId;
import com.spellstorm.assets.BiomeArtRegistry;
import com.spellstorm.assets.BiomeArtRegistry.BiomeAtlasId;
import com.spellstorm.assets.TextureManager;
import com.spellstorm.audio.AudioEventListener;
import com.spellstorm.audio.AudioManager;
import com.spellstorm.audio.SoundId;
import com.spellstorm.combat.CombatSystem;
import com.spellstorm.combat.Element;
import com.spellstorm.combat.SpellDefinition;
import com.spellstorm.combat.SpellRegistry;
import com.spellstorm.entities.BossEnemy;
import com.spellstorm.entities.Entity;
import com.spellstorm.entities.MeleeEnemy;
import com.spellstorm.entities.Player;
import com.spellstorm.entities.RangedEnemy;
import com.spellstorm.math.Vector2D;
import com.spellstorm.p0.InputIntegrationTest.MockInputController;
import com.spellstorm.systems.ExperienceSystem;
import com.spellstorm.systems.PowerUpManager;
import com.spellstorm.systems.PowerUpType;
import com.spellstorm.ui.CodexOverlay;
import com.spellstorm.ui.GameOverOverlay;
import com.spellstorm.ui.LevelUpOverlay;
import com.spellstorm.ui.PauseMenuOverlay;
import com.spellstorm.ui.SettingsOverlay;
import com.spellstorm.ui.TitleScreen;
import com.spellstorm.ui.ViewportManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Audio & Title Cover End-to-End Wiring Integration Tests")
public class AudioWiringIntegrationTest {

    private Input originalInput;
    private MockInputController mockInput;

    @BeforeAll
    static void init() {
        HeadlessTestRunner.init();
    }

    @BeforeEach
    void setUp() {
        Entity.resetIdCounter(1);
        originalInput = Gdx.input;
        mockInput = new MockInputController();
        Gdx.input = mockInput.createProxy();
    }

    @AfterEach
    void tearDown() {
        Gdx.input = originalInput;
    }

    private record InfuseEvent(Element element, boolean formedCombo) {}

    private static final class RecordingAudioListener implements AudioEventListener {
        final List<SpellDefinition> casts = new ArrayList<>();
        final List<SpellDefinition> impacts = new ArrayList<>();
        final List<Float> playerDamages = new ArrayList<>();
        final List<Boolean> enemyDeaths = new ArrayList<>();
        final List<Integer> xpPickups = new ArrayList<>();
        final List<PowerUpType> powerUps = new ArrayList<>();
        final List<Integer> levelUps = new ArrayList<>();
        final List<InfuseEvent> infuses = new ArrayList<>();

        int rangedCasts = 0;
        int bossSpawns = 0;
        int bossVolleys = 0;
        int upgradeSelects = 0;
        int modeToggles = 0;
        int uiClicks = 0;
        int gameOvers = 0;
        int titleEnters = 0;

        @Override public void onSpellCast(SpellDefinition spell) { casts.add(spell); }
        @Override public void onSpellImpact(SpellDefinition spell) { impacts.add(spell); }
        @Override public void onPlayerDamaged(float amount) { playerDamages.add(amount); }
        @Override public void onEnemyDefeated(boolean isBoss) { enemyDeaths.add(isBoss); }
        @Override public void onEnemyRangedCast() { rangedCasts++; }
        @Override public void onBossSpawned() { bossSpawns++; }
        @Override public void onBossVolley() { bossVolleys++; }
        @Override public void onXpCollected(int expValue) { xpPickups.add(expValue); }
        @Override public void onPowerUpCollected(PowerUpType type) { powerUps.add(type); }
        @Override public void onLevelUp(int newLevel) { levelUps.add(newLevel); }
        @Override public void onUpgradeSelected() { upgradeSelects++; }
        @Override public void onElementInfused(Element element, boolean formedCombination) {
            infuses.add(new InfuseEvent(element, formedCombination));
        }
        @Override public void onShootingModeToggled() { modeToggles++; }
        @Override public void onUiClick() { uiClicks++; }
        @Override public void onGameOver() { gameOvers++; }
        @Override public void onTitleScreenEntered() { titleEnters++; }
    }

    private record SpySoundPlay(SoundId soundId, float volume, float pitch, float pan) {}

    private static final class SpyAudio implements Audio {
        final List<SpySoundPlay> plays = new ArrayList<>();
        final Map<SoundId, Integer> disposedCounts = new EnumMap<>(SoundId.class);

        @Override
        public Sound newSound(FileHandle fileHandle) {
            String name = fileHandle.name();
            SoundId matched = null;
            for (SoundId id : SoundId.values()) {
                if (id.getFileName().equals(name)) {
                    matched = id;
                    break;
                }
            }
            final SoundId soundId = matched;
            return new Sound() {
                @Override public long play() { return play(1.0f); }
                @Override public long play(float volume) { return play(volume, 1.0f, 0.0f); }
                @Override public long play(float volume, float pitch, float pan) {
                    plays.add(new SpySoundPlay(soundId, volume, pitch, pan));
                    return plays.size();
                }
                @Override public long loop() { return 0; }
                @Override public long loop(float volume) { return 0; }
                @Override public long loop(float volume, float pitch, float pan) { return 0; }
                @Override public void stop() {}
                @Override public void pause() {}
                @Override public void resume() {}
                @Override public void dispose() {
                    if (soundId != null) {
                        disposedCounts.merge(soundId, 1, Integer::sum);
                    }
                }
                @Override public void stop(long soundId1) {}
                @Override public void pause(long soundId1) {}
                @Override public void resume(long soundId1) {}
                @Override public void setLooping(long soundId1, boolean looping) {}
                @Override public void setPitch(long soundId1, float pitch) {}
                @Override public void setVolume(long soundId1, float volume) {}
                @Override public void setPan(long soundId1, float pan, float volume) {}
            };
        }

        @Override public AudioDevice newAudioDevice(int samplingRate, boolean isMono) { return null; }
        @Override public AudioRecorder newAudioRecorder(int samplingRate, boolean isMono) { return null; }
        @Override public Music newMusic(FileHandle file) { return null; }
        @Override public boolean switchOutputDevice(String deviceIdentifier) { return false; }
        @Override public String[] getAvailableOutputDevices() { return new String[0]; }
    }

    private static Path resolveProjectRoot() {
        Path cwd = Paths.get("").toAbsolutePath();
        if (Files.exists(cwd.resolve("build.gradle"))) {
            return cwd;
        }
        Path parent = cwd.getParent();
        if (parent != null && Files.exists(parent.resolve("build.gradle"))) {
            return parent;
        }
        return cwd;
    }

    private static int toPhysicalX(ViewportManager vm, float uiX) {
        return Math.round(vm.getViewportX() + uiX * (vm.getViewportWidth() / ViewportManager.VIRTUAL_WIDTH));
    }

    private static int toPhysicalY(ViewportManager vm, float uiY) {
        return Math.round(vm.getViewportY() + uiY * (vm.getViewportHeight() / ViewportManager.VIRTUAL_HEIGHT));
    }

    private static void clickUiBoundsCenter(GameScreen screen, Rectangle bounds) {
        ViewportManager vm = screen.getViewportManager();
        screen.touchDown(
                toPhysicalX(vm, bounds.x + bounds.width * 0.5f),
                toPhysicalY(vm, bounds.y + bounds.height * 0.5f),
                0,
                Buttons.LEFT);
    }

    @Test
    @DisplayName("Simulation systems remain pure (zero LibGDX audio) and null-safe with AudioEventListener.NO_OP")
    void testSimulationSystemsPureAndNoOpSafe() throws IOException {
        Path root = resolveProjectRoot();
        List<String> purePaths = List.of(
                "src/main/java/com/spellstorm/combat/CombatSystem.java",
                "src/main/java/com/spellstorm/systems/ExperienceSystem.java",
                "src/main/java/com/spellstorm/systems/PowerUpManager.java",
                "src/main/java/com/spellstorm/core/GameSession.java"
        );
        for (String rel : purePaths) {
            String src = Files.readString(root.resolve(rel), StandardCharsets.UTF_8);
            assertFalse(src.contains("com.badlogic.gdx.audio"), rel + " must not import LibGDX audio");
            assertFalse(src.contains("AudioManager"), rel + " must not reference AudioManager directly");
        }

        CombatSystem combat = new CombatSystem();
        combat.setAudioEventListener(null);
        assertSame(AudioEventListener.NO_OP, combat.getAudioEventListener());

        ExperienceSystem exp = new ExperienceSystem();
        exp.setAudioEventListener(null);
        assertSame(AudioEventListener.NO_OP, exp.getAudioEventListener());

        PowerUpManager powerUp = new PowerUpManager();
        powerUp.setAudioEventListener(null);
        assertSame(AudioEventListener.NO_OP, powerUp.getAudioEventListener());

        GameSession session = GameSession.createPhase2Session(SpellRegistry.createDefaultRegistry(), 42L, false);
        session.setAudioEventListener(null);
        assertSame(AudioEventListener.NO_OP, session.getAudioEventListener());
        assertSame(AudioEventListener.NO_OP, session.getCombatSystem().getAudioEventListener());
        assertSame(AudioEventListener.NO_OP, session.getExperienceSystem().getAudioEventListener());
        assertSame(AudioEventListener.NO_OP, session.getPowerUpManager().getAudioEventListener());
    }

    @Test
    @DisplayName("Full simulation audio events: infuse/combo, mode toggle, cast/impact, melee/ranged/boss, XP, power-up, level-up, game-over")
    void testFullGameplaySimulationAudioEvents() {
        GameSession session = GameSession.createPhase2Session(SpellRegistry.createDefaultRegistry(), 42L, false);
        RecordingAudioListener spy = new RecordingAudioListener();
        session.setAudioEventListener(spy);
        assertSame(spy, session.getAudioEventListener());

        session.startMatch();
        session.getSpawner().setMaxEnemies(0); // Avoid random wave interference during deterministic unit checks
        Vector2D pPos = session.getPlayer().getPosition().cpy();

        // 1. Shooting mode toggle
        session.toggleShootingMode();
        assertEquals(1, spy.modeToggles);
        session.toggleShootingMode();
        assertEquals(2, spy.modeToggles);

        // 2. Element infusions & combo detection
        // Initial mix is [FIRE]
        session.infuseElement(Element.WIND);     // [FIRE, WIND] -> Firestorm (combo = true)
        session.infuseElement(Element.ICE);      // [WIND, ICE] -> combo = false
        session.infuseElement(Element.LIGHTNING);// [ICE, LIGHTNING] -> Frost Tempest (combo = true)
        session.infuseElement(Element.FIRE);     // [LIGHTNING, FIRE] -> combo = false
        session.infuseElement(Element.EARTH);    // [FIRE, EARTH] -> Magma Core (combo = true)

        assertEquals(List.of(
                new InfuseEvent(Element.WIND, true),
                new InfuseEvent(Element.ICE, false),
                new InfuseEvent(Element.LIGHTNING, true),
                new InfuseEvent(Element.FIRE, false),
                new InfuseEvent(Element.EARTH, true)
        ), spy.infuses);

        // 3. Cast, impact, enemy defeat, XP pickup
        // Active mix is [FIRE, EARTH] -> Magma Core combo; then infuse FIRE twice -> Firebolt
        MeleeEnemy comboTarget = new MeleeEnemy(pPos.cpy().add(85.0f, 0.0f));
        comboTarget.setHealth(10.0f);
        session.addEnemy(comboTarget);

        session.castSpell(comboTarget.getPosition());
        assertEquals(1, spy.casts.size());
        assertEquals("Magma Core (Earth + Fire)", spy.casts.get(0).getName());

        for (int i = 0; i < 20 && comboTarget.isAlive(); i++) {
            session.update(0.05f, pPos, pPos, false);
        }
        assertFalse(comboTarget.isAlive(), "Magma Core should have hit and defeated low-HP MeleeEnemy");
        assertTrue(spy.impacts.stream().anyMatch(s -> "Magma Core (Earth + Fire)".equals(s.getName())));

        // Switch to Firebolt ([FIRE, FIRE]) and verify base spell cast/impact/kill
        session.infuseElement(Element.FIRE);
        session.infuseElement(Element.FIRE);
        for (int i = 0; i < 20 && !session.getPlayer().canCast(); i++) {
            session.update(0.05f, pPos, pPos, false);
        }
        assertTrue(session.getPlayer().canCast(), "Cast cooldown should finish before Firebolt test cast");
        MeleeEnemy target = new MeleeEnemy(pPos.cpy().add(90.0f, 0.0f));
        target.setHealth(10.0f);
        session.addEnemy(target);

        session.castSpell(target.getPosition());
        assertEquals(2, spy.casts.size());
        assertEquals("Firebolt", spy.casts.get(1).getName());

        for (int i = 0; i < 20 && target.isAlive(); i++) {
            session.update(0.05f, pPos, pPos, false);
        }
        assertFalse(target.isAlive(), "Firebolt should have hit and defeated low-HP MeleeEnemy");
        assertTrue(spy.impacts.stream().anyMatch(s -> "Firebolt".equals(s.getName())));
        assertTrue(spy.enemyDeaths.contains(Boolean.FALSE));

        // Walk player onto dropped XP gem (staying below level-up threshold for steps 4-7)
        session.getProgression().reset(5); // expRequiredForLevel(5) = 105
        session.getExperienceSystem().spawnPickup(session.getPlayer().getPosition().cpy(), 15);
        session.update(0.05f, pPos, pPos, false);
        assertTrue(spy.xpPickups.contains(15));
        assertEquals(GameState.PLAYING, session.getGameState());

        // 4. Power-up pickup
        session.getPowerUpManager().spawnPickup(session.getPlayer().getPosition().cpy(), PowerUpType.ARCANE_OVERDRIVE);
        session.update(0.05f, pPos, pPos, false);
        assertEquals(List.of(PowerUpType.ARCANE_OVERDRIVE), spy.powerUps);
        assertEquals(GameState.PLAYING, session.getGameState());

        // 5. Melee contact damage
        MeleeEnemy biter = new MeleeEnemy(session.getPlayer().getPosition().cpy());
        session.addEnemy(biter);
        session.update(0.02f, pPos, pPos, false);
        assertTrue(spy.playerDamages.contains(biter.getContactDamage()),
                "Melee contact must emit onPlayerDamaged(contactDamage)");
        biter.destroy();
        session.update(0.02f, pPos, pPos, false);
        assertEquals(GameState.PLAYING, session.getGameState());

        // 6. Ranged enemy cast & enemy projectile impact on player
        int dmgBeforeRanged = spy.playerDamages.size();
        Vector2D playerNow = session.getPlayer().getPosition().cpy();
        RangedEnemy cultist = new RangedEnemy(playerNow.cpy().add(140.0f, 0.0f));
        while (cultist.getRangedAttackTimer() > 0.0f) {
            cultist.update(0.1f);
        }
        session.addEnemy(cultist);
        // Step AI & shooting + projectile flight into player
        for (int i = 0; i < 30 && spy.playerDamages.size() == dmgBeforeRanged; i++) {
            session.update(0.05f, playerNow, playerNow, false);
        }
        assertTrue(spy.rangedCasts >= 1, "RangedEnemy shot must emit onEnemyRangedCast()");
        assertTrue(spy.playerDamages.size() > dmgBeforeRanged,
                "Enemy projectile hitting player must emit onPlayerDamaged()");
        cultist.destroy();
        session.update(0.02f, playerNow, playerNow, false);
        assertEquals(GameState.PLAYING, session.getGameState());

        // 7. Boss spawn via EnemySpawner, Boss volley, and Boss defeat
        session.getSpawner().setBossSpawnTimer(0.01f);
        session.update(0.05f, pPos, pPos, false);
        assertEquals(1, spy.bossSpawns, "Spawner boss wave must emit onBossSpawned()");

        BossEnemy boss = session.getEnemies().stream()
                .filter(e -> e instanceof BossEnemy)
                .map(e -> (BossEnemy) e)
                .findFirst()
                .orElseThrow();
        boss.setVolleyTimer(0.0f);
        session.update(0.02f, pPos, pPos, false);
        assertTrue(spy.bossVolleys >= 1, "Boss volley must emit onBossVolley()");

        boss.takeDamage(99999.0f, true);
        session.update(0.02f, pPos, pPos, false);
        assertTrue(spy.enemyDeaths.contains(Boolean.TRUE), "Defeating Boss must emit onEnemyDefeated(true)");

        // 8. Level-up, upgrade selected, chained level-up
        int level1Need = session.getProgression().getExpForNextLevel();
        session.getProgression().addExp(level1Need);
        int level2Need = session.getProgression().getExpForNextLevel();
        session.getProgression().addExp(level2Need);
        assertTrue(session.getProgression().getPendingLevelUps() >= 2);

        session.update(0.02f, pPos, pPos, false);
        assertEquals(GameState.LEVEL_UP, session.getGameState());
        assertEquals(1, spy.levelUps.size());

        session.getLevelUpOverlay().selectCard(0);
        session.applySelectedLevelUpUpgrade();
        assertEquals(1, spy.upgradeSelects);
        assertEquals(GameState.LEVEL_UP, session.getGameState(), "Second pending level-up should reopen modal");
        assertEquals(2, spy.levelUps.size(), "Chained level-up modal must emit onLevelUp()");

        session.getLevelUpOverlay().selectCard(0);
        session.applySelectedLevelUpUpgrade();
        assertEquals(2, spy.upgradeSelects);
        assertEquals(GameState.PLAYING, session.getGameState());

        // 9. Game over & idempotency
        session.getPlayer().takeDamage(99999.0f);
        session.update(0.02f, pPos, pPos, false);
        assertEquals(GameState.GAME_OVER, session.getGameState());
        assertEquals(1, spy.gameOvers);
        session.triggerGameOver();
        assertEquals(1, spy.gameOvers, "Idempotent triggerGameOver() must not fire onGameOver() twice");
    }

    @Test
    @DisplayName("GameScreen headless (game==null): zero crashes, Title intro dedup, all UI click callbacks, and global Keys.M")
    void testGameScreenHeadlessNullGameAndAllUiClickCallbacks() {
        GameSession session = GameSession.createPhase2Session(SpellRegistry.createDefaultRegistry(), 101L, false);
        RecordingAudioListener spy = new RecordingAudioListener();
        session.setAudioEventListener(spy);

        GameScreen screen = new GameScreen(null, session, null, null);
        screen.resize(1280, 720);

        // TitleScreen entry fires once across multiple START renders & Settings visit
        screen.render(0.05f);
        screen.render(0.05f);
        assertEquals(1, spy.titleEnters, "onTitleScreenEntered must fire once per entry into START");

        // Audio badge click & Keys.M on TitleScreen
        int clicksBefore = spy.uiClicks;
        clickUiBoundsCenter(screen, screen.getTitleScreen().getAudioBadgeBounds());
        assertTrue(screen.getSettingsOverlay().isMuted());
        assertEquals(clicksBefore + 1, spy.uiClicks);

        screen.keyDown(Keys.M);
        assertFalse(screen.getSettingsOverlay().isMuted());
        assertEquals(clicksBefore + 2, spy.uiClicks);

        // Title Settings -> Toggle Mute, Volume Down/Up, Fullscreen -> Back (does not re-trigger title intro)
        clickUiBoundsCenter(screen, screen.getTitleScreen().getSettingsButtonBounds());
        assertTrue(screen.getSettingsOverlay().isOpen());
        SettingsOverlay settings = screen.getSettingsOverlay();
        clickUiBoundsCenter(screen, settings.getMuteButtonBounds());
        assertTrue(settings.isMuted());
        screen.keyDown(Keys.M);
        assertFalse(settings.isMuted());
        clickUiBoundsCenter(screen, settings.getVolumeDownButtonBounds());
        assertEquals(0.70f, settings.getSfxVolume(), 1e-4f);
        clickUiBoundsCenter(screen, settings.getVolumeUpButtonBounds());
        assertEquals(0.80f, settings.getSfxVolume(), 1e-4f);
        clickUiBoundsCenter(screen, settings.getFullscreenButtonBounds());
        assertTrue(settings.isFullscreen());
        clickUiBoundsCenter(screen, settings.getBackButtonBounds());
        assertFalse(settings.isOpen());

        screen.render(0.05f);
        assertEquals(1, spy.titleEnters, "Returning from Settings on TitleScreen must not re-fire onTitleScreenEntered");

        // Title Quit modal open & cancel clicks
        clickUiBoundsCenter(screen, screen.getTitleScreen().getQuitButtonBounds());
        assertTrue(screen.getTitleScreen().isQuitConfirmOpen());
        clickUiBoundsCenter(screen, screen.getTitleScreen().getCancelQuitButtonBounds());
        assertFalse(screen.getTitleScreen().isQuitConfirmOpen());

        // Start Play -> resets titleIntroPlayed
        clickUiBoundsCenter(screen, screen.getTitleScreen().getPlayButtonBounds());
        assertEquals(GameState.PLAYING, session.getGameState());
        assertTrue(screen.getTutorialOverlay().isActive());
        screen.render(0.05f);

        // Tutorial dismiss click
        int beforeTut = spy.uiClicks;
        clickUiBoundsCenter(screen, screen.getTutorialOverlay().getBannerBounds(true));
        assertFalse(screen.getTutorialOverlay().isActive());
        assertEquals(beforeTut + 1, spy.uiClicks);

        // Global Keys.M while playing shows banner notification
        screen.keyDown(Keys.M);
        assertTrue(screen.getSettingsOverlay().isMuted());
        assertEquals("SOUND: MUTED [M]", session.getModeNotificationText());
        assertEquals(beforeTut + 2, spy.uiClicks);

        screen.keyDown(Keys.M);
        assertFalse(screen.getSettingsOverlay().isMuted());
        assertEquals("SOUND: ON [M]", session.getModeNotificationText());
        assertEquals(beforeTut + 3, spy.uiClicks);

        // Codex open via 'C' and close via Close button
        screen.keyDown(Keys.C);
        assertTrue(screen.getCodexOverlay().isVisible());
        assertEquals(beforeTut + 4, spy.uiClicks);
        clickUiBoundsCenter(screen, screen.getCodexOverlay().getCloseButtonBounds(true));
        assertFalse(screen.getCodexOverlay().isVisible());
        assertEquals(beforeTut + 5, spy.uiClicks);

        // Pause menu -> Resume -> Pause -> Restart -> Pause -> Quit to Title
        screen.keyDown(Keys.ESCAPE);
        assertTrue(screen.getPauseMenuOverlay().isOpen());
        assertEquals(beforeTut + 6, spy.uiClicks);

        PauseMenuOverlay pause = screen.getPauseMenuOverlay();
        clickUiBoundsCenter(screen, pause.getResumeButtonBounds());
        assertFalse(pause.isOpen());
        assertEquals(beforeTut + 7, spy.uiClicks);

        screen.keyDown(Keys.P);
        assertTrue(pause.isOpen());
        clickUiBoundsCenter(screen, pause.getRestartButtonBounds());
        assertEquals(GameState.PLAYING, session.getGameState());
        assertTrue(screen.getTutorialOverlay().isActive());

        // Dismiss tutorial with SPACE -> fires onUiClick
        int beforeSpaceTut = spy.uiClicks;
        screen.keyDown(Keys.SPACE);
        assertFalse(screen.getTutorialOverlay().isActive());
        assertEquals(beforeSpaceTut + 1, spy.uiClicks);

        // GameOver click Restart -> GameOver Escape Quit to Title -> Title intro fires a 2nd time
        session.getPlayer().takeDamage(99999.0f);
        screen.render(0.05f);
        assertEquals(GameState.GAME_OVER, session.getGameState());
        for (int i = 0; i < 6; i++) {
            screen.render(0.05f);
        }
        GameOverOverlay go = session.getGameOverOverlay();
        Rectangle restartBtn = go.getRestartButtonBounds();
        ViewportManager vm = screen.getViewportManager();
        int rx = toPhysicalX(vm, restartBtn.x + restartBtn.width * 0.5f);
        int ry = toPhysicalY(vm, restartBtn.y + restartBtn.height * 0.5f);
        int beforeGoRestart = spy.uiClicks;
        screen.touchDown(rx, ry, 0, Buttons.LEFT);
        screen.touchUp(rx, ry, 0, Buttons.LEFT);
        assertEquals(GameState.PLAYING, session.getGameState());
        assertEquals(beforeGoRestart + 1, spy.uiClicks);

        session.getPlayer().takeDamage(99999.0f);
        screen.render(0.05f);
        screen.keyDown(Keys.ESCAPE);
        assertEquals(GameState.START, session.getGameState());
        screen.render(0.05f);
        assertEquals(2, spy.titleEnters, "Re-entering TitleScreen after Quit must emit onTitleScreenEntered again");
    }

    @Test
    @DisplayName("AudioManager syncs with TitleScreen, SettingsOverlay, Keys.M, and SpellStormGame lifecycle")
    void testAudioManagerSyncAndSpellStormGameLifecycle() {
        Audio previousAudio = Gdx.audio;
        GL20 previousGl = Gdx.gl;
        GL20 previousGl20 = Gdx.gl20;

        SpyAudio spyAudio = new SpyAudio();
        AtomicLong clockMs = new AtomicLong(1000L);
        AudioManager audioManager = new AudioManager(clockMs::get, new Random(42L));
        TextureManager textureManager = new TextureManager();

        try {
            Gdx.audio = spyAudio;
            audioManager.loadAll();
            assertEquals(27, audioManager.getLoadedSoundCount());
            assertTrue(textureManager.loadTitleCover());
            assertTrue(textureManager.hasTitleCoverTexture());

            GameSession session = GameSession.createPhase2Session(SpellRegistry.createDefaultRegistry(), 77L, false);
            session.setAudioEventListener(audioManager);

            SpellStormGame gameDouble = new SpellStormGame() {
                @Override
                public AudioManager getAudioManager() {
                    return audioManager;
                }
            };

            GameScreen screen = new GameScreen(gameDouble, session, textureManager, null);
            screen.show();
            screen.resize(1280, 720);

            // First START render plays TITLE_INTRO
            screen.render(0.05f);
            assertEquals(1, spyAudio.plays.size());
            assertEquals(SoundId.TITLE_INTRO, spyAudio.plays.get(0).soundId());

            // Mute via TitleScreen audio badge -> AudioManager & SettingsOverlay both muted
            clockMs.addAndGet(1000L);
            clickUiBoundsCenter(screen, screen.getTitleScreen().getAudioBadgeBounds());
            assertTrue(audioManager.isMuted());
            assertTrue(screen.getSettingsOverlay().isMuted());

            // Open SettingsOverlay -> reflects muted state from AudioManager
            clickUiBoundsCenter(screen, screen.getTitleScreen().getSettingsButtonBounds());
            assertTrue(screen.getSettingsOverlay().isOpen());
            assertTrue(screen.getSettingsOverlay().isMuted());
            assertEquals(AudioManager.DEFAULT_MASTER_VOLUME, screen.getSettingsOverlay().getSfxVolume(), 1e-4f);

            // Unmute & adjust volume via SettingsOverlay -> updates AudioManager
            clockMs.addAndGet(1000L);
            clickUiBoundsCenter(screen, screen.getSettingsOverlay().getMuteButtonBounds());
            assertFalse(audioManager.isMuted());
            assertFalse(screen.getSettingsOverlay().isMuted());
            assertEquals(SoundId.UI_CLICK, spyAudio.plays.get(spyAudio.plays.size() - 1).soundId());

            clockMs.addAndGet(1000L);
            clickUiBoundsCenter(screen, screen.getSettingsOverlay().getVolumeDownButtonBounds());
            assertEquals(0.70f, audioManager.getMasterVolume(), 1e-4f);
            assertEquals(0.70f, screen.getSettingsOverlay().getSfxVolume(), 1e-4f);

            clockMs.addAndGet(1000L);
            screen.keyDown(Keys.EQUALS);
            assertEquals(0.80f, audioManager.getMasterVolume(), 1e-4f);
            assertEquals(0.80f, screen.getSettingsOverlay().getSfxVolume(), 1e-4f);

            clockMs.addAndGet(1000L);
            screen.keyDown(Keys.ESCAPE); // Back to TitleScreen
            assertFalse(screen.getSettingsOverlay().isOpen());

            // Start Play & test global Keys.M sync
            clockMs.addAndGet(1000L);
            clickUiBoundsCenter(screen, screen.getTitleScreen().getPlayButtonBounds());
            assertEquals(GameState.PLAYING, session.getGameState());

            clockMs.addAndGet(1000L);
            screen.keyDown(Keys.M);
            assertTrue(audioManager.isMuted());
            assertTrue(screen.getSettingsOverlay().isMuted());
            assertEquals("SOUND: MUTED [M]", session.getModeNotificationText());

            clockMs.addAndGet(1000L);
            screen.keyDown(Keys.M);
            assertFalse(audioManager.isMuted());
            assertFalse(screen.getSettingsOverlay().isMuted());
            assertEquals("SOUND: ON [M]", session.getModeNotificationText());

            // Verify SpellStormGame.create() + dispose() lifecycle with buffer-safe Mock GL
            AtomicInteger bufCounter = new AtomicInteger(500);
            GL20 bufferSafeGl = (GL20) Proxy.newProxyInstance(
                    GL20.class.getClassLoader(),
                    new Class<?>[]{GL20.class},
                    (proxy, method, args) -> {
                        if ("glGenBuffer".equals(method.getName())) {
                            return bufCounter.incrementAndGet();
                        }
                        return method.invoke(previousGl20, args);
                    });
            Gdx.gl = bufferSafeGl;
            Gdx.gl20 = bufferSafeGl;

            SpellStormGame realGame = new SpellStormGame(new EngineConfig.Builder()
                    .mode(EngineConfig.MODE_TILEMAP)
                    .seed(42L)
                    .build());
            realGame.create();
            try {
                assertNotNull(realGame.getAudioManager());
                assertEquals(27, realGame.getAudioManager().getLoadedSoundCount());
                assertSame(realGame.getAudioManager(), realGame.getSession().getAudioEventListener());
                assertTrue(realGame.getTextureManager().hasTitleCoverTexture());
                assertTrue(realGame.getSession().isStartScreen());
                // Render a frame on START (title cover skips world pass without throwing)
                assertDoesNotThrow(realGame::render);
                assertTrue(spyAudio.plays.stream().anyMatch(p -> p.soundId() == SoundId.TITLE_INTRO));
            } finally {
                realGame.dispose();
            }
            assertNull(realGame.getAudioManager(), "dispose() must dispose and clear audioManager");
        } finally {
            textureManager.dispose();
            audioManager.dispose();
            Gdx.audio = previousAudio;
            Gdx.gl = previousGl;
            Gdx.gl20 = previousGl20;
        }
    }

    @Test
    @DisplayName("DesktopLauncher asset inventory reaches 76 (36 textures + 3 fonts + license + README + 7 biome + 1 cover + 27 audio)")
    void testDesktopLauncherAssetInventoryCount76() {
        int count = 0;
        for (TextureId id : TextureId.values()) {
            FileHandle h = AssetRegistry.resolveFile("textures", id.getSubPath());
            assertTrue(h != null && h.exists(), "Missing texture: " + id.getSubPath());
            count++;
        }
        for (FontId id : FontId.values()) {
            String p = id.getPath();
            String fileName = p.substring(p.lastIndexOf('/') + 1);
            FileHandle h = AssetRegistry.resolveFile("fonts", fileName);
            assertTrue(h != null && h.exists(), "Missing font: " + p);
            count++;
        }
        assertTrue(AssetRegistry.resolveFile("fonts", "DejaVu-LICENSE.txt").exists());
        count++;
        assertTrue(AssetRegistry.resolveFile("", "README.md").exists()
                || AssetRegistry.resolveFile("assets", "README.md").exists());
        count++;
        assertTrue(AssetRegistry.resolveFile("textures", BiomeArtRegistry.MANIFEST_SUBPATH).exists());
        count++;
        for (BiomeAtlasId id : BiomeAtlasId.values()) {
            assertTrue(AssetRegistry.resolveFile("textures", id.getSubPath()).exists());
            count++;
        }
        assertTrue(AssetRegistry.resolveFile("textures", TextureManager.TITLE_COVER_SUBPATH).exists());
        count++;
        for (SoundId id : SoundId.values()) {
            FileHandle h = AssetRegistry.resolveFile("audio", id.getFileName());
            assertTrue(h != null && h.exists(), "Missing audio: " + id.getRelativePath());
            count++;
        }
        assertEquals(76, count, "Total verified runtime assets must equal 76");
    }
}
