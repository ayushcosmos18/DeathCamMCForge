package com.ayush.deathcam.client;

import com.ayush.deathcam.DeathCamMod;
import com.ayush.deathcam.analysis.DeathContext;
import com.ayush.deathcam.analysis.KillerClassifier;
import com.ayush.deathcam.config.DeathCamConfig;
import com.ayush.deathcam.director.CinematicDirector;
import com.ayush.deathcam.playback.ReplayAudioManager;
import com.ayush.deathcam.playback.ReplaySession;
import com.ayush.deathcam.record.BlockDiffTracker;
import com.ayush.deathcam.record.DamageTracker;
import com.ayush.deathcam.record.RollingRecorder;
import com.ayush.deathcam.storage.ReplayStorage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.client.event.sound.PlaySoundEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Client-only Forge event subscriber coordinating:
 * - Rolling entity/env recording (Phase 1 & 2)
 * - Block-state diffing & rewind (Phase 2)
 * - Audio capture, muting & slow-mo playback (Phase 3)
 * - Broadcast DeathCamScreen & Kill Card (Phase 4)
 * - .dcam Replay Library entry points (Phase 5)
 */
@Mod.EventBusSubscriber(modid = DeathCamMod.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ClientEvents {
    private static final RollingRecorder RECORDER = new RollingRecorder();
    private static final DamageTracker DAMAGE_TRACKER = new DamageTracker();
    private static final BlockDiffTracker BLOCK_DIFF_TRACKER = new BlockDiffTracker();
    private static final ReplayAudioManager AUDIO_MANAGER = new ReplayAudioManager();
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

    public static BlockDiffTracker getBlockDiffTracker() {
        return BLOCK_DIFF_TRACKER;
    }

    public static ReplayAudioManager getAudioManager() {
        return AUDIO_MANAGER;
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
                clearAllBuffers();
            }
            return;
        }

        if (replayActive) {
            // Sync block diffs & audio playback to the current replay playhead
            double tick = REPLAY_SESSION.getReplayTick();
            BLOCK_DIFF_TRACKER.syncToTick(level, tick, !REPLAY_SESSION.isScrubbing());
            AUDIO_MANAGER.syncToTick(
                    tick,
                    REPLAY_SESSION.getCurrentSpeed(),
                    REPLAY_SESSION.isPaused() || REPLAY_SESSION.isFreezeFrameActive(),
                    REPLAY_SESSION.isScrubbing(),
                    REPLAY_SESSION.getEndTick()
            );
            return;
        }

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
                clearAllBuffers();
            }
            lastDimension = dim;
        }

        if (mc.isPaused()) {
            return;
        }

        RECORDER.recordTick(level, player);
    }

    @SubscribeEvent
    public static void onPlaySound(PlaySoundEvent event) {
        if (!DeathCamConfig.ENABLED.get()) {
            return;
        }
        AUDIO_MANAGER.onPlaySound(event, replayActive);
    }

    @SubscribeEvent
    public static void onScreenInitPost(ScreenEvent.Init.Post event) {
        Screen screen = event.getScreen();
        if (screen instanceof TitleScreen || screen instanceof PauseScreen) {
            // Small, unobtrusive Replays button in top-left corner
            Button btn = Button.builder(Component.literal("Replays"), b ->
                    Minecraft.getInstance().setScreen(new ReplayBrowserScreen(screen)))
                    .bounds(8, 8, 56, 18)
                    .build();
            event.addListener(btn);
        }
    }

    @SubscribeEvent
    public static void onScreenOpening(ScreenEvent.Opening event) {
        if (reopeningDeathScreen || replayActive) {
            return;
        }
        if (!(event.getNewScreen() instanceof DeathScreen deathScreen)) {
            return;
        }
        if (System.currentTimeMillis() < respawningUntilMillis) {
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
            String msg = deathScreen.getTitle() != null ? deathScreen.getTitle().getString() : "";
            DeathCamMod.LOGGER.info(
                    "[DeathCam] Death detected: killerType={} msgId={} causeId={} directId={} deathTick={} shotStartTick={}",
                    ctx.killerType(), ctx.damageMsgId(), ctx.killerEntityId(),
                    ctx.directEntityId(), ctx.deathTick(), ctx.shotStartTick()
            );

            heldDeathScreen = deathScreen;
            REPLAY_SESSION.start(ctx, RECORDER, DAMAGE_TRACKER, player, msg);
            BLOCK_DIFF_TRACKER.enterReplay(level, REPLAY_SESSION.getStartTick());
            AUDIO_MANAGER.enterReplay(REPLAY_SESSION.getStartTick());
            DIRECTOR.start(ctx, REPLAY_SESSION);
            replayActive = true;

            if (DeathCamConfig.AUTO_SAVE_REPLAYS.get()) {
                ReplayStorage.saveCurrentReplay(level, REPLAY_SESSION, BLOCK_DIFF_TRACKER, AUDIO_MANAGER);
            }

            event.setNewScreen(new DeathCamScreen(heldDeathScreen, false));
        } catch (Throwable t) {
            DeathCamMod.LOGGER.error("[DeathCam] Failed to start replay; falling back to vanilla DeathScreen", t);
            endReplay(false);
        }
    }

    public static void startTheaterReplay(ReplayStorage.LoadedReplay loaded) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            return;
        }
        heldDeathScreen = null;
        REPLAY_SESSION.startOffline(
                loaded.context(),
                loaded.ticks(),
                loaded.meta().deathMessage(),
                loaded.playerEntityId()
        );
        AUDIO_MANAGER.loadFrozenSounds(loaded.sounds(), REPLAY_SESSION.getStartTick());
        DIRECTOR.start(loaded.context(), REPLAY_SESSION);
        replayActive = true;
        mc.setScreen(new DeathCamScreen(null, true));
    }

    @SubscribeEvent
    public static void onComputeCameraAngles(ViewportEvent.ComputeCameraAngles event) {
        if (!replayActive) {
            return;
        }
        if (DIRECTOR.getCameraRig().isInitialized()) {
            float roll = DIRECTOR.getCameraRig().getRoll();
            // Subtle ±3° Dutch tilt during the impact freeze-frame Kill Card
            if (REPLAY_SESSION.isFreezeFrameActive()) {
                roll += 3.0f;
            }
            event.setRoll(roll);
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
            AUDIO_MANAGER.exitReplay();
            BLOCK_DIFF_TRACKER.exitReplay(mc.level);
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

    private static void clearAllBuffers() {
        RECORDER.clear();
        DAMAGE_TRACKER.clear();
        BLOCK_DIFF_TRACKER.clear();
        AUDIO_MANAGER.clear();
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        respawningUntilMillis = 0L;
        endReplay(false);
        lastDimension = null;
        clearAllBuffers();
    }

    @SubscribeEvent
    public static void onPlayerClone(ClientPlayerNetworkEvent.Clone event) {
        respawningUntilMillis = 0L;
        endReplay(false);
        clearAllBuffers();
        Minecraft mc = Minecraft.getInstance();
        mc.tell(() -> {
            if (mc.screen instanceof DeathCamScreen) {
                mc.setScreen(null);
            }
            mc.mouseHandler.grabMouse();
        });
    }
}
