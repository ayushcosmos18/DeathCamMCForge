# DeathCam (Minecraft Forge 1.20.1)

A **client-side only** Minecraft Forge mod that replaces the sudden *"You Died!"* screen with a looping, slow-motion **cinematic replay** of your final moments — dynamically filming whatever killed you.

> **Platform:** Minecraft `1.20.1` · Forge `47.4.32` (47.x) · Java `17` · **License:** GPL-3.0  
> **Client-side only:** Works on singleplayer and any vanilla or modded server without installing anything on the server.

---

## What It Does

When you die, DeathCam freezes a rolling snapshot of the last ~15 seconds, spawns silent client-only **ghost entities** (including your player with your skin), hides the live duplicates, and directs a dynamic slow-motion camera shot:

| Death Type | Shot |
|---|---|
| **Projectile** (skeleton arrow, trident, fireball, etc.) | Low-angle shooter establish → slow-mo chase behind the projectile → impact orbit |
| **Melee mob** (zombie, spider, husk, PvP melee) | Dramatic notice whip-zoom + funky note-block sting → tracking shot → close strike frame |
| **Creeper** | Approach → slow dolly push-in during hiss/swell → wide blast pullback |
| **Environment / Other** (fall, lava, drowning, void) | Slow-mo orbit around your final moments |

The replay **loops continuously** inside a sleek, non-obstructive floating player until you choose to **Respawn** or return to **Title**.

### Contextual Death Animations
- **Ground / Combat:** collapse pose + outward `POOF`/`CRIT` burst
- **Water / Drowning:** slow upward float & drift + `BUBBLE`/`SPLASH`
- **Fall damage:** flat splat bounce + expanding smoke/cloud ring

---

## How It Works (Ghost-Entity Replay)

Instead of recording network packets or swapping worlds (like Replay Mod), DeathCam uses lightweight **ghost-entity replay** inside the live `ClientLevel`:

```text
Client Tick ──▶ RollingRecorder (15s ring buffer, < 20 MB)
Damage Packet ──▶ ClientPacketListenerMixin ──▶ DamageTracker
                                                    │
DeathScreen Opening ──▶ KillerClassifier ──▶ DeathContext
                                                    │
                    ┌───────────────────────────────┴───────────────────────────────┐
                    ▼                                                               ▼
            CinematicDirector                                                 ReplaySession
     (SpeedRamp + Shot + CameraRig)                                      (Interpolated GhostManager)
                    │                                                               │
                    ▼                                                               ▼
               CameraMixin                                            EntityRenderDispatcherMixin
      (pos/rot/FOV/roll override)                                     (hides live duplicate entities)
```

---

## Playback Controls

All controls live inside the transparent floating movie-player bar (`DeathCamScreen`):

| Control | Shortcut | Action |
|---|---|---|
| **Play / Pause** | `Space` | Pause or resume playback |
| **Restart Loop** | `R` | Jump back to the start of the shot |
| **Scrub Bar** | Click / Drag · `←` / `→` | Seek to any moment in the recorded clip |
| **Speed** | `S` | Switch between `Auto`, `0.25x`, `0.5x`, `1x` |
| **Camera Mode** | `C` | Switch between `Auto`, `Player`, `Killer`, `Witness` |
| **Witness Camera** | `B` | Cycle nearby animals/entities (two-shot framing both witness and player) |
| **Hide UI** | `H` | Toggle pure cinematic view (click anywhere or press `H` to restore) |
| **Respawn** | Top-right button | Respawn immediately (with duplicate-packet guard) |
| **Vanilla Death Screen** | `Esc` | Open the original Minecraft death screen if needed |

---

## Configuration

Generated at `config/deathcam-client.toml`:

| Key | Default | Description |
|---|---|---|
| `enabled` | `true` | Master switch for DeathCam |
| `bufferSeconds` | `15` | Rolling buffer length (`5`–`30` seconds) |
| `recordRadius` | `48` | Entity tracking radius in blocks |
| `maxCinematicSeconds` | `10` | Target shot duration cap |
| `slowMoStrength` | `1.0` | Scales slow-motion strength (`0.5` milder, `1.5` heavier) |
| `showLetterbox` | `true` | Toggle cinematic framing |
| `hideHud` | `true` | Hide vanilla HUD overlays during replay |
| `allowSkip` | `true` | Allow keyboard/screen exit |
| `memoryCapMB` | `20` | Ring buffer memory cap in MB |
| `debugLogging` | `false` | Log per-second recorder stats (`snapshots`, `entities`, `µs/tick`, `MB`) |

---

## Building & Running (Windows / macOS / Linux)

> **Prerequisites:** Java 17 (JDK 17). Always use the included Gradle wrapper (`gradlew.bat` / `./gradlew`).

```bash
# Build mod jar (outputs build/libs/deathcam-0.1.0.jar)
./gradlew build

# Launch Minecraft 1.20.1 client with DeathCam loaded
./gradlew runClient
```

On Windows PowerShell, use `.\gradlew.bat` instead of `./gradlew`.

---

## Project Structure

```text
src/main/java/com/ayush/deathcam/
├─ DeathCamMod.java              # @Mod entry, client-only display test, config registration
├─ config/DeathCamConfig.java    # ForgeConfigSpec (CLIENT)
├─ record/                       # RollingRecorder, EntityFrame, TickSnapshot, EquipmentSnapshot, DamageTracker
├─ analysis/                     # KillerClassifier, KillerType, DeathContext
├─ director/                     # CinematicDirector, CameraRig, SpeedRamp, Shot + shots/
├─ playback/                     # ReplaySession, GhostManager
├─ client/                       # ClientEvents, DeathCamScreen, DeathCamKeybinds
└─ mixin/                        # CameraMixin, ClientPacketListenerMixin, EntityRenderDispatcherMixin
```

---

## Current Status & Known Roadmap

- [x] M0: Clean Forge 1.20.1 skeleton + Mixin toolchain
- [x] M1: Rolling entity recorder (~`35–100 µs/tick`, flat memory well under 20 MB)
- [x] M2: Damage-event mixin + killer classification
- [x] M3: Camera takeover, collision raycast, FOV & roll
- [x] M4: Interpolated ghost playback + live entity hiding
- [x] M5: Slow-motion `SpeedRamp` + `ProjectileChaseShot`, `ChaserShot`, `CreeperShot`, `FallbackOrbitShot`
- [x] M6 (in progress): Floating movie-player UI, scrub/pause/speed/camera controls, Witness two-shot, zombie notice zoom + sound sting, contextual death animations & particles, respawn guard
- [ ] M7 (stretch): Slow-mo hit/explosion sound effects, keybind to re-watch last death while alive, more shot tuning & edge-case polish
