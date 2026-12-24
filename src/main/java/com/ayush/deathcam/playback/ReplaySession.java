package com.ayush.deathcam.playback;

import com.ayush.deathcam.analysis.DeathContext;
import com.ayush.deathcam.record.DamageTracker;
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
 * Owns the frozen recorded timeline, interpolated environment state (weather/time),
 * damage-event markers, Kill Card telemetry, fractional replayTick, and GhostManager.
 */
public final class ReplaySession {
    private static final double CONTEXT_GHOST_RADIUS_SQ = 20.0 * 20.0;
    private static final double FREEZE_FRAME_DURATION_SEC = 0.6;

    private final GhostManager ghostManager = new GhostManager();
    private final List<TickSnapshot> timeline = new ArrayList<>();
    private final List<DamageTracker.DamageRecord> damageMarkers = new ArrayList<>();
    private final IntOpenHashSet ghostedSourceIds = new IntOpenHashSet();

    private DeathContext context;
    private GhostManager.DeathStyle deathStyle = GhostManager.DeathStyle.GROUND;
    private int localPlayerId = -1;
    private String deathMessageText = "";
    private double startTick = 0.0;
    private double endTick = 0.0;
    private double replayTick = 0.0;
    private double currentSpeed = 1.0;
    private boolean paused = false;
    private boolean scrubbing = false;
    private Double manualSpeedOverride = null;
    private boolean active = false;

    // Kill Card freeze-frame state
    private boolean freezeFrameActive = false;
    private boolean freezeFrameTriggered = false;
    private double freezeFrameRemaining = 0.0;

    // Telemetry cached for Kill Card
    private double killerDistanceMeters = -1.0;
    private float killerHealthAtDeath = -1.0f;

    public void start(
            DeathContext context,
            RollingRecorder recorder,
            DamageTracker damageTracker,
            LocalPlayer localPlayer,
            String deathMessage
    ) {
        this.timeline.clear();
        this.damageMarkers.clear();
        this.ghostedSourceIds.clear();
        this.context = context;
        this.localPlayerId = localPlayer.getId();
        this.deathMessageText = deathMessage != null ? deathMessage : "";
        this.deathStyle = resolveDeathStyle(context, localPlayer);

        for (TickSnapshot snap : recorder.getSnapshots()) {
            this.timeline.add(snap);
        }
        for (DamageTracker.DamageRecord dr : damageTracker.getRecords()) {
            this.damageMarkers.add(dr);
        }

        finishStart(context);
    }

    /**
     * Starts playback directly from a deserialized .dcam replay payload (Theater Mode).
     */
    public void startOffline(
            DeathContext context,
            List<TickSnapshot> loadedTimeline,
            String deathMessage,
            int playerEntityId
    ) {
        this.timeline.clear();
        this.damageMarkers.clear();
        this.ghostedSourceIds.clear();
        this.context = context;
        this.localPlayerId = playerEntityId;
        this.deathMessageText = deathMessage != null ? deathMessage : "";
        this.deathStyle = GhostManager.DeathStyle.GROUND;
        this.timeline.addAll(loadedTimeline);
        finishStart(context);
    }

