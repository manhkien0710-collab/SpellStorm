package com.spellstorm.audio;

import com.badlogic.gdx.Audio;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.audio.AudioDevice;
import com.badlogic.gdx.audio.AudioRecorder;
import com.badlogic.gdx.audio.Music;
import com.badlogic.gdx.audio.Sound;
import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.graphics.Color;
import com.spellstorm.HeadlessTestRunner;
import com.spellstorm.assets.AssetRegistry;
import com.spellstorm.combat.Element;
import com.spellstorm.combat.ElementSet;
import com.spellstorm.combat.ProjectileProfile;
import com.spellstorm.combat.SpellDefinition;
import com.spellstorm.combat.SpellRegistry;
import com.spellstorm.systems.PowerUpType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(HeadlessTestRunner.class)
@DisplayName("Audio System & 27-Clip OGG SFX Pack Verification")
public class AudioSystemTest {

    private record PlayCall(SoundId soundId, float volume, float pitch, float pan) {}

    private static final class RecordingSound implements Sound {
        private final SoundId soundId;
        private final List<PlayCall> calls;
        private int disposeCount = 0;

        RecordingSound(SoundId soundId, List<PlayCall> calls) {
            this.soundId = soundId;
            this.calls = calls;
        }

        @Override public long play() { return play(1.0f); }
        @Override public long play(float volume) { return play(volume, 1.0f, 0.0f); }

        @Override
        public long play(float volume, float pitch, float pan) {
            calls.add(new PlayCall(soundId, volume, pitch, pan));
            return calls.size();
        }

        @Override public long loop() { return 0; }
        @Override public long loop(float volume) { return 0; }
        @Override public long loop(float volume, float pitch, float pan) { return 0; }
        @Override public void stop() {}
        @Override public void pause() {}
        @Override public void resume() {}

        @Override
        public void dispose() {
            disposeCount++;
        }

        @Override public void stop(long soundId) {}
        @Override public void pause(long soundId) {}
        @Override public void resume(long soundId) {}
        @Override public void setLooping(long soundId, boolean looping) {}
        @Override public void setPitch(long soundId, float pitch) {}
        @Override public void setVolume(long soundId, float volume) {}
        @Override public void setPan(long soundId, float pan, float volume) {}
    }

    private static final class RecordingAudio implements Audio {
        final List<PlayCall> calls = new ArrayList<>();
        final Map<SoundId, RecordingSound> createdSounds = new EnumMap<>(SoundId.class);
        final Set<String> failFiles = new HashSet<>();

        @Override
        public Sound newSound(FileHandle fileHandle) {
            String name = fileHandle.name();
            if (failFiles.contains(name)) {
                throw new RuntimeException("Simulated audio decode error for " + name);
            }
            SoundId matched = null;
            for (SoundId id : SoundId.values()) {
                if (id.getFileName().equals(name)) {
                    matched = id;
                    break;
                }
            }
            RecordingSound spy = new RecordingSound(matched, calls);
            if (matched != null) {
                createdSounds.put(matched, spy);
            }
            return spy;
        }

        @Override public AudioDevice newAudioDevice(int samplingRate, boolean isMono) { return null; }
        @Override public AudioRecorder newAudioRecorder(int samplingRate, boolean isMono) { return null; }
        @Override public Music newMusic(FileHandle file) { return null; }
        @Override public boolean switchOutputDevice(String deviceIdentifier) { return false; }
        @Override public String[] getAvailableOutputDevices() { return new String[0]; }
    }

