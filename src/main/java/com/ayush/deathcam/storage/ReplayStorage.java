package com.ayush.deathcam.storage;

import com.ayush.deathcam.DeathCamMod;
import com.ayush.deathcam.analysis.DeathContext;
import com.ayush.deathcam.analysis.KillerType;
import com.ayush.deathcam.config.DeathCamConfig;
import com.ayush.deathcam.playback.ReplayAudioManager;
import com.ayush.deathcam.playback.ReplaySession;
import com.ayush.deathcam.record.BlockDiffTracker;
import com.ayush.deathcam.record.EntityFrame;
import com.ayush.deathcam.record.EquipmentSnapshot;
import com.ayush.deathcam.record.TickSnapshot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * GZIP-compressed NBT (.dcam) persistence for DeathCam replays.
 * Stores metadata, a palette-encoded mini-stage block snapshot, block diffs,
 * explosions, recorded sounds, and entity tick snapshots.
 */
public final class ReplayStorage {
    private static final int FORMAT_VERSION = 1;
    private static final int STAGE_RADIUS_XZ = 24;
    private static final int STAGE_RADIUS_Y = 16;
    private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");

    public record ReplayMeta(
            File file,
            String timestamp,
            String worldName,
            String dimensionId,
            String deathMessage,
            KillerType killerType,
            long durationTicks,
            BlockPos originPos
    ) {
    }

    public record LoadedReplay(
            ReplayMeta meta,
            DeathContext context,
            List<TickSnapshot> ticks,
            List<BlockDiffTracker.ExplosionEvent> explosions,
            List<ReplayAudioManager.SoundFrame> sounds,
            int playerEntityId,
            List<BlockState> stagePalette,
            int[] stageBlocks,
            int radiusXZ,
            int radiusY
    ) {
    }

    private ReplayStorage() {
    }

