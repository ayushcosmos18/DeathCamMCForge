package com.ayush.deathcam.record;

import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Pose;

import javax.annotation.Nullable;
import java.util.List;
import java.util.UUID;

/**
 * Immutable per-entity per-tick state snapshot for ghost playback.
 */
public record EntityFrame(
        int id,
        UUID uuid,
        EntityType<?> type,
        double x,
        double y,
        double z,
        double xo,
        double yo,
        double zo,
        double vx,
        double vy,
        double vz,
        float yRot,
        float xRot,
        float headYRot,
        float bodyYRot,
        Pose pose,
        float limbPos,
        float limbSpeed,
        float swing,
        int hurtTime,
        byte flags,
        @Nullable List<SynchedEntityData.DataValue<?>> dataChanges,
        @Nullable EquipmentSnapshot equipment
) {
    public static final byte FLAG_ON_FIRE = 1;
    public static final byte FLAG_LIVING = 1 << 1;
    public static final byte FLAG_PROJECTILE = 1 << 2;
    public static final byte FLAG_LOCAL_PLAYER = 1 << 3;

    public boolean isOnFire() {
        return (flags & FLAG_ON_FIRE) != 0;
    }

    public boolean isLiving() {
        return (flags & FLAG_LIVING) != 0;
    }

    public boolean isProjectile() {
        return (flags & FLAG_PROJECTILE) != 0;
    }

    public boolean isLocalPlayer() {
        return (flags & FLAG_LOCAL_PLAYER) != 0;
    }

    /**
     * Conservative memory estimate in bytes for enforcing the ring buffer cap.
     */
    public int estimateBytes() {
        // Object header + 9 doubles (72) + 6 floats (24) + 2 ints (8) + byte + refs
        int bytes = 192;
        if (dataChanges != null) {
            bytes += 32 + dataChanges.size() * 48;
        }
        if (equipment != null) {
            bytes += equipment.estimateBytes();
        }
        return bytes;
    }
}
