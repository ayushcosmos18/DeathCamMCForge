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
 * Cinematic shot for projectile deaths (skeleton arrows, tridents, fireballs, etc.):
 * 1. Establish the shooter drawing/firing
 * 2. Chase behind the projectile in slow motion
 * 3. Impact orbit around the player
 */
public final class ProjectileChaseShot implements Shot {
    private static final double ESTABLISH_END = 1.4;
    private static final double CHASE_END = 5.0;
    private static final double DURATION = 7.8;

    private final DeathContext context;
    private final SpeedRamp speedRamp;
    private final double shooterStartTick;
    private final double projectileSpawnTick;
    private final double impactTick;
    private final FallbackOrbitShot fallback;

    public ProjectileChaseShot(DeathContext context, ReplaySession session) {
        this.context = context;
        this.fallback = new FallbackOrbitShot(context, DURATION);

        this.impactTick = session.getEndTick();
        this.projectileSpawnTick = session.findFirstTick(
                context.directEntityId(),
                Math.max(session.getStartTick(), impactTick - 35.0)
        );
        this.shooterStartTick = Math.max(session.getStartTick(), projectileSpawnTick - 16.0);
        session.setReplayTick(this.shooterStartTick);

        this.speedRamp = new SpeedRamp()
                .add(0.0, 0.50)
                .add(ESTABLISH_END, 0.20)
                .add(CHASE_END - 0.4, 0.14)
                .add(CHASE_END + 0.6, 0.10)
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
        Vec3 shooterPos = session.getInterpolatedPos(context.killerEntityId(), tick);
        Vec3 projPos = session.getInterpolatedPos(context.directEntityId(), tick);

        if (elapsedSeconds < ESTABLISH_END && shooterPos != null) {
            // Phase 1: low-angle establishing frame of the shooter
            Vec3 toPlayer = playerPos.subtract(shooterPos);
            Vec3 flatDir = toPlayer.horizontalDistanceSqr() > 1e-4
                    ? new Vec3(toPlayer.x, 0.0, toPlayer.z).normalize()
                    : new Vec3(1.0, 0.0, 0.0);
            Vec3 side = new Vec3(-flatDir.z, 0.0, flatDir.x);

            Vec3 look = shooterPos.add(0.0, 1.35, 0.0);
            Vec3 desired = shooterPos.add(side.scale(2.8)).add(flatDir.scale(-1.6)).add(0.0, 0.9, 0.0);
            rig.setFovOffset(-4.0f);
            rig.steerToward(level, desired, look, -2.0f, deltaSeconds, 7.5);
            return;
        }

        if (elapsedSeconds < CHASE_END && projPos != null) {
            // Phase 2: chase behind and slightly above the projectile
            Vec3 vel = session.getInterpolatedVelocity(context.directEntityId(), tick);
            Vec3 dir;
            if (vel != null && vel.lengthSqr() > 1e-4) {
                dir = vel.normalize();
            } else {
                Vec3 toTarget = playerPos.add(0.0, 1.2, 0.0).subtract(projPos);
                dir = toTarget.lengthSqr() > 1e-4 ? toTarget.normalize() : new Vec3(1.0, 0.0, 0.0);
            }

            Vec3 desired = projPos.subtract(dir.scale(2.3)).add(0.0, 0.65, 0.0);
            Vec3 look = projPos.add(dir.scale(1.5));
            float roll = (float) (Math.sin(elapsedSeconds * 1.6) * 3.5);
            rig.setFovOffset(-10.0f);
            rig.steerToward(level, desired, look, roll, deltaSeconds, 11.0);
            return;
        }

        // Phase 3: impact orbit settling on the player
        double impactT = Mth.clamp((elapsedSeconds - CHASE_END) / Math.max(DURATION - CHASE_END, 0.1), 0.0, 1.0);
        double angle = impactT * 1.6;
        double radius = Mth.lerp(impactT, 2.8, 5.2);
        Vec3 look = playerPos.add(0.0, 0.9, 0.0);
        Vec3 desired = look.add(Math.cos(angle) * radius, Mth.lerp(impactT, 1.0, 2.4), Math.sin(angle) * radius);
        rig.setFovOffset((float) Mth.lerp(impactT, -8.0, 0.0));
        rig.steerToward(level, desired, look, 1.5f * (float) (1.0 - impactT), deltaSeconds, 6.0);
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
