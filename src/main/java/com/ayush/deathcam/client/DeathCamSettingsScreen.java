package com.ayush.deathcam.client;

import com.ayush.deathcam.config.DeathCamConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Clean broadcast-style in-game configuration screen for DeathCam.
 * Accessible from Mods -> DeathCam -> Config or from the Replay Library.
 */
public final class DeathCamSettingsScreen extends Screen {
    private static final int COL_BLACK    = 0xFF000000;
    private static final int COL_HAIRLINE = 0x55FFFFFF;
    private static final int COL_WHITE    = 0xFFFFFFFF;
    private static final int COL_MUTED    = 0xFFAAAAAA;
    private static final int COL_ON       = 0xFF66BB6A;
    private static final int ROW_H        = 24;

    private record HitBox(int x, int y, int w, int h, Runnable action) {
        boolean contains(double mx, double my) {
            return mx >= x && mx <= x + w && my >= y && my <= y + h;
        }
    }

    private final @Nullable Screen parent;
    private final List<HitBox> hitBoxes = new ArrayList<>();

    public DeathCamSettingsScreen(@Nullable Screen parent) {
        super(Component.literal("DeathCam Settings"));
        this.parent = parent;
    }

    @Override
    public boolean isPauseScreen() {
        return true;
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        hitBoxes.clear();
        g.fill(0, 0, width, height, 0xEE0A0A0C);
        g.fill(0, 0, width, 40, COL_BLACK);
        g.fill(0, 40, width, 41, COL_HAIRLINE);

        g.drawString(font, "DEATHCAM // SETTINGS", 24, 15, COL_WHITE, true);

        int backW = font.width("DONE") + 16;
        int backX = width - 24 - backW;
        boolean backHover = mouseX >= backX && mouseX <= backX + backW && mouseY >= 11 && mouseY <= 29;
        g.drawString(font, "DONE", backX + 8, 16, backHover ? COL_WHITE : COL_MUTED, backHover);
        hitBoxes.add(new HitBox(backX, 11, backW, 18, this::onClose));

        int left = Math.max(24, width / 2 - 190);
        int right = Math.min(width - 24, width / 2 + 190);
        int y = 54;

        y = drawToggleRow(g, left, right, y, "MOD ENABLED", DeathCamConfig.ENABLED.get(), mouseX, mouseY,
                () -> DeathCamConfig.ENABLED.set(!DeathCamConfig.ENABLED.get()));

        y = drawIntRow(g, left, right, y, "ROLLING BUFFER (SEC)", DeathCamConfig.BUFFER_SECONDS.get(), 5, 30, 5, "s", mouseX, mouseY,
                v -> DeathCamConfig.BUFFER_SECONDS.set(v));

        y = drawIntRow(g, left, right, y, "RECORD RADIUS (BLOCKS)", DeathCamConfig.RECORD_RADIUS.get(), 8, 128, 8, "m", mouseX, mouseY,
                v -> DeathCamConfig.RECORD_RADIUS.set(v));

        y = drawDoubleRow(g, left, right, y, "SLOW-MO STRENGTH", DeathCamConfig.SLOW_MO_STRENGTH.get(), 0.25, 2.0, 0.25, "x", mouseX, mouseY,
                v -> DeathCamConfig.SLOW_MO_STRENGTH.set(v));

        y = drawToggleRow(g, left, right, y, "LETTERBOX BARS", DeathCamConfig.SHOW_LETTERBOX.get(), mouseX, mouseY,
                () -> DeathCamConfig.SHOW_LETTERBOX.set(!DeathCamConfig.SHOW_LETTERBOX.get()));

        y = drawToggleRow(g, left, right, y, "HIDE VANILLA HUD", DeathCamConfig.HIDE_HUD.get(), mouseX, mouseY,
                () -> DeathCamConfig.HIDE_HUD.set(!DeathCamConfig.HIDE_HUD.get()));

        y = drawToggleRow(g, left, right, y, "AUTO-SAVE .DCAM REPLAYS", DeathCamConfig.AUTO_SAVE_REPLAYS.get(), mouseX, mouseY,
                () -> DeathCamConfig.AUTO_SAVE_REPLAYS.set(!DeathCamConfig.AUTO_SAVE_REPLAYS.get()));

        y = drawIntRow(g, left, right, y, "MAX SAVED REPLAYS", DeathCamConfig.MAX_SAVED_REPLAYS.get(), 5, 100, 5, "", mouseX, mouseY,
                v -> DeathCamConfig.MAX_SAVED_REPLAYS.set(v));

        drawToggleRow(g, left, right, y, "DEBUG LOGGING", DeathCamConfig.DEBUG_LOGGING.get(), mouseX, mouseY,
                () -> DeathCamConfig.DEBUG_LOGGING.set(!DeathCamConfig.DEBUG_LOGGING.get()));
    }

