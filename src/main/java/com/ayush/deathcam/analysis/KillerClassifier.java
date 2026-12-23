package com.ayush.deathcam.analysis;

import com.ayush.deathcam.record.DamageTracker;
import com.ayush.deathcam.record.EntityFrame;
import com.ayush.deathcam.record.RollingRecorder;
import com.ayush.deathcam.record.TickSnapshot;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;

/**
 * Classifies the local player's fatal damage into a DeathContext with safe fallbacks.
 */
public final class KillerClassifier {
    private static final long DEFAULT_LEAD_IN_TICKS = 60L; // ~3s fallback window

    private KillerClassifier() {
    }

    public static DeathContext classify(
            ClientLevel level,
            LocalPlayer player,
            DamageTracker damageTracker,
            RollingRecorder recorder
    ) {
        long deathTick = level.getGameTime();
        Vec3 deathPos = player.position();
        DamageTracker.DamageRecord last = damageTracker.getLatest();

        long oldestTick = recorder.getSnapshots().isEmpty()
                ? deathTick
                : recorder.getSnapshots().peekFirst().gameTick();
        long defaultStartTick = Math.max(oldestTick, deathTick - DEFAULT_LEAD_IN_TICKS);

        if (last == null) {
            return new DeathContext(
                    KillerType.UNKNOWN, -1, -1, deathTick, defaultStartTick,
                    deathPos, deathPos, "unknown"
            );
        }

        int causeId = last.causeEntityId();
        int directId = last.directEntityId();
        String msgId = last.damageMsgId();

        Entity causeEntity = causeId >= 0 ? level.getEntity(causeId) : null;
        Entity directEntity = directId >= 0 ? level.getEntity(directId) : null;

        Vec3 focusPos = deathPos;
        if (last.sourcePos() != null) {
            focusPos = last.sourcePos();
        } else if (causeEntity != null) {
            focusPos = causeEntity.position();
        } else {
            // Try locating killer in the recorded buffer if despawned/out of live view
            EntityFrame recordedCause = findLatestFrame(recorder, causeId);
            if (recordedCause != null) {
                focusPos = new Vec3(recordedCause.x(), recordedCause.y(), recordedCause.z());
            }
        }

        KillerType killerType = determineType(causeEntity, directEntity, recorder, causeId, directId, msgId);

        return new DeathContext(
                killerType,
                causeId,
                directId,
                deathTick,
                defaultStartTick,
                deathPos,
                focusPos,
                msgId
        );
    }

    private static KillerType determineType(
            @Nullable Entity cause,
            @Nullable Entity direct,
            RollingRecorder recorder,
            int causeId,
            int directId,
            String msgId
    ) {
        if (direct instanceof Projectile) {
            return KillerType.PROJECTILE;
        }
        if (direct == null && directId >= 0) {
            EntityFrame directFrame = findLatestFrame(recorder, directId);
            if (directFrame != null && directFrame.isProjectile()) {
                return KillerType.PROJECTILE;
            }
        }

        if (cause instanceof Creeper) {
            return KillerType.CREEPER;
        }
        if (cause == null && causeId >= 0) {
            EntityFrame causeFrame = findLatestFrame(recorder, causeId);
            if (causeFrame != null && causeFrame.type() == EntityType.CREEPER) {
                return KillerType.CREEPER;
            }
        }

        if (cause instanceof Player) {
            return KillerType.PLAYER;
        }
        if (cause instanceof Mob) {
            return KillerType.CHASER;
        }
        if (causeId >= 0) {
            EntityFrame causeFrame = findLatestFrame(recorder, causeId);
            if (causeFrame != null && causeFrame.isLiving()) {
                return KillerType.CHASER;
            }
        }

        if (msgId.contains("explosion")) {
            return KillerType.EXPLOSION_OTHER;
        }

        if (causeId < 0 && directId < 0) {
            return KillerType.ENVIRONMENT;
        }

        return KillerType.UNKNOWN;
    }

    @Nullable
    private static EntityFrame findLatestFrame(RollingRecorder recorder, int entityId) {
        if (entityId < 0) {
            return null;
        }
        var it = recorder.getSnapshots().descendingIterator();
        while (it.hasNext()) {
            TickSnapshot snap = it.next();
            EntityFrame frame = snap.findById(entityId);
            if (frame != null) {
                return frame;
            }
        }
        return null;
    }
}
