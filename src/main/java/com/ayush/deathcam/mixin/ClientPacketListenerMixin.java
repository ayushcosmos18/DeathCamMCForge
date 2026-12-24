package com.ayush.deathcam.mixin;

import com.ayush.deathcam.client.ClientEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundDamageEventPacket;
import net.minecraft.network.protocol.game.ClientboundExplodePacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Captures clientbound damage events, block updates, and explosions for DeathCam.
 * While replaying, defers live server block updates on tracked positions so replays
 * rewind terrain cleanly with zero server desync.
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

    @Inject(method = "handleBlockUpdate", at = @At("HEAD"), cancellable = true)
    private void deathcam$onBlockUpdate(ClientboundBlockUpdatePacket packet, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) {
            return;
        }
        BlockPos pos = packet.getPos();
        BlockState newState = packet.getBlockState();
        if (ClientEvents.isReplayActive()) {
            if (ClientEvents.getBlockDiffTracker().shouldDeferLiveUpdate(pos, newState)) {
                ci.cancel();
            }
            return;
        }
        BlockState oldState = level.getBlockState(pos);
        ClientEvents.getBlockDiffTracker().recordBlockChange(level, pos, oldState, newState);
    }

    @Inject(method = "handleChunkBlocksUpdate", at = @At("HEAD"), cancellable = true)
    private void deathcam$onChunkBlocksUpdate(ClientboundSectionBlocksUpdatePacket packet, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) {
            return;
        }
        if (ClientEvents.isReplayActive()) {
            boolean[] anyDeferred = {false};
            packet.runUpdates((pos, newState) -> {
                if (ClientEvents.getBlockDiffTracker().shouldDeferLiveUpdate(pos, newState)) {
                    anyDeferred[0] = true;
                }
            });
            if (anyDeferred[0]) {
                // Cancel packet so server explosion/block updates cannot overwrite rewound replay blocks
                ci.cancel();
            }
            return;
        }
        packet.runUpdates((pos, newState) -> {
            BlockState oldState = level.getBlockState(pos);
            ClientEvents.getBlockDiffTracker().recordBlockChange(level, pos, oldState, newState);
        });
    }

    @Inject(method = "handleExplosion", at = @At("HEAD"), cancellable = true)
    private void deathcam$onExplosion(ClientboundExplodePacket packet, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) {
            return;
        }
        if (ClientEvents.isReplayActive()) {
            for (BlockPos pos : packet.getToBlow()) {
                ClientEvents.getBlockDiffTracker().shouldDeferLiveUpdate(pos, Blocks.AIR.defaultBlockState());
            }
            ci.cancel();
            return;
        }
        ClientEvents.getBlockDiffTracker().recordExplosion(
                level, packet.getX(), packet.getY(), packet.getZ(), packet.getPower()
        );
        for (BlockPos pos : packet.getToBlow()) {
            BlockState oldState = level.getBlockState(pos);
            if (!oldState.isAir()) {
                ClientEvents.getBlockDiffTracker().recordBlockChange(level, pos, oldState, Blocks.AIR.defaultBlockState());
            }
        }
    }
}