    public static Path getReplayDir() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("deathcam").resolve("replays");
    }

    @Nullable
    public static File saveCurrentReplay(
            ClientLevel level,
            ReplaySession session,
            BlockDiffTracker diffTracker,
            ReplayAudioManager audioManager
    ) {
        try {
            Path dir = getReplayDir();
            Files.createDirectories(dir);

            DeathContext ctx = session.getContext();
            if (ctx == null) {
                return null;
            }

            String timestamp = LocalDateTime.now().format(FILE_TIME);
            String dimPath = level.dimension().location().getPath();
            String killerName = ctx.killerType().name().toLowerCase();
            String fileName = timestamp + "_" + killerName + "_" + dimPath + ".dcam";
            File outFile = dir.resolve(fileName).toFile();

            BlockPos origin = BlockPos.containing(ctx.deathPos());
            CompoundTag root = new CompoundTag();
            root.putInt("version", FORMAT_VERSION);

            // Meta
            CompoundTag meta = new CompoundTag();
            meta.putString("timestamp", timestamp);
            Minecraft mc = Minecraft.getInstance();
            String worldName = mc.getSingleplayerServer() != null
                    ? mc.getSingleplayerServer().getWorldData().getLevelName()
                    : (mc.getCurrentServer() != null ? mc.getCurrentServer().name : "World");
            meta.putString("worldName", worldName);
            meta.putString("dimensionId", level.dimension().location().toString());
            meta.putString("deathMessage", session.getDeathMessageText());
            meta.putString("killerType", ctx.killerType().name());
            meta.putString("damageMsgId", ctx.damageMsgId() != null ? ctx.damageMsgId() : "unknown");
            meta.putInt("killerId", ctx.killerEntityId());
            meta.putInt("directId", ctx.directEntityId());
            meta.putInt("playerEntityId", session.getLocalPlayerId());
            meta.putLong("deathTick", ctx.deathTick());
            meta.putLong("shotStartTick", ctx.shotStartTick());
            meta.putLong("durationTicks", Math.max(0L, Math.round(session.getEndTick() - session.getStartTick())));
            meta.putIntArray("originPos", new int[]{origin.getX(), origin.getY(), origin.getZ()});
            meta.putDouble("deathX", ctx.deathPos().x);
            meta.putDouble("deathY", ctx.deathPos().y);
            meta.putDouble("deathZ", ctx.deathPos().z);
            meta.putDouble("focusX", ctx.focusPos().x);
            meta.putDouble("focusY", ctx.focusPos().y);
            meta.putDouble("focusZ", ctx.focusPos().z);
            root.put("meta", meta);

            // Mini-stage palette snapshot (49 x 33 x 49 cube around deathPos)
            CompoundTag stage = writeStage(level, origin);
            root.put("stage", stage);

            // Explosions
            ListTag expList = new ListTag();
            for (BlockDiffTracker.ExplosionEvent ex : diffTracker.getFrozenExplosions()) {
                CompoundTag et = new CompoundTag();
                et.putLong("tick", ex.gameTick());
                et.putDouble("x", ex.x());
                et.putDouble("y", ex.y());
                et.putDouble("z", ex.z());
                et.putFloat("radius", ex.radius());
                expList.add(et);
            }
            root.put("explosions", expList);

            // Sounds
            ListTag soundList = new ListTag();
            for (ReplayAudioManager.SoundFrame sf : audioManager.getRecorded()) {
                CompoundTag st = new CompoundTag();
                st.putLong("tick", sf.gameTick());
                st.putString("id", sf.soundId().toString());
                st.putString("source", sf.source().name());
                st.putDouble("x", sf.x());
                st.putDouble("y", sf.y());
                st.putDouble("z", sf.z());
                st.putFloat("vol", sf.volume());
                st.putFloat("pitch", sf.pitch());
                soundList.add(st);
            }
            root.put("sounds", soundList);

            // TickSnapshots
            ListTag ticksList = new ListTag();
            for (TickSnapshot snap : session.getTimeline()) {
                CompoundTag tt = new CompoundTag();
                tt.putLong("tick", snap.gameTick());
                tt.putLong("dayTime", snap.dayTime());
                tt.putFloat("rain", snap.rainLevel());
                tt.putFloat("thunder", snap.thunderLevel());
                tt.putInt("sky", snap.skyDarken());

                ListTag framesList = new ListTag();
                for (EntityFrame ef : snap.frames()) {
                    CompoundTag ft = new CompoundTag();
                    ft.putInt("id", ef.id());
                    ft.putUUID("uuid", ef.uuid());
                    ResourceLocation typeId = BuiltInRegistries.ENTITY_TYPE.getKey(ef.type());
                    ft.putString("type", typeId.toString());
                    ft.putDouble("x", ef.x());
                    ft.putDouble("y", ef.y());
                    ft.putDouble("z", ef.z());
                    ft.putDouble("vx", ef.vx());
                    ft.putDouble("vy", ef.vy());
                    ft.putDouble("vz", ef.vz());
                    ft.putFloat("yr", ef.yRot());
                    ft.putFloat("xr", ef.xRot());
                    ft.putFloat("hyr", ef.headYRot());
                    ft.putFloat("byr", ef.bodyYRot());
                    ft.putString("pose", ef.pose().name());
                    ft.putFloat("lp", ef.limbPos());
                    ft.putFloat("ls", ef.limbSpeed());
                    ft.putFloat("sw", ef.swing());
                    ft.putInt("ht", ef.hurtTime());
                    ft.putInt("uit", ef.useItemTicks());
                    ft.putFloat("hp", ef.health());
                    ft.putByte("fl", ef.flags());
                    if (ef.equipment() != null) {
                        ListTag eqList = new ListTag();
                        for (var slot : EquipmentSnapshot.SLOTS) {
                            ItemStack st = ef.equipment().get(slot);
                            eqList.add(st.isEmpty() ? new CompoundTag() : st.save(new CompoundTag()));
                        }
                        ft.put("eq", eqList);
                    }
                    framesList.add(ft);
                }
                tt.put("frames", framesList);
                ticksList.add(tt);
            }
            root.put("ticks", ticksList);

            NbtIo.writeCompressed(root, outFile);
            pruneOldReplays(dir);
            DeathCamMod.LOGGER.info("[DeathCam] Saved replay: {} ({} KB)", outFile.getName(), outFile.length() / 1024);
            return outFile;
        } catch (IOException e) {
            DeathCamMod.LOGGER.error("[DeathCam] Failed to save .dcam replay", e);
            return null;
        }
    }

    private static CompoundTag writeStage(ClientLevel level, BlockPos origin) {
        int sizeXZ = STAGE_RADIUS_XZ * 2 + 1;
        int sizeY = STAGE_RADIUS_Y * 2 + 1;
        int[] indices = new int[sizeXZ * sizeY * sizeXZ];
        List<BlockState> palette = new ArrayList<>();
        Map<BlockState, Integer> paletteMap = new HashMap<>();
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();

        int i = 0;
        for (int dy = -STAGE_RADIUS_Y; dy <= STAGE_RADIUS_Y; dy++) {
            for (int dz = -STAGE_RADIUS_XZ; dz <= STAGE_RADIUS_XZ; dz++) {
                for (int dx = -STAGE_RADIUS_XZ; dx <= STAGE_RADIUS_XZ; dx++) {
                    cursor.set(origin.getX() + dx, origin.getY() + dy, origin.getZ() + dz);
                    BlockState bs = level.getBlockState(cursor);
                    Integer idx = paletteMap.get(bs);
                    if (idx == null) {
                        idx = palette.size();
                        paletteMap.put(bs, idx);
                        palette.add(bs);
                    }
                    indices[i++] = idx;
                }
            }
        }

        ListTag paletteTag = new ListTag();
        for (BlockState bs : palette) {
            paletteTag.add(NbtUtils.writeBlockState(bs));
        }

        CompoundTag stage = new CompoundTag();
        stage.putInt("radiusXZ", STAGE_RADIUS_XZ);
        stage.putInt("radiusY", STAGE_RADIUS_Y);
        stage.put("palette", paletteTag);
        stage.put("blocks", new IntArrayTag(indices));
        return stage;
    }

    public static List<ReplayMeta> listSavedReplays() {
        List<ReplayMeta> result = new ArrayList<>();
        File dir = getReplayDir().toFile();
        if (!dir.exists() || !dir.isDirectory()) {
            return result;
        }
        File[] files = dir.listFiles((d, name) -> name.endsWith(".dcam"));
        if (files == null) {
            return result;
        }
        Arrays.sort(files, Comparator.comparingLong(File::lastModified).reversed());
        for (File f : files) {
            try {
                CompoundTag root = NbtIo.readCompressed(f);
                CompoundTag meta = root.getCompound("meta");
                result.add(readMeta(f, meta));
            } catch (IOException e) {
                DeathCamMod.LOGGER.warn("[DeathCam] Skipping unreadable replay {}", f.getName());
            }
        }
        return result;
    }

    @Nullable
    public static LoadedReplay loadReplay(File file) {
        try {
            CompoundTag root = NbtIo.readCompressed(file);
            CompoundTag metaTag = root.getCompound("meta");
            ReplayMeta meta = readMeta(file, metaTag);

            DeathContext ctx = new DeathContext(
                    meta.killerType(),
                    metaTag.getInt("killerId"),
                    metaTag.getInt("directId"),
                    metaTag.getLong("deathTick"),
                    metaTag.getLong("shotStartTick"),
                    new Vec3(metaTag.getDouble("deathX"), metaTag.getDouble("deathY"), metaTag.getDouble("deathZ")),
                    new Vec3(metaTag.getDouble("focusX"), metaTag.getDouble("focusY"), metaTag.getDouble("focusZ")),
                    metaTag.getString("damageMsgId")
            );

            // Stage palette
            CompoundTag stageTag = root.getCompound("stage");
            int rXZ = stageTag.getInt("radiusXZ");
            int rY = stageTag.getInt("radiusY");
            ListTag palList = stageTag.getList("palette", Tag.TAG_COMPOUND);
            List<BlockState> palette = new ArrayList<>(palList.size());
            var blockLookup = BuiltInRegistries.BLOCK.asLookup();
            for (int i = 0; i < palList.size(); i++) {
                palette.add(NbtUtils.readBlockState(blockLookup, palList.getCompound(i)));
            }
            int[] blocks = stageTag.getIntArray("blocks");

            // Explosions
            List<BlockDiffTracker.ExplosionEvent> explosions = new ArrayList<>();
            ListTag expList = root.getList("explosions", Tag.TAG_COMPOUND);
            for (int i = 0; i < expList.size(); i++) {
                CompoundTag et = expList.getCompound(i);
                explosions.add(new BlockDiffTracker.ExplosionEvent(
                        et.getLong("tick"), et.getDouble("x"), et.getDouble("y"), et.getDouble("z"), et.getFloat("radius")
                ));
            }

            // Sounds
            List<ReplayAudioManager.SoundFrame> sounds = new ArrayList<>();
            ListTag soundList = root.getList("sounds", Tag.TAG_COMPOUND);
            for (int i = 0; i < soundList.size(); i++) {
                CompoundTag st = soundList.getCompound(i);
                SoundSource src;
                try {
                    src = SoundSource.valueOf(st.getString("source"));
                } catch (IllegalArgumentException ex) {
                    src = SoundSource.HOSTILE;
                }
                sounds.add(new ReplayAudioManager.SoundFrame(
                        st.getLong("tick"),
                        new ResourceLocation(st.getString("id")),
                        src,
                        st.getDouble("x"), st.getDouble("y"), st.getDouble("z"),
                        st.getFloat("vol"), st.getFloat("pitch")
                ));
            }

            // Ticks
            List<TickSnapshot> ticks = new ArrayList<>();
            ListTag ticksList = root.getList("ticks", Tag.TAG_COMPOUND);
            for (int i = 0; i < ticksList.size(); i++) {
                CompoundTag tt = ticksList.getCompound(i);
                ListTag fList = tt.getList("frames", Tag.TAG_COMPOUND);
                EntityFrame[] frames = new EntityFrame[fList.size()];
                for (int j = 0; j < fList.size(); j++) {
                    CompoundTag ft = fList.getCompound(j);
                    EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.get(new ResourceLocation(ft.getString("type")));
                    Pose pose;
                    try {
                        pose = Pose.valueOf(ft.getString("pose"));
                    } catch (IllegalArgumentException ex) {
                        pose = Pose.STANDING;
                    }
                    UUID uuid = ft.hasUUID("uuid") ? ft.getUUID("uuid") : UUID.randomUUID();
                    EquipmentSnapshot eq = null;
                    if (ft.contains("eq", Tag.TAG_LIST)) {
                        ListTag eqList = ft.getList("eq", Tag.TAG_COMPOUND);
                        ItemStack[] stacks = new ItemStack[EquipmentSnapshot.SLOTS.length];
                        for (int k = 0; k < stacks.length; k++) {
                            if (k < eqList.size()) {
                                CompoundTag stTag = eqList.getCompound(k);
                                stacks[k] = stTag.isEmpty() ? ItemStack.EMPTY : ItemStack.of(stTag);
                            } else {
                                stacks[k] = ItemStack.EMPTY;
                            }
                        }
                        eq = EquipmentSnapshot.of(stacks);
                    }
                    frames[j] = new EntityFrame(
                            ft.getInt("id"), uuid, type,
                            ft.getDouble("x"), ft.getDouble("y"), ft.getDouble("z"),
                            ft.getDouble("x"), ft.getDouble("y"), ft.getDouble("z"),
                            ft.getDouble("vx"), ft.getDouble("vy"), ft.getDouble("vz"),
                            ft.getFloat("yr"), ft.getFloat("xr"), ft.getFloat("hyr"), ft.getFloat("byr"),
                            pose, ft.getFloat("lp"), ft.getFloat("ls"), ft.getFloat("sw"),
                            ft.getInt("ht"), ft.getInt("uit"), ft.getFloat("hp"), ft.getByte("fl"),
                            null, eq
                    );
                }
                ticks.add(new TickSnapshot(
                        tt.getLong("tick"),
                        tt.getLong("dayTime"),
                        tt.getFloat("rain"),
                        tt.getFloat("thunder"),
                        tt.getInt("sky"),
                        0L,
                        frames,
                        0
                ));
            }

            return new LoadedReplay(
                    meta, ctx, ticks, explosions, sounds,
                    metaTag.getInt("playerEntityId"), palette, blocks, rXZ, rY
            );
        } catch (IOException e) {
            DeathCamMod.LOGGER.error("[DeathCam] Failed to load replay {}", file.getName(), e);
            return null;
        }
    }

    private static ReplayMeta readMeta(File f, CompoundTag meta) {
        KillerType kt;
        try {
            kt = KillerType.valueOf(meta.getString("killerType"));
        } catch (IllegalArgumentException ex) {
            kt = KillerType.UNKNOWN;
        }
        int[] op = meta.getIntArray("originPos");
        BlockPos origin = op.length == 3 ? new BlockPos(op[0], op[1], op[2]) : BlockPos.ZERO;
        return new ReplayMeta(
                f,
                meta.getString("timestamp"),
                meta.getString("worldName"),
                meta.getString("dimensionId"),
                meta.getString("deathMessage"),
                kt,
                meta.getLong("durationTicks"),
                origin
        );
    }

    private static void pruneOldReplays(Path dir) {
        File[] files = dir.toFile().listFiles((d, name) -> name.endsWith(".dcam"));
        if (files == null) {
            return;
        }
        int max = DeathCamConfig.MAX_SAVED_REPLAYS.get();
        if (files.length <= max) {
            return;
        }
        Arrays.sort(files, Comparator.comparingLong(File::lastModified));
        for (int i = 0; i < files.length - max; i++) {
            files[i].delete();
        }
    }
}
