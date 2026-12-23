package com.ayush.deathcam.playback;

import com.ayush.deathcam.DeathCamMod;
import com.ayush.deathcam.record.EntityFrame;
import com.ayush.deathcam.record.EquipmentSnapshot;
import com.ayush.deathcam.record.TickSnapshot;
import com.mojang.authlib.GameProfile;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.projectile.Projectile;

import javax.annotation.Nullable;
import java.util.List;
import java.util.UUID;

/**
 * Manages client-only ghost entities inside the live ClientLevel during replay.
 * Ghosts use negative IDs, fresh UUIDs, no physics/gravity/sound, and are always
 * removed in a finally-safe clear() path.
 */
public final class GhostManager {
    private static final int FIRST_GHOST_ID = -900001;

    private final Int2ObjectOpenHashMap<Entity> ghostsBySourceId = new Int2ObjectOpenHashMap<>();
    private final IntOpenHashSet hiddenLiveIds = new IntOpenHashSet();
    private final IntOpenHashSet failedSourceIds = new IntOpenHashSet();
    private int nextGhostId = FIRST_GHOST_ID;
    private boolean deathBurstSpawned = false;

    public enum DeathStyle {
        GROUND,
        WATER,
        FALL
    }

    public boolean isLiveEntityHidden(int entityId) {
        return hiddenLiveIds.contains(entityId);
    }

    public void updateGhosts(
            ClientLevel level,
            LocalPlayer localPlayer,
            List<TickSnapshot> timeline,
            double replayTick,
            double endTick,
            DeathStyle deathStyle,
            IntOpenHashSet targetSourceIds
    ) {
        if (timeline.isEmpty()) {
            return;
        }

        // Locate bracketing snapshots [prev, next] around replayTick
        TickSnapshot prev = timeline.get(0);
        TickSnapshot next = prev;
        for (int i = 0; i < timeline.size(); i++) {
            TickSnapshot s = timeline.get(i);
            if (s.gameTick() <= replayTick) {
                prev = s;
                next = (i + 1 < timeline.size()) ? timeline.get(i + 1) : s;
            } else {
                if (i == 0) {
                    prev = s;
                    next = s;
                }
                break;
            }
        }

        double span = next.gameTick() - prev.gameTick();
        float alpha = span > 1e-4
                ? (float) Mth.clamp((replayTick - prev.gameTick()) / span, 0.0, 1.0)
                : 0.0f;

        // First-time ghost spawning + synched data / equipment replay up to current replayTick
        for (int sourceId : targetSourceIds) {
            if (failedSourceIds.contains(sourceId)) {
                continue;
            }
            EntityFrame prevFrame = prev.findById(sourceId);
            EntityFrame nextFrame = next.findById(sourceId);
            if (prevFrame == null && nextFrame == null) {
                continue;
            }
            EntityFrame base = prevFrame != null ? prevFrame : nextFrame;
            EntityFrame target = nextFrame != null ? nextFrame : prevFrame;

            Entity ghost = ghostsBySourceId.get(sourceId);
            if (ghost == null) {
                ghost = spawnGhost(level, localPlayer, base);
                if (ghost == null) {
                    failedSourceIds.add(sourceId);
                    continue;
                }
                ghostsBySourceId.put(sourceId, ghost);
                hiddenLiveIds.add(sourceId);
                // Apply initial recorded synched data and equipment up to current snapshot
                applyCumulativeState(ghost, timeline, sourceId, replayTick);
            } else {
                // Apply any new data/equipment changes on the current frame
                applyFrameDeltas(ghost, prevFrame);
            }

            if (base.isLocalPlayer()) {
                applyContextualPlayerDeathAnimation(level, ghost, base, target, alpha, replayTick, endTick, deathStyle);
            } else {
                applyInterpolatedTransform(ghost, base, target, alpha);
            }
        }
    }

    @Nullable
    private Entity spawnGhost(ClientLevel level, LocalPlayer localPlayer, EntityFrame frame) {
        try {
            int ghostId = nextGhostId--;
            Entity ghost;

            if (frame.isLocalPlayer()) {
                GameProfile original = localPlayer.getGameProfile();
                GameProfile ghostProfile = new GameProfile(UUID.randomUUID(), original.getName());
                ghostProfile.getProperties().putAll(original.getProperties());
                RemotePlayer playerGhost = new RemotePlayer(level, ghostProfile);
                playerGhost.setId(ghostId);
                playerGhost.setHealth(playerGhost.getMaxHealth());
                playerGhost.deathTime = 0;
                level.addPlayer(ghostId, playerGhost);
                ghost = playerGhost;
                DeathCamMod.LOGGER.info("[DeathCam] Spawned player ghost id={} at ({}, {}, {})", ghostId, frame.x(), frame.y(), frame.z());
            } else {
                EntityType<?> type = frame.type();
                Entity created = type.create(level);
                if (created == null) {
                    return null;
                }
                created.setId(ghostId);
                created.setUUID(UUID.randomUUID());
                if (created instanceof Projectile) {
                    created.noPhysics = true;
                }
                level.putNonPlayerEntity(ghostId, created);
                ghost = created;
            }

            ghost.setSilent(true);
            ghost.setNoGravity(true);
            ghost.setInvulnerable(true);
            ghost.setInvisible(false);
            ghost.noPhysics = true;
            ghost.setPos(frame.x(), frame.y(), frame.z());
            ghost.setYRot(frame.yRot());
            ghost.setXRot(frame.xRot());
            ghost.setOldPosAndRot();
            if (ghost instanceof LivingEntity living) {
                living.deathTime = 0;
                if (living.getHealth() <= 0.0f) {
                    living.setHealth(living.getMaxHealth());
                }
            }
            return ghost;
        } catch (Throwable t) {
            DeathCamMod.LOGGER.warn("[DeathCam] Skipping ghost for entityType={}: {}", frame.type(), t.toString());
            return null;
        }
    }

