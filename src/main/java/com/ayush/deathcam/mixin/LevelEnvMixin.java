package com.ayush.deathcam.mixin;

import com.ayush.deathcam.client.ClientEvents;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Freezes weather (rain/thunder) on the ClientLevel to the recorded snapshot values
 * while a DeathCam replay is active.
 */
@Mixin(Level.class)
public abstract class LevelEnvMixin {

    @Inject(method = "getRainLevel", at = @At("HEAD"), cancellable = true)
    private void deathcam$freezeRainLevel(float partialTick, CallbackInfoReturnable<Float> cir) {
        if ((Object) this instanceof ClientLevel && ClientEvents.isReplayActive()) {
            Float frozen = ClientEvents.getReplaySession().getInterpolatedRainLevel();
            if (frozen != null) {
                cir.setReturnValue(frozen);
            }
        }
    }

    @Inject(method = "getThunderLevel", at = @At("HEAD"), cancellable = true)
    private void deathcam$freezeThunderLevel(float partialTick, CallbackInfoReturnable<Float> cir) {
        if ((Object) this instanceof ClientLevel && ClientEvents.isReplayActive()) {
            Float frozen = ClientEvents.getReplaySession().getInterpolatedThunderLevel();
            if (frozen != null) {
                cir.setReturnValue(frozen);
            }
        }
    }
}
