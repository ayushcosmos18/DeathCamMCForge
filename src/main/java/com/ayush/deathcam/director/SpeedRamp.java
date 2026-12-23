package com.ayush.deathcam.director;

import com.ayush.deathcam.config.DeathCamConfig;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.List;

/**
 * Keyframed slow-motion speed multiplier curve with smoothstep easing.
 * Output is scaled by DeathCamConfig.SLOW_MO_STRENGTH (0.5 = milder, 1.5 = heavier).
 */
public final class SpeedRamp {
    public record Keyframe(double timeSeconds, double speed) {
    }

    private final List<Keyframe> keyframes = new ArrayList<>();

    public SpeedRamp add(double timeSeconds, double speed) {
        keyframes.add(new Keyframe(timeSeconds, speed));
        return this;
    }

    public double evaluate(double elapsedSeconds) {
        if (keyframes.isEmpty()) {
            return applyStrength(0.35);
        }
        if (elapsedSeconds <= keyframes.get(0).timeSeconds()) {
            return applyStrength(keyframes.get(0).speed());
        }
        for (int i = 0; i < keyframes.size() - 1; i++) {
            Keyframe a = keyframes.get(i);
            Keyframe b = keyframes.get(i + 1);
            if (elapsedSeconds <= b.timeSeconds()) {
                double span = b.timeSeconds() - a.timeSeconds();
                double t = span > 1e-4 ? Mth.clamp((elapsedSeconds - a.timeSeconds()) / span, 0.0, 1.0) : 1.0;
                double eased = t * t * (3.0 - 2.0 * t);
                double raw = a.speed() + (b.speed() - a.speed()) * eased;
                return applyStrength(raw);
            }
        }
        return applyStrength(keyframes.get(keyframes.size() - 1).speed());
    }

    private static double applyStrength(double baseSpeed) {
        double strength = DeathCamConfig.SLOW_MO_STRENGTH.get();
        double adjusted = 1.0 - (1.0 - baseSpeed) * strength;
        return Mth.clamp(adjusted, 0.04, 1.5);
    }
}
