package com.ayush.deathcam.record;

import com.ayush.deathcam.DeathCamMod;
import com.ayush.deathcam.config.DeathCamConfig;
import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntIterator;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;

/**
 * Time- and memory-bounded rolling ring buffer of per-tick entity snapshots.
 * Client-side only; never mutates live entity state.
 */
public final class RollingRecorder {
    private static final int TICKS_PER_SECOND = 20;
    private static final int PRUNE_INTERVAL_TICKS = 100;
    private static final int DEBUG_LOG_INTERVAL_TICKS = 20;

    private final Deque<TickSnapshot> snapshots = new ArrayDeque<>();
    private final Int2ObjectOpenHashMap<Int2ObjectOpenHashMap<SynchedEntityData.DataValue<?>>> lastDataByEntity =
            new Int2ObjectOpenHashMap<>();
    private final Int2ObjectOpenHashMap<EquipmentSnapshot> lastEquipmentByEntity = new Int2ObjectOpenHashMap<>();
    private final Int2LongOpenHashMap lastSeenTickByEntity = new Int2LongOpenHashMap();
    private final List<EntityFrame> scratchFrames = new ArrayList<>(64);

    private long estimatedTotalBytes = 0;
    private int ticksSincePrune = 0;

    // Debug metrics (logged once per second when debugLogging = true)
    private int ticksSinceDebugLog = 0;
    private long captureNanosAccum = 0;
    private int lastEntityCount = 0;

    public RollingRecorder() {
        lastSeenTickByEntity.defaultReturnValue(Long.MIN_VALUE);
    }

    public void recordTick(ClientLevel level, LocalPlayer localPlayer) {
        long startNano = System.nanoTime();
        long gameTick = level.getGameTime();
        double radius = DeathCamConfig.RECORD_RADIUS.get();
        double radiusSq = radius * radius;
        double px = localPlayer.getX();
        double py = localPlayer.getY();
        double pz = localPlayer.getZ();

        scratchFrames.clear();
        int snapshotBytes = 48;

        for (Entity entity : level.entitiesForRendering()) {
            boolean isLocal = entity == localPlayer;
            boolean isLiving = entity instanceof LivingEntity;
            boolean isProjectile = entity instanceof Projectile;

            if (!isLocal && !isLiving && !isProjectile) {
                continue;
            }
            if (!isLocal && entity.distanceToSqr(px, py, pz) > radiusSq) {
                continue;
            }

            EntityFrame frame = captureEntity(entity, gameTick, isLocal, isLiving, isProjectile);
            scratchFrames.add(frame);
            snapshotBytes += frame.estimateBytes();
        }

        // Fallback safety: ensure local player is captured even if omitted from entitiesForRendering
        if (scratchFrames.stream().noneMatch(EntityFrame::isLocalPlayer)) {
            EntityFrame playerFrame = captureEntity(localPlayer, gameTick, true, true, false);
            scratchFrames.add(playerFrame);
            snapshotBytes += playerFrame.estimateBytes();
        }

        EntityFrame[] framesArray = scratchFrames.toArray(new EntityFrame[0]);
        TickSnapshot snapshot = new TickSnapshot(
                gameTick,
                level.getDayTime(),
                level.getRainLevel(1.0f),
                level.getThunderLevel(1.0f),
                level.getSkyDarken(),
                startNano,
                framesArray,
                snapshotBytes
        );
        snapshots.addLast(snapshot);
        estimatedTotalBytes += snapshotBytes;

        evictOldSnapshots(gameTick);

        if (++ticksSincePrune >= PRUNE_INTERVAL_TICKS) {
            ticksSincePrune = 0;
            pruneCaches();
        }

        long elapsedNano = System.nanoTime() - startNano;
        captureNanosAccum += elapsedNano;
        lastEntityCount = framesArray.length;
        ticksSinceDebugLog++;

        if (DeathCamConfig.DEBUG_LOGGING.get() && ticksSinceDebugLog >= DEBUG_LOG_INTERVAL_TICKS) {
            double avgMicros = (captureNanosAccum / (double) ticksSinceDebugLog) / 1000.0;
            double bufferMb = estimatedTotalBytes / (1024.0 * 1024.0);
            DeathCamMod.LOGGER.info(
                    "[DeathCam][M1] snapshots={} entities={} avgCapture={}us buffer={}MB",
                    snapshots.size(),
                    lastEntityCount,
                    String.format("%.1f", avgMicros),
                    String.format("%.2f", bufferMb));
            ticksSinceDebugLog = 0;
            captureNanosAccum = 0;
        }
    }

