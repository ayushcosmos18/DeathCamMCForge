package com.ayush.deathcam.client;

import com.ayush.deathcam.director.CinematicDirector;
import com.ayush.deathcam.playback.ReplaySession;
import com.ayush.deathcam.record.BlockDiffTracker;
import com.ayush.deathcam.record.DamageTracker;
import com.ayush.deathcam.storage.ReplayStorage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Minimalist broadcast / film HUD for DeathCam.
 * - Zero rounded rectangles or noisy boxes
 * - Pure black letterbox bars (0xFF000000) with crisp 1px hairline rules (0x66FFFFFF)
 * - Auto-hiding playback controls (fade in 150ms on move/key, fade out after 2.0s idle)
 * - Story-driven scrub bar with Red (fatal), Amber (damage), and White (explosion) notches
 * - Impact freeze-frame Kill Card with compact telemetry chips (DIST, KILLER HP)
 * - Hold SPACE or R (0.5s) to quick-respawn with a linear fill indicator
 */
public final class DeathCamScreen extends Screen {
    private static final double FADE_IN_SECONDS = 0.25;
    private static final double IDLE_HIDE_SECONDS = 2.0;
    private static final double UI_FADE_SECONDS = 0.15;
    private static final double HOLD_RESPAWN_SECONDS = 0.5;

    private static final int COL_BLACK      = 0xFF000000;
    private static final int COL_HAIRLINE   = 0x66FFFFFF;
    private static final int COL_WHITE      = 0xFFFFFFFF;
    private static final int COL_MUTED      = 0xFFAAAAAA;
    private static final int COL_NOTCH_FATAL = 0xFFE53935;
    private static final int COL_NOTCH_DMG   = 0xFFFFB300;
    private static final int COL_TRACK      = 0x44FFFFFF;

    private record CmdItem(int x, int y, int w, int h, String label, Runnable action, boolean active) {
        boolean contains(double mx, double my) {
            return mx >= x && mx <= x + w && my >= y && my <= y + h;
        }
    }

    private final Screen vanillaDeathScreen;
    private final boolean theaterMode;
    private final List<CmdItem> items = new ArrayList<>();

    private int scrubX, scrubY, scrubW;
    private boolean draggingScrub = false;
    private boolean draggingOrbit = false;
    private boolean draggingPan = false;
    private boolean forceHidden = false;

    private long lastInteractionNano = System.nanoTime();
    private long lastRenderNano = System.nanoTime();
    private float controlsAlpha = 0.0f;

    // Hold-to-respawn state
    private boolean holdingRespawnKey = false;
    private double holdRespawnProgress = 0.0;

    // Save toast feedback
    private String toastText = null;
    private long toastUntilNano = 0L;

    public DeathCamScreen(Screen vanillaDeathScreen) {
        this(vanillaDeathScreen, false);
    }

    public DeathCamScreen(Screen vanillaDeathScreen, boolean theaterMode) {
        super(Component.literal("DeathCam"));
        this.vanillaDeathScreen = vanillaDeathScreen;
        this.theaterMode = theaterMode;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }

    private void markActive() {
        lastInteractionNano = System.nanoTime();
    }

