package com.spellstorm.audio;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.audio.Sound;
import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.utils.Disposable;
import com.spellstorm.assets.AssetRegistry;
import com.spellstorm.combat.Element;
import com.spellstorm.combat.ElementSet;
import com.spellstorm.combat.SpellDefinition;
import com.spellstorm.systems.PowerUpType;

import java.util.EnumMap;
import java.util.Map;
import java.util.Random;
import java.util.function.LongSupplier;

/**
 * Owns loaded LibGDX {@link Sound} handles, applies master volume/mute and per-sound
 * cooldown/pitch-jitter policies, and maps gameplay/UI events to SFX playback.
 */
public class AudioManager implements AudioEventListener, Disposable {

    public static final float DEFAULT_MASTER_VOLUME = 0.80f;
    public static final float VOLUME_STEP = 0.10f;

    private static final float MIN_PITCH = 0.5f;
    private static final float MAX_PITCH = 2.0f;
    private static final long XP_STREAK_WINDOW_MS = 650L;
    private static final int XP_STREAK_MAX_STEPS = 8;
    private static final float XP_STREAK_PITCH_STEP = 0.045f;
    private static final float COMBINATION_CHIME_PITCH = 1.12f;

    private record SpellSoundPair(SoundId cast, SoundId impact) {}

    private static final SpellSoundPair DEFAULT_SPELL_SOUNDS =
            new SpellSoundPair(SoundId.SPELL_FIRE_CAST, SoundId.IMPACT_FIRE);

    private static final Map<Element, SpellSoundPair> BASE_SPELL_SOUNDS = Map.of(
            Element.FIRE, new SpellSoundPair(SoundId.SPELL_FIRE_CAST, SoundId.IMPACT_FIRE),
            Element.ICE, new SpellSoundPair(SoundId.SPELL_ICE_CAST, SoundId.IMPACT_ICE),
            Element.LIGHTNING, new SpellSoundPair(SoundId.SPELL_LIGHTNING_CAST, SoundId.IMPACT_LIGHTNING),
            Element.WIND, new SpellSoundPair(SoundId.SPELL_WIND_CAST, SoundId.IMPACT_WIND),
            Element.EARTH, new SpellSoundPair(SoundId.SPELL_EARTH_CAST, SoundId.IMPACT_EARTH)
    );

    private static final SpellSoundPair COMBO_FIRESTORM_SOUNDS =
            new SpellSoundPair(SoundId.SPELL_COMBO_FIRESTORM, SoundId.IMPACT_FIRE);
    private static final SpellSoundPair COMBO_FROST_TEMPEST_SOUNDS =
            new SpellSoundPair(SoundId.SPELL_COMBO_FROST_TEMPEST, SoundId.IMPACT_ICE);
    private static final SpellSoundPair COMBO_MAGMA_CORE_SOUNDS =
            new SpellSoundPair(SoundId.SPELL_COMBO_MAGMA_CORE, SoundId.IMPACT_EARTH);

    private static final Map<Element, Float> ELEMENT_INFUSE_PITCHES = Map.of(
            Element.FIRE, 0.96f,
            Element.ICE, 1.08f,
            Element.LIGHTNING, 1.18f,
            Element.WIND, 1.03f,
            Element.EARTH, 0.86f
    );

    private final LongSupplier clockMs;
    private final Random rng;
    private final Map<SoundId, Sound> sounds = new EnumMap<>(SoundId.class);
    private final Map<SoundId, Long> lastPlayedAtMs = new EnumMap<>(SoundId.class);

    private float masterVolume = DEFAULT_MASTER_VOLUME;
    private boolean muted = false;

    private boolean hasLastXpPickup = false;
    private long lastXpPickupMs = 0L;
    private int xpStreakSteps = 0;

    public AudioManager() {
        this(System::currentTimeMillis, new Random());
    }

    public AudioManager(LongSupplier clockMs, Random rng) {
        this.clockMs = clockMs != null ? clockMs : System::currentTimeMillis;
        this.rng = rng != null ? rng : new Random();
    }