    private static AudioManager createLoadedSpyManager(RecordingAudio audio, AtomicLong clock, Random rng) {
        Audio previous = Gdx.audio;
        Gdx.audio = audio;
        try {
            AudioManager manager = new AudioManager(clock::get, rng);
            manager.loadAll();
            return manager;
        } finally {
            Gdx.audio = previous;
        }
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

    // -------------------------------------------------------------------------
    // 1. Asset inventory, OGG headers & SoundId metadata
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("All 27 SoundId entries exist as valid Ogg Vorbis assets with consistent metadata")
    void testAll27SoundAssetsAndEnumMetadata() throws IOException {
        SoundId[] all = SoundId.values();
        assertEquals(27, all.length, "Must define exactly 27 SoundId entries");

        Set<String> seenFileNames = new HashSet<>();
        for (SoundId id : all) {
            assertNotNull(id.getFileName());
            assertTrue(id.getFileName().endsWith(".ogg"), "Must be .ogg: " + id.getFileName());
            assertTrue(seenFileNames.add(id.getFileName()), "Duplicate fileName: " + id.getFileName());
            assertEquals("audio/" + id.getFileName(), id.getRelativePath());
            assertTrue(id.getBaseVolume() > 0f && id.getBaseVolume() <= 1.0f,
                    "Invalid baseVolume for " + id);
            assertTrue(id.getCooldownMs() > 0L, "Invalid cooldownMs for " + id);
            assertTrue(id.getPitchJitter() >= 0f && id.getPitchJitter() <= 0.25f,
                    "Invalid pitchJitter for " + id);

            FileHandle resolved = AssetRegistry.resolveFile("audio", id.getFileName());
            assertNotNull(resolved);
            assertTrue(resolved.exists(), "Missing audio file via AssetRegistry: " + id.getRelativePath());
            assertTrue(resolved.length() > 1000L, "Audio file unexpectedly tiny: " + id.getRelativePath());

            FileHandle headlessResolved = HeadlessTestRunner.resolveAsset(id.getRelativePath());
            assertTrue(headlessResolved.exists(), "Missing audio file via HeadlessTestRunner: " + id.getRelativePath());

            try (InputStream in = resolved.read()) {
                byte[] header = in.readNBytes(4);
                assertEquals(4, header.length);
                assertEquals('O', header[0]);
                assertEquals('g', header[1]);
                assertEquals('g', header[2]);
                assertEquals('S', header[3], "Invalid OggS magic header for " + id.getFileName());
            }
        }
    }

    @Test
    @DisplayName("SoundId runtime registry contracts and mix bounds hold without dev sources")
    void testRuntimeSoundIdContractsAndMixBounds() {
        Set<String> relativePaths = new HashSet<>();
        for (SoundId id : SoundId.values()) {
            assertFalse(id.getFileName().isBlank(), "Blank fileName for " + id);
            assertTrue(relativePaths.add(id.getRelativePath()), "Duplicate relativePath for " + id);
            assertTrue(id.getCooldownMs() > 0L && id.getCooldownMs() <= 500L,
                    "Unexpected cooldownMs for " + id + ": " + id.getCooldownMs());
            assertTrue(id.getPitchJitter() >= 0.0f && id.getPitchJitter() <= 0.25f,
                    "Unexpected pitchJitter for " + id + ": " + id.getPitchJitter());
            assertTrue(id.getBaseVolume() > 0.0f && id.getBaseVolume() <= 1.0f,
                    "Unexpected baseVolume for " + id + ": " + id.getBaseVolume());
        }
        assertEquals(27, relativePaths.size(), "Must have 27 distinct audio relative paths");

        AudioManager fallbackConstructed = new AudioManager(null, null);
        try {
            fallbackConstructed.loadAll();
            assertEquals(27, fallbackConstructed.getLoadedSoundCount(),
                    "AudioManager(null, null) must load all 27 runtime OGG clips");
        } finally {
            fallbackConstructed.dispose();
        }
    }

    // -------------------------------------------------------------------------
    // 2. AudioEventListener Null Object & zero-LibGDX purity
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("AudioEventListener.NO_OP handles all 16 callbacks safely and has zero LibGDX imports")
    void testAudioEventListenerNoOpAndPurity() throws IOException {
        Path listenerPath = resolveProjectRoot()
                .resolve("src/main/java/com/spellstorm/audio/AudioEventListener.java");
        String source = Files.readString(listenerPath, StandardCharsets.UTF_8);
        assertFalse(source.contains("com.badlogic"),
                "AudioEventListener must have zero LibGDX imports");

        AudioEventListener listener = AudioEventListener.NO_OP;
        assertNotNull(listener);
        SpellDefinition sample = SpellRegistry.createDefaultRegistry().baseSpell(Element.FIRE);
        assertDoesNotThrow(() -> {
            listener.onSpellCast(sample);
            listener.onSpellCast(null);
            listener.onSpellImpact(sample);
            listener.onSpellImpact(null);
            listener.onPlayerDamaged(12.5f);
            listener.onEnemyDefeated(false);
            listener.onEnemyDefeated(true);
            listener.onEnemyRangedCast();
            listener.onBossSpawned();
            listener.onBossVolley();
            listener.onXpCollected(10);
            listener.onPowerUpCollected(PowerUpType.ARCANE_OVERDRIVE);
            listener.onLevelUp(2);
            listener.onUpgradeSelected();
            listener.onElementInfused(Element.FIRE, false);
            listener.onElementInfused(Element.WIND, true);
            listener.onShootingModeToggled();
            listener.onUiClick();
            listener.onGameOver();
            listener.onTitleScreenEntered();
        });
    }

    // -------------------------------------------------------------------------
    // 3. Loading, resilience, and disposal
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("AudioManager loads all 27 sounds under HeadlessTestRunner and disposes idempotently")
    void testHeadlessLoadAllAndIdempotentDispose() {
        AudioManager manager = new AudioManager();
        assertEquals(0, manager.getLoadedSoundCount());
        assertFalse(manager.hasSound(SoundId.UI_CLICK));
        assertFalse(manager.hasSound(null));

        manager.loadAll();
        assertEquals(27, manager.getLoadedSoundCount(), "All 27 sounds must load in headless MockAudio");
        for (SoundId id : SoundId.values()) {
            assertTrue(manager.hasSound(id), "Missing loaded SoundId: " + id);
        }

        // Calling loadAll() again should be safe and idempotent
        manager.loadAll();
        assertEquals(27, manager.getLoadedSoundCount());

        manager.dispose();
        assertEquals(0, manager.getLoadedSoundCount());
        assertFalse(manager.hasSound(SoundId.UI_CLICK));
        assertDoesNotThrow(manager::dispose, "dispose() must be idempotent");
    }

    @Test
    @DisplayName("AudioManager skips cleanly when Gdx.audio is null or individual sound decode fails")
    void testGracefulHandlingWhenAudioNullOrLoadThrows() {
        Audio previous = Gdx.audio;
        try {
            Gdx.audio = null;
            AudioManager nullAudioManager = new AudioManager();
            assertDoesNotThrow(nullAudioManager::loadAll);
            assertEquals(0, nullAudioManager.getLoadedSoundCount());
            assertFalse(nullAudioManager.play(SoundId.UI_CLICK));
            nullAudioManager.dispose();

            RecordingAudio faultyAudio = new RecordingAudio();
            faultyAudio.failFiles.add(SoundId.BOSS_DEATH.getFileName());
            faultyAudio.failFiles.add(SoundId.UI_CLICK.getFileName());
            Gdx.audio = faultyAudio;

            AudioManager partialManager = new AudioManager();
            assertDoesNotThrow(partialManager::loadAll);
            assertEquals(25, partialManager.getLoadedSoundCount());
            assertFalse(partialManager.hasSound(SoundId.BOSS_DEATH));
            assertFalse(partialManager.hasSound(SoundId.UI_CLICK));
            assertTrue(partialManager.hasSound(SoundId.SPELL_FIRE_CAST));

            assertFalse(partialManager.play(SoundId.BOSS_DEATH));
            assertTrue(partialManager.play(SoundId.SPELL_FIRE_CAST));

            partialManager.dispose();
            assertEquals(1, faultyAudio.createdSounds.get(SoundId.SPELL_FIRE_CAST).disposeCount);
        } finally {
            Gdx.audio = previous;
        }
    }

    // -------------------------------------------------------------------------
    // 4. Master volume, mute, cooldown, and pitch jitter/clamping
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("Master volume clamping, adjustment, mute gating, and cooldown exemption when muted")
    void testVolumeAndMuteControls() {
        RecordingAudio audio = new RecordingAudio();
        AtomicLong clock = new AtomicLong(1000L);
        AudioManager manager = createLoadedSpyManager(audio, clock, new Random(1L));
        try {
            assertEquals(0.80f, AudioManager.DEFAULT_MASTER_VOLUME, 1e-6f);
            assertEquals(0.10f, AudioManager.VOLUME_STEP, 1e-6f);
            assertEquals(0.80f, manager.getMasterVolume(), 1e-6f);
            assertFalse(manager.isMuted());

            manager.setMasterVolume(1.5f);
            assertEquals(1.0f, manager.getMasterVolume(), 1e-6f);
            manager.setMasterVolume(-0.4f);
            assertEquals(0.0f, manager.getMasterVolume(), 1e-6f);
            manager.setMasterVolume(0.50f);
            manager.setMasterVolume(Float.NaN);
            assertEquals(0.50f, manager.getMasterVolume(), 1e-6f);

            manager.adjustMasterVolume(AudioManager.VOLUME_STEP);
            assertEquals(0.60f, manager.getMasterVolume(), 1e-5f);
            manager.adjustMasterVolume(-2.0f);
            assertEquals(0.0f, manager.getMasterVolume(), 1e-6f);

            // masterVolume <= 0 blocks playback without consuming cooldown
            assertFalse(manager.play(SoundId.UI_CLICK));
            assertTrue(audio.calls.isEmpty());

            manager.setMasterVolume(0.50f);
            assertTrue(manager.play(SoundId.UI_CLICK));
            assertEquals(1, audio.calls.size());
            assertEquals(SoundId.UI_CLICK.getBaseVolume() * 0.50f, audio.calls.get(0).volume(), 1e-5f);
            assertEquals(0.0f, audio.calls.get(0).pan(), 1e-6f);

            // Mute toggles & blocks playback
            manager.setMuted(true);
            assertTrue(manager.isMuted());
            clock.addAndGet(500L);
            assertFalse(manager.play(SoundId.LEVEL_UP));
            assertEquals(1, audio.calls.size());

            assertFalse(manager.toggleMute());
            assertFalse(manager.isMuted());
            assertTrue(manager.play(SoundId.LEVEL_UP));
            assertEquals(2, audio.calls.size());
        } finally {
            manager.dispose();
        }
    }

    @Test
    @DisplayName("Per-sound cooldownMs enforced from t=0 and independent across SoundIds")
    void testCooldownEnforcementAndClockStartAtZero() {
        RecordingAudio audio = new RecordingAudio();
        AtomicLong clock = new AtomicLong(0L);
        AudioManager manager = createLoadedSpyManager(audio, clock, new Random(7L));
        try {
            // Even when clock starts at 0L, first play must succeed
            assertTrue(manager.play(SoundId.SPELL_FIRE_CAST));
            assertEquals(1, audio.calls.size());

            // Within 55ms cooldown -> throttled
            clock.set(54L);
            assertFalse(manager.play(SoundId.SPELL_FIRE_CAST));
            assertEquals(1, audio.calls.size());

            // Different SoundId is independent -> plays immediately
            assertTrue(manager.play(SoundId.IMPACT_FIRE));
            assertEquals(2, audio.calls.size());

            // Exactly at 55ms -> cooldown expired -> plays again
            clock.set(55L);
            assertTrue(manager.play(SoundId.SPELL_FIRE_CAST));
            assertEquals(3, audio.calls.size());

            // Null SoundId returns false safely
            assertFalse(manager.play(null));
            assertFalse(manager.play(null, 1.1f));
        } finally {
            manager.dispose();
        }
    }

    @Test
    @DisplayName("Pitch jitter stays bounded and play(id, pitchOverride) clamps to [0.5f, 2.0f]")
    void testPitchJitterAndOverrideClamping() {
        RecordingAudio audio = new RecordingAudio();
        AtomicLong clock = new AtomicLong(0L);
        AudioManager manager = createLoadedSpyManager(audio, clock, new Random(12345L));
        try {
            // Sound with pitchJitter == 0.0f always plays at exact 1.0f
            for (int i = 0; i < 5; i++) {
                clock.addAndGet(1000L);
                assertTrue(manager.play(SoundId.LEVEL_UP));
                assertEquals(1.0f, audio.calls.get(audio.calls.size() - 1).pitch(), 1e-6f);
            }

            // Sound with pitchJitter > 0 varies within [1 - jitter, 1 + jitter]
            float jitter = SoundId.ENEMY_DEATH.getPitchJitter();
            Set<Float> observedPitches = new HashSet<>();
            for (int i = 0; i < 12; i++) {
                clock.addAndGet(1000L);
                assertTrue(manager.play(SoundId.ENEMY_DEATH));
                float p = audio.calls.get(audio.calls.size() - 1).pitch();
                assertTrue(p >= 1.0f - jitter - 1e-6f && p <= 1.0f + jitter + 1e-6f,
                        "Pitch out of jitter bounds: " + p);
                observedPitches.add(p);
            }
            assertTrue(observedPitches.size() > 1, "Jittered pitches should vary across calls");

            // Explicit pitchOverride clamps to [0.5f, 2.0f]
            clock.addAndGet(1000L);
            assertTrue(manager.play(SoundId.UI_CLICK, 0.1f));
            assertEquals(0.5f, audio.calls.get(audio.calls.size() - 1).pitch(), 1e-6f);

            clock.addAndGet(1000L);
            assertTrue(manager.play(SoundId.UI_CLICK, 3.5f));
            assertEquals(2.0f, audio.calls.get(audio.calls.size() - 1).pitch(), 1e-6f);

            clock.addAndGet(1000L);
            assertTrue(manager.play(SoundId.UI_CLICK, 1.37f));
            assertEquals(1.37f, audio.calls.get(audio.calls.size() - 1).pitch(), 1e-6f);

            clock.addAndGet(1000L);
            assertTrue(manager.play(SoundId.UI_CLICK, Float.NaN));
            assertEquals(1.0f, audio.calls.get(audio.calls.size() - 1).pitch(), 1e-6f);
        } finally {
            manager.dispose();
        }
    }

    // -------------------------------------------------------------------------
    // 5. Gameplay event mapping contracts
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("onSpellCast and onSpellImpact map all 5 base elements, 3 combos, and fallbacks")
    void testSpellCastAndImpactMapping() {
        RecordingAudio audio = new RecordingAudio();
        AtomicLong clock = new AtomicLong(0L);
        AudioManager manager = createLoadedSpyManager(audio, clock, new Random(9L));
        SpellRegistry registry = SpellRegistry.createDefaultRegistry();
        try {
            Map<Element, SoundId> expectedBaseCasts = Map.of(
                    Element.FIRE, SoundId.SPELL_FIRE_CAST,
                    Element.ICE, SoundId.SPELL_ICE_CAST,
                    Element.LIGHTNING, SoundId.SPELL_LIGHTNING_CAST,
                    Element.WIND, SoundId.SPELL_WIND_CAST,
                    Element.EARTH, SoundId.SPELL_EARTH_CAST
            );
            Map<Element, SoundId> expectedBaseImpacts = Map.of(
                    Element.FIRE, SoundId.IMPACT_FIRE,
                    Element.ICE, SoundId.IMPACT_ICE,
                    Element.LIGHTNING, SoundId.IMPACT_LIGHTNING,
                    Element.WIND, SoundId.IMPACT_WIND,
                    Element.EARTH, SoundId.IMPACT_EARTH
            );

            for (Element element : Element.values()) {
                SpellDefinition spell = registry.baseSpell(element);
                clock.addAndGet(1000L);
                manager.onSpellCast(spell);
                assertEquals(expectedBaseCasts.get(element), audio.calls.get(audio.calls.size() - 1).soundId());

                clock.addAndGet(1000L);
                manager.onSpellImpact(spell);
                assertEquals(expectedBaseImpacts.get(element), audio.calls.get(audio.calls.size() - 1).soundId());
            }

            // Combination recipes (including reversed element order in ElementSet)
            SpellDefinition firestorm = registry.combination(Element.WIND, Element.FIRE);
            SpellDefinition frostTempest = registry.combination(Element.LIGHTNING, Element.ICE);
            SpellDefinition magmaCore = registry.combination(Element.FIRE, Element.EARTH);

            clock.addAndGet(1000L);
            manager.onSpellCast(firestorm);
            assertEquals(SoundId.SPELL_COMBO_FIRESTORM, audio.calls.get(audio.calls.size() - 1).soundId());
            clock.addAndGet(1000L);
            manager.onSpellImpact(firestorm);
            assertEquals(SoundId.IMPACT_FIRE, audio.calls.get(audio.calls.size() - 1).soundId());

            clock.addAndGet(1000L);
            manager.onSpellCast(frostTempest);
            assertEquals(SoundId.SPELL_COMBO_FROST_TEMPEST, audio.calls.get(audio.calls.size() - 1).soundId());
            clock.addAndGet(1000L);
            manager.onSpellImpact(frostTempest);
            assertEquals(SoundId.IMPACT_ICE, audio.calls.get(audio.calls.size() - 1).soundId());

            clock.addAndGet(1000L);
            manager.onSpellCast(magmaCore);
            assertEquals(SoundId.SPELL_COMBO_MAGMA_CORE, audio.calls.get(audio.calls.size() - 1).soundId());
            clock.addAndGet(1000L);
            manager.onSpellImpact(magmaCore);
            assertEquals(SoundId.IMPACT_EARTH, audio.calls.get(audio.calls.size() - 1).soundId());

            // Null & unknown fallback -> SPELL_FIRE_CAST / IMPACT_FIRE
            SpellDefinition emptySpell = new SpellDefinition("Blank", "", new ElementSet(),
                    Color.WHITE, Color.WHITE, new ProjectileProfile());
            SpellDefinition unknownCombo = new SpellDefinition("Unknown", "",
                    new ElementSet(Element.ICE, Element.WIND), Color.WHITE, Color.WHITE, new ProjectileProfile());

            for (SpellDefinition fallback : List.of(emptySpell, unknownCombo)) {
                clock.addAndGet(1000L);
                manager.onSpellCast(fallback);
                assertEquals(SoundId.SPELL_FIRE_CAST, audio.calls.get(audio.calls.size() - 1).soundId());

                clock.addAndGet(1000L);
                manager.onSpellImpact(fallback);
                assertEquals(SoundId.IMPACT_FIRE, audio.calls.get(audio.calls.size() - 1).soundId());
            }

            clock.addAndGet(1000L);
            manager.onSpellCast(null);
            assertEquals(SoundId.SPELL_FIRE_CAST, audio.calls.get(audio.calls.size() - 1).soundId());
            clock.addAndGet(1000L);
            manager.onSpellImpact(null);
            assertEquals(SoundId.IMPACT_FIRE, audio.calls.get(audio.calls.size() - 1).soundId());
        } finally {
            manager.dispose();
        }
    }

    @Test
    @DisplayName("onXpCollected escalates pitch up to 8 steps within 650ms and resets after >650ms")
    void testXpCollectedStreakPitchEscalation() {
        RecordingAudio audio = new RecordingAudio();
        AtomicLong clock = new AtomicLong(0L);
        AudioManager manager = createLoadedSpyManager(audio, clock, new Random(1L));
        try {
            // Steps 0..8 within 650ms window (100ms apart, exceeding 45ms XP_PICKUP cooldown)
            for (int step = 0; step <= 8; step++) {
                manager.onXpCollected(10);
                PlayCall call = audio.calls.get(audio.calls.size() - 1);
                assertEquals(SoundId.XP_PICKUP, call.soundId());
                assertEquals(1.0f + step * 0.045f, call.pitch(), 1e-5f,
                        "Unexpected pitch at XP streak step " + step);
                clock.addAndGet(100L);
            }

            // Step 9+ caps at 8 steps (1.36f), including exact 650ms boundary
            clock.addAndGet(550L); // total 650ms since step 8
            manager.onXpCollected(10);
            assertEquals(1.0f + 8 * 0.045f, audio.calls.get(audio.calls.size() - 1).pitch(), 1e-5f);

            // Cooldown-throttled pickup (<45ms) is suppressed and does not skip streak
            clock.addAndGet(20L);
            int countBefore = audio.calls.size();
            manager.onXpCollected(10);
            assertEquals(countBefore, audio.calls.size());

            // Beyond 650ms resets streak back to step 0 (1.0f)
            clock.addAndGet(631L); // total 651ms since last played XP
            manager.onXpCollected(10);
            assertEquals(1.0f, audio.calls.get(audio.calls.size() - 1).pitch(), 1e-5f);

            // Next pickup within 650ms resumes at step 1 (1.045f)
            clock.addAndGet(100L);
            manager.onXpCollected(10);
            assertEquals(1.045f, audio.calls.get(audio.calls.size() - 1).pitch(), 1e-5f);
        } finally {
            manager.dispose();
        }
    }

    @Test
    @DisplayName("onElementInfused uses distinct per-element pitch and triggers UPGRADE_SELECT on combination")
    void testElementInfusedPitchesAndCombinationChime() {
        RecordingAudio audio = new RecordingAudio();
        AtomicLong clock = new AtomicLong(0L);
        AudioManager manager = createLoadedSpyManager(audio, clock, new Random(1L));
        try {
            Map<Element, Float> expectedPitches = Map.of(
                    Element.FIRE, 0.96f,
                    Element.ICE, 1.08f,
                    Element.LIGHTNING, 1.18f,
                    Element.WIND, 1.03f,
                    Element.EARTH, 0.86f
            );

            for (Element element : Element.values()) {
                clock.addAndGet(200L);
                int before = audio.calls.size();
                manager.onElementInfused(element, false);
                assertEquals(before + 1, audio.calls.size());
                PlayCall call = audio.calls.get(before);
                assertEquals(SoundId.ELEMENT_INFUSE, call.soundId());
                assertEquals(expectedPitches.get(element), call.pitch(), 1e-5f,
                        "Pitch mismatch for " + element);
            }

            // Formed combination plays ELEMENT_INFUSE + UPGRADE_SELECT at 1.12f
            clock.addAndGet(200L);
            int beforeCombo = audio.calls.size();
            manager.onElementInfused(Element.WIND, true);
            assertEquals(beforeCombo + 2, audio.calls.size());
            assertEquals(SoundId.ELEMENT_INFUSE, audio.calls.get(beforeCombo).soundId());
            assertEquals(1.03f, audio.calls.get(beforeCombo).pitch(), 1e-5f);
            assertEquals(SoundId.UPGRADE_SELECT, audio.calls.get(beforeCombo + 1).soundId());
            assertEquals(1.12f, audio.calls.get(beforeCombo + 1).pitch(), 1e-5f);
        } finally {
            manager.dispose();
        }
    }

    @Test
    @DisplayName("Remaining gameplay, boss, and UI events trigger their exact SoundIds")
    void testRemainingEventCallbacks() {
        RecordingAudio audio = new RecordingAudio();
        AtomicLong clock = new AtomicLong(0L);
        AudioManager manager = createLoadedSpyManager(audio, clock, new Random(3L));
        try {
            List<Runnable> actions = List.of(
                    () -> manager.onPlayerDamaged(15.0f),
                    () -> manager.onEnemyDefeated(false),
                    () -> manager.onEnemyDefeated(true),
                    manager::onEnemyRangedCast,
                    manager::onBossSpawned,
                    manager::onBossVolley,
                    () -> manager.onPowerUpCollected(PowerUpType.ELEMENTAL_BURST),
                    () -> manager.onLevelUp(3),
                    manager::onUpgradeSelected,
                    manager::onShootingModeToggled,
                    manager::onUiClick,
                    manager::onGameOver,
                    manager::onTitleScreenEntered
            );
            List<SoundId> expected = List.of(
                    SoundId.PLAYER_HURT,
                    SoundId.ENEMY_DEATH,
                    SoundId.BOSS_DEATH,
                    SoundId.ENEMY_RANGED_CAST,
                    SoundId.BOSS_SPAWN,
                    SoundId.BOSS_VOLLEY,
                    SoundId.POWERUP_PICKUP,
                    SoundId.LEVEL_UP,
                    SoundId.UPGRADE_SELECT,
                    SoundId.UI_CLICK,
                    SoundId.UI_CLICK,
                    SoundId.GAME_OVER,
                    SoundId.TITLE_INTRO
            );

            assertEquals(expected.size(), actions.size());
            for (int i = 0; i < actions.size(); i++) {
                clock.addAndGet(1000L);
                int before = audio.calls.size();
                actions.get(i).run();
                assertEquals(before + 1, audio.calls.size(), "Action index " + i + " should play 1 sound");
                assertEquals(expected.get(i), audio.calls.get(before).soundId(),
                        "Wrong SoundId for callback index " + i);
            }
        } finally {
            manager.dispose();
        }
    }
}
