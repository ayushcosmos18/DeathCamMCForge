package com.ayush.deathcam.mixin;

import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;

// TODO(M3): Inject at tail of Camera#setup to drive camera position/rotation/roll during replay.
@Mixin(Camera.class)
public class CameraMixin {
}