    /**
     * Loads all 27 registered {@link SoundId} clips via {@link AssetRegistry#resolveFile}
     * and {@code Gdx.audio.newSound(handle)}, skipping cleanly if {@code Gdx.audio} is null
     * or any asset is missing or fails to decode.
     */
    public void loadAll() {
        if (Gdx.audio == null) {
            return;
        }
        for (SoundId id : SoundId.values()) {
            if (sounds.containsKey(id)) {
                continue;
            }
            try {
                FileHandle handle = AssetRegistry.resolveFile("audio", id.getFileName());
                if (handle == null || !handle.exists()) {
                    System.err.println("[AudioManager] Notice: Sound not found: " + id.getRelativePath());
                    continue;
                }
                Sound sound = Gdx.audio.newSound(handle);
                if (sound != null) {
                    sounds.put(id, sound);
                }
            } catch (Exception e) {
                System.err.println("[AudioManager] Warning: Failed to load " + id.getRelativePath() + ": " + e.getMessage());
            }
        }
    }

    public boolean play(SoundId id) {
        return playInternal(id, true, 1.0f, clockMs.getAsLong());
    }

    public boolean play(SoundId id, float pitchOverride) {
        return playInternal(id, false, pitchOverride, clockMs.getAsLong());
    }

    private boolean playInternal(SoundId id, boolean useJitter, float pitchOverride, long now) {
        if (id == null || muted || masterVolume <= 0.0f) {
            return false;
        }
        Sound sound = sounds.get(id);
        if (sound == null) {
            return false;
        }

        long cooldown = id.getCooldownMs();
        Long prevPlayed = lastPlayedAtMs.get(id);
        if (cooldown > 0L && prevPlayed != null && now >= prevPlayed && (now - prevPlayed) < cooldown) {
            return false;
        }

        float effectiveVolume = clamp(id.getBaseVolume() * masterVolume, 0.0f, 1.0f);
        if (effectiveVolume <= 0.0f) {
            return false;
        }

        float pitch;
        if (useJitter) {
            float jitter = id.getPitchJitter();
            if (jitter > 0.0f) {
                float offset = (rng.nextFloat() * 2.0f - 1.0f) * jitter;
                pitch = clamp(1.0f + offset, MIN_PITCH, MAX_PITCH);
            } else {
                pitch = 1.0f;
            }
        } else {
            pitch = Float.isNaN(pitchOverride) ? 1.0f : clamp(pitchOverride, MIN_PITCH, MAX_PITCH);
        }

        try {
            sound.play(effectiveVolume, pitch, 0.0f);
            lastPlayedAtMs.put(id, now);
            return true;
        } catch (Exception e) {
            System.err.println("[AudioManager] Warning: Error playing " + id.getFileName() + ": " + e.getMessage());
            return false;
        }
    }

    // -------------------------------------------------------------------------
    // AudioEventListener callbacks
    // -------------------------------------------------------------------------

    @Override
    public void onSpellCast(SpellDefinition spell) {
        play(resolveSpellSounds(spell).cast());
    }

    @Override
    public void onSpellImpact(SpellDefinition spell) {
        play(resolveSpellSounds(spell).impact());
    }

    @Override
    public void onPlayerDamaged(float amount) {
        play(SoundId.PLAYER_HURT);
    }

    @Override
    public void onEnemyDefeated(boolean isBoss) {
        play(isBoss ? SoundId.BOSS_DEATH : SoundId.ENEMY_DEATH);
    }

    @Override
    public void onEnemyRangedCast() {
        play(SoundId.ENEMY_RANGED_CAST);
    }

    @Override
    public void onBossSpawned() {
        play(SoundId.BOSS_SPAWN);
    }

    @Override
    public void onBossVolley() {
        play(SoundId.BOSS_VOLLEY);
    }

