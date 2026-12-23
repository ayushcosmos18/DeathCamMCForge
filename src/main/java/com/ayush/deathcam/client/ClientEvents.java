package com.ayush.deathcam.client;

import com.ayush.deathcam.DeathCamMod;
import com.ayush.deathcam.analysis.DeathContext;
import com.ayush.deathcam.analysis.KillerClassifier;
import com.ayush.deathcam.config.DeathCamConfig;
import com.ayush.deathcam.director.CinematicDirector;
import com.ayush.deathcam.playback.ReplaySession;
import com.ayush.deathcam.record.DamageTracker;
import com.ayush.deathcam.record.RollingRecorder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Client-only Forge event subscriber coordinating recording, death detection,
 * looping cinematic replay via DeathCamScreen, HUD hiding, and guaranteed teardown.
 */
@Mod.EventBusSubscriber(modid = DeathCamMod.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ClientEvents {
    private static final RollingRecorder RECORDER = new RollingRecorder();
    private static final DamageTracker DAMAGE_TRACKER = new DamageTracker();
    private static final CinematicDirector DIRECTOR = new CinematicDirector();
    private static final ReplaySession REPLAY_SESSION = new ReplaySession();

    private static ResourceKey<Level> lastDimension = null;
    private static boolean replayActive = false;
    private static boolean reopeningDeathScreen = false;
    private static Screen heldDeathScreen = null;
    private static long respawningUntilMillis = 0L;

    private ClientEvents() {
    }

    public static RollingRecorder getRecorder() {
        return RECORDER;
    }

    public static DamageTracker getDamageTracker() {
        return DAMAGE_TRACKER;
    }

    public static CinematicDirector getDirector() {
        return DIRECTOR;
    }

    public static ReplaySession getReplaySession() {
        return REPLAY_SESSION;
    }

    public static boolean isReplayActive() {
        return replayActive;
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        LocalPlayer player = mc.player;

        if (level == null || player == null) {
            if (replayActive) {
                endReplay(false);
            }
            if (lastDimension != null) {
                lastDimension = null;
                RECORDER.clear();
                DAMAGE_TRACKER.clear();
            }
            return;
        }

        if (replayActive) {
            return;
        }

        // Safety net: never let DeathCamScreen linger once replay ends or player is alive again
        if (mc.screen instanceof DeathCamScreen) {
            mc.setScreen(null);
            mc.mouseHandler.grabMouse();
        }

        if (!DeathCamConfig.ENABLED.get()) {
            return;
        }

        ResourceKey<Level> dim = level.dimension();
        if (lastDimension == null || !lastDimension.equals(dim)) {
            if (lastDimension != null) {
                RECORDER.clear();
                DAMAGE_TRACKER.clear();
            }
            lastDimension = dim;
        }

        if (mc.isPaused()) {
            return;
        }

        RECORDER.recordTick(level, player);
    }

    @SubscribeEvent
    public static void onScreenOpening(ScreenEvent.Opening event) {
        if (reopeningDeathScreen || replayActive) {
            return;
        }
        if (!(event.getNewScreen() instanceof DeathScreen)) {
            return;
        }
        if (System.currentTimeMillis() < respawningUntilMillis) {
            // Suppress duplicate DeathScreen packets briefly while respawning so we never flash black
            event.setCanceled(true);
            return;
        }
        if (!DeathCamConfig.ENABLED.get()) {
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        LocalPlayer player = mc.player;
        if (level == null || player == null) {
            return;
        }
        if (player.isCreative() || player.isSpectator()) {
            return;
        }
        if (level.getGameRules().getBoolean(GameRules.RULE_DO_IMMEDIATE_RESPAWN)) {
            return;
        }

        try {
            DeathContext ctx = KillerClassifier.classify(level, player, DAMAGE_TRACKER, RECORDER);
            DeathCamMod.LOGGER.info(
                    "[DeathCam] Death detected: killerType={} msgId={} causeId={} directId={} deathTick={} shotStartTick={}",
                    ctx.killerType(), ctx.damageMsgId(), ctx.killerEntityId(),
                    ctx.directEntityId(), ctx.deathTick(), ctx.shotStartTick()
            );

            heldDeathScreen = event.getNewScreen();
            REPLAY_SESSION.start(ctx, RECORDER, player);
            DIRECTOR.start(ctx, REPLAY_SESSION);
            replayActive = true;

            // Swap the giant vanilla "You Died!" screen for our sleek, non-obstructive DeathCamScreen
            event.setNewScreen(new DeathCamScreen(heldDeathScreen));
        } catch (Throwable t) {
            DeathCamMod.LOGGER.error("[DeathCam] Failed to start replay; falling back to vanilla DeathScreen", t);
            endReplay(false);
        }
    }

    @SubscribeEvent
    public static void onComputeCameraAngles(ViewportEvent.ComputeCameraAngles event) {
        if (!replayActive) {
            return;
        }
        if (DIRECTOR.getCameraRig().isInitialized()) {
            event.setRoll(DIRECTOR.getCameraRig().getRoll());
        }
    }

    @SubscribeEvent
    public static void onComputeFov(ViewportEvent.ComputeFov event) {
        if (!replayActive) {
            return;
        }
        if (DIRECTOR.getCameraRig().isInitialized()) {
            event.setFOV(event.getFOV() + DIRECTOR.getCameraRig().getFovOffset());
        }
    }

    @SubscribeEvent
    public static void onRenderGuiOverlay(RenderGuiOverlayEvent.Pre event) {
        if (replayActive && DeathCamConfig.HIDE_HUD.get()) {
            event.setCanceled(true);
        }
    }

    public static void requestRespawn() {
        // Guard against duplicate DeathScreen packets causing a black fade-in during respawn
        respawningUntilMillis = System.currentTimeMillis() + 3000L;
        endReplay(false);
        Minecraft mc = Minecraft.getInstance();
        mc.setScreen(null);
        if (mc.player != null) {
            mc.player.respawn();
        }
        mc.tell(() -> {
            if (mc.screen instanceof DeathCamScreen) {
                mc.setScreen(null);
            }
            mc.mouseHandler.grabMouse();
        });
    }

    public static void endReplay(boolean reopenDeathScreen) {
        Screen screenToOpen = heldDeathScreen;
        try {
            Minecraft mc = Minecraft.getInstance();
            REPLAY_SESSION.stop(mc.level);
            DIRECTOR.stop();
            heldDeathScreen = null;
            replayActive = false;

            if (reopenDeathScreen && screenToOpen != null && mc.level != null) {
                reopeningDeathScreen = true;
                try {
                    mc.setScreen(screenToOpen);
                } finally {
                    reopeningDeathScreen = false;
                }
            }
        } catch (Throwable t) {
            DeathCamMod.LOGGER.error("[DeathCam] Error during replay cleanup", t);
            replayActive = false;
            heldDeathScreen = null;
            reopeningDeathScreen = false;
        }
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        respawningUntilMillis = 0L;
        endReplay(false);
        lastDimension = null;
        RECORDER.clear();
        DAMAGE_TRACKER.clear();
    }

    @SubscribeEvent
    public static void onPlayerClone(ClientPlayerNetworkEvent.Clone event) {
        respawningUntilMillis = 0L;
        endReplay(false);
        RECORDER.clear();
        DAMAGE_TRACKER.clear();
        Minecraft mc = Minecraft.getInstance();
        mc.tell(() -> {
            if (mc.screen instanceof DeathCamScreen) {
                mc.setScreen(null);
            }
            mc.mouseHandler.grabMouse();
        });
    }
}