    private void buildLayout(int w, int h, int topBarH, int botBarH) {
        items.clear();
        CinematicDirector director = ClientEvents.getDirector();
        ReplaySession session = ClientEvents.getReplaySession();

        int padX = Math.max(12, Math.min(24, w / 30));
        int rowY = h - botBarH + (botBarH / 2) + 2;
        int rowH = 15;

        scrubX = padX;
        scrubW = Math.max(80, w - padX * 2);
        scrubY = h - botBarH + 9;

        // Right group laid out first so we know exact safe X limit for left group (ZERO overlap guaranteed!)
        int rx = w - padX;
        String exitLabel = theaterMode ? "BACK" : "RESPAWN";
        int exitW = font.width(exitLabel) + 8;
        rx -= exitW;
        items.add(new CmdItem(rx, rowY, exitW, rowH, exitLabel, this::doPrimaryExit, true));

        rx -= 10;
        int hideW = font.width("HIDE") + 6;
        rx -= hideW;
        items.add(new CmdItem(rx, rowY, hideW, rowH, "HIDE", () -> forceHidden = true, false));

        rx -= 10;
        int cfgW = font.width("CONFIG") + 6;
        rx -= cfgW;
        items.add(new CmdItem(rx, rowY, cfgW, rowH, "CONFIG",
                () -> Minecraft.getInstance().setScreen(new DeathCamSettingsScreen(this)), false));

        if (!theaterMode) {
            rx -= 10;
            int saveW = font.width("SAVE") + 6;
            rx -= saveW;
            items.add(new CmdItem(rx, rowY, saveW, rowH, "SAVE", this::saveClip, false));
        }

        int leftLimitX = rx - 14;

        // Left group: strictly stops before leftLimitX
        int lx = padX;
        String playLabel = session.isPaused() ? "PLAY" : "PAUSE";
        lx = addItemIfFits(lx, rowY, leftLimitX, playLabel, session::togglePaused, !session.isPaused());
        lx = addItemIfFits(lx, rowY, leftLimitX, "↺", () -> director.restart(session), false);

        String speedLabel = session.getManualSpeedOverride() == null
                ? "AUTO"
                : String.format("%.2fx", session.getManualSpeedOverride());
        lx = addItemIfFits(lx, rowY, leftLimitX, speedLabel, session::cycleSpeedMode, session.getManualSpeedOverride() != null);

        String camLabel = "CAM: " + director.getCameraMode().getLabel().toUpperCase();
        lx = addItemIfFits(lx, rowY, leftLimitX, camLabel, director::cycleCameraMode,
                director.getCameraMode() != CinematicDirector.CameraMode.AUTO);

        if (!session.getNearbyBystanderIds(24.0).isEmpty()) {
            addItemIfFits(lx, rowY, leftLimitX, "WITNESS", () -> director.nextBystander(session),
                    director.getCameraMode() == CinematicDirector.CameraMode.BYSTANDER);
        }
    }