    private EntityFrame captureEntity(
            Entity entity,
            long gameTick,
            boolean isLocal,
            boolean isLiving,
            boolean isProjectile
    ) {
        int id = entity.getId();
        lastSeenTickByEntity.put(id, gameTick);

        Vec3 vel = entity.getDeltaMovement();
        float headYRot = entity.getYRot();
        float bodyYRot = entity.getYRot();
        float limbPos = 0.0f;
        float limbSpeed = 0.0f;
        float swing = 0.0f;
        int hurtTime = 0;
        int useItemTicks = 0;
        float health = 0.0f;
        EquipmentSnapshot equipmentChange = null;

        if (isLiving) {
            LivingEntity living = (LivingEntity) entity;
            headYRot = living.yHeadRot;
            bodyYRot = living.yBodyRot;
            limbPos = living.walkAnimation.position();
            limbSpeed = living.walkAnimation.speed();
            swing = Math.max(living.attackAnim, living.swinging ? Math.max(0.15f, living.oAttackAnim) : living.oAttackAnim);
            hurtTime = living.hurtTime;
            useItemTicks = living.isUsingItem()
                    ? Math.max(1, living.getUseItemRemainingTicks())
                    : living.getUseItemRemainingTicks();
            health = living.getHealth();

            EquipmentSnapshot prevEquip = lastEquipmentByEntity.get(id);
            if (prevEquip == null || !prevEquip.matchesEntity(living)) {
                equipmentChange = EquipmentSnapshot.capture(living);
                lastEquipmentByEntity.put(id, equipmentChange);
            }
        }

        byte flags = 0;
        if (entity.isOnFire()) flags |= EntityFrame.FLAG_ON_FIRE;
        if (isLiving) flags |= EntityFrame.FLAG_LIVING;
        if (isProjectile) flags |= EntityFrame.FLAG_PROJECTILE;
        if (isLocal) flags |= EntityFrame.FLAG_LOCAL_PLAYER;
        if (entity.isSprinting()) flags |= EntityFrame.FLAG_SPRINTING;
        if (entity.isCrouching()) flags |= EntityFrame.FLAG_CROUCHING;
        if (entity.isInvisible()) flags |= EntityFrame.FLAG_INVISIBLE;

        List<SynchedEntityData.DataValue<?>> dataChanges = diffSynchedData(id, entity);

        return new EntityFrame(
                id,
                entity.getUUID(),
                entity.getType(),
                entity.getX(),
                entity.getY(),
                entity.getZ(),
                entity.xo,
                entity.yo,
                entity.zo,
                vel.x,
                vel.y,
                vel.z,
                entity.getYRot(),
                entity.getXRot(),
                headYRot,
                bodyYRot,
                entity.getPose(),
                limbPos,
                limbSpeed,
                swing,
                hurtTime,
                useItemTicks,
                health,
                flags,
                dataChanges,
                equipmentChange
        );
    }

    /**
     * Reads SynchedEntityData non-destructively (via getNonDefaultValues, never packDirty)
     * and returns only entries that are new or changed since this entity's previous snapshot.
     */
    @Nullable
    private List<SynchedEntityData.DataValue<?>> diffSynchedData(int entityId, Entity entity) {
        List<SynchedEntityData.DataValue<?>> current = entity.getEntityData().getNonDefaultValues();
        if (current == null || current.isEmpty()) {
            return null;
        }

        Int2ObjectOpenHashMap<SynchedEntityData.DataValue<?>> prevMap = lastDataByEntity.get(entityId);
        List<SynchedEntityData.DataValue<?>> changes = null;

        if (prevMap == null) {
            prevMap = new Int2ObjectOpenHashMap<>(current.size());
            lastDataByEntity.put(entityId, prevMap);
            changes = new ArrayList<>(current);
            for (SynchedEntityData.DataValue<?> dv : current) {
                prevMap.put(dv.id(), dv);
            }
            return changes;
        }

        for (SynchedEntityData.DataValue<?> dv : current) {
            SynchedEntityData.DataValue<?> prev = prevMap.get(dv.id());
            if (prev == null || !Objects.equals(prev.value(), dv.value())) {
                if (changes == null) {
                    changes = new ArrayList<>(4);
                }
                changes.add(dv);
                prevMap.put(dv.id(), dv);
            }
        }
        return changes;
    }

    private void evictOldSnapshots(long currentTick) {
        long maxAgeTicks = DeathCamConfig.BUFFER_SECONDS.get() * (long) TICKS_PER_SECOND;
        long maxBytes = DeathCamConfig.MEMORY_CAP_MB.get() * 1024L * 1024L;

        while (!snapshots.isEmpty()) {
            TickSnapshot oldest = snapshots.peekFirst();
            boolean tooOld = (currentTick - oldest.gameTick()) > maxAgeTicks;
            boolean clockReset = currentTick < oldest.gameTick();
            boolean overMemory = estimatedTotalBytes > maxBytes;
            if (tooOld || clockReset || overMemory) {
                snapshots.removeFirst();
                estimatedTotalBytes -= oldest.estimatedBytes();
                if (estimatedTotalBytes < 0) {
                    estimatedTotalBytes = 0;
                }
            } else {
                break;
            }
        }
    }

    private void pruneCaches() {
        TickSnapshot oldest = snapshots.peekFirst();
        if (oldest == null) {
            lastSeenTickByEntity.clear();
            lastDataByEntity.clear();
            lastEquipmentByEntity.clear();
            return;
        }
        long cutoffTick = oldest.gameTick();
        IntIterator it = lastSeenTickByEntity.keySet().iterator();
        while (it.hasNext()) {
            int entityId = it.nextInt();
            if (lastSeenTickByEntity.get(entityId) < cutoffTick) {
                it.remove();
                lastDataByEntity.remove(entityId);
                lastEquipmentByEntity.remove(entityId);
            }
        }
    }

    public void clear() {
        snapshots.clear();
        lastDataByEntity.clear();
        lastEquipmentByEntity.clear();
        lastSeenTickByEntity.clear();
        scratchFrames.clear();
        estimatedTotalBytes = 0;
        ticksSincePrune = 0;
        ticksSinceDebugLog = 0;
        captureNanosAccum = 0;
        lastEntityCount = 0;
        if (DeathCamConfig.DEBUG_LOGGING.get()) {
            DeathCamMod.LOGGER.info("[DeathCam][M1] buffer cleared");
        }
    }

    public Deque<TickSnapshot> getSnapshots() {
        return snapshots;
    }

    public int size() {
        return snapshots.size();
    }

    public long getEstimatedTotalBytes() {
        return estimatedTotalBytes;
    }

    @Nullable
    public TickSnapshot getLatest() {
        return snapshots.peekLast();
    }
}
