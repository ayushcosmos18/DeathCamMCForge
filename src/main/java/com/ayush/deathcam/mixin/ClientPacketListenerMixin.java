package com.ayush.deathcam.mixin;

import net.minecraft.client.multiplayer.ClientPacketListener;
import org.spongepowered.asm.mixin.Mixin;

// TODO(M2): Inject into ClientPacketListener damage-event handler to record DamageTracker entries.
@Mixin(ClientPacketListener.class)
public class ClientPacketListenerMixin {
}
