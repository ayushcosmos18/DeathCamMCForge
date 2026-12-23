package com.ayush.deathcam.playback;

import com.ayush.deathcam.analysis.DeathContext;
import com.ayush.deathcam.record.EntityFrame;
import com.ayush.deathcam.record.RollingRecorder;
import com.ayush.deathcam.record.TickSnapshot;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Owns the frozen recorded timeline, current fractional replayTick, and GhostManager
 * for a single DeathCam replay session.
 */
public final class ReplaySession {
    private static final double CONTEXT_GHOST_RADIUS_SQ = 20.0 * 20.0;

    private final GhostManager ghostManager = new GhostManager();
    private final List<TickSnapshot> timeline = new ArrayList<>();
    private final IntOpenHashSet ghostedSourceIds = new IntOpenHashSet();

    private DeathContext context;
    private GhostManager.DeathStyle deathStyle = GhostManager.DeathStyle.GROUND;
    private int localPlayerId = -1;
    private double startTick = 0.0;
    private double endTick = 0.0;
    private double replayTick = 0.0;
    private double currentSpeed = 1.0;
    private boolean paused = false;
    private Double manualSpeedOverride = null; // null = auto curve from shot
    private boolean active = false;

    public void start(DeathContext context, RollingRecorder recorder, LocalPlayer localPlayer) {
        this.timeline.clear();
        this.ghostedSourceIds.clear();
        this.context = context;
        this.localPlayerId = localPlayer.getId();
        this.deathStyle = resolveDeathStyle(context, localPlayer);

        // Copy snapshot references from the rolling buffer so clears/updates never mutate playback
        for (TickSnapshot snap : recorder.getSnapshots()) {
            this.timeline.add(snap);
        }

        if (this.timeline.isEmpty()) {
            this.startTick = context.deathTick();
            this.endTick = context.deathTick();
            this.replayTick = context.deathTick();
            this.active = true;
            return;
        }

        this.startTick = this.timeline.get(0).gameTick();
        this.endTick = this.timeline.get(this.timeline.size() - 1).gameTick();
        this.replayTick = Mth.clamp(context.shotStartTick(), this.startTick, this.endTick);
        this.currentSpeed = 0.35;
        this.paused = false;
        this.manualSpeedOverride = null;

        // Always ghost the local player, killer, and direct entity (e.g. arrow)
        this.ghostedSourceIds.add(this.localPlayerId);
        if (context.killerEntityId() >= 0) {
            this.ghostedSourceIds.add(context.killerEntityId());
        }
        if (context.directEntityId() >= 0) {
            this.ghostedSourceIds.add(context.directEntityId());
        }

        // Also include nearby entities from the final snapshot for scene context
        TickSnapshot lastSnap = this.timeline.get(this.timeline.size() - 1);
        Vec3 deathPos = context.deathPos();
        for (EntityFrame frame : lastSnap.frames()) {
            double dx = frame.x() - deathPos.x;
            double dy = frame.y() - deathPos.y;
            double dz = frame.z() - deathPos.z;
            if (dx * dx + dy * dy + dz * dz <= CONTEXT_GHOST_RADIUS_SQ) {
                this.ghostedSourceIds.add(frame.id());
            }
        }

        this.active = true;
    }

    public void setReplayTick(double tick) {
        this.replayTick = Mth.clamp(tick, startTick, endTick);
    }

    public void advance(double deltaSeconds, double autoSpeedMultiplier) {
        double effectiveSpeed = manualSpeedOverride != null ? manualSpeedOverride : autoSpeedMultiplier;
        this.currentSpeed = effectiveSpeed;
        if (paused) {
            return;
        }
        this.replayTick = Mth.clamp(this.replayTick + deltaSeconds * 20.0 * effectiveSpeed, startTick, endTick);
    }

    public boolean isPaused() {
        return paused;
    }

    public void setPaused(boolean paused) {
        this.paused = paused;
    }

    public void togglePaused() {
        this.paused = !this.paused;
    }

    @Nullable
    public Double getManualSpeedOverride() {
        return manualSpeedOverride;
    }

    public void cycleSpeedMode() {
        if (manualSpeedOverride == null) {
            manualSpeedOverride = 0.25;
        } else if (manualSpeedOverride <= 0.26) {
            manualSpeedOverride = 0.50;
        } else if (manualSpeedOverride <= 0.51) {
            manualSpeedOverride = 1.00;
        } else {
            manualSpeedOverride = null;
        }
    }

    public String getSpeedLabel() {
        if (paused) {
            return "PAUSED";
        }
        if (manualSpeedOverride == null) {
            return String.format("Auto %.2fx", currentSpeed);
        }
        return String.format("%.2fx", manualSpeedOverride);
    }

    public double getProgressFraction() {
        double span = endTick - startTick;
        if (span <= 1e-4) {
            return 1.0;
        }
        return Mth.clamp((replayTick - startTick) / span, 0.0, 1.0);
    }

    public void scrubToFraction(double fraction) {
        double clamped = Mth.clamp(fraction, 0.0, 1.0);
        this.replayTick = Mth.lerp(clamped, startTick, endTick);
    }

    public void stepTicks(double deltaTicks) {
        this.replayTick = Mth.clamp(this.replayTick + deltaTicks, startTick, endTick);
    }

    public void updateGhosts(ClientLevel level, LocalPlayer localPlayer) {
        if (!active || timeline.isEmpty()) {
            return;
        }
        ghostManager.updateGhosts(level, localPlayer, timeline, replayTick, endTick, deathStyle, ghostedSourceIds);
    }

