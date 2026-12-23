package com.ayush.deathcam.client;

import com.ayush.deathcam.director.CinematicDirector;
import com.ayush.deathcam.playback.ReplaySession;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * Clean, modern floating movie-player UI for DeathCam.
 * Uses soft edge gradients instead of heavy black slabs, borderless translucent pills,
 * segmented speed/camera controls, and a responsive scrub bar with timestamps.
 */
public final class DeathCamScreen extends Screen {
    private static final double FADE_IN_SECONDS = 0.30;

    // Color palette — dark translucent cinema glass
    private static final int COL_TEXT_PRIMARY   = 0xF5FFFFFF;
    private static final int COL_TEXT_SECONDARY = 0xAAFFFFFF;
    private static final int COL_TEXT_MUTED     = 0x77FFFFFF;
    private static final int COL_PILL_BG        = 0x33FFFFFF;
    private static final int COL_PILL_HOVER     = 0x55FFFFFF;
    private static final int COL_PILL_ACTIVE    = 0xEEFFFFFF;
    private static final int COL_ACCENT_TEXT    = 0xFF141820;
    private static final int COL_RESPAWN_BG     = 0xCC34A853;
    private static final int COL_RESPAWN_HOVER  = 0xEE3FC060;
    private static final int COL_SCRUB_TRACK    = 0x44FFFFFF;
    private static final int COL_SCRUB_FILL     = 0xF0FFFFFF;
    private static final int COL_SCRUB_HANDLE   = 0xFFFFFFFF;
    private static final int COL_SEG_BG         = 0x26000000;
    private static final int COL_DIVIDER        = 0x33FFFFFF;

    private record UiButton(
            int x, int y, int w, int h,
            String label,
            String hint,
            Runnable action,
            Style style,
            boolean active
    ) {
        enum Style { GHOST, PRIMARY, SEGMENT, RESPAWN, ICON }

        boolean contains(double mx, double my) {
            return mx >= x && mx <= x + w && my >= y && my <= y + h;
        }
    }

    private final Screen vanillaDeathScreen;
    private final List<UiButton> buttons = new ArrayList<>();
    private int scrubX, scrubY, scrubW;
    private boolean draggingScrub = false;
    private boolean uiHidden = false;

    public DeathCamScreen(Screen vanillaDeathScreen) {
        super(Component.literal("DeathCam"));
        this.vanillaDeathScreen = vanillaDeathScreen;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }

