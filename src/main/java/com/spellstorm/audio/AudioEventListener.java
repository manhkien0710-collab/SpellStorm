package com.spellstorm.audio;

import com.spellstorm.combat.Element;
import com.spellstorm.combat.SpellDefinition;
import com.spellstorm.systems.PowerUpType;

/**
 * Pure Java Observer + Null Object interface for game and UI audio events.
 * Contains no LibGDX dependencies so simulation tests can run with {@link #NO_OP}.
 */
public interface AudioEventListener {

    AudioEventListener NO_OP = new AudioEventListener() {};

    default void onSpellCast(SpellDefinition spell) {}

    default void onSpellImpact(SpellDefinition spell) {}

    default void onPlayerDamaged(float amount) {}

    default void onEnemyDefeated(boolean isBoss) {}

    default void onEnemyRangedCast() {}

    default void onBossSpawned() {}

    default void onBossVolley() {}

    default void onXpCollected(int expValue) {}

    default void onPowerUpCollected(PowerUpType type) {}

    default void onLevelUp(int newLevel) {}

    default void onUpgradeSelected() {}

    default void onElementInfused(Element element, boolean formedCombination) {}

    default void onShootingModeToggled() {}

    default void onUiClick() {}

    default void onGameOver() {}

    default void onTitleScreenEntered() {}
}