    private int addItemIfFits(int x, int y, int maxX, String label, Runnable action, boolean active) {
        int w = font.width(label) + 6;
        if (x + w > maxX) {
            return x;
        }
        items.add(new CmdItem(x, y, w, 15, label, action, active));
        return x + w + 8;
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        if (!ClientEvents.isReplayActive()) {
            Minecraft mc = Minecraft.getInstance();
            mc.setScreen(null);
            mc.mouseHandler.grabMouse();
            return;
        }

        long now = System.nanoTime();
        double dt = Math.min(0.1, (now - lastRenderNano) / 1_000_000_000.0);
        lastRenderNano = now;

        // Handle hold-to-respawn (0.5s)
        if (!theaterMode && holdingRespawnKey) {
            holdRespawnProgress = Math.min(1.0, holdRespawnProgress + dt / HOLD_RESPAWN_SECONDS);
            if (holdRespawnProgress >= 1.0) {
                holdingRespawnKey = false;
                holdRespawnProgress = 0.0;
                doPrimaryExit();
                return;
            }
        } else {
            holdRespawnProgress = Math.max(0.0, holdRespawnProgress - dt * 3.0);
        }

        // Auto-hide controls fade calculation (150ms fade, 2.0s idle timeout)
        double idleSec = (now - lastInteractionNano) / 1_000_000_000.0;
        boolean shouldShow = !forceHidden && (draggingScrub || idleSec < IDLE_HIDE_SECONDS);
        float targetAlpha = shouldShow ? 1.0f : 0.0f;
        float step = (float) (dt / UI_FADE_SECONDS);
        controlsAlpha = Mth.clamp(controlsAlpha + (targetAlpha > controlsAlpha ? step : -step), 0.0f, 1.0f);

        CinematicDirector director = ClientEvents.getDirector();
        ReplaySession session = ClientEvents.getReplaySession();

        int topBarH = Math.max(30, (int) Math.round(height * 0.075));
        int botBarH = Math.max(42, (int) Math.round(height * 0.105));

        // ── Pure black letterbox bars + crisp 1px hairline rules ──
        g.fill(0, 0, width, topBarH, COL_BLACK);
        g.fill(0, height - botBarH, width, height, COL_BLACK);
        g.fill(0, topBarH, width, topBarH + 1, COL_HAIRLINE);
        g.fill(0, height - botBarH - 1, width, height - botBarH, COL_HAIRLINE);

        // Poll continuous WASD/QE 3D Free Camera flight keys
        Minecraft mc = Minecraft.getInstance();
        long win = mc.getWindow().getWindow();
        double fwd = (GLFW.glfwGetKey(win, GLFW.GLFW_KEY_W) == GLFW.GLFW_PRESS ? 1 : 0)
                - (GLFW.glfwGetKey(win, GLFW.GLFW_KEY_S) == GLFW.GLFW_PRESS ? 1 : 0);
        double right = (GLFW.glfwGetKey(win, GLFW.GLFW_KEY_D) == GLFW.GLFW_PRESS ? 1 : 0)
                - (GLFW.glfwGetKey(win, GLFW.GLFW_KEY_A) == GLFW.GLFW_PRESS ? 1 : 0);
        double up = (GLFW.glfwGetKey(win, GLFW.GLFW_KEY_E) == GLFW.GLFW_PRESS ? 1 : 0)
                - (GLFW.glfwGetKey(win, GLFW.GLFW_KEY_Q) == GLFW.GLFW_PRESS ? 1 : 0);
        if (fwd != 0 || right != 0 || up != 0) {
            ClientEvents.getDirector().moveFree(fwd, right, up, dt);
        }

        // Always-visible top-left broadcast death header
        String killerLabel = director.getContext() != null ? director.getContext().killerType().name() : "UNKNOWN";
        String topTag = "FATAL // " + killerLabel;
        g.drawString(font, topTag, 20, 7, COL_WHITE, true);

        String subMsg;
        if (director.getCameraMode() == CinematicDirector.CameraMode.BYSTANDER
                || director.getCameraMode() == CinematicDirector.CameraMode.FREE) {
            subMsg = director.getShotName();
        } else {
            subMsg = session.getDeathMessageText();
            if (subMsg == null || subMsg.isEmpty()) {
                subMsg = director.getShotName();
            }
        }
        g.drawString(font, subMsg, 20, 18, COL_MUTED, false);

        // Always-visible subtle bottom-right prompt when controls are auto-hidden
        if (controlsAlpha < 0.15f && !forceHidden) {
            String prompt = theaterMode ? "[ESC] BACK TO LIBRARY" : "[HOLD SPACE] RESPAWN";
            int pw = font.width(prompt);
            int py = height - (botBarH + font.lineHeight) / 2;
            g.drawString(font, prompt, width - 20 - pw, py, 0xBBFFFFFF, false);
        }

        // ── Impact Freeze-Frame Kill Card (0.6s at fatal tick) ──
        if (session.isFreezeFrameActive()) {
            renderKillCard(g, session);
        }

        // ── Auto-hiding playback controls ──
        if (controlsAlpha > 0.02f) {
            int alphaByte = Mth.clamp(Math.round(controlsAlpha * 255.0f), 0, 255);
            buildLayout(width, height, topBarH, botBarH);

            // Scrub track (2px) + white fill
            double frac = session.getProgressFraction();
            g.fill(scrubX, scrubY, scrubX + scrubW, scrubY + 2, withAlpha(COL_TRACK, alphaByte));
            int fillW = (int) Math.round(scrubW * frac);
            if (fillW > 0) {
                g.fill(scrubX, scrubY, scrubX + fillW, scrubY + 2, withAlpha(COL_WHITE, alphaByte));
            }

            // Story-driven 1px vertical event notches
            double span = Math.max(1.0, session.getEndTick() - session.getStartTick());
            // Amber: prior damage ticks
            for (DamageTracker.DamageRecord dr : session.getDamageMarkers()) {
                double df = Mth.clamp((dr.gameTick() - session.getStartTick()) / span, 0.0, 1.0);
                int nx = scrubX + (int) Math.round(scrubW * df);
                g.fill(nx, scrubY - 3, nx + 1, scrubY + 5, withAlpha(COL_NOTCH_DMG, alphaByte));
            }
            // White: explosions / cuts
            for (BlockDiffTracker.ExplosionEvent ex : ClientEvents.getBlockDiffTracker().getFrozenExplosions()) {
                double ef = Mth.clamp((ex.gameTick() - session.getStartTick()) / span, 0.0, 1.0);
                int nx = scrubX + (int) Math.round(scrubW * ef);
                g.fill(nx, scrubY - 4, nx + 1, scrubY + 6, withAlpha(COL_WHITE, alphaByte));
            }
            // Red: fatal hit notch at end
            int fx = scrubX + scrubW - 1;
            g.fill(fx, scrubY - 4, fx + 1, scrubY + 6, withAlpha(COL_NOTCH_FATAL, alphaByte));

            // Playhead tick mark
            int px = scrubX + fillW;
            g.fill(px - 1, scrubY - 3, px + 1, scrubY + 5, withAlpha(COL_WHITE, alphaByte));

            // Crisp text command items with subtle hover highlight & active underline
            for (CmdItem item : items) {
                boolean hover = item.contains(mouseX, mouseY);
                if (hover) {
                    g.fill(item.x, item.y, item.x + item.w, item.y + item.h, withAlpha(0x28FFFFFF, alphaByte));
                }
                int color = (item.active || hover) ? COL_WHITE : COL_MUTED;
                int tw = font.width(item.label);
                g.drawString(font, item.label, item.x + (item.w - tw) / 2, item.y + 3, withAlpha(color, alphaByte), hover);
                if (item.active) {
                    g.fill(item.x + 2, item.y + item.h - 1, item.x + item.w - 2, item.y + item.h, withAlpha(COL_WHITE, alphaByte));
                }
            }
        }

        // ── Linear fill bar for Hold-to-Respawn ──
        if (holdRespawnProgress > 0.01) {
            int barW = (int) Math.round(width * holdRespawnProgress);
            g.fill(0, height - 2, barW, height, COL_NOTCH_FATAL);
        }

        // ── Save toast confirmation ──
        if (toastText != null && now < toastUntilNano) {
            int tw = font.width(toastText);
            g.drawString(font, toastText, width - 20 - tw, 12, COL_WHITE, true);
        }

        // Brief initial fade-in from black
        double elapsed = director.getElapsedSeconds();
        if (elapsed < FADE_IN_SECONDS) {
            double t = Mth.clamp(elapsed / FADE_IN_SECONDS, 0.0, 1.0);
            int a = (int) Math.round((1.0 - t * t * (3.0 - 2.0 * t)) * 255.0);
            if (a > 0) {
                g.fill(0, 0, width, height, (a << 24));
            }
        }
    }

