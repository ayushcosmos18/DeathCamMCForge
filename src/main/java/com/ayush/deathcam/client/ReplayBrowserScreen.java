package com.ayush.deathcam.client;

import com.ayush.deathcam.storage.ReplayStorage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Minimalist broadcast-style browser for saved .dcam replays.
 * Accessible from TitleScreen and PauseScreen.
 */
public final class ReplayBrowserScreen extends Screen {
    private static final int COL_BLACK    = 0xFF000000;
    private static final int COL_HAIRLINE = 0x55FFFFFF;
    private static final int COL_WHITE    = 0xFFFFFFFF;
    private static final int COL_MUTED    = 0xFFAAAAAA;
    private static final int COL_DANGER   = 0xFFE53935;
    private static final int ROW_HEIGHT   = 32;

    private record RowAction(int x, int y, int w, int h, Runnable action, String label, int color) {
        boolean contains(double mx, double my) {
            return mx >= x && mx <= x + w && my >= y && my <= y + h;
        }
    }

    private final @Nullable Screen parent;
    private List<ReplayStorage.ReplayMeta> replays = new ArrayList<>();
    private final List<RowAction> actions = new ArrayList<>();
    private String statusMessage = null;
    private int scrollOffset = 0;

    public ReplayBrowserScreen(@Nullable Screen parent) {
        super(Component.literal("DeathCam Replays"));
        this.parent = parent;
        reload();
    }

    private void reload() {
        this.replays = ReplayStorage.listSavedReplays();
        this.scrollOffset = 0;
    }

    @Override
    public boolean isPauseScreen() {
        return true;
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        actions.clear();

        // Dark flat background
        g.fill(0, 0, width, height, 0xEE0A0A0C);
        g.fill(0, 0, width, 40, COL_BLACK);
        g.fill(0, 40, width, 41, COL_HAIRLINE);

        g.drawString(font, "DEATHCAM // REPLAY LIBRARY", 24, 15, COL_WHITE, true);

        // Back & Settings buttons top-right
        int backW = font.width("BACK") + 16;
        int backX = width - 24 - backW;
        boolean backHover = mouseX >= backX && mouseX <= backX + backW && mouseY >= 11 && mouseY <= 29;
        g.drawString(font, "BACK", backX + 8, 16, backHover ? COL_WHITE : COL_MUTED, backHover);
        actions.add(new RowAction(backX, 11, backW, 18, this::onClose, "BACK", COL_WHITE));

        int cfgW = font.width("SETTINGS") + 16;
        int cfgX = backX - cfgW - 8;
        boolean cfgHover = mouseX >= cfgX && mouseX <= cfgX + cfgW && mouseY >= 11 && mouseY <= 29;
        g.drawString(font, "SETTINGS", cfgX + 8, 16, cfgHover ? COL_WHITE : COL_MUTED, cfgHover);
        actions.add(new RowAction(cfgX, 11, cfgW, 18,
                () -> Minecraft.getInstance().setScreen(new DeathCamSettingsScreen(this)), "SETTINGS", COL_WHITE));

        if (statusMessage != null) {
            int sw = font.width(statusMessage);
            g.drawString(font, statusMessage, (width - sw) / 2, height - 22, COL_MUTED, false);
        }

        if (replays.isEmpty()) {
            String empty = "NO SAVED REPLAYS";
            String hint = "Click SAVE CLIP during any death replay or enable autoSaveReplays in config.";
            g.drawString(font, empty, (width - font.width(empty)) / 2, height / 2 - 12, COL_WHITE, true);
            g.drawString(font, hint, (width - font.width(hint)) / 2, height / 2 + 4, COL_MUTED, false);
            return;
        }

        int listTop = 52;
        int listBottom = height - 32;
        int maxVisible = Math.max(1, (listBottom - listTop) / ROW_HEIGHT);

        for (int i = 0; i < maxVisible && (i + scrollOffset) < replays.size(); i++) {
            ReplayStorage.ReplayMeta meta = replays.get(i + scrollOffset);
            int y = listTop + i * ROW_HEIGHT;

            boolean rowHover = mouseX >= 24 && mouseX <= width - 24 && mouseY >= y && mouseY < y + ROW_HEIGHT;
            if (rowHover) {
                g.fill(24, y, width - 24, y + ROW_HEIGHT - 1, 0x18FFFFFF);
            }
            g.fill(24, y + ROW_HEIGHT - 1, width - 24, y + ROW_HEIGHT, COL_HAIRLINE);

            String title = meta.killerType().name() + "  //  " + meta.timestamp();
            double sec = meta.durationTicks() / 20.0;
            String sub = (meta.deathMessage().isEmpty() ? meta.dimensionId() : meta.deathMessage())
                    + String.format("  •  %.1fs  •  %d KB", sec, meta.file().length() / 1024);
            g.drawString(font, title, 32, y + 6, COL_WHITE, false);
            g.drawString(font, sub, 32, y + 18, COL_MUTED, false);

            // DELETE button
            int delW = font.width("DELETE") + 10;
            int delX = width - 32 - delW;
            boolean delHover = mouseX >= delX && mouseX <= delX + delW && mouseY >= y + 7 && mouseY <= y + 23;
            g.drawString(font, "DELETE", delX + 5, y + 11, delHover ? COL_DANGER : COL_MUTED, delHover);
            actions.add(new RowAction(delX, y + 7, delW, 16, () -> {
                meta.file().delete();
                statusMessage = "Deleted " + meta.file().getName();
                reload();
            }, "DELETE", COL_DANGER));

            // WATCH button (only when in-world; informs user otherwise)
            int watchW = font.width("WATCH") + 12;
            int watchX = delX - watchW - 10;
            boolean watchHover = mouseX >= watchX && mouseX <= watchX + watchW && mouseY >= y + 7 && mouseY <= y + 23;
            g.drawString(font, "WATCH", watchX + 6, y + 11, watchHover ? COL_WHITE : COL_MUTED, watchHover);
            if (watchHover) {
                g.fill(watchX + 6, y + 21, watchX + watchW - 6, y + 22, COL_WHITE);
            }
            actions.add(new RowAction(watchX, y + 7, watchW, 16, () -> watchReplay(meta), "WATCH", COL_WHITE));
        }
    }

    private void watchReplay(ReplayStorage.ReplayMeta meta) {
        Minecraft mc = Minecraft.getInstance();
        ReplayStorage.LoadedReplay loaded = ReplayStorage.loadReplay(meta.file());
        if (loaded == null) {
            statusMessage = "Failed to load " + meta.file().getName();
            return;
        }
        if (mc.level == null) {
            statusMessage = "Load a world first to play back this replay.";
            return;
        }
        ClientEvents.startTheaterReplay(loaded);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0) {
            for (RowAction a : actions) {
                if (a.contains(mouseX, mouseY)) {
                    a.action.run();
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (!replays.isEmpty()) {
            scrollOffset = Math.max(0, Math.min(Math.max(0, replays.size() - 1), scrollOffset - (int) Math.signum(delta)));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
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
        Minecraft.getInstance().setScreen(parent);
    }
}
