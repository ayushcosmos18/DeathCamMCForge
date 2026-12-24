package com.ayush.deathcam;

import com.ayush.deathcam.client.DeathCamSettingsScreen;
import com.ayush.deathcam.config.DeathCamConfig;
import com.mojang.logging.LogUtils;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.ConfigScreenHandler;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.IExtensionPoint;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import org.slf4j.Logger;

@Mod(DeathCamMod.MOD_ID)
public class DeathCamMod {
    public static final String MOD_ID = "deathcam";
    public static final Logger LOGGER = LogUtils.getLogger();

    public DeathCamMod() {
        // Mod works when installed only on the client; never require it on the server.
        ModLoadingContext.get().registerExtensionPoint(
                IExtensionPoint.DisplayTest.class,
                () -> new IExtensionPoint.DisplayTest(
                        () -> IExtensionPoint.DisplayTest.IGNORESERVERONLY,
                        (remote, isServer) -> true));

        ModLoadingContext.get().registerConfig(ModConfig.Type.CLIENT, DeathCamConfig.SPEC);

        // Register in-game Config button inside the Forge Mods screen (client-only)
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () ->
                ModLoadingContext.get().registerExtensionPoint(
                        ConfigScreenHandler.ConfigScreenFactory.class,
                        () -> new ConfigScreenHandler.ConfigScreenFactory(
                                (mc, parent) -> new DeathCamSettingsScreen(parent)
                        )));

        LOGGER.info("DeathCam initialized (client-side only)");
    }
}