    private void renderKillCard(GuiGraphics g, ReplaySession session) {
        // Subtle dark pulse vignette edges
        g.fill(0, 0, width, height, 0x24000000);

        List<String> chips = new ArrayList<>();
        if (session.getKillerDistanceMeters() >= 0.0) {
            chips.add(String.format("DIST %.1fm", session.getKillerDistanceMeters()));
        }
        if (session.getKillerHealthAtDeath() >= 0.0f) {
            chips.add(String.format("KILLER HP %.1f", session.getKillerHealthAtDeath() * 0.5f));
        }
        if (chips.isEmpty()) {
            return;
        }

        int totalW = 0;
        for (String c : chips) {
            totalW += font.width(c) + 18;
        }
        int cx = (width - totalW) / 2;
        int cy = height / 2 + 26;

        for (String c : chips) {
            int cw = font.width(c) + 12;
            g.fill(cx, cy, cx + cw, cy + 16, 0xCC000000);
            g.fill(cx, cy, cx + cw, cy + 1, COL_HAIRLINE);
            g.fill(cx, cy + 15, cx + cw, cy + 16, COL_HAIRLINE);
            g.drawString(font, c, cx + 6, cy + 4, COL_WHITE, true);
            cx += cw + 6;
        }
    }

    private static int withAlpha(int argb, int alpha) {
        int baseA = (argb >>> 24) & 0xFF;
        int outA = (baseA * alpha) / 255;
        return (outA << 24) | (argb & 0x00FFFFFF);
    }