    private void buildLayout(int w, int h) {
        buttons.clear();
        CinematicDirector director = ClientEvents.getDirector();
        ReplaySession session = ClientEvents.getReplaySession();
        Font f = this.font;

        int padX = Math.max(16, Math.min(36, w / 28));

        // ── Top-right floating actions: Hide UI | Respawn | Title ──
        int topY = 12;
        int topH = 20;
        int rx = w - padX;

        int titleW = f.width("Title") + 16;
        rx -= titleW;
        buttons.add(new UiButton(rx, topY, titleW, topH, "Title", "Return to main menu",
                this::returnToTitle, UiButton.Style.GHOST, false));

        rx -= 6;
        int respawnW = f.width("Respawn") + 22;
        rx -= respawnW;
        buttons.add(new UiButton(rx, topY, respawnW, topH, "Respawn", "Respawn now",
                this::doRespawn, UiButton.Style.RESPAWN, false));

        rx -= 6;
        int hideW = f.width("Hide UI") + 16;
        rx -= hideW;
        buttons.add(new UiButton(rx, topY, hideW, topH, "Hide UI", "H — click anywhere to show",
                () -> uiHidden = true, UiButton.Style.GHOST, false));

        // ── Bottom transport area ──
        int bottomPad = 14;
        int rowH = 22;
        int rowY = h - bottomPad - rowH;

        // Scrub bar sits cleanly above the control row with time labels on each end
        int timeLabelW = f.width("00.0s") + 8;
        scrubX = padX + timeLabelW;
        scrubW = Math.max(80, w - 2 * (padX + timeLabelW));
        scrubY = rowY - 16;

        // Centered floating transport row:
        // [ ⏮ ] [  ❚❚  ]   |   Auto  0.25x  0.5x  1x   |   Auto  Player  Killer  Witness
        int restartW = 24;
        int playW = 34;
        String[] speedLabels = {"Auto", "0.25x", "0.5x", "1x"};
        Double[] speedValues = {null, 0.25, 0.50, 1.00};
        String[] camLabels = {"Auto", "Player", "Killer", "Witness"};
        CinematicDirector.CameraMode[] camValues = {
                CinematicDirector.CameraMode.AUTO,
                CinematicDirector.CameraMode.ORBIT_PLAYER,
                CinematicDirector.CameraMode.ORBIT_KILLER,
                CinematicDirector.CameraMode.BYSTANDER
        };

        int speedGroupW = 0;
        for (String s : speedLabels) speedGroupW += f.width(s) + 12;
        int camGroupW = 0;
        for (String c : camLabels) camGroupW += f.width(c) + 12;

        int divGap = 16;
        int compactThreshold = restartW + 6 + playW + divGap + speedGroupW + divGap + camGroupW + 2 * padX;
        boolean compact = w < compactThreshold;

        int totalW;
        if (compact) {
            totalW = restartW + 6 + playW + 10 + 58 + 10 + 78;
        } else {
            totalW = restartW + 6 + playW + divGap + speedGroupW + divGap + camGroupW;
        }

        int cx = (w - totalW) / 2;

        // Playback icons
        buttons.add(new UiButton(cx, rowY, restartW, rowH, "⏮", "R — Restart loop",
                () -> director.restart(session), UiButton.Style.ICON, false));
        cx += restartW + 6;

        String playGlyph = session.isPaused() ? "▶" : "❚❚";
        buttons.add(new UiButton(cx, rowY, playW, rowH, playGlyph, "SPACE — Play / Pause",
                session::togglePaused, UiButton.Style.PRIMARY, !session.isPaused()));
        cx += playW;

        if (compact) {
            cx += 10;
            String sp = session.getManualSpeedOverride() == null ? "Auto" : String.format("%.2fx", session.getManualSpeedOverride());
            buttons.add(new UiButton(cx, rowY, 58, rowH, sp, "S — Cycle speed",
                    session::cycleSpeedMode, UiButton.Style.GHOST, false));
            cx += 58 + 10;
            buttons.add(new UiButton(cx, rowY, 78, rowH, director.getCameraMode().getLabel(), "C / B — Camera",
                    () -> director.nextBystander(session), UiButton.Style.GHOST, false));
        } else {
            // Speed segmented control
            cx += divGap;
            Double curSpeed = session.getManualSpeedOverride();
            for (int i = 0; i < speedLabels.length; i++) {
                final Double target = speedValues[i];
                boolean isActive = (target == null && curSpeed == null)
                        || (target != null && curSpeed != null && Math.abs(target - curSpeed) < 0.02);
                int sw = f.width(speedLabels[i]) + 12;
                buttons.add(new UiButton(cx, rowY, sw, rowH, speedLabels[i],
                        "Speed: " + speedLabels[i],
                        () -> setSpeed(session, target),
                        UiButton.Style.SEGMENT, isActive));
                cx += sw;
            }

            // Camera segmented control
            cx += divGap;
            CinematicDirector.CameraMode curCam = director.getCameraMode();
            for (int i = 0; i < camLabels.length; i++) {
                final CinematicDirector.CameraMode mode = camValues[i];
                boolean isActive = curCam == mode;
                int cw = f.width(camLabels[i]) + 12;
                String hint = mode == CinematicDirector.CameraMode.BYSTANDER
                        ? "B — Cycle nearby witness"
                        : "Camera: " + camLabels[i];
                buttons.add(new UiButton(cx, rowY, cw, rowH, camLabels[i], hint,
                        () -> {
                            if (mode == CinematicDirector.CameraMode.BYSTANDER) {
                                director.nextBystander(session);
                            } else {
                                setCameraMode(director, mode);
                            }
                        },
                        UiButton.Style.SEGMENT, isActive));
                cx += cw;
            }
        }
    }

    private void setSpeed(ReplaySession session, Double target) {
        if (target == null) {
            while (session.getManualSpeedOverride() != null) {
                session.cycleSpeedMode();
            }
        } else {
            for (int i = 0; i < 4; i++) {
                Double cur = session.getManualSpeedOverride();
                if (cur != null && Math.abs(cur - target) < 0.02) {
                    return;
                }
                session.cycleSpeedMode();
            }
        }
    }

