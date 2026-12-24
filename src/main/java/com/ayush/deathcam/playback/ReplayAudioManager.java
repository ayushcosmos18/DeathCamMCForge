package com.ayush.deathcam.playback;

import com.ayush.deathcam.config.DeathCamConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraftforge.client.event.sound.PlaySoundEvent;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Records in-range world sounds during gameplay and plays them back with
 * slow-motion pitch scaling during DeathCam replays.
 * Attenuates/mutes live non-UI sounds while replaying so ambient noise doesn't bleed in.
 */
public final class ReplayAudioManager {
    public record SoundFrame(
            long gameTick,
            ResourceLocation soundId,
            SoundSource source,
            double x,
            double y,
            double z,
            float volume,
            float pitch
    ) {
    }

    private static final int MAX_SOUND_FRAMES = 600;

    private final Deque<SoundFrame> recorded = new ArrayDeque<>();
    private List<SoundFrame> frozen = new ArrayList<>();
    private double lastPlayedTick = Double.MIN_VALUE;
    private boolean fatalCuePlayed = false;
    private boolean replayingSound = false; // prevents re-entrant muting of our own playback

    public void onPlaySound(PlaySoundEvent event, boolean replayActive) {
        SoundInstance instance = event.getSound();
        if (instance == null || replayingSound) {
            return;
        }
        SoundSource source = instance.getSource();
        if (source == SoundSource.MASTER || source == SoundSource.MUSIC) {
            return;
        }

        if (replayActive) {
            // Mute live non-UI world sounds during replay
            event.setSound(null);
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.player == null) {
            return;
        }
        if (instance.getLocation() == null) {
            return;
        }
        double radius = DeathCamConfig.RECORD_RADIUS.get();
        double distSq = mc.player.distanceToSqr(instance.getX(), instance.getY(), instance.getZ());
        if (distSq > radius * radius) {
            return;
        }

        float vol;
        float pitch;
        try {
            vol = instance.getVolume();
            pitch = instance.getPitch();
        } catch (Throwable ignored) {
            return;
        }

        long tick = level.getGameTime();
        recorded.addLast(new SoundFrame(
                tick,
                instance.getLocation(),
                source,
                instance.getX(),
                instance.getY(),
                instance.getZ(),
                Mth.clamp(vol, 0.05f, 2.0f),
                Mth.clamp(pitch, 0.4f, 2.0f)
        ));
        evictOld(tick);
    }

    private void evictOld(long currentTick) {
        long maxAge = DeathCamConfig.BUFFER_SECONDS.get() * 20L;
        while (recorded.size() > MAX_SOUND_FRAMES) {
            recorded.removeFirst();
        }
        while (!recorded.isEmpty()) {
            SoundFrame oldest = recorded.peekFirst();
            if (currentTick - oldest.gameTick() > maxAge || currentTick < oldest.gameTick()) {
                recorded.removeFirst();
            } else {
                break;
            }
        }
    }

    public void enterReplay(double startTick) {
        frozen = new ArrayList<>(recorded);
        lastPlayedTick = startTick;
        fatalCuePlayed = false;
    }

    public void loadFrozenSounds(List<SoundFrame> frames, double startTick) {
        frozen = new ArrayList<>(frames);
        lastPlayedTick = startTick;
        fatalCuePlayed = false;
    }

    public void syncToTick(double currentTick, double currentSpeed, boolean paused, boolean scrubbing, double fatalTick) {
        if (paused || scrubbing) {
            lastPlayedTick = currentTick;
            return;
        }

        if (currentTick < lastPlayedTick) {
            // Looped back — reset trigger cursor and fatal cue
            lastPlayedTick = currentTick;
            fatalCuePlayed = false;
            return;
        }

        float pitchScale = (float) Mth.clamp(currentSpeed, 0.55, 1.0);
        Minecraft mc = Minecraft.getInstance();

        for (SoundFrame sf : frozen) {
            if (sf.gameTick() > lastPlayedTick && sf.gameTick() <= currentTick) {
                playScaled(mc, sf, pitchScale);
            }
        }

        if (!fatalCuePlayed && currentTick >= fatalTick - 0.5) {
            fatalCuePlayed = true;
            playFatalImpactSting(mc);
        }

        lastPlayedTick = currentTick;
    }

    private void playScaled(Minecraft mc, SoundFrame sf, float pitchScale) {
        replayingSound = true;
        try {
            SoundEvent event = SoundEvent.createVariableRangeEvent(sf.soundId());
            SimpleSoundInstance inst = new SimpleSoundInstance(
                    event,
                    sf.source(),
                    sf.volume() * 0.85f,
                    Mth.clamp(sf.pitch() * pitchScale, 0.4f, 2.0f),
                    RandomSource.create(),
                    sf.x(),
                    sf.y(),
                    sf.z()
            );
            mc.getSoundManager().play(inst);
        } catch (Throwable ignored) {
        } finally {
            replayingSound = false;
        }
    }

    private void playFatalImpactSting(Minecraft mc) {
        replayingSound = true;
        try {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_BASEDRUM.value(), 0.55f, 0.9f));
            mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.ANVIL_LAND, 0.48f, 0.3f));
        } catch (Throwable ignored) {
        } finally {
            replayingSound = false;
        }
    }

    public void exitReplay() {
        frozen.clear();
        lastPlayedTick = Double.MIN_VALUE;
        fatalCuePlayed = false;
    }

    public List<SoundFrame> getRecorded() {
        return new ArrayList<>(recorded);
    }

    public void clear() {
        recorded.clear();
        frozen.clear();
        lastPlayedTick = Double.MIN_VALUE;
        fatalCuePlayed = false;
    }
}
