package com.ayush.deathcam.director.shots;

import com.ayush.deathcam.analysis.DeathContext;
import com.ayush.deathcam.director.CameraRig;
import com.ayush.deathcam.director.Shot;
import com.ayush.deathcam.director.SpeedRamp;
import com.ayush.deathcam.playback.ReplaySession;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

/**
 * Dramatic slow orbit around the player's last moments,
 * starting biased toward the killer direction when known.
 */
public final class FallbackOrbitShot implements Shot {
    private static final double DEFAULT_DURATION_SECONDS = 7.0;
    private static final double START_RADIUS = 3.2;
    private static final double END_RADIUS = 6.0;
    private static final double START_HEIGHT = 1.4;
    private static final double END_HEIGHT = 2.8;
    private static final double ORBIT_SPEED_RAD_PER_SEC = 0.55;

    private final Vec3 fallbackPivot;
    private final double startAngleRad;
    private final double durationSeconds;
    private final SpeedRamp speedRamp;

    public FallbackOrbitShot(DeathContext context) {
        this(context, DEFAULT_DURATION_SECONDS);
    }

    public FallbackOrbitShot(DeathContext context, double durationSeconds) {
        this.fallbackPivot = context.deathPos().add(0.0, 0.9, 0.0);
        this.durationSeconds = durationSeconds;
        this.speedRamp = new SpeedRamp()
                .add(0.0, 0.40)
                .add(durationSeconds * 0.5, 0.25)
                .add(durationSeconds, 0.35);

        Vec3 toKiller = context.focusPos().subtract(context.deathPos());
        if (toKiller.horizontalDistanceSqr() > 0.25) {
            this.startAngleRad = Math.atan2(toKiller.z, toKiller.x) + Math.PI * 0.35;
        } else {
            this.startAngleRad = 0.0;
        }
    }

    @Override
    public void update(double elapsedSeconds, double deltaSeconds, CameraRig rig, ReplaySession session, ClientLevel level) {
        session.advance(deltaSeconds, speedRamp.evaluate(elapsedSeconds));

        Vec3 playerPos = session.getInterpolatedPos(session.getLocalPlayerId(), session.getReplayTick());
        Vec3 pivot = playerPos != null ? playerPos.add(0.0, 0.9, 0.0) : fallbackPivot;

        double t = Math.min(1.0, Math.max(0.0, elapsedSeconds / durationSeconds));
        double eased = t * t * (3.0 - 2.0 * t);

        double angle = startAngleRad + elapsedSeconds * ORBIT_SPEED_RAD_PER_SEC;
        double radius = START_RADIUS + (END_RADIUS - START_RADIUS) * eased;
        double height = START_HEIGHT + (END_HEIGHT - START_HEIGHT) * eased;

        Vec3 desired = new Vec3(
                pivot.x + Math.cos(angle) * radius,
                pivot.y + height,
                pivot.z + Math.sin(angle) * radius
        );

        float subtleRoll = (float) (Math.sin(elapsedSeconds * 0.8) * 2.5);
        rig.setFovOffset((float) (-6.0 * (1.0 - eased)));
        rig.steerToward(level, desired, pivot, subtleRoll, deltaSeconds, 8.0);
    }

    @Override
    public boolean isFinished(double elapsedSeconds) {
        return elapsedSeconds >= durationSeconds;
    }

    @Override
    public double getPlannedDurationSeconds() {
        return durationSeconds;
    }
}