    private void applyCumulativeState(
            Entity ghost,
            List<TickSnapshot> timeline,
            int sourceId,
            double upToTick
    ) {
        for (TickSnapshot snap : timeline) {
            if (snap.gameTick() > upToTick) {
                break;
            }
            EntityFrame frame = snap.findById(sourceId);
            if (frame != null) {
                applyFrameDeltas(ghost, frame);
            }
        }
    }

    private void applyFrameDeltas(Entity ghost, @Nullable EntityFrame frame) {
        if (frame == null) {
            return;
        }
        List<SynchedEntityData.DataValue<?>> changes = frame.dataChanges();
        if (changes != null && !changes.isEmpty()) {
            try {
                ghost.getEntityData().assignValues(changes);
            } catch (Throwable ignored) {
                // Keep ghost alive even if a modded/unusual data accessor rejects assignment
            }
        }
        EquipmentSnapshot equip = frame.equipment();
        if (equip != null && ghost instanceof LivingEntity living) {
            for (var slot : EquipmentSnapshot.SLOTS) {
                living.setItemSlot(slot, equip.get(slot));
            }
        }
    }

    private void applyInterpolatedTransform(Entity ghost, EntityFrame a, EntityFrame b, float alpha) {
        double x = Mth.lerp(alpha, a.x(), b.x());
        double y = Mth.lerp(alpha, a.y(), b.y());
        double z = Mth.lerp(alpha, a.z(), b.z());

        float yRot = Mth.rotLerp(alpha, a.yRot(), b.yRot());
        float xRot = Mth.lerp(alpha, a.xRot(), b.xRot());
        float headYRot = Mth.rotLerp(alpha, a.headYRot(), b.headYRot());
        float bodyYRot = Mth.rotLerp(alpha, a.bodyYRot(), b.bodyYRot());

        ghost.xo = x;
        ghost.yo = y;
        ghost.zo = z;
        ghost.xOld = x;
        ghost.yOld = y;
        ghost.zOld = z;
        // setPos updates both raw position AND bounding box so frustum culling works properly
        ghost.setPos(x, y, z);

        ghost.yRotO = yRot;
        ghost.xRotO = xRot;
        ghost.setYRot(yRot);
        ghost.setXRot(xRot);

        ghost.setPose(a.pose());
        ghost.setInvisible(false);
        ghost.setRemainingFireTicks(a.isOnFire() ? 2 : 0);

        if (ghost instanceof LivingEntity living) {
            living.deathTime = 0;
            if (living.getHealth() <= 0.0f) {
                living.setHealth(living.getMaxHealth());
            }
            living.yHeadRotO = headYRot;
            living.yHeadRot = headYRot;
            living.setYHeadRot(headYRot);
            living.yBodyRotO = bodyYRot;
            living.yBodyRot = bodyYRot;
            living.setYBodyRot(bodyYRot);

            float swing = Mth.lerp(alpha, a.swing(), b.swing());
            living.oAttackAnim = swing;
            living.attackAnim = swing;
            living.hurtTime = a.hurtTime();

            float limbSpeed = Mth.lerp(alpha, a.limbSpeed(), b.limbSpeed());
            living.walkAnimation.setSpeed(limbSpeed);
        }
    }

