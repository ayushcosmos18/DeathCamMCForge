package com.ayush.deathcam.mixin;

import com.ayush.deathcam.client.ClientEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundDamageEventPacket;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Captures clientbound damage events targeting the local player.
 * A mixin is required because Forge has no client-side event for ClientboundDamageEventPacket.
 */
@Mixin(ClientPacketListener.class)
public class ClientPacketListenerMixin {

    @Inject(method = "handleDamageEvent", at = @At("TAIL"))
    private void deathcam$onDamageEvent(ClientboundDamageEventPacket packet, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.player == null) {
            return;
        }
        if (packet.entityId() != mc.player.getId()) {
            return;
        }

        DamageSource source = packet.getSource(level);
        Entity cause = source.getEntity();
        Entity direct = source.getDirectEntity();
        int causeId = cause != null ? cause.getId() : -1;
        int directId = direct != null ? direct.getId() : -1;

        ClientEvents.getDamageTracker().record(
                level.getGameTime(),
                source.getMsgId(),
                causeId,
                directId,
                packet.sourcePosition().orElse(null)
        );
    }
}