    @Override
    public void onXpCollected(int expValue) {
        long now = clockMs.getAsLong();
        int nextSteps = (hasLastXpPickup && now >= lastXpPickupMs && (now - lastXpPickupMs) <= XP_STREAK_WINDOW_MS)
                ? Math.min(XP_STREAK_MAX_STEPS, xpStreakSteps + 1)
                : 0;
        float pitch = 1.0f + nextSteps * XP_STREAK_PITCH_STEP;
        if (playInternal(SoundId.XP_PICKUP, false, pitch, now)) {
            xpStreakSteps = nextSteps;
            lastXpPickupMs = now;
            hasLastXpPickup = true;
        }
    }

    @Override
    public void onPowerUpCollected(PowerUpType type) {
        play(SoundId.POWERUP_PICKUP);
    }

    @Override
    public void onLevelUp(int newLevel) {
        play(SoundId.LEVEL_UP);
    }

    @Override
    public void onUpgradeSelected() {
        play(SoundId.UPGRADE_SELECT);
    }

    @Override
    public void onElementInfused(Element element, boolean formedCombination) {
        float pitch = element != null
                ? ELEMENT_INFUSE_PITCHES.getOrDefault(element, 1.0f)
                : 1.0f;
        play(SoundId.ELEMENT_INFUSE, pitch);
        if (formedCombination) {
            play(SoundId.UPGRADE_SELECT, COMBINATION_CHIME_PITCH);
        }
    }

    @Override
    public void onShootingModeToggled() {
        play(SoundId.UI_CLICK);
    }

    @Override
    public void onUiClick() {
        play(SoundId.UI_CLICK);
    }

    @Override
    public void onGameOver() {
        play(SoundId.GAME_OVER);
    }

    @Override
    public void onTitleScreenEntered() {
        play(SoundId.TITLE_INTRO);
    }

    private static SpellSoundPair resolveSpellSounds(SpellDefinition spell) {
        if (spell == null || spell.getElements() == null) {
            return DEFAULT_SPELL_SOUNDS;
        }
        ElementSet elements = spell.getElements();
        int count = elements.count();
        if (count == 2) {
            if (elements.contains(Element.FIRE) && elements.contains(Element.WIND)) {
                return COMBO_FIRESTORM_SOUNDS;
            }
            if (elements.contains(Element.ICE) && elements.contains(Element.LIGHTNING)) {
                return COMBO_FROST_TEMPEST_SOUNDS;
            }
            if (elements.contains(Element.EARTH) && elements.contains(Element.FIRE)) {
                return COMBO_MAGMA_CORE_SOUNDS;
            }
            return DEFAULT_SPELL_SOUNDS;
        }
        if (count == 1) {
            for (Element element : Element.values()) {
                if (elements.contains(element)) {
                    return BASE_SPELL_SOUNDS.getOrDefault(element, DEFAULT_SPELL_SOUNDS);
                }
            }
        }
        return DEFAULT_SPELL_SOUNDS;
    }

    // -------------------------------------------------------------------------
    // Volume & state management
    // -------------------------------------------------------------------------

    public float getMasterVolume() {
        return masterVolume;
    }

    public void setMasterVolume(float v) {
        if (Float.isNaN(v)) {
            return;
        }
        this.masterVolume = clamp(v, 0.0f, 1.0f);
    }

    public void adjustMasterVolume(float delta) {
        if (Float.isNaN(delta)) {
            return;
        }
        setMasterVolume(this.masterVolume + delta);
    }

    public boolean isMuted() {
        return muted;
    }

    public void setMuted(boolean muted) {
        this.muted = muted;
    }

    public boolean toggleMute() {
        this.muted = !this.muted;
        return this.muted;
    }

    public int getLoadedSoundCount() {
        return sounds.size();
    }

    public boolean hasSound(SoundId id) {
        return id != null && sounds.containsKey(id);
    }

    @Override
    public void dispose() {
        for (Sound sound : sounds.values()) {
            if (sound != null) {
                try {
                    sound.dispose();
                } catch (Exception ignored) {
                }
            }
        }
        sounds.clear();
        lastPlayedAtMs.clear();
        hasLastXpPickup = false;
        lastXpPickupMs = 0L;
        xpStreakSteps = 0;
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }
}
