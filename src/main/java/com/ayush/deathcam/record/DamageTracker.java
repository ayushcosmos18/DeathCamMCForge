package com.ayush.deathcam.record;

import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Short rolling history of client-received damage events for the local player.
 */
public final class DamageTracker {
    private static final long MAX_AGE_TICKS = 200L; // ~10 seconds

    public record DamageRecord(
            long gameTick,
            String damageMsgId,
            int causeEntityId,
            int directEntityId,
            @Nullable Vec3 sourcePos
    ) {
    }

    private final Deque<DamageRecord> records = new ArrayDeque<>();

    public void record(
            long gameTick,
            String damageMsgId,
            int causeEntityId,
            int directEntityId,
            @Nullable Vec3 sourcePos
    ) {
        records.addLast(new DamageRecord(gameTick, damageMsgId, causeEntityId, directEntityId, sourcePos));
        evictOld(gameTick);
    }

    private void evictOld(long currentTick) {
        while (!records.isEmpty()) {
            DamageRecord oldest = records.peekFirst();
            if (currentTick - oldest.gameTick() > MAX_AGE_TICKS || currentTick < oldest.gameTick()) {
                records.removeFirst();
            } else {
                break;
            }
        }
    }

    @Nullable
    public DamageRecord getLatest() {
        return records.peekLast();
    }

    public Deque<DamageRecord> getRecords() {
        return records;
    }

    public void clear() {
        records.clear();
    }
}
