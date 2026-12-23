package com.ayush.deathcam.director;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Smooth cinematic camera state with collision pulling and bounded roll.
 */
public final class CameraRig {
    private static final float MAX_ROLL_DEGREES = 6.0f;
    private static final double COLLISION_MARGIN = 0.25;

    private Vec3 pos = Vec3.ZERO;
    private float yaw = 0.0f;
    private float pitch = 0.0f;
    private float roll = 0.0f;
    private float fovOffset = 0.0f;
    private boolean initialized = false;

    public void reset() {
        initialized = false;
        roll = 0.0f;
        fovOffset = 0.0f;
    }

    public void snapTo(Vec3 targetPos, float targetYaw, float targetPitch, float targetRoll) {
        this.pos = targetPos;
        this.yaw = targetYaw;
        this.pitch = Mth.clamp(targetPitch, -89.0f, 89.0f);
        this.roll = Mth.clamp(targetRoll, -MAX_ROLL_DEGREES, MAX_ROLL_DEGREES);
        this.initialized = true;
    }

    /**
     * Smoothly steers toward desired camera position looking at lookTarget,
     * pulling forward if a solid block obstructs the sightline.
     */
    public void steerToward(
            ClientLevel level,
            Vec3 desiredPos,
            Vec3 lookTarget,
            float targetRoll,
            double deltaSeconds,
            double smoothing
    ) {
        Vec3 safePos = resolveCollision(level, lookTarget, desiredPos);

        double dx = lookTarget.x - safePos.x;
        double dy = lookTarget.y - safePos.y;
        double dz = lookTarget.z - safePos.z;
        double horizDist = Math.sqrt(dx * dx + dz * dz);

        float targetYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float targetPitch = (float) (-Math.toDegrees(Math.atan2(dy, Math.max(horizDist, 1e-4))));
        float clampedRoll = Mth.clamp(targetRoll, -MAX_ROLL_DEGREES, MAX_ROLL_DEGREES);

        if (!initialized) {
            snapTo(safePos, targetYaw, targetPitch, clampedRoll);
            return;
        }

        float alpha = (float) (1.0 - Math.exp(-smoothing * Math.max(deltaSeconds, 0.001)));
        alpha = Mth.clamp(alpha, 0.0f, 1.0f);

        this.pos = this.pos.lerp(safePos, alpha);
        this.yaw = lerpAngleDegrees(this.yaw, targetYaw, alpha);
        this.pitch = Mth.lerp(alpha, this.pitch, Mth.clamp(targetPitch, -89.0f, 89.0f));
        this.roll = Mth.lerp(alpha, this.roll, clampedRoll);
    }

    private static Vec3 resolveCollision(ClientLevel level, Vec3 pivot, Vec3 desired) {
        ClipContext ctx = new ClipContext(
                pivot,
                desired,
                ClipContext.Block.VISUAL,
                ClipContext.Fluid.NONE,
                null
        );
        BlockHitResult hit = level.clip(ctx);
        if (hit.getType() != HitResult.Type.BLOCK) {
            return desired;
        }
        Vec3 dir = desired.subtract(pivot);
        double dist = dir.length();
        if (dist < 1e-4) {
            return desired;
        }
        double hitDist = hit.getLocation().distanceTo(pivot);
        double pulled = Math.max(0.5, hitDist - COLLISION_MARGIN);
        return pivot.add(dir.scale(pulled / dist));
    }

    private static float lerpAngleDegrees(float from, float to, float t) {
        float diff = Mth.wrapDegrees(to - from);
        return from + diff * t;
    }

    public Vec3 getPos() {
        return pos;
    }

    public float getYaw() {
        return yaw;
    }

    public float getPitch() {
        return pitch;
    }

    public float getRoll() {
        return roll;
    }

    public float getFovOffset() {
        return fovOffset;
    }

    public void setFovOffset(float fovOffset) {
        this.fovOffset = fovOffset;
    }

    public boolean isInitialized() {
        return initialized;
    }
}
