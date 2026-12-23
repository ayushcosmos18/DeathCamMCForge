package com.ayush.deathcam.mixin;

import com.ayush.deathcam.client.ClientEvents;
import com.ayush.deathcam.director.CameraRig;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Overrides Camera position and rotation at the tail of Camera#setup while a replay is active.
 * A mixin is required because Forge's ComputeCameraAngles event only adjusts angles, not position.
 */
@Mixin(Camera.class)
public abstract class CameraMixin {

    @Shadow
    protected abstract void setRotation(float yRot, float xRot);

    @Shadow
    protected abstract void setPosition(double x, double y, double z);

    @Inject(method = "setup", at = @At("TAIL"))
    private void deathcam$overrideCamera(
            BlockGetter level,
            Entity focusedEntity,
            boolean detached,
            boolean thirdPersonReverse,
            float partialTick,
            CallbackInfo ci
    ) {
        if (!ClientEvents.isReplayActive()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            return;
        }
        ClientEvents.getDirector().updateFrame(mc.level, mc.player, ClientEvents.getReplaySession());
        CameraRig rig = ClientEvents.getDirector().getCameraRig();
        if (!rig.isInitialized()) {
            return;
        }
        Vec3 pos = rig.getPos();
        setPosition(pos.x, pos.y, pos.z);
        setRotation(rig.getYaw(), rig.getPitch());
    }
}
