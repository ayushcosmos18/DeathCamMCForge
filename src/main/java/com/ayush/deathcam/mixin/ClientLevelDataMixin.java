package com.ayush.deathcam.mixin;

import com.ayush.deathcam.client.ClientEvents;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Freezes sky dayTime and gameTime on ClientLevelData to the recorded snapshot values
 * while a DeathCam replay is active.
 */
@Mixin(ClientLevel.ClientLevelData.class)
public abstract class ClientLevelDataMixin {

    @Inject(method = "getDayTime", at = @At("HEAD"), cancellable = true)
    private void deathcam$freezeDayTime(CallbackInfoReturnable<Long> cir) {
        if (ClientEvents.isReplayActive()) {
            Long frozen = ClientEvents.getReplaySession().getInterpolatedDayTime();
            if (frozen != null) {
                cir.setReturnValue(frozen);
            }
        }
    }

    @Inject(method = "getGameTime", at = @At("HEAD"), cancellable = true)
    private void deathcam$freezeGameTime(CallbackInfoReturnable<Long> cir) {
        if (ClientEvents.isReplayActive()) {
            Long frozen = ClientEvents.getReplaySession().getFrozenGameTime();
            if (frozen != null) {
                cir.setReturnValue(frozen);
            }
        }
    }
}
