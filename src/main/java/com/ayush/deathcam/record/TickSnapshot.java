package com.ayush.deathcam.record;

import javax.annotation.Nullable;

/**
 * Immutable snapshot of all tracked entities and world environment state at a single client tick.
 */
public record TickSnapshot(
        long gameTick,
        long dayTime,
        float rainLevel,
        float thunderLevel,
        int skyDarken,
        long nanoTime,
        EntityFrame[] frames,
        int estimatedBytes
) {
    @Nullable
    public EntityFrame findById(int entityId) {
        for (EntityFrame frame : frames) {
            if (frame.id() == entityId) {
                return frame;
            }
        }
        return null;
    }
}
