package com.ayush.deathcam.director.shots;

import com.ayush.deathcam.analysis.DeathContext;
import com.ayush.deathcam.director.CameraRig;
import com.ayush.deathcam.director.Shot;
import com.ayush.deathcam.director.SpeedRamp;
import com.ayush.deathcam.playback.ReplaySession;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * Cinematic shot for melee chasers (zombies, spiders, husks, PvP melee, etc.):
 * 1. Dramatic notice whip-zoom + funky sound cue when the mob locks onto you
 * 2. Low tracking shot as it closes distance
 * 3. Close over-the-shoulder strike shot
 */
public final class ChaserShot implements Shot {
    private static final double SENSE_END = 1.65;
    private static final double TRACK_END = 4.6;
    private static final double DURATION = 7.6;

    private final DeathContext context;
    private final SpeedRamp speedRamp;
    private boolean noticeCuePlayed = false;
    private boolean funkyBellPlayed = false;

    public ChaserShot(DeathContext context, ReplaySession session) {
        this.context = context;
        double strikeTick = session.findStrikeTick(context.killerEntityId());
        double leadStart = Math.max(session.getStartTick(), strikeTick - 55.0);
        session.setReplayTick(leadStart);

        this.speedRamp = new SpeedRamp()
                .add(0.0, 0.50)
                .add(0.45, 0.16)   // brief dramatic slow-down on the notice zoom!
                .add(SENSE_END, 0.34)
                .add(TRACK_END - 0.3, 0.22)
                .add(TRACK_END + 0.5, 0.14)
                .add(DURATION, 0.30);
    }

    @Override
    public void update(double elapsedSeconds, double deltaSeconds, CameraRig rig, ReplaySession session, ClientLevel level) {
        double speed = speedRamp.evaluate(elapsedSeconds);
        session.advance(deltaSeconds, speed);
        double tick = session.getReplayTick();

        // Funky comedic 2-note sting as the zombie is noticed
        if (!noticeCuePlayed && elapsedSeconds >= 0.08) {
            noticeCuePlayed = true;
            Minecraft.getInstance().getSoundManager().play(
                    SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_BASS.value(), 0.75f, 0.85f)
            );
        }
        if (!funkyBellPlayed && elapsedSeconds >= 0.28) {
            funkyBellPlayed = true;
            Minecraft.getInstance().getSoundManager().play(
                    SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_COW_BELL.value(), 1.35f, 0.7f)
            );
        }

        Vec3 playerPos = session.getInterpolatedPos(session.getLocalPlayerId(), tick);
        if (playerPos == null) {
            playerPos = context.deathPos();
        }
        Vec3 mobPos = session.getInterpolatedPos(context.killerEntityId(), tick);
        if (mobPos == null) {
            mobPos = context.focusPos();
        }

        Vec3 toPlayer = playerPos.subtract(mobPos);
        Vec3 flatDir = toPlayer.horizontalDistanceSqr() > 1e-4
                ? new Vec3(toPlayer.x, 0.0, toPlayer.z).normalize()
                : new Vec3(1.0, 0.0, 0.0);
        Vec3 side = new Vec3(-flatDir.z, 0.0, flatDir.x);

        if (elapsedSeconds < SENSE_END) {
            // Phase 1: punchy whip-zoom right onto the mob's face when noticed!
            double t = elapsedSeconds / SENSE_END;
            double zoomPunch = Math.sin(Math.min(1.0, t * 2.2) * Math.PI * 0.5);
            double easeOut = Math.max(0.0, (t - 0.45) / 0.55);
            float fovOffset = (float) (-26.0 * zoomPunch + 14.0 * easeOut);

            Vec3 look = mobPos.add(0.0, 1.45, 0.0);
            Vec3 desired = mobPos
                    .add(flatDir.scale(Mth.lerp(zoomPunch, 4.6, 2.3)))
                    .add(side.scale(Mth.lerp(t, 2.4, 0.9)))
                    .add(0.0, Mth.lerp(t, 2.0, 1.3), 0.0);
            float DutchRoll = (float) (Math.sin(t * Math.PI) * 5.0);
            rig.setFovOffset(fovOffset);
            rig.steerToward(level, desired, look, DutchRoll, deltaSeconds, 12.0);
            return;
        }

        if (elapsedSeconds < TRACK_END) {
            // Phase 2: dynamic side-rear tracking shot following the mob
            double t = (elapsedSeconds - SENSE_END) / (TRACK_END - SENSE_END);
            Vec3 look = mobPos.lerp(playerPos, 0.35).add(0.0, 1.15, 0.0);
            Vec3 desired = mobPos
                    .subtract(flatDir.scale(Mth.lerp(t, 3.0, 2.2)))
                    .add(side.scale(Mth.lerp(t, 2.4, 1.8)))
                    .add(0.0, 1.45, 0.0);
            rig.setFovOffset(-6.0f);
            rig.steerToward(level, desired, look, 2.0f, deltaSeconds, 7.5);
            return;
        }

        // Phase 3: tight strike shot circling slightly around the victim + attacker
        double strikeT = Mth.clamp((elapsedSeconds - TRACK_END) / (DURATION - TRACK_END), 0.0, 1.0);
        Vec3 mid = mobPos.lerp(playerPos, 0.5).add(0.0, 1.0, 0.0);
        Vec3 desired = mid
                .add(side.scale(Mth.lerp(strikeT, 2.5, 4.0)))
                .add(flatDir.scale(Mth.lerp(strikeT, -0.8, 1.5)))
                .add(0.0, Mth.lerp(strikeT, 0.9, 2.2), 0.0);
        rig.setFovOffset((float) Mth.lerp(strikeT, -8.0, 0.0));
        rig.steerToward(level, desired, mid, 1.0f * (float) (1.0 - strikeT), deltaSeconds, 6.0);
    }

    @Override
    public boolean isFinished(double elapsedSeconds) {
        return elapsedSeconds >= DURATION;
    }

    @Override
    public double getPlannedDurationSeconds() {
        return DURATION;
    }
}
