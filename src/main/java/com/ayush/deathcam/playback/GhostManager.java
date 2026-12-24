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
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.List;
import java.util.UUID;

/**
 * Manages client-only ghost entities inside the live ClientLevel during replay.
 * Uses exact sub-tick interpolation, double-interpolation prevention, consistent
 * player skin preservation (never random Steve/Alex), and contextual death animations.
 */
public final class GhostManager {
    private static final int FIRST_GHOST_ID = -900001;

    public enum DeathStyle {
        GROUND,
        WATER,
        FALL
    }

    /**
     * Player ghost subclass that locks its skin/cape/model directly to the captured
     * local player textures instead of falling back to a random UUID parity default.
     */
    private static final class PlayerGhostEntity extends RemotePlayer {
        private final ResourceLocation skinTexture;
        private final @Nullable ResourceLocation cloakTexture;
        private final String modelName;
        private final boolean skinLoaded;
        private final boolean capeLoaded;

        PlayerGhostEntity(
                ClientLevel level,
                GameProfile profile,
                ResourceLocation skinTexture,
                @Nullable ResourceLocation cloakTexture,
                String modelName,
                boolean skinLoaded,
                boolean capeLoaded
        ) {
            super(level, profile);
            this.skinTexture = skinTexture;
            this.cloakTexture = cloakTexture;
            this.modelName = modelName;
            this.skinLoaded = skinLoaded;
            this.capeLoaded = capeLoaded;
        }

        @Override
        public boolean isSkinLoaded() {
            return skinLoaded || skinTexture != null;
        }

        @Override
        public ResourceLocation getSkinTextureLocation() {
            return skinTexture != null ? skinTexture : super.getSkinTextureLocation();
        }

        @Override
        public boolean isCapeLoaded() {
            return capeLoaded;
        }

        @Override
        @Nullable
        public ResourceLocation getCloakTextureLocation() {
            return cloakTexture;
        }

        @Override
        public String getModelName() {
            return modelName != null ? modelName : super.getModelName();
        }
    }

    private final Int2ObjectOpenHashMap<Entity> ghostsBySourceId = new Int2ObjectOpenHashMap<>();
    private final IntOpenHashSet hiddenLiveIds = new IntOpenHashSet();
    private final IntOpenHashSet failedSourceIds = new IntOpenHashSet();
    private int nextGhostId = FIRST_GHOST_ID;
    private boolean deathBurstSpawned = false;

    public boolean isLiveEntityHidden(int entityId) {
        return hiddenLiveIds.contains(entityId);
    }

    public void updateGhosts(
            ClientLevel level,
            @Nullable LocalPlayer localPlayer,
            List<TickSnapshot> timeline,
            double replayTick,
            double endTick,
            DeathStyle deathStyle,
            IntOpenHashSet targetSourceIds
    ) {
        if (timeline.isEmpty()) {
            return;
        }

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

        // Precompute player position at current tick so projectiles hitting the player hide cleanly
        Vec3 playerCenter = null;
        for (int sid : targetSourceIds) {
            EntityFrame pf = prev.findById(sid);
            if (pf != null && pf.isLocalPlayer()) {
                EntityFrame nf = next.findById(sid);
                EntityFrame pTarget = nf != null ? nf : pf;
                playerCenter = new Vec3(
                        Mth.lerp(alpha, pf.x(), pTarget.x()),
                        Mth.lerp(alpha, pf.y(), pTarget.y()) + 1.0,
                        Mth.lerp(alpha, pf.z(), pTarget.z())
                );
                break;
            }
        }

        for (int sourceId : targetSourceIds) {
            if (failedSourceIds.contains(sourceId)) {
                continue;
            }
            EntityFrame prevFrame = prev.findById(sourceId);
            EntityFrame nextFrame = next.findById(sourceId);
            if (prevFrame == null && nextFrame == null) {
                // Hide ghosts not alive at this tick (e.g. killed mobs or arrows that hit & vanished)
                Entity existing = ghostsBySourceId.get(sourceId);
                if (existing != null) {
                    existing.setInvisible(true);
                }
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
                applyCumulativeState(ghost, timeline, sourceId, replayTick);
            } else {
                // Always apply the most recent equipment at or before replayTick so scrubbing/looping never drops weapons
                applyLatestEquipment(ghost, timeline, sourceId, replayTick);
                applyFrameDeltas(ghost, prevFrame);
                if (nextFrame != prevFrame) {
                    applyFrameDeltas(ghost, nextFrame);
                }
            }

            if (base.isLocalPlayer()) {
                applyContextualPlayerDeathAnimation(level, ghost, base, target, alpha, replayTick, endTick, deathStyle);
            } else if (base.isProjectile()) {
                applyProjectileTransform(ghost, base, target, alpha, replayTick, endTick, playerCenter);
            } else {
                applyInterpolatedTransform(ghost, base, target, alpha);
            }
        }
    }