    private void finishStart(DeathContext context) {
        this.freezeFrameActive = false;
        this.freezeFrameTriggered = false;
        this.freezeFrameRemaining = 0.0;
        this.paused = false;
        this.scrubbing = false;
        this.manualSpeedOverride = null;
        this.currentSpeed = 0.35;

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

        this.ghostedSourceIds.add(this.localPlayerId);
        if (context.killerEntityId() >= 0) {
            this.ghostedSourceIds.add(context.killerEntityId());
        }
        if (context.directEntityId() >= 0) {
            this.ghostedSourceIds.add(context.directEntityId());
        }

        // Include ANY entity within radius across the ENTIRE timeline (even mobs killed before you died!)
        Vec3 deathPos = context.deathPos();
        for (TickSnapshot snap : this.timeline) {
            for (EntityFrame frame : snap.frames()) {
                double dx = frame.x() - deathPos.x;
                double dy = frame.y() - deathPos.y;
                double dz = frame.z() - deathPos.z;
                if (dx * dx + dy * dy + dz * dz <= CONTEXT_GHOST_RADIUS_SQ) {
                    this.ghostedSourceIds.add(frame.id());
                }
            }
        }
        TickSnapshot lastSnap = this.timeline.get(this.timeline.size() - 1);

        // Compute Kill Card telemetry
        this.killerDistanceMeters = -1.0;
        this.killerHealthAtDeath = -1.0f;
        if (context.killerEntityId() >= 0) {
            EntityFrame killerFrame = lastSnap.findById(context.killerEntityId());
            if (killerFrame != null) {
                double dx = killerFrame.x() - deathPos.x;
                double dy = killerFrame.y() - deathPos.y;
                double dz = killerFrame.z() - deathPos.z;
                this.killerDistanceMeters = Math.sqrt(dx * dx + dy * dy + dz * dz);
                if (killerFrame.isLiving()) {
                    this.killerHealthAtDeath = killerFrame.health();
                }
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

        if (freezeFrameActive) {
            freezeFrameRemaining -= deltaSeconds;
            if (freezeFrameRemaining <= 0.0) {
                freezeFrameActive = false;
                freezeFrameRemaining = 0.0;
            }
            return;
        }

        if (paused || scrubbing) {
            return;
        }

        double prevTick = this.replayTick;
        this.replayTick = Mth.clamp(this.replayTick + deltaSeconds * 20.0 * effectiveSpeed, startTick, endTick);

        // Trigger 0.6s real-time impact freeze-frame Kill Card at the fatal tick
        if (!freezeFrameTriggered && context != null
                && prevTick < endTick - 1.5 && this.replayTick >= endTick - 1.5) {
            freezeFrameTriggered = true;
            freezeFrameActive = true;
            freezeFrameRemaining = FREEZE_FRAME_DURATION_SEC;
        }
    }

    public void resetFreezeFrameForLoop() {
        freezeFrameTriggered = false;
        freezeFrameActive = false;
        freezeFrameRemaining = 0.0;
    }

    public boolean isFreezeFrameActive() {
        return freezeFrameActive;
    }

    public double getKillerDistanceMeters() {
        return killerDistanceMeters;
    }

    public float getKillerHealthAtDeath() {
        return killerHealthAtDeath;
    }

    public String getDeathMessageText() {
        return deathMessageText;
    }

    public List<DamageTracker.DamageRecord> getDamageMarkers() {
        return damageMarkers;
    }

    public void setScrubbing(boolean scrubbing) {
        this.scrubbing = scrubbing;
    }

    public boolean isScrubbing() {
        return scrubbing;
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
            return String.format("AUTO %.2fx", currentSpeed);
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
        this.freezeFrameActive = false;
    }

    public void stepTicks(double deltaTicks) {
        this.replayTick = Mth.clamp(this.replayTick + deltaTicks, startTick, endTick);
        this.freezeFrameActive = false;
    }

    public void updateGhosts(ClientLevel level, @Nullable LocalPlayer localPlayer) {
        if (!active || timeline.isEmpty()) {
            return;
        }
        ghostManager.updateGhosts(level, localPlayer, timeline, replayTick, endTick, deathStyle, ghostedSourceIds);
    }

    // ── Environment isolation queries (for LevelEnvMixin & ClientLevelDataMixin) ──

    @Nullable
    public Float getInterpolatedRainLevel() {
        TickSnapshot[] pair = getBracketingSnapshots();
        if (pair == null) return null;
        float alpha = getAlpha(pair[0], pair[1]);
        return Mth.lerp(alpha, pair[0].rainLevel(), pair[1].rainLevel());
    }

    @Nullable
    public Float getInterpolatedThunderLevel() {
        TickSnapshot[] pair = getBracketingSnapshots();
        if (pair == null) return null;
        float alpha = getAlpha(pair[0], pair[1]);
        return Mth.lerp(alpha, pair[0].thunderLevel(), pair[1].thunderLevel());
    }

    @Nullable
    public Long getInterpolatedDayTime() {
        TickSnapshot[] pair = getBracketingSnapshots();
        if (pair == null) return null;
        double alpha = getAlpha(pair[0], pair[1]);
        return Math.round(Mth.lerp(alpha, (double) pair[0].dayTime(), (double) pair[1].dayTime()));
    }

    @Nullable
    public Long getFrozenGameTime() {
        TickSnapshot[] pair = getBracketingSnapshots();
        if (pair == null) return null;
        return pair[0].gameTick();
    }

    @Nullable
    private TickSnapshot[] getBracketingSnapshots() {
        if (!active || timeline.isEmpty()) {
            return null;
        }
        TickSnapshot prev = timeline.get(0);
        TickSnapshot next = prev;
        for (int i = 0; i < timeline.size(); i++) {
            TickSnapshot s = timeline.get(i);
            if (s.gameTick() <= replayTick) {
                prev = s;
                next = (i + 1 < timeline.size()) ? timeline.get(i + 1) : s;
            } else {
                break;
            }
        }
        return new TickSnapshot[]{prev, next};
    }

    private float getAlpha(TickSnapshot prev, TickSnapshot next) {
        double span = next.gameTick() - prev.gameTick();
        return span > 1e-4 ? (float) Mth.clamp((replayTick - prev.gameTick()) / span, 0.0, 1.0) : 0.0f;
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

    public List<Integer> getNearbyBystanderIds(double radius) {
        List<Integer> preferred = new ArrayList<>();
        List<Integer> fallback = new ArrayList<>();
        if (timeline.isEmpty() || context == null) {
            return preferred;
        }
        double rSq = radius * radius;
        Vec3 deathPos = context.deathPos();
        int killerId = context.killerEntityId();
        int directId = context.directEntityId();
        it.unimi.dsi.fastutil.ints.IntOpenHashSet seen = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();

        for (int i = timeline.size() - 1; i >= 0; i--) {
            for (EntityFrame frame : timeline.get(i).frames()) {
                int id = frame.id();
                if (frame.isLocalPlayer() || frame.isProjectile() || !seen.add(id)) {
                    continue;
                }
                double dx = frame.x() - deathPos.x;
                double dy = frame.y() - deathPos.y;
                double dz = frame.z() - deathPos.z;
                if (dx * dx + dy * dy + dz * dz > rSq) {
                    continue;
                }
                if (id == killerId || id == directId) {
                    fallback.add(id);
                } else {
                    preferred.add(id);
                }
            }
        }
        return !preferred.isEmpty() ? preferred : fallback;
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
        damageMarkers.clear();
        ghostedSourceIds.clear();
        context = null;
        active = false;
        freezeFrameActive = false;
    }

    public boolean hasEntity(int entityId) {
        if (entityId < 0) return false;
        for (TickSnapshot snap : timeline) {
            if (snap.findById(entityId) != null) return true;
        }
        return false;
    }

    public double findFirstTick(int entityId, double fallback) {
        if (entityId < 0) return fallback;
        for (TickSnapshot snap : timeline) {
            if (snap.findById(entityId) != null) return snap.gameTick();
        }
        return fallback;
    }

    public double findLastTick(int entityId, double fallback) {
        if (entityId < 0) return fallback;
        for (int i = timeline.size() - 1; i >= 0; i--) {
            TickSnapshot snap = timeline.get(i);
            if (snap.findById(entityId) != null) return snap.gameTick();
        }
        return fallback;
    }

    public double findStrikeTick(int killerId) {
        double fallback = Math.max(startTick, endTick - 12.0);
        if (killerId < 0) return fallback;
        for (int i = timeline.size() - 1; i >= 0; i--) {
            TickSnapshot snap = timeline.get(i);
            if (endTick - snap.gameTick() > 40) break;
            EntityFrame frame = snap.findById(killerId);
            if (frame != null && frame.swing() > 0.05f) return snap.gameTick();
        }
        return fallback;
    }

    @Nullable
    public Vec3 getInterpolatedPos(int entityId, double tick) {
        if (entityId < 0 || timeline.isEmpty()) return null;
        EntityFrame prev = null;
        long prevTick = 0;
        EntityFrame next = null;
        long nextTick = 0;

        for (TickSnapshot snap : timeline) {
            EntityFrame f = snap.findById(entityId);
            if (f == null) continue;
            if (snap.gameTick() <= tick) {
                prev = f;
                prevTick = snap.gameTick();
            } else {
                next = f;
                nextTick = snap.gameTick();
                break;
            }
        }

        if (prev == null && next == null) return null;
        if (prev == null) return new Vec3(next.x(), next.y(), next.z());
        if (next == null || nextTick == prevTick) return new Vec3(prev.x(), prev.y(), prev.z());
        double alpha = Mth.clamp((tick - prevTick) / (double) (nextTick - prevTick), 0.0, 1.0);
        return new Vec3(
                Mth.lerp(alpha, prev.x(), next.x()),
                Mth.lerp(alpha, prev.y(), next.y()),
                Mth.lerp(alpha, prev.z(), next.z())
        );
    }

    @Nullable
    public Vec3 getInterpolatedVelocity(int entityId, double tick) {
        if (entityId < 0 || timeline.isEmpty()) return null;
        EntityFrame closest = null;
        double bestDiff = Double.MAX_VALUE;
        for (TickSnapshot snap : timeline) {
            EntityFrame f = snap.findById(entityId);
            if (f == null) continue;
            double diff = Math.abs(snap.gameTick() - tick);
            if (diff < bestDiff) {
                bestDiff = diff;
                closest = f;
            }
        }
        return closest != null ? new Vec3(closest.vx(), closest.vy(), closest.vz()) : null;
    }

    public List<TickSnapshot> getTimeline() {
        return timeline;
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
