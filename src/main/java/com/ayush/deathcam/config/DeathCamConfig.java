package com.ayush.deathcam.config;

import net.minecraftforge.common.ForgeConfigSpec;

/**
 * Client-side configuration for DeathCam.
 * Defaults only at this stage; wired up during implementation milestones.
 */
public final class DeathCamConfig {
    public static final ForgeConfigSpec.Builder BUILDER = new ForgeConfigSpec.Builder();

    public static final ForgeConfigSpec.BooleanValue ENABLED = BUILDER
            .comment("Master switch for DeathCam.")
            .define("enabled", true);

    public static final ForgeConfigSpec.IntValue BUFFER_SECONDS = BUILDER
            .comment("Rolling recording window length in seconds (5 to 30).")
            .defineInRange("bufferSeconds", 15, 5, 30);

    public static final ForgeConfigSpec.IntValue RECORD_RADIUS = BUILDER
            .comment("Radius in blocks around the player to record entities.")
            .defineInRange("recordRadius", 48, 8, 128);

    public static final ForgeConfigSpec.IntValue MAX_CINEMATIC_SECONDS = BUILDER
            .comment("Hard real-time cap for any cinematic replay in seconds.")
            .defineInRange("maxCinematicSeconds", 10, 3, 30);

    public static final ForgeConfigSpec.DoubleValue SLOW_MO_STRENGTH = BUILDER
            .comment("Scales all slow-motion multipliers (0.5 = milder, 1.5 = heavier).")
            .defineInRange("slowMoStrength", 1.0, 0.25, 2.0);

    public static final ForgeConfigSpec.BooleanValue SHOW_LETTERBOX = BUILDER
            .comment("Show cinematic letterbox bars during replay.")
            .define("showLetterbox", true);

    public static final ForgeConfigSpec.BooleanValue HIDE_HUD = BUILDER
            .comment("Hide the HUD during replay.")
            .define("hideHud", true);

    public static final ForgeConfigSpec.BooleanValue ALLOW_SKIP = BUILDER
            .comment("Allow skipping the replay with the skip key or Esc.")
            .define("allowSkip", true);

    public static final ForgeConfigSpec.IntValue MEMORY_CAP_MB = BUILDER
            .comment("Maximum memory budget for the rolling recording buffer in MB.")
            .defineInRange("memoryCapMB", 20, 4, 128);

    public static final ForgeConfigSpec.BooleanValue DEBUG_LOGGING = BUILDER
            .comment("Enable verbose debug logging for DeathCam.")
            .define("debugLogging", false);

    public static final ForgeConfigSpec.BooleanValue AUTO_SAVE_REPLAYS = BUILDER
            .comment("Automatically save every death replay as a .dcam file.")
            .define("autoSaveReplays", false);

    public static final ForgeConfigSpec.IntValue MAX_SAVED_REPLAYS = BUILDER
            .comment("Maximum number of auto-saved .dcam replay files to keep.")
            .defineInRange("maxSavedReplays", 20, 1, 200);

    public static final ForgeConfigSpec SPEC = BUILDER.build();

    private DeathCamConfig() {
    }
}
