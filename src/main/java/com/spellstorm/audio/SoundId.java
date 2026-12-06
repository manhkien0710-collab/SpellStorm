package com.spellstorm.audio;

/**
 * Authoritative catalog of all 27 sound effects in Spell Storm,
 * pairing asset file names with mix volume, anti-spam cooldown, and pitch jitter.
 */
public enum SoundId {
    SPELL_FIRE_CAST("spell_fire_cast.ogg", 0.62f, 55L, 0.06f),
    SPELL_ICE_CAST("spell_ice_cast.ogg", 0.60f, 55L, 0.06f),
    SPELL_LIGHTNING_CAST("spell_lightning_cast.ogg", 0.58f, 55L, 0.07f),
    SPELL_WIND_CAST("spell_wind_cast.ogg", 0.62f, 55L, 0.06f),
    SPELL_EARTH_CAST("spell_earth_cast.ogg", 0.68f, 65L, 0.05f),
    SPELL_COMBO_FIRESTORM("spell_combo_firestorm.ogg", 0.72f, 80L, 0.04f),
    SPELL_COMBO_FROST_TEMPEST("spell_combo_frost_tempest.ogg", 0.72f, 80L, 0.04f),
    SPELL_COMBO_MAGMA_CORE("spell_combo_magma_core.ogg", 0.75f, 80L, 0.04f),
    IMPACT_FIRE("impact_fire.ogg", 0.54f, 45L, 0.08f),
    IMPACT_ICE("impact_ice.ogg", 0.56f, 45L, 0.08f),
    IMPACT_LIGHTNING("impact_lightning.ogg", 0.52f, 45L, 0.09f),
    IMPACT_WIND("impact_wind.ogg", 0.54f, 45L, 0.08f),
    IMPACT_EARTH("impact_earth.ogg", 0.62f, 50L, 0.06f),
    PLAYER_HURT("player_hurt.ogg", 0.78f, 120L, 0.04f),
    ENEMY_DEATH("enemy_death.ogg", 0.58f, 55L, 0.09f),
    ENEMY_RANGED_CAST("enemy_ranged_cast.ogg", 0.48f, 90L, 0.07f),
    BOSS_SPAWN("boss_spawn.ogg", 0.90f, 500L, 0.0f),
    BOSS_VOLLEY("boss_volley.ogg", 0.70f, 140L, 0.04f),
    BOSS_DEATH("boss_death.ogg", 0.92f, 500L, 0.0f),
    XP_PICKUP("xp_pickup.ogg", 0.50f, 45L, 0.0f),
    POWERUP_PICKUP("powerup_pickup.ogg", 0.78f, 150L, 0.02f),
    LEVEL_UP("level_up.ogg", 0.85f, 300L, 0.0f),
    UPGRADE_SELECT("upgrade_select.ogg", 0.74f, 100L, 0.0f),
    ELEMENT_INFUSE("element_infuse.ogg", 0.62f, 50L, 0.0f),
    UI_CLICK("ui_click.ogg", 0.64f, 40L, 0.03f),
    GAME_OVER("game_over.ogg", 0.85f, 400L, 0.0f),
    TITLE_INTRO("title_intro.ogg", 0.72f, 500L, 0.0f);

    private static final String AUDIO_PREFIX = "audio/";

    private final String fileName;
    private final float baseVolume;
    private final long cooldownMs;
    private final float pitchJitter;

    SoundId(String fileName, float baseVolume, long cooldownMs, float pitchJitter) {
        this.fileName = fileName;
        this.baseVolume = baseVolume;
        this.cooldownMs = cooldownMs;
        this.pitchJitter = pitchJitter;
    }

    public String getFileName() {
        return fileName;
    }

    public String getRelativePath() {
        return AUDIO_PREFIX + fileName;
    }

    public float getBaseVolume() {
        return baseVolume;
    }

    public long getCooldownMs() {
        return cooldownMs;
    }

    public float getPitchJitter() {
        return pitchJitter;
    }
}