    private void setCameraMode(CinematicDirector director, CinematicDirector.CameraMode target) {
        for (int i = 0; i < 4; i++) {
            if (director.getCameraMode() == target) {
                return;
            }
            director.cycleCameraMode();
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        if (!ClientEvents.isReplayActive()) {
            Minecraft mc = Minecraft.getInstance();
            mc.setScreen(null);
            mc.mouseHandler.grabMouse();
            return;
        }
        if (uiHidden) {
            return;
        }

        CinematicDirector director = ClientEvents.getDirector();
        ReplaySession session = ClientEvents.getReplaySession();
        buildLayout(width, height);

        int padX = Math.max(16, Math.min(36, width / 28));

        // ── Soft cinematic edge gradients (no harsh solid black bars!) ──
        graphics.fillGradient(0, 0, width, 56, 0x8A000000, 0x00000000);
        graphics.fillGradient(0, height - 88, width, height, 0x00000000, 0xBD000000);

        // ── Top-left clean status title ──
        String title = formatHeader(director);
        String subtitle = director.getShotName();
        if (session.isPaused()) {
            subtitle += "  •  Paused";
        } else {
            subtitle += String.format("  •  %.2fx", session.getCurrentSpeed());
        }
        graphics.drawString(font, title, padX, 12, COL_TEXT_PRIMARY, true);
        graphics.drawString(font, subtitle, padX, 24, COL_TEXT_SECONDARY, false);

        // ── Segmented group backdrops ──
        // Draw a subtle soft pill behind contiguous SEGMENT buttons for crisp grouping
        int segStart = -1;
        for (int i = 0; i <= buttons.size(); i++) {
            boolean isSeg = i < buttons.size() && buttons.get(i).style == UiButton.Style.SEGMENT;
            boolean breakGroup = isSeg && segStart >= 0 && buttons.get(i).x > buttons.get(i - 1).x + buttons.get(i - 1).w + 2;
            if ((!isSeg || breakGroup) && segStart >= 0) {
                UiButton first = buttons.get(segStart);
                UiButton last = buttons.get(i - 1);
                fillRounded(graphics, first.x - 2, first.y - 2, (last.x + last.w) - first.x + 4, first.h + 4, COL_SEG_BG);
                segStart = -1;
            }
            if (isSeg && segStart < 0) {
                segStart = i;
            }
        }

        // ── Render buttons + track hovered hint ──
        String hoveredHint = null;
        for (UiButton btn : buttons) {
            boolean hover = btn.contains(mouseX, mouseY);
            if (hover) {
                hoveredHint = btn.hint;
            }

            int bg;
            int fg;
            switch (btn.style) {
                case RESPAWN -> {
                    bg = hover ? COL_RESPAWN_HOVER : COL_RESPAWN_BG;
                    fg = COL_TEXT_PRIMARY;
                }
                case PRIMARY -> {
                    bg = hover ? 0xFFFFFFFF : 0xDDFFFFFF;
                    fg = COL_ACCENT_TEXT;
                }
                case SEGMENT -> {
                    if (btn.active) {
                        bg = COL_PILL_ACTIVE;
                        fg = COL_ACCENT_TEXT;
                    } else {
                        bg = hover ? COL_PILL_BG : 0x00000000;
                        fg = hover ? COL_TEXT_PRIMARY : COL_TEXT_SECONDARY;
                    }
                }
                case ICON -> {
                    bg = hover ? COL_PILL_HOVER : COL_PILL_BG;
                    fg = COL_TEXT_PRIMARY;
                }
                default -> { // GHOST
                    bg = hover ? COL_PILL_HOVER : COL_PILL_BG;
                    fg = COL_TEXT_PRIMARY;
                }
            }

            if (bg != 0) {
                fillRounded(graphics, btn.x, btn.y, btn.w, btn.h, bg);
            }

            int tw = font.width(btn.label);
            int tx = btn.x + (btn.w - tw) / 2;
            int ty = btn.y + (btn.h - font.lineHeight) / 2 + 1;
            graphics.drawString(font, btn.label, tx, ty, fg, false);
        }

        // ── Modern timeline scrub bar with left/right timestamps ──
        double spanSec = Math.max(0.1, (session.getEndTick() - session.getStartTick()) / 20.0);
        double curSec = Math.max(0.0, (session.getReplayTick() - session.getStartTick()) / 20.0);
        double frac = session.getProgressFraction();

        String leftTime = String.format("%.1fs", curSec);
        String rightTime = String.format("%.1fs", spanSec);
        int textY = scrubY + 1;
        graphics.drawString(font, leftTime, padX, textY, COL_TEXT_SECONDARY, false);
        graphics.drawString(font, rightTime, width - padX - font.width(rightTime), textY, COL_TEXT_MUTED, false);

        boolean scrubHover = draggingScrub || (mouseX >= scrubX - 6 && mouseX <= scrubX + scrubW + 6
                && mouseY >= scrubY - 6 && mouseY <= scrubY + 14);
        int trackH = scrubHover ? 4 : 2;
        int trackY = scrubY + 4 - trackH / 2;
        graphics.fill(scrubX, trackY, scrubX + scrubW, trackY + trackH, COL_SCRUB_TRACK);
        int fillW = (int) Math.round(scrubW * frac);
        if (fillW > 0) {
            graphics.fill(scrubX, trackY, scrubX + fillW, trackY + trackH, COL_SCRUB_FILL);
        }
        int knobX = scrubX + fillW;
        int knobR = scrubHover ? 4 : 3;
        fillRounded(graphics, knobX - knobR, scrubY + 4 - knobR, knobR * 2, knobR * 2, COL_SCRUB_HANDLE);

        // ── Subtle bottom shortcut hint on hover ──
        if (hoveredHint != null && !hoveredHint.isEmpty()) {
            int hw = font.width(hoveredHint);
            graphics.drawString(font, hoveredHint, (width - hw) / 2, height - 10, COL_TEXT_MUTED, false);
        }

        // ── Brief initial fade-in only ──
        double elapsed = director.getElapsedSeconds();
        if (elapsed < FADE_IN_SECONDS) {
            double t = Mth.clamp(elapsed / FADE_IN_SECONDS, 0.0, 1.0);
            int alpha = (int) Math.round((1.0 - t * t * (3.0 - 2.0 * t)) * 255.0);
            if (alpha > 0) {
                graphics.fill(0, 0, width, height, (alpha << 24));
            }
        }
    }

    /**
     * Draws a crisp pseudo-rounded pill (1px corner cut) using pure vanilla fills.
     */
    private static void fillRounded(GuiGraphics g, int x, int y, int w, int h, int color) {
        if (w <= 2 || h <= 2) {
            g.fill(x, y, x + w, y + h, color);
            return;
        }
        g.fill(x + 1, y, x + w - 1, y + h, color);
        g.fill(x, y + 1, x + 1, y + h - 1, color);
        g.fill(x + w - 1, y + 1, x + w, y + h - 1, color);
    }

    private static String formatHeader(CinematicDirector director) {
        if (director.getContext() == null) {
            return "Replay";
        }
        String msg = director.getContext().damageMsgId();
        return switch (director.getContext().killerType()) {
            case PROJECTILE -> "Eliminated by Projectile";
            case CREEPER -> "Blown up by Creeper";
            case CHASER -> "Killed in Combat";
            case PLAYER -> "Defeated by Player";
            case EXPLOSION_OTHER -> "Caught in Explosion";
            case ENVIRONMENT -> msg != null && !msg.isEmpty() ? capitalize(msg) : "Environmental Death";
            default -> "You Died";
        };
    }

    private static String capitalize(String s) {
        if (s.isEmpty()) return s;
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (uiHidden) {
            uiHidden = false;
            return true;
        }
        if (button == 0) {
            if (mouseX >= scrubX - 6 && mouseX <= scrubX + scrubW + 6
                    && mouseY >= scrubY - 6 && mouseY <= scrubY + 14) {
                draggingScrub = true;
                scrubAt(mouseX);
                return true;
            }
            for (UiButton btn : buttons) {
                if (btn.contains(mouseX, mouseY)) {
                    btn.action.run();
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (draggingScrub && button == 0) {
            scrubAt(mouseX);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == 0 && draggingScrub) {
            draggingScrub = false;
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    private void scrubAt(double mouseX) {
        double frac = (mouseX - scrubX) / (double) Math.max(1, scrubW);
        ClientEvents.getReplaySession().scrubToFraction(frac);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        ReplaySession session = ClientEvents.getReplaySession();
        CinematicDirector director = ClientEvents.getDirector();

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
            uiHidden = !uiHidden;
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
        if (keyCode == GLFW.GLFW_KEY_S) {
            session.cycleSpeedMode();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_ESCAPE && vanillaDeathScreen != null) {
            ClientEvents.endReplay(true);
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private void doRespawn() {
        ClientEvents.requestRespawn();
    }

    private void returnToTitle() {
        Minecraft mc = Minecraft.getInstance();
        ClientEvents.endReplay(false);
        if (mc.level != null) {
            mc.level.disconnect();
        }
        mc.clearLevel(new net.minecraft.client.gui.screens.GenericDirtMessageScreen(Component.translatable("menu.savingLevel")));
        mc.setScreen(new net.minecraft.client.gui.screens.TitleScreen());
    }
}