    private static GhostManager.DeathStyle resolveDeathStyle(DeathContext ctx, LocalPlayer player) {
        String msg = ctx.damageMsgId() != null ? ctx.damageMsgId().toLowerCase() : "";
        if (msg.contains("fall")) {
            return GhostManager.DeathStyle.FALL;
        }
        if (msg.contains("drown") || player.isInWater()) {
            return GhostManager.DeathStyle.WATER;
        }
        return GhostManager.DeathStyle.GROUND;
    }

    /**
     * Returns recorded entity IDs within the given radius of the death spot
     * (excluding the local player and projectiles) for fun bystander camera angles.
     */
    public List<Integer> getNearbyBystanderIds(double radius) {
        List<Integer> result = new ArrayList<>();
        if (timeline.isEmpty() || context == null) {
            return result;
        }
        double rSq = radius * radius;
        Vec3 deathPos = context.deathPos();
        TickSnapshot last = timeline.get(timeline.size() - 1);
        for (EntityFrame frame : last.frames()) {
            if (frame.isLocalPlayer() || frame.isProjectile()) {
                continue;
            }
            double dx = frame.x() - deathPos.x;
            double dy = frame.y() - deathPos.y;
            double dz = frame.z() - deathPos.z;
            if (dx * dx + dy * dy + dz * dz <= rSq) {
                result.add(frame.id());
            }
        }
        return result;
    }

    public String getEntityTypeName(int entityId) {
        for (int i = timeline.size() - 1; i >= 0; i--) {
            EntityFrame f = timeline.get(i).findById(entityId);
            if (f != null) {
                return f.type().getDescription().getString();
            }
        }
        return "Entity";
    }

    public boolean isLiveEntityHidden(int entityId) {
        return active && ghostManager.isLiveEntityHidden(entityId);
    }

    public void stop(@Nullable ClientLevel level) {
        ghostManager.clear(level);
        timeline.clear();
        ghostedSourceIds.clear();
        context = null;
        active = false;
    }

    public boolean hasEntity(int entityId) {
        if (entityId < 0) {
            return false;
        }
        for (TickSnapshot snap : timeline) {
            if (snap.findById(entityId) != null) {
                return true;
            }
        }
        return false;
    }

    public double findFirstTick(int entityId, double fallback) {
        if (entityId < 0) {
            return fallback;
        }
        for (TickSnapshot snap : timeline) {
            if (snap.findById(entityId) != null) {
                return snap.gameTick();
            }
        }
        return fallback;
    }

    public double findLastTick(int entityId, double fallback) {
        if (entityId < 0) {
            return fallback;
        }
        for (int i = timeline.size() - 1; i >= 0; i--) {
            TickSnapshot snap = timeline.get(i);
            if (snap.findById(entityId) != null) {
                return snap.gameTick();
            }
        }
        return fallback;
    }

    /**
     * Finds the first tick where a melee attacker swung near the end of the timeline,
     * falling back to endTick - 12.
     */
    public double findStrikeTick(int killerId) {
        double fallback = Math.max(startTick, endTick - 12.0);
        if (killerId < 0) {
            return fallback;
        }
        for (int i = timeline.size() - 1; i >= 0; i--) {
            TickSnapshot snap = timeline.get(i);
            if (endTick - snap.gameTick() > 40) {
                break;
            }
            EntityFrame frame = snap.findById(killerId);
            if (frame != null && frame.swing() > 0.05f) {
                return snap.gameTick();
            }
        }
        return fallback;
    }

    /**
     * Returns linearly interpolated position for an entity at fractional replayTick, or null if absent.
     */
    @Nullable
    public Vec3 getInterpolatedPos(int entityId, double tick) {
        if (entityId < 0 || timeline.isEmpty()) {
            return null;
        }
        EntityFrame prev = null;
        long prevTick = 0;
        EntityFrame next = null;
        long nextTick = 0;

        for (TickSnapshot snap : timeline) {
            EntityFrame f = snap.findById(entityId);
            if (f == null) {
                continue;
            }
            if (snap.gameTick() <= tick) {
                prev = f;
                prevTick = snap.gameTick();
            } else {
                next = f;
                nextTick = snap.gameTick();
                break;
            }
        }

        if (prev == null && next == null) {
            return null;
        }
        if (prev == null) {
            return new Vec3(next.x(), next.y(), next.z());
        }
        if (next == null || nextTick == prevTick) {
            return new Vec3(prev.x(), prev.y(), prev.z());
        }
        double alpha = Mth.clamp((tick - prevTick) / (double) (nextTick - prevTick), 0.0, 1.0);
        return new Vec3(
                Mth.lerp(alpha, prev.x(), next.x()),
                Mth.lerp(alpha, prev.y(), next.y()),
                Mth.lerp(alpha, prev.z(), next.z())
        );
    }

    @Nullable
    public Vec3 getInterpolatedVelocity(int entityId, double tick) {
        if (entityId < 0 || timeline.isEmpty()) {
            return null;
        }
        EntityFrame closest = null;
        double bestDiff = Double.MAX_VALUE;
        for (TickSnapshot snap : timeline) {
            EntityFrame f = snap.findById(entityId);
            if (f == null) {
                continue;
            }
            double diff = Math.abs(snap.gameTick() - tick);
            if (diff < bestDiff) {
                bestDiff = diff;
                closest = f;
            }
        }
        return closest != null ? new Vec3(closest.vx(), closest.vy(), closest.vz()) : null;
    }

    public int getLocalPlayerId() {
        return localPlayerId;
    }

    public double getStartTick() {
        return startTick;
    }

    public double getEndTick() {
        return endTick;
    }

    public double getReplayTick() {
        return replayTick;
    }

    public double getCurrentSpeed() {
        return currentSpeed;
    }

    public boolean isActive() {
        return active;
    }

    public int getGhostCount() {
        return ghostManager.getGhostCount();
    }

    public DeathContext getContext() {
        return context;
    }
}
