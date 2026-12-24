package com.ayush.deathcam.director;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Smooth cinematic camera state with collision raycasting, tight-space fallback,
 * exponential smoothing on both position and look-at target, and bounded roll.
 */
public final class CameraRig {
    private static final float MAX_ROLL_DEGREES = 6.0f;
    private static final double COLLISION_MARGIN = 0.25;
    private static final double TIGHT_DISTANCE_THRESHOLD = 1.5;
    private static final int TIGHT_FRAMES_TRIGGER = 4;

    private Vec3 pos = Vec3.ZERO;
    private Vec3 lookTarget = Vec3.ZERO;
    private float yaw = 0.0f;
    private float pitch = 0.0f;
    private float roll = 0.0f;
    private float fovOffset = 0.0f;
    private boolean initialized = false;
    private int tightFrames = 0;

    public void reset() {
        initialized = false;
        roll = 0.0f;
        fovOffset = 0.0f;
        tightFrames = 0;
    }

    public void snapTo(Vec3 targetPos, float targetYaw, float targetPitch, float targetRoll) {
        this.pos = targetPos;
        this.yaw = targetYaw;
        this.pitch = Mth.clamp(targetPitch, -89.0f, 89.0f);
        this.roll = Mth.clamp(targetRoll, -MAX_ROLL_DEGREES, MAX_ROLL_DEGREES);
        this.initialized = true;
    }

    /**
     * Smoothly steers toward desiredPos looking at targetLook, pulling forward on block
     * collision and blending to an elevated 3/4 corner if pinned in a tight space.
     */
    public void steerToward(
            ClientLevel level,
            Vec3 desiredPos,
            Vec3 targetLook,
            float targetRoll,
            double deltaSeconds,
            double smoothing
    ) {
        Vec3 safePos = resolveCollision(level, targetLook, desiredPos);
        double clampedDist = safePos.distanceTo(targetLook);

        if (clampedDist < TIGHT_DISTANCE_THRESHOLD) {
            tightFrames++;
        } else {
            tightFrames = Math.max(0, tightFrames - 1);
        }

        // Tight-space fallback: test elevated 3/4 corner offsets when pinned against a wall
        if (tightFrames > TIGHT_FRAMES_TRIGGER) {
            Vec3 fallback = findBestTightSpaceOffset(level, targetLook, desiredPos);
            if (fallback != null) {
                safePos = fallback;
            }
        }

        float clampedRoll = Mth.clamp(targetRoll, -MAX_ROLL_DEGREES, MAX_ROLL_DEGREES);

        if (!initialized) {
            this.pos = safePos;
            this.lookTarget = targetLook;
            updateAnglesFromLook();
            this.roll = clampedRoll;
            this.initialized = true;
            return;
        }

        float alpha = (float) (1.0 - Math.exp(-smoothing * Math.max(deltaSeconds, 0.001)));
        alpha = Mth.clamp(alpha, 0.0f, 1.0f);

        this.pos = this.pos.lerp(safePos, alpha);
        this.lookTarget = this.lookTarget.lerp(targetLook, alpha);
        updateAnglesFromLook();
        this.roll = Mth.lerp(alpha, this.roll, clampedRoll);
    }

    private void updateAnglesFromLook() {
        double dx = this.lookTarget.x - this.pos.x;
        double dy = this.lookTarget.y - this.pos.y;
        double dz = this.lookTarget.z - this.pos.z;
        double horizDist = Math.sqrt(dx * dx + dz * dz);
        this.yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        this.pitch = Mth.clamp((float) (-Math.toDegrees(Math.atan2(dy, Math.max(horizDist, 1e-4)))), -89.0f, 89.0f);
    }

    private static Vec3 findBestTightSpaceOffset(ClientLevel level, Vec3 pivot, Vec3 originalDesired) {
        Vec3[] candidates = new Vec3[]{
                pivot.add(1.6, 0.9, 1.6),
                pivot.add(-1.6, 0.9, 1.6),
                pivot.add(1.6, 0.9, -1.6),
                pivot.add(-1.6, 0.9, -1.6),
                pivot.add(0.0, 2.1, 0.8),
                pivot.add(0.8, 0.5, 0.0),
                pivot.add(-0.8, 0.5, 0.0)
        };
        Vec3 best = null;
        double bestDist = originalDesired.distanceTo(pivot);
        for (Vec3 cand : candidates) {
            Vec3 resolved = resolveCollision(level, pivot, cand);
            double d = resolved.distanceTo(pivot);
            if (d > bestDist + 0.15) {
                bestDist = d;
                best = resolved;
            }
        }
        return best;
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
        double pulled = Math.max(0.45, hitDist - COLLISION_MARGIN);
        return pivot.add(dir.scale(pulled / dist));
    }

    public Vec3 getPos() {
        return pos;
    }

    public Vec3 getLookTarget() {
        return lookTarget;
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
