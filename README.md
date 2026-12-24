# DeathCam (Minecraft Forge 1.20.1)

A **client-side only** Minecraft Forge mod that replaces the sudden *"You Died!"* screen with a looping, slow-motion **cinematic replay** of your final moments — dynamically filming whatever killed you.

> **Platform:** Minecraft `1.20.1` · Forge `47.4.32` (47.x) · Java `17` · **License:** GPL-3.0  
> **Client-side only:** Works in singleplayer and on any vanilla or modded multiplayer server without installing anything on the server.

---

## Features

- **Dynamic Killer Shots**
  - **Projectile** (skeleton arrow, trident, fireball, etc.): low-angle shooter establish → slow-mo chase behind the projectile → impact orbit
  - **Melee mob / PvP** (zombie, spider, husk, iron golem, other players): dramatic notice whip-zoom + funky note-block sting → tracking shot → close strike frame
  - **Creeper**: approach → slow dolly push-in during hiss/swell → wide blast pullback with full explosion & smoke effects
  - **Environment / Other** (fall, lava, drowning, void): slow-mo orbit around your final moments
- **Full Ghost-Entity Replay (Singleplayer & Multiplayer)**
  - Sub-tick position interpolation with wrapped angle lerping (`Mth.rotLerp`) and double-interpolation prevention
  - Preserves **exact player skins, capes, and slim/classic models** for both you and other online players/friends in multiplayer
  - Captures weapons, armor (6 slots), attack swings, bow draw / shield block / eating (`useItemTicks`), sprint/crouch/pose flags, hurt flashes, and contextual death animations (**ground/combat**, **water**, **fall**)
  - Includes nearby mobs & projectiles across the full timeline (even entities killed before you died)
  - Hides floating arrows cleanly on player impact and embeds missed arrows into surfaces
- **World-State Isolation**
  - Freezes **weather** (`rainLevel`, `thunderLevel`) and **time of day** (`dayTime`, `gameTime`) to match the recorded replay
  - Tracks **block-state diffs & explosions** so Creeper craters stay intact before detonation, blow up on the exact blast tick, rewind on loop, and restore cleanly on respawn (zero server desync)
- **Slow-Motion Audio Sync**
  - Captures in-range world sounds, mutes live ambient noise during replay, plays recorded sounds back with slow-motion pitch scaling, and adds a low-pitch fatal impact sting
- **Minimalist Broadcast HUD & Kill Card**
  - Pure black letterbox bars with crisp 1px hairline rules and auto-hiding controls (fade in on move/key, fade out after 2.0s idle)
  - Story-driven scrub bar with vertical event notches (**Red:** fatal hit, **Amber:** prior damage, **White:** explosions)
  - `0.6s` freeze-frame **Kill Card** with ±3° Dutch tilt and compact telemetry (`DIST`, `KILLER HP`)
  - Hold `SPACE` or `R` (`0.5s`) to quick-respawn with a linear fill indicator
- **Persistent `.dcam` Replays & Replay Library**
  - Saves GZIP-compressed NBT `.dcam` clips in `.minecraft/deathcam/replays/` (with palette-encoded mini-stage block snapshot, equipment, explosions, sounds, and ticks)
  - Browse, watch, and delete saved clips from the **Replays** button on the Title Screen and Pause Menu
- **In-Game Settings UI**
  - Configure rolling buffer length (`5s–30s`), record radius, slow-mo strength, letterbox, HUD hiding, auto-save, and max saved replays from **Mods → DeathCam → Config**, **Replay Library → SETTINGS**, or **DeathCam → CONFIG**

---

## Controls

| Control | Shortcut | Action |
|---|---|---|
| **Play / Pause** | `Space` | Pause or resume playback |
| **Hold to Respawn** | Hold `Space` / `R` (0.5s) | Respawn immediately with progress bar |
| **Restart Loop** | `R` | Jump back to the start of the shot |
| **Scrub Bar** | Click / Drag · `←` / `→` | Seek to any moment in the recorded clip |
| **Speed** | `V` | Cycle `Auto`, `0.25x`, `0.50x`, `1.00x` |
| **Camera Mode** | `C` | Cycle `Auto`, `Player`, `Killer`, `Witness`, `Free` |
| **Witness Camera** | `B` | Cycle nearby animals/entities (line-of-sight two-shot) |
| **Free 3D Camera** | Drag / Scroll / `WASD` `Q` `E` | Orbit (drag), pan (Shift/middle drag), zoom (scroll), fly (`WASD`/`QE`) |
| **Hide UI** | `H` | Toggle pure cinematic view (click anywhere or press `H` to restore) |
| **Vanilla Death Screen** | `Esc` | Fall back to the original Minecraft death screen |

