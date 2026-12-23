package com.ayush.deathcam.client;

import com.ayush.deathcam.DeathCamMod;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

/**
 * Registers client-side keybindings for DeathCam.
 */
@Mod.EventBusSubscriber(modid = DeathCamMod.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class DeathCamKeybinds {
    public static final KeyMapping SKIP_KEY = new KeyMapping(
            "key.deathcam.skip",
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_SPACE,
            "key.categories.deathcam"
    );

    private DeathCamKeybinds() {
    }

    @SubscribeEvent
    public static void onRegisterKeyMappings(RegisterKeyMappingsEvent event) {
        event.register(SKIP_KEY);
    }
}