    private int drawToggleRow(
            GuiGraphics g, int left, int right, int y, String label,
            boolean value, int mx, int my, Runnable toggle
    ) {
        g.fill(left, y + ROW_H - 1, right, y + ROW_H, 0x22FFFFFF);
        g.drawString(font, label, left + 4, y + 7, COL_WHITE, false);

        String valText = value ? "ON" : "OFF";
        int vw = font.width(valText) + 12;
        int vx = right - vw;
        boolean hover = mx >= vx && mx <= right && my >= y + 2 && my <= y + ROW_H - 2;
        g.drawString(font, valText, vx + 6, y + 7, value ? COL_ON : (hover ? COL_WHITE : COL_MUTED), hover);
        hitBoxes.add(new HitBox(vx, y + 2, vw, ROW_H - 4, () -> {
            toggle.run();
            DeathCamConfig.SPEC.save();
        }));
        return y + ROW_H;
    }

    private int drawIntRow(
            GuiGraphics g, int left, int right, int y, String label,
            int value, int min, int max, int step, String suffix,
            int mx, int my, java.util.function.IntConsumer setter
    ) {
        g.fill(left, y + ROW_H - 1, right, y + ROW_H, 0x22FFFFFF);
        g.drawString(font, label, left + 4, y + 7, COL_WHITE, false);

        String valText = value + suffix;
        int plusX = right - 18;
        int valX = plusX - 42;
        int minusX = valX - 18;

        boolean mHover = mx >= minusX && mx <= minusX + 16 && my >= y + 2 && my <= y + ROW_H - 2;
        boolean pHover = mx >= plusX && mx <= plusX + 16 && my >= y + 2 && my <= y + ROW_H - 2;

        g.drawString(font, "-", minusX + 5, y + 7, mHover ? COL_WHITE : COL_MUTED, mHover);
        g.drawString(font, valText, valX + (42 - font.width(valText)) / 2, y + 7, COL_WHITE, false);
        g.drawString(font, "+", plusX + 5, y + 7, pHover ? COL_WHITE : COL_MUTED, pHover);

        hitBoxes.add(new HitBox(minusX, y + 2, 16, ROW_H - 4, () -> {
            setter.accept(Math.max(min, value - step));
            DeathCamConfig.SPEC.save();
        }));
        hitBoxes.add(new HitBox(plusX, y + 2, 16, ROW_H - 4, () -> {
            setter.accept(Math.min(max, value + step));
            DeathCamConfig.SPEC.save();
        }));
        return y + ROW_H;
    }

    private int drawDoubleRow(
            GuiGraphics g, int left, int right, int y, String label,
            double value, double min, double max, double step, String suffix,
            int mx, int my, java.util.function.DoubleConsumer setter
    ) {
        g.fill(left, y + ROW_H - 1, right, y + ROW_H, 0x22FFFFFF);
        g.drawString(font, label, left + 4, y + 7, COL_WHITE, false);

        String valText = String.format("%.2f%s", value, suffix);
        int plusX = right - 18;
        int valX = plusX - 48;
        int minusX = valX - 18;

        boolean mHover = mx >= minusX && mx <= minusX + 16 && my >= y + 2 && my <= y + ROW_H - 2;
        boolean pHover = mx >= plusX && mx <= plusX + 16 && my >= y + 2 && my <= y + ROW_H - 2;

        g.drawString(font, "-", minusX + 5, y + 7, mHover ? COL_WHITE : COL_MUTED, mHover);
        g.drawString(font, valText, valX + (48 - font.width(valText)) / 2, y + 7, COL_WHITE, false);
        g.drawString(font, "+", plusX + 5, y + 7, pHover ? COL_WHITE : COL_MUTED, pHover);

        hitBoxes.add(new HitBox(minusX, y + 2, 16, ROW_H - 4, () -> {
            setter.accept(Math.max(min, Math.round((value - step) * 100.0) / 100.0));
            DeathCamConfig.SPEC.save();
        }));
        hitBoxes.add(new HitBox(plusX, y + 2, 16, ROW_H - 4, () -> {
            setter.accept(Math.min(max, Math.round((value + step) * 100.0) / 100.0));
            DeathCamConfig.SPEC.save();
        }));
        return y + ROW_H;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0) {
            for (HitBox box : hitBoxes) {
                if (box.contains(mouseX, mouseY)) {
                    box.action.run();
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            onClose();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void onClose() {
        DeathCamConfig.SPEC.save();
        Minecraft.getInstance().setScreen(parent);
    }
}