    @Nullable
    private Entity spawnGhost(ClientLevel level, @Nullable LocalPlayer localPlayer, EntityFrame frame) {
        try {
            int ghostId = nextGhostId--;
            Entity ghost;

            if (frame.type() == EntityType.PLAYER) {
                // Find the matching live player (local player OR any remote friend/PvP opponent) to preserve exact skin/cape/model
                net.minecraft.client.player.AbstractClientPlayer sourcePlayer = null;
                if (frame.isLocalPlayer() && localPlayer != null) {
                    sourcePlayer = localPlayer;
                } else {
                    for (net.minecraft.client.player.AbstractClientPlayer p : level.players()) {
                        if (p.getUUID().equals(frame.uuid())) {
                            sourcePlayer = p;
                            break;
                        }
                    }
                }

                if (sourcePlayer != null) {
                    GameProfile original = sourcePlayer.getGameProfile();
                    GameProfile ghostProfile = new GameProfile(UUID.randomUUID(), original.getName());
                    ghostProfile.getProperties().putAll(original.getProperties());
                    PlayerGhostEntity playerGhost = new PlayerGhostEntity(
                            level,
                            ghostProfile,
                            sourcePlayer.getSkinTextureLocation(),
                            sourcePlayer.getCloakTextureLocation(),
                            sourcePlayer.getModelName(),
                            sourcePlayer.isSkinLoaded(),
                            sourcePlayer.isCapeLoaded()
                    );
                    playerGhost.setId(ghostId);
                    playerGhost.setHealth(playerGhost.getMaxHealth());
                    playerGhost.deathTime = 0;
                    level.addPlayer(ghostId, playerGhost);
                    ghost = playerGhost;
                    DeathCamMod.LOGGER.info(
                            "[DeathCam] Spawned player ghost id={} name={} model={} local={} at ({}, {}, {})",
                            ghostId, original.getName(), sourcePlayer.getModelName(), frame.isLocalPlayer(),
                            frame.x(), frame.y(), frame.z()
                    );
                } else {
                    // Fallback when remote player disconnected or in offline theater playback
                    GameProfile ghostProfile = new GameProfile(frame.uuid(), "Player");
                    RemotePlayer playerGhost = new RemotePlayer(level, ghostProfile);
                    playerGhost.setId(ghostId);
                    playerGhost.setHealth(playerGhost.getMaxHealth());
                    playerGhost.deathTime = 0;
                    level.addPlayer(ghostId, playerGhost);
                    ghost = playerGhost;
                }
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

    private void applyLatestEquipment(Entity ghost, List<TickSnapshot> timeline, int sourceId, double upToTick) {
        if (!(ghost instanceof LivingEntity living)) {
            return;
        }
        EquipmentSnapshot latest = null;
        for (TickSnapshot snap : timeline) {
            if (snap.gameTick() > upToTick) {
                break;
            }
            EntityFrame f = snap.findById(sourceId);
            if (f != null && f.equipment() != null) {
                latest = f.equipment();
            }
        }
        if (latest != null) {
            for (var slot : EquipmentSnapshot.SLOTS) {
                try {
                    var stack = latest.get(slot);
                    var current = living.getItemBySlot(slot);
                    if (!net.minecraft.world.item.ItemStack.matches(current, stack)) {
                        living.setItemSlot(slot, stack.isEmpty() ? net.minecraft.world.item.ItemStack.EMPTY : stack.copy());
                    }
                } catch (Throwable ignored) {
                }
            }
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
            }
        }
        EquipmentSnapshot equip = frame.equipment();
        if (equip != null && ghost instanceof LivingEntity living) {
            for (var slot : EquipmentSnapshot.SLOTS) {
                try {
                    var stack = equip.get(slot);
                    living.setItemSlot(slot, stack.isEmpty() ? stack : stack.copy());
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private void applyInterpolatedTransform(Entity ghost, EntityFrame a, EntityFrame b, float alpha) {
        double ix = Mth.lerp(alpha, a.x(), b.x());
        double iy = Mth.lerp(alpha, a.y(), b.y());
        double iz = Mth.lerp(alpha, a.z(), b.z());

        float iyRot = Mth.rotLerp(alpha, a.yRot(), b.yRot());
        float ixRot = Mth.rotLerp(alpha, a.xRot(), b.xRot());
        float iyHead = Mth.rotLerp(alpha, a.headYRot(), b.headYRot());
        float iyBody = Mth.rotLerp(alpha, a.bodyYRot(), b.bodyYRot());

        // Prevent double-interpolation: assign exact interpolated values to BOTH current and previous (O) fields
        ghost.setPos(ix, iy, iz);
        ghost.xo = ix;
        ghost.yo = iy;
        ghost.zo = iz;
        ghost.xOld = ix;
        ghost.yOld = iy;
        ghost.zOld = iz;

        ghost.setYRot(iyRot);
        ghost.yRotO = iyRot;
        ghost.setXRot(ixRot);
        ghost.xRotO = ixRot;

        ghost.setPose(a.pose());
        ghost.setSprinting(a.isSprinting());
        ghost.setShiftKeyDown(a.isCrouching());
        ghost.setInvisible(a.isInvisible());
        ghost.setRemainingFireTicks(a.isOnFire() ? 2 : 0);

        if (ghost instanceof LivingEntity living) {
            living.deathTime = 0;
            if (living.getHealth() <= 0.0f) {
                living.setHealth(living.getMaxHealth());
            }
            living.yHeadRot = iyHead;
            living.yHeadRotO = iyHead;
            living.yBodyRot = iyBody;
            living.yBodyRotO = iyBody;

            // Handle swing animation cleanly without backward lerp on cycle wrap
            float swing;
            if (b.swing() < a.swing() && b.swing() > 0.0f) {
                swing = b.swing();
            } else if (b.swing() < a.swing()) {
                swing = a.swing() * (1.0f - alpha);
            } else {
                swing = Mth.lerp(alpha, a.swing(), b.swing());
            }
            living.swinging = swing > 0.01f;
            living.oAttackAnim = swing;
            living.attackAnim = swing;
            living.hurtTime = a.hurtTime();

            float walkSpeed = Mth.lerp(alpha, a.limbSpeed(), b.limbSpeed());
            living.walkAnimation.setSpeed(walkSpeed);

            // Reproduce bow draw, shield block, eating, and mob aggression pose (check both hands!)
            boolean drawing = a.useItemTicks() > 0 || b.useItemTicks() > 0;
            if (drawing) {
                if (!living.isUsingItem()) {
                    InteractionHand hand = !living.getMainHandItem().isEmpty()
                            ? InteractionHand.MAIN_HAND
                            : InteractionHand.OFF_HAND;
                    if (!living.getItemInHand(hand).isEmpty()) {
                        living.startUsingItem(hand);
                    }
                }
            } else if (living.isUsingItem()) {
                living.stopUsingItem();
            }
            if (living instanceof Mob mob) {
                mob.setAggressive(drawing || swing > 0.01f || !mob.getMainHandItem().isEmpty());
            }

            // Prevent arrows/stingers from appearing stuck in the player before the fatal hit
            if (a.isLocalPlayer()) {
                living.setArrowCount(0);
                living.setStingerCount(0);
            }
        }
    }

    /**
     * Smoothly drives projectile ghosts: hides arrows on contact with the player (preventing
     * mid-air floating arrows on impact) and embeds stopped/missed arrows into the ground/wall.
     */
    private void applyProjectileTransform(
            Entity ghost,
            EntityFrame a,
            EntityFrame b,
            float alpha,
            double replayTick,
            double endTick,
            @Nullable Vec3 playerCenter
    ) {
        double ix = Mth.lerp(alpha, a.x(), b.x());
        double iy = Mth.lerp(alpha, a.y(), b.y());
        double iz = Mth.lerp(alpha, a.z(), b.z());
        float iyRot = Mth.rotLerp(alpha, a.yRot(), b.yRot());
        float ixRot = Mth.rotLerp(alpha, a.xRot(), b.xRot());

        // Hide flying arrow right as it hits the player's hitbox so it never hovers next to them
        if (playerCenter != null) {
            double dx = ix - playerCenter.x;
            double dy = iy - playerCenter.y;
            double dz = iz - playerCenter.z;
            double distSq = dx * dx + dy * dy + dz * dz;
            if (distSq < 1.35 * 1.35 && (endTick - replayTick <= 6.0)) {
                ghost.setInvisible(true);
                return;
            }
        }

        double speedSq = b.vx() * b.vx() + b.vy() * b.vy() + b.vz() * b.vz();
        // If arrow has stopped flying (embedded in ground/wall), nudge slightly along facing so it sticks cleanly
        if (speedSq < 0.0025) {
            double yawRad = Math.toRadians(iyRot);
            double pitchRad = Math.toRadians(ixRot);
            double fx = -Math.sin(yawRad) * Math.cos(pitchRad);
            double fy = -Math.sin(pitchRad);
            double fz = Math.cos(yawRad) * Math.cos(pitchRad);
            ix += fx * 0.14;
            iy += fy * 0.14;
            iz += fz * 0.14;
        }

        ghost.setPos(ix, iy, iz);
        ghost.xo = ix;
        ghost.yo = iy;
        ghost.zo = iz;
        ghost.xOld = ix;
        ghost.yOld = iy;
        ghost.zOld = iz;
        ghost.setYRot(iyRot);
        ghost.yRotO = iyRot;
        ghost.setXRot(ixRot);
        ghost.xRotO = ixRot;
        ghost.setInvisible(false);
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

        double ix = Mth.lerp(alpha, a.x(), b.x());
        double iy = Mth.lerp(alpha, a.y(), b.y());
        double iz = Mth.lerp(alpha, a.z(), b.z());
        float iyRot = Mth.rotLerp(alpha, a.yRot(), b.yRot());
        float ixRot = Mth.rotLerp(alpha, a.xRot(), b.xRot());
        float iyHead = Mth.rotLerp(alpha, a.headYRot(), b.headYRot());
        float iyBody = Mth.rotLerp(alpha, a.bodyYRot(), b.bodyYRot());

        if (style == DeathStyle.WATER) {
            iy += progress * 0.55 + Math.sin(progress * Math.PI * 2.5) * 0.06;
            ix += Math.sin(progress * Math.PI) * 0.12;
            ghost.setPose(Pose.SWIMMING);
        } else if (style == DeathStyle.FALL) {
            double bounce = Math.abs(Math.sin(progress * Math.PI * 2.2)) * Math.exp(-progress * 3.5) * 0.45;
            iy += bounce;
            ghost.setPose(Pose.SWIMMING);
        } else {
            ghost.setPose(progress > 0.35f ? Pose.SLEEPING : a.pose());
        }

        ghost.setPos(ix, iy, iz);
        ghost.xo = ix;
        ghost.yo = iy;
        ghost.zo = iz;
        ghost.xOld = ix;
        ghost.yOld = iy;
        ghost.zOld = iz;

        ghost.setYRot(iyRot);
        ghost.yRotO = iyRot;
        ghost.setXRot(ixRot);
        ghost.xRotO = ixRot;
        ghost.setInvisible(false);

        if (ghost instanceof LivingEntity living) {
            living.deathTime = (int) Math.round(progress * 18.0f);
            living.hurtTime = progress < 0.7f ? 6 : 0;
            living.yHeadRot = iyHead;
            living.yHeadRotO = iyHead;
            living.yBodyRot = iyBody;
            living.yBodyRotO = iyBody;
            living.walkAnimation.setSpeed(0.0f);
            // Show stuck arrow in player ghost right at impact
            if (progress < 0.05f) {
                living.setArrowCount(0);
                living.setStingerCount(0);
            } else {
                living.setArrowCount(1);
            }
        }

        if (!deathBurstSpawned && progress >= 0.12f) {
            deathBurstSpawned = true;
            spawnDeathBurst(level, ix, iy + 0.85, iz, style);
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
