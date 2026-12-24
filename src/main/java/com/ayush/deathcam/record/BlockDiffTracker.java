package com.ayush.deathcam.record;

import com.ayush.deathcam.config.DeathCamConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Tracks block-state changes and explosions within recordRadius during the rolling window.
 * Provides visual-only, multiplayer-safe rewind/scrub/restore during replay so Creeper
 * craters and other terrain changes play back accurately with zero server desync.
 */
public final class BlockDiffTracker {
    private static final int VISUAL_ONLY_FLAGS = 2 | 16 | 32; // update client + known shape + suppress drops (keep lighting!)

    public record BlockDiff(long gameTick, BlockPos pos, BlockState oldState, BlockState newState) {
    }

    public record ExplosionEvent(long gameTick, double x, double y, double z, float radius) {
    }

    private final Deque<BlockDiff> diffs = new ArrayDeque<>();
    private final Deque<ExplosionEvent> explosions = new ArrayDeque<>();

    // Frozen copy + backup maps active only during replay
    private List<BlockDiff> frozenDiffs = new ArrayList<>();
    private List<ExplosionEvent> frozenExplosions = new ArrayList<>();
    private final Map<BlockPos, BlockState> liveBackupMap = new HashMap<>();
    private final Map<BlockPos, BlockState> deferredLiveUpdates = new HashMap<>();
    private final Set<Integer> firedExplosionIndices = new HashSet<>();

    private double lastAppliedTick = Double.MIN_VALUE;
    private boolean replayActive = false;

