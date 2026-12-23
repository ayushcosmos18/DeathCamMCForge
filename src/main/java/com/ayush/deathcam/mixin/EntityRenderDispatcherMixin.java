package com.ayush.deathcam.mixin;

import com.ayush.deathcam.client.ClientEvents;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Hides live entities whose recorded ghosts are currently being rendered during a DeathCam replay.
 * A mixin is required because RenderLivingEvent.Pre does not cover projectiles or all non-living entities.
 */
@Mixin(EntityRenderDispatcher.class)
public class EntityRenderDispatcherMixin {

    @Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true)
    private <E extends Entity> void deathcam$hideLiveGhostedEntities(
            E entity,
            Frustum frustum,
            double camX,
            double camY,
            double camZ,
            CallbackInfoReturnable<Boolean> cir
    ) {
        if (!ClientEvents.isReplayActive()) {
            return;
        }
        if (ClientEvents.getReplaySession().isLiveEntityHidden(entity.getId())) {
            cir.setReturnValue(false);
        }
    }
}