    private void saveClip() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        File saved = ReplayStorage.saveCurrentReplay(
                mc.level,
                ClientEvents.getReplaySession(),
                ClientEvents.getBlockDiffTracker(),
                ClientEvents.getAudioManager()
        );
        toastText = saved != null ? "SAVED // " + saved.getName() : "SAVE FAILED";
        toastUntilNano = System.nanoTime() + 2_500_000_000L;
    }

    @Override
    public void mouseMoved(double mouseX, double mouseY) {
        markActive();
        super.mouseMoved(mouseX, mouseY);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        markActive();
        if (forceHidden) {
            forceHidden = false;
            return true;
        }
        if (button == 0) {
            if (mouseX >= scrubX - 4 && mouseX <= scrubX + scrubW + 4
                    && mouseY >= scrubY - 6 && mouseY <= scrubY + 8) {
                draggingScrub = true;
                ClientEvents.getReplaySession().setScrubbing(true);
                scrubAt(mouseX);
                return true;
            }
            for (CmdItem item : items) {
                if (item.contains(mouseX, mouseY)) {
                    item.action.run();
                    return true;
                }
            }
            // Drag anywhere on the viewport to orbit (Shift+drag to pan)
            if (hasShiftDown()) {
                draggingPan = true;
            } else {
                draggingOrbit = true;
            }
            ClientEvents.getDirector().enterFreeCameraIfNeeded();
            return true;
        }
        if (button == 2) {
            draggingPan = true;
            ClientEvents.getDirector().enterFreeCameraIfNeeded();
            return true;
        }
        if (button == 1) {
            draggingOrbit = true;
            ClientEvents.getDirector().enterFreeCameraIfNeeded();
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        markActive();
        if (draggingScrub && button == 0) {
            scrubAt(mouseX);
            return true;
        }
        if (draggingPan) {
            ClientEvents.getDirector().panFree(dragX, dragY);
            return true;
        }
        if (draggingOrbit) {
            ClientEvents.getDirector().orbitFree(dragX * 0.45, dragY * 0.35);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == 0 && draggingScrub) {
            draggingScrub = false;
            ClientEvents.getReplaySession().setScrubbing(false);
            return true;
        }
        if (draggingOrbit || draggingPan) {
            draggingOrbit = false;
            draggingPan = false;
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        markActive();
        ClientEvents.getDirector().zoomFree(delta);
        return true;
    }

    private void scrubAt(double mouseX) {
        double frac = (mouseX - scrubX) / (double) Math.max(1, scrubW);
        ClientEvents.getReplaySession().scrubToFraction(frac);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        markActive();
        ReplaySession session = ClientEvents.getReplaySession();
        CinematicDirector director = ClientEvents.getDirector();

        if (!theaterMode && (keyCode == GLFW.GLFW_KEY_SPACE || keyCode == GLFW.GLFW_KEY_R)) {
            holdingRespawnKey = true;
        }
        if (keyCode == GLFW.GLFW_KEY_SPACE) {
            session.togglePaused();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_R) {
            director.restart(session);
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_LEFT) {
            session.stepTicks(-10.0);
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_RIGHT) {
            session.stepTicks(10.0);
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_H) {
            forceHidden = !forceHidden;
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_C) {
            director.cycleCameraMode();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_B) {
            director.nextBystander(session);
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_V) {
            session.cycleSpeedMode();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            if (theaterMode) {
                doPrimaryExit();
            } else if (vanillaDeathScreen != null) {
                ClientEvents.endReplay(true);
            }
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean keyReleased(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_SPACE || keyCode == GLFW.GLFW_KEY_R) {
            holdingRespawnKey = false;
        }
        return super.keyReleased(keyCode, scanCode, modifiers);
    }

    private void doPrimaryExit() {
        if (theaterMode) {
            ClientEvents.endReplay(false);
            Minecraft.getInstance().setScreen(new ReplayBrowserScreen(null));
        } else {
            ClientEvents.requestRespawn();
        }
    }
}
