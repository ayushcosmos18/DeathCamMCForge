package com.ayush.deathcam.director;

import com.ayush.deathcam.playback.ReplaySession;
import net.minecraft.client.multiplayer.ClientLevel;

/**
 * Contract for a single cinematic camera shot driven over real elapsed seconds.
 */
public interface Shot {
    void update(double elapsedSeconds, double deltaSeconds, CameraRig rig, ReplaySession session, ClientLevel level);

    boolean isFinished(double elapsedSeconds);

    double getPlannedDurationSeconds();
}
