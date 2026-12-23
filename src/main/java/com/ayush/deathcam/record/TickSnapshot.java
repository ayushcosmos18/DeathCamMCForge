package com.ayush.deathcam.record;

import javax.annotation.Nullable;

/**
 * Immutable snapshot of all tracked entities at a single client tick.
 */
public record TickSnapshot(long gameTick, long nanoTime, EntityFrame[] frames, int estimatedBytes) {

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
