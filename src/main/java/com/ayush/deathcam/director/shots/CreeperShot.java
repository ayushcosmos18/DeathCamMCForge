package com.ayush.deathcam.director.shots;

import com.ayush.deathcam.analysis.DeathContext;
import com.ayush.deathcam.director.CameraRig;
import com.ayush.deathcam.director.Shot;
import com.ayush.deathcam.director.SpeedRamp;
import com.ayush.deathcam.playback.ReplaySession;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * Cinematic shot for creeper deaths:
 * 1. Medium approach shot
 * 2. Slow dolly push-in as it hisses and swells
 * 3. Near-freeze blast moment pulling out wide
 */
public final class CreeperShot implements Shot {
    private static final double APPROACH_END = 1.6;
    private static final double HISS_END = 4.6;
    private static final double DURATION = 7.6;

    private final DeathContext context;
    private final SpeedRamp speedRamp;

    public CreeperShot(DeathContext context, ReplaySession session) {
        this.context = context;
        double start = Math.max(session.getStartTick(), session.getEndTick() - 55.0);
        session.setReplayTick(start);

        this.speedRamp = new SpeedRamp()
                .add(0.0, 0.45)
                .add(APPROACH_END, 0.20)
                .add(HISS_END - 0.3, 0.08)
                .add(HISS_END + 0.5, 0.32)
                .add(DURATION, 0.30);
    }

    @Override
    public void update(double elapsedSeconds, double deltaSeconds, CameraRig rig, ReplaySession session, ClientLevel level) {
        double speed = speedRamp.evaluate(elapsedSeconds);
        session.advance(deltaSeconds, speed);
        double tick = session.getReplayTick();

        Vec3 playerPos = session.getInterpolatedPos(session.getLocalPlayerId(), tick);
        if (playerPos == null) {
            playerPos = context.deathPos();
        }
        Vec3 creeperPos = session.getInterpolatedPos(context.killerEntityId(), tick);
        if (creeperPos == null) {
            creeperPos = context.focusPos();
        }

        Vec3 toPlayer = playerPos.subtract(creeperPos);
        Vec3 flatDir = toPlayer.horizontalDistanceSqr() > 1e-4
                ? new Vec3(toPlayer.x, 0.0, toPlayer.z).normalize()
                : new Vec3(1.0, 0.0, 0.0);
        Vec3 side = new Vec3(-flatDir.z, 0.0, flatDir.x);

        if (elapsedSeconds < APPROACH_END) {
            Vec3 look = creeperPos.add(0.0, 1.0, 0.0);
            Vec3 desired = creeperPos.add(side.scale(3.4)).add(flatDir.scale(2.2)).add(0.0, 1.5, 0.0);
            rig.setFovOffset(-2.0f);
            rig.steerToward(level, desired, look, 0.0f, deltaSeconds, 6.0);
            return;
        }

        if (elapsedSeconds < HISS_END) {
            // Phase 2: tense dolly push-in on the swelling creeper
            double t = (elapsedSeconds - APPROACH_END) / (HISS_END - APPROACH_END);
            Vec3 look = creeperPos.add(0.0, 1.1, 0.0);
            double dist = Mth.lerp(t, 3.8, 1.9);
            Vec3 desired = creeperPos.add(flatDir.scale(dist)).add(side.scale(Mth.lerp(t, 1.6, 0.6))).add(0.0, Mth.lerp(t, 1.2, 0.7), 0.0);
            rig.setFovOffset((float) Mth.lerp(t, -2.0, -14.0));
            rig.steerToward(level, desired, look, (float) (Math.sin(t * Math.PI) * 2.5), deltaSeconds, 7.0);
            return;
        }

        // Phase 3: dramatic pullback over the blast crater and victim
        double blastT = Mth.clamp((elapsedSeconds - HISS_END) / (DURATION - HISS_END), 0.0, 1.0);
        double eased = blastT * blastT * (3.0 - 2.0 * blastT);
        Vec3 look = playerPos.add(0.0, 0.9, 0.0);
        Vec3 desired = look
                .add(flatDir.scale(Mth.lerp(eased, 2.8, 6.5)))
                .add(side.scale(Mth.lerp(eased, 1.4, 3.5)))
                .add(0.0, Mth.lerp(eased, 1.4, 3.6), 0.0);
        rig.setFovOffset((float) Mth.lerp(eased, 8.0, 0.0));
        rig.steerToward(level, desired, look, -2.0f * (float) (1.0 - eased), deltaSeconds, 6.0);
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