    private void applyContextualPlayerDeathAnimation(
            ClientLevel level,
            Entity ghost,
            EntityFrame a,
            EntityFrame b,
            float alpha,
            double replayTick,
            double endTick,
            DeathStyle style
    ) {
        double ticksToEnd = Math.max(0.0, endTick - replayTick);
        boolean dyingPhase = ticksToEnd <= 10.0;
        float progress = dyingPhase ? (float) Mth.clamp((10.0 - ticksToEnd) / 10.0, 0.0, 1.0) : 0.0f;

        if (!dyingPhase) {
            deathBurstSpawned = false;
            applyInterpolatedTransform(ghost, a, b, alpha);
            return;
        }

        double x = Mth.lerp(alpha, a.x(), b.x());
        double y = Mth.lerp(alpha, a.y(), b.y());
        double z = Mth.lerp(alpha, a.z(), b.z());
        float yRot = Mth.rotLerp(alpha, a.yRot(), b.yRot());
        float xRot = Mth.lerp(alpha, a.xRot(), b.xRot());
        float headYRot = Mth.rotLerp(alpha, a.headYRot(), b.headYRot());
        float bodyYRot = Mth.rotLerp(alpha, a.bodyYRot(), b.bodyYRot());

        if (style == DeathStyle.WATER) {
            // Gentle upward float + slow drift wobble in water
            y += progress * 0.55 + Math.sin(progress * Math.PI * 2.5) * 0.06;
            x += Math.sin(progress * Math.PI) * 0.12;
            ghost.setPose(Pose.SWIMMING);
        } else if (style == DeathStyle.FALL) {
            // Hard splat flat pose with quick decaying impact bounce
            double bounce = Math.abs(Math.sin(progress * Math.PI * 2.2)) * Math.exp(-progress * 3.5) * 0.45;
            y += bounce;
            ghost.setPose(Pose.SWIMMING);
        } else {
            // Ground / combat death: dramatic collapse & tilt
            ghost.setPose(progress > 0.35f ? Pose.SLEEPING : a.pose());
        }

        ghost.xo = x;
        ghost.yo = y;
        ghost.zo = z;
        ghost.xOld = x;
        ghost.yOld = y;
        ghost.zOld = z;
        ghost.setPos(x, y, z);

        ghost.yRotO = yRot;
        ghost.xRotO = xRot;
        ghost.setYRot(yRot);
        ghost.setXRot(xRot);
        ghost.setInvisible(false);

        if (ghost instanceof LivingEntity living) {
            living.deathTime = (int) Math.round(progress * 18.0f);
            living.hurtTime = progress < 0.7f ? 6 : 0;
            living.yHeadRotO = headYRot;
            living.yHeadRot = headYRot;
            living.setYHeadRot(headYRot);
            living.yBodyRotO = bodyYRot;
            living.yBodyRot = bodyYRot;
            living.setYBodyRot(bodyYRot);
            living.walkAnimation.setSpeed(0.0f);
        }

        // One-shot outward "disassembly" particle burst right at the impact moment
        if (!deathBurstSpawned && progress >= 0.12f) {
            deathBurstSpawned = true;
            spawnDeathBurst(level, x, y + 0.85, z, style);
        }
    }

    private void spawnDeathBurst(ClientLevel level, double x, double y, double z, DeathStyle style) {
        for (int i = 0; i < 18; i++) {
            double angle = (Math.PI * 2.0 * i) / 18.0;
            double speed = (style == DeathStyle.FALL ? 0.18 : 0.11) + (i % 3) * 0.04;
            double vx = Math.cos(angle) * speed;
            double vz = Math.sin(angle) * speed;
            double vy = style == DeathStyle.WATER ? 0.08 + (i % 4) * 0.03 : 0.14 + (i % 3) * 0.05;

            if (style == DeathStyle.WATER) {
                level.addParticle(ParticleTypes.BUBBLE, x, y, z, vx * 0.5, vy, vz * 0.5);
                if (i % 2 == 0) {
                    level.addParticle(ParticleTypes.SPLASH, x, y + 0.2, z, vx, vy + 0.05, vz);
                }
            } else if (style == DeathStyle.FALL) {
                level.addParticle(ParticleTypes.CAMPFIRE_COSY_SMOKE, x, y - 0.5, z, vx * 1.1, 0.04, vz * 1.1);
                if (i % 2 == 0) {
                    level.addParticle(ParticleTypes.CLOUD, x, y - 0.4, z, vx * 0.9, 0.06, vz * 0.9);
                }
            } else {
                level.addParticle(ParticleTypes.POOF, x, y, z, vx, vy, vz);
                if (i % 3 == 0) {
                    level.addParticle(ParticleTypes.CRIT, x, y, z, vx * 1.4, vy * 1.2, vz * 1.4);
                }
            }
        }
    }

    public void clear(@Nullable ClientLevel level) {
        if (level != null) {
            for (Entity ghost : ghostsBySourceId.values()) {
                try {
                    level.removeEntity(ghost.getId(), Entity.RemovalReason.DISCARDED);
                } catch (Throwable t) {
                    DeathCamMod.LOGGER.warn("[DeathCam] Error removing ghost id={}: {}", ghost.getId(), t.toString());
                }
            }
        }
        ghostsBySourceId.clear();
        hiddenLiveIds.clear();
        failedSourceIds.clear();
        nextGhostId = FIRST_GHOST_ID;
        deathBurstSpawned = false;
    }

    public int getGhostCount() {
        return ghostsBySourceId.size();
    }
}
