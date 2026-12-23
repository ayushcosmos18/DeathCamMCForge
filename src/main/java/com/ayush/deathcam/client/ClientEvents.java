package com.ayush.deathcam.client;

import com.ayush.deathcam.DeathCamMod;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.common.Mod;

// TODO(M1/M2/M3): Death detection, screen handling, tick recording, and render hooks.
@Mod.EventBusSubscriber(modid = DeathCamMod.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public class ClientEvents {
}
