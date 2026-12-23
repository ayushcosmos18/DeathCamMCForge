package com.ayush.deathcam.mixin;

import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;

// TODO(M4): Cancel rendering of live entities that are currently replaced by replay ghosts.
@Mixin(EntityRenderDispatcher.class)
public class EntityRenderDispatcherMixin {
}