---

## How It Works

Instead of recording raw network packets or swapping worlds, DeathCam performs lightweight **ghost-entity replay** inside the live `ClientLevel`:

```text
Client Tick       ──▶ RollingRecorder (configurable ring buffer + env state)
Block / Explosion ──▶ ClientPacketListenerMixin ──▶ BlockDiffTracker (rewind/defer/restore)
Damage Packet     ──▶ ClientPacketListenerMixin ──▶ DamageTracker
World Audio       ──▶ PlaySoundEvent            ──▶ ReplayAudioManager
                                                          │
DeathScreen Opening ──▶ KillerClassifier ──▶ DeathContext
                                                          │
                    ┌─────────────────────────────────────┴─────────────────────────────────────┐
                    ▼                                                                           ▼
            CinematicDirector                                                             ReplaySession
     (SpeedRamp + Shot + CameraRig)                                              (GhostManager + Audio + Diffs)
                    │                                                                           │
                    ▼                                                                           ▼
     CameraMixin / LevelEnvMixin                                                 EntityRenderDispatcherMixin
   (pos/rot/FOV/roll + weather/time)                                            (hides live duplicate entities)
```

---

## Configuration (`config/deathcam-client.toml`)

| Key | Default | Description |
|---|---|---|
| `enabled` | `true` | Master switch for DeathCam |
| `bufferSeconds` | `15` | Rolling buffer length (`5`–`30` seconds) |
| `recordRadius` | `48` | Entity, block-diff, and sound capture radius in blocks |
| `maxCinematicSeconds` | `10` | Target shot duration cap |
| `slowMoStrength` | `1.0` | Scales slow-motion strength (`0.25` milder, `2.0` heavier) |
| `showLetterbox` | `true` | Show cinematic letterbox framing |
| `hideHud` | `true` | Hide vanilla HUD overlays during replay |
| `allowSkip` | `true` | Allow keyboard/screen exit |
| `memoryCapMB` | `20` | Ring buffer memory cap in MB |
| `autoSaveReplays` | `false` | Automatically save every death replay as a `.dcam` file |
| `maxSavedReplays` | `20` | Maximum number of saved `.dcam` replays to keep |
| `debugLogging` | `false` | Log per-second recorder stats (`snapshots`, `entities`, `µs/tick`, `MB`) |

---

## Installing

1. Install **Minecraft 1.20.1** with **Forge 47.x** (tested on `47.4.32`).
2. Place `deathcam-0.1.0.jar` in your `.minecraft/mods/` folder.
3. Launch Minecraft — no server-side installation is required.

---

## Building & Running

> **Prerequisites:** Java 17 (JDK 17). Always use the included Gradle wrapper (`gradlew.bat` / `./gradlew`).

```bash
# Build shareable mod jar (outputs build/libs/deathcam-0.1.0.jar)
./gradlew build

# Launch Minecraft 1.20.1 client with DeathCam loaded
./gradlew runClient
```

On Windows PowerShell, use `.\gradlew.bat` instead of `./gradlew`.

---

## Project Structure

```text
src/main/java/com/ayush/deathcam/
├─ DeathCamMod.java              # @Mod entry, client-only display test, config & config screen registration
├─ config/DeathCamConfig.java    # ForgeConfigSpec (CLIENT)
├─ record/                       # RollingRecorder, EntityFrame, TickSnapshot, EquipmentSnapshot, DamageTracker, BlockDiffTracker
├─ analysis/                     # KillerClassifier, KillerType, DeathContext
├─ director/                     # CinematicDirector, CameraRig, SpeedRamp, Shot + shots/
├─ playback/                     # ReplaySession, GhostManager, ReplayAudioManager
├─ storage/                      # ReplayStorage (.dcam GZIP-NBT persistence)
├─ client/                       # ClientEvents, DeathCamScreen, DeathCamSettingsScreen, ReplayBrowserScreen, DeathCamKeybinds
└─ mixin/                        # CameraMixin, ClientLevelDataMixin, ClientPacketListenerMixin, EntityRenderDispatcherMixin, LevelEnvMixin
```
