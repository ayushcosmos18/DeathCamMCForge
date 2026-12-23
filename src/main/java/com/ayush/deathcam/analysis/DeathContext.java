package com.ayush.deathcam.analysis;

import net.minecraft.world.phys.Vec3;

/**
 * Analyzed context for a player death, passed to the CinematicDirector.
 */
public record DeathContext(
        KillerType killerType,
        int killerEntityId,
        int directEntityId,
        long deathTick,
        long shotStartTick,
        Vec3 deathPos,
        Vec3 focusPos,
        String damageMsgId
) {
}