    public void recordBlockChange(ClientLevel level, BlockPos pos, BlockState oldState, BlockState newState) {
        if (oldState == newState) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return;
        }
        double radius = DeathCamConfig.RECORD_RADIUS.get();
        if (mc.player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) > radius * radius) {
            return;
        }
        long tick = level.getGameTime();
        diffs.addLast(new BlockDiff(tick, pos.immutable(), oldState, newState));
        evictOld(tick);
    }

    public void recordExplosion(ClientLevel level, double x, double y, double z, float radius) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return;
        }
        double recRadius = DeathCamConfig.RECORD_RADIUS.get();
        if (mc.player.distanceToSqr(x, y, z) > recRadius * recRadius) {
            return;
        }
        long tick = level.getGameTime();
        explosions.addLast(new ExplosionEvent(tick, x, y, z, radius));
        evictOld(tick);
    }

    private void evictOld(long currentTick) {
        long maxAge = DeathCamConfig.BUFFER_SECONDS.get() * 20L;
        while (!diffs.isEmpty()) {
            BlockDiff oldest = diffs.peekFirst();
            if (currentTick - oldest.gameTick() > maxAge || currentTick < oldest.gameTick()) {
                diffs.removeFirst();
            } else {
                break;
            }
        }
        while (!explosions.isEmpty()) {
            ExplosionEvent oldest = explosions.peekFirst();
            if (currentTick - oldest.gameTick() > maxAge || currentTick < oldest.gameTick()) {
                explosions.removeFirst();
            } else {
                break;
            }
        }
    }

    public void enterReplay(ClientLevel level, double startTick) {
        frozenDiffs = new ArrayList<>(diffs);
        frozenExplosions = new ArrayList<>(explosions);
        liveBackupMap.clear();
        deferredLiveUpdates.clear();
        firedExplosionIndices.clear();

        // Save current live state of every touched BlockPos before rewinding
        Map<BlockPos, BlockState> earliestState = new HashMap<>();
        for (BlockDiff diff : frozenDiffs) {
            BlockPos p = diff.pos();
            if (!liveBackupMap.containsKey(p)) {
                liveBackupMap.put(p, level.getBlockState(p));
            }
            BlockState existing = earliestState.get(p);
            if (existing == null || (existing.isAir() && !diff.oldState().isAir())) {
                earliestState.put(p, diff.oldState());
            }
        }

        // Visually rewind all touched positions to their earliest pre-diff state
        Set<Long> dirtySections = new HashSet<>();
        for (Map.Entry<BlockPos, BlockState> entry : earliestState.entrySet()) {
            applyVisualState(level, entry.getKey(), entry.getValue(), dirtySections);
        }
        flushDirtySections(dirtySections);

        com.ayush.deathcam.DeathCamMod.LOGGER.info(
                "[DeathCam] BlockDiffTracker enterReplay: diffs={} explosions={} rewoundBlocks={}",
                frozenDiffs.size(), frozenExplosions.size(), earliestState.size()
        );

        lastAppliedTick = startTick - 1.0;
        replayActive = true;
    }

    /**
     * Suppresses incoming live server updates for blocks tracked in this replay,
     * saving them for atomic restoration when replay exits.
     */
    public boolean shouldDeferLiveUpdate(BlockPos pos, BlockState serverNewState) {
        if (!replayActive || !liveBackupMap.containsKey(pos)) {
            return false;
        }
        deferredLiveUpdates.put(pos.immutable(), serverNewState);
        return true;
    }

    public void syncToTick(ClientLevel level, double currentTick, boolean allowParticles) {
        if (!replayActive || frozenDiffs.isEmpty() && frozenExplosions.isEmpty()) {
            return;
        }

        Set<Long> dirtySections = new HashSet<>();

        if (currentTick > lastAppliedTick) {
            // Moving forward: apply newState for (lastAppliedTick, currentTick]
            for (BlockDiff diff : frozenDiffs) {
                if (diff.gameTick() > lastAppliedTick && diff.gameTick() <= currentTick) {
                    applyVisualState(level, diff.pos(), diff.newState(), dirtySections);
                }
            }
            // Fire explosion particles + smoke ring + boom sound on blast tick (including 1-tick early for freeze-frame)
            if (allowParticles) {
                for (int i = 0; i < frozenExplosions.size(); i++) {
                    ExplosionEvent ex = frozenExplosions.get(i);
                    if (ex.gameTick() - 1.0 <= currentTick && firedExplosionIndices.add(i)) {
                        spawnBoomEffect(level, ex.x(), ex.y(), ex.z());
                    }
                }
            }
        } else if (currentTick < lastAppliedTick) {
            // Moving backward / looping: apply oldState in reverse for (currentTick, lastAppliedTick]
            for (int i = frozenDiffs.size() - 1; i >= 0; i--) {
                BlockDiff diff = frozenDiffs.get(i);
                if (diff.gameTick() > currentTick && diff.gameTick() <= lastAppliedTick) {
                    applyVisualState(level, diff.pos(), diff.oldState(), dirtySections);
                }
            }
            firedExplosionIndices.removeIf(idx -> idx < frozenExplosions.size() && frozenExplosions.get(idx).gameTick() - 1.0 > currentTick);
        }

        flushDirtySections(dirtySections);
        lastAppliedTick = currentTick;
    }

    private static void spawnBoomEffect(ClientLevel level, double x, double y, double z) {
        level.addParticle(ParticleTypes.EXPLOSION_EMITTER, x, y + 0.5, z, 1.0, 0.0, 0.0);
        for (int i = 0; i < 14; i++) {
            double ang = (Math.PI * 2.0 * i) / 14.0;
            double r = 0.6 + (i % 3) * 0.45;
            double ox = Math.cos(ang) * r;
            double oz = Math.sin(ang) * r;
            double oy = (i % 4) * 0.35;
            level.addParticle(ParticleTypes.EXPLOSION, x + ox, y + oy, z + oz, 0.0, 0.0, 0.0);
            level.addParticle(ParticleTypes.LARGE_SMOKE, x + ox * 0.8, y + oy + 0.2, z + oz * 0.8, ox * 0.12, 0.08 + (i % 3) * 0.04, oz * 0.12);
            if (i % 2 == 0) {
                level.addParticle(ParticleTypes.CAMPFIRE_COSY_SMOKE, x + ox * 1.1, y + 0.3, z + oz * 1.1, ox * 0.06, 0.06, oz * 0.06);
                level.addParticle(ParticleTypes.FLAME, x + ox * 0.5, y + 0.4, z + oz * 0.5, ox * 0.15, 0.12, oz * 0.15);
            }
        }
        try {
            Minecraft.getInstance().getSoundManager().play(
                    net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(
                            net.minecraft.sounds.SoundEvents.GENERIC_EXPLODE, 0.72f, 0.9f
                    )
            );
        } catch (Throwable ignored) {
        }
    }

    public void exitReplay(@Nullable ClientLevel level) {
        if (!replayActive) {
            return;
        }
        replayActive = false;
        if (level != null && !liveBackupMap.isEmpty()) {
            Set<Long> dirtySections = new HashSet<>();
            for (Map.Entry<BlockPos, BlockState> entry : liveBackupMap.entrySet()) {
                BlockPos pos = entry.getKey();
                BlockState finalState = deferredLiveUpdates.getOrDefault(pos, entry.getValue());
                applyVisualState(level, pos, finalState, dirtySections);
            }
            flushDirtySections(dirtySections);
        }
        liveBackupMap.clear();
        deferredLiveUpdates.clear();
        frozenDiffs.clear();
        frozenExplosions.clear();
        firedExplosionIndices.clear();
        lastAppliedTick = Double.MIN_VALUE;
    }

    private static void applyVisualState(ClientLevel level, BlockPos pos, BlockState state, Set<Long> dirtySections) {
        level.setBlock(pos, state, VISUAL_ONLY_FLAGS);
        dirtySections.add(SectionPos.asLong(pos));
        // Also mark neighboring sections dirty when on a section boundary so faces don't disappear
        int lx = pos.getX() & 15;
        int ly = pos.getY() & 15;
        int lz = pos.getZ() & 15;
        if (lx == 0) dirtySections.add(SectionPos.asLong(pos.west()));
        if (lx == 15) dirtySections.add(SectionPos.asLong(pos.east()));
        if (ly == 0) dirtySections.add(SectionPos.asLong(pos.below()));
        if (ly == 15) dirtySections.add(SectionPos.asLong(pos.above()));
        if (lz == 0) dirtySections.add(SectionPos.asLong(pos.north()));
        if (lz == 15) dirtySections.add(SectionPos.asLong(pos.south()));
    }

    private static void flushDirtySections(Set<Long> dirtySections) {
        if (dirtySections.isEmpty()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        for (long sec : dirtySections) {
            mc.levelRenderer.setSectionDirty(
                    SectionPos.x(sec),
                    SectionPos.y(sec),
                    SectionPos.z(sec)
            );
        }
    }

    public List<ExplosionEvent> getFrozenExplosions() {
        return frozenExplosions;
    }

    public List<ExplosionEvent> getExplosions() {
        return new ArrayList<>(explosions);
    }

    public List<BlockDiff> getDiffs() {
        return new ArrayList<>(diffs);
    }

    public void clear() {
        diffs.clear();
        explosions.clear();
        liveBackupMap.clear();
        deferredLiveUpdates.clear();
        frozenDiffs.clear();
        frozenExplosions.clear();
        firedExplosionIndices.clear();
        replayActive = false;
        lastAppliedTick = Double.MIN_VALUE;
    }
}
