# DeathCam: Mod Requirements

**Platform:** Minecraft 1.20.1, Forge 47.x, Java 17, client-side only
**Mod id:** `deathcam`

---

## 1. Concept

When the local player dies, DeathCam does not cut straight to the death screen. Instead it plays a short **cinematic slow-motion replay** of the last few seconds, filmed by a dynamic camera that **follows whatever killed you**:

- A skeleton's **arrow**: we see the skeleton draw the bow, then the camera chases the arrow in slow motion until it hits you.
- A **zombie** (or other melee chaser): we see it notice you, then the camera tracks it as it closes in and strikes.
- A **creeper**: slow push-in as it hisses and swells, then the blast.
- Anything else (fall, lava, drowning, void, etc.): a dramatic fallback orbit around your last moments.

Then the normal death screen appears. The whole thing is skippable and lasts roughly 6 to 10 seconds.

## 2. Key design decision: ghost-entity replay, not packet replay

An earlier idea was recording the network packet stream and replaying it in a separate world (like Replay Mod). **DeathCam does not do that.** Reasons:

| | Packet replay | Ghost-entity replay (chosen) |
|---|---|---|
| Needs full-world keyframes | Yes (hard) | **No** |
| Needs a separate or swapped world | Yes (fragile) | **No, plays in the live world** |
| Works on any server | Yes | Yes |
| Memory | Larger (chunk data) | **Tiny (entity snapshots)** |
| Weakness | Complexity | Blocks changed in the last seconds are not rewound (acceptable) |

Because the player is dead and the world is essentially unchanged over a ~15 s window, we can replay **only the entities** as client-only "ghosts" inside the live client world, and drive the camera ourselves.

## 3. Scope

**In scope (v1):** record recent entity motion, detect death and the killer, play one cinematic shot per killer type in slow motion, skip key, config options.

**Out of scope (v1):** video export, saving replays to disk, manual "replay anything" mode, editing tools, server-side parts, rewinding block changes, other Minecraft versions or loaders, multiplayer sharing.

## 4. Architecture

```
 server packets ─▶ [Recorder] ──ring buffer──▶ [DeathContext] ─▶ [Director] ─▶ [CameraRig] ─▶ Camera mixin
                     ▲  ▲                        (killer, times)    (shot)        (smooth,        (sets pos/rot)
        tick event ──┘  └── damage-event mixin                                     collide)
                                                         [GhostManager] ─ ghost entities in ClientLevel
                                                         [Overlay] ─ letterbox, fade, HUD hide
```

Pipeline: **Record** every client tick → **Detect** death → **Analyze** killer → **Direct** a shot → **Replay** ghosts + camera → hand back to the death screen.

## 5. Functional requirements

### 5.1 Recording
- **FR-R1** Every client tick, snapshot all `LivingEntity` and `Projectile` entities within a configurable radius (default 48 blocks) plus the local player, into a time-bounded ring buffer.
- **FR-R2** Per entity per tick, store: entity id, UUID, entity type, position, previous position, velocity, `yRot`, `xRot`, head rotation, body rotation, pose, limb-animation position and speed, swing/attack animation progress, hurt time, on-fire flag.
- **FR-R3** Store **synched entity data** changes (`SynchedEntityData`), not hand-picked fields, so state like creeper swell, skeleton aggression/bow-draw and use-item flags is reproduced generically. Store equipment (held items, armor) on first sight and on change.
- **FR-R4** Default window **15 seconds** (300 ticks), configurable 5 to 30 s. Also cap total memory (target under 20 MB).
- **FR-R5** Clear the buffer on dimension change, disconnect and respawn.
- **FR-R6** Recording must cost negligible frame time (no allocation storms; reuse objects or use compact arrays).

### 5.2 Damage tracking
- **FR-D1** Capture damage events from the clientbound damage-event packet (it carries the damage type, the causing entity id and the **direct** entity id, e.g. the arrow). Hook this with a mixin on `ClientPacketListener`'s damage-event handler. Verify the exact method in the decompiled sources.
- **FR-D2** Store a short history (last ~10 s) of `(tick, damage type, causing entity, direct entity, amount, source position)`.

### 5.3 Death detection
- **FR-X1** Detect the local player's death on the client (health reaching 0 / death screen about to open).
- **FR-X2** Intercept the vanilla death screen opening (`ScreenEvent.Opening` for `DeathScreen`), hold the screen instance, start the cinematic, and **re-open the held death screen** when the cinematic ends or is skipped.
- **FR-X3** If the "immediate respawn" gamerule skips the death screen, DeathCam is disabled for that death in v1.
- **FR-X4** Never trigger in creative/spectator, or when the feature is disabled in config.

### 5.4 Killer classification
`KillerClassifier` builds a `DeathContext { killerType, killerEntity, directEntity, deathTick, shotStartTick }` from the last fatal damage event, with fallbacks (see table).

| Fatal damage | Detection | `KillerType` | Shot |
|---|---|---|---|
| Arrow / trident / fireball / other projectile | direct entity is a `Projectile`, causing entity is the shooter | `PROJECTILE` | **ProjectileChaseShot** |
| Creeper explosion | causing entity is a Creeper | `CREEPER` | **CreeperShot** |
| Melee mob (zombie, spider, husk, etc.) | causing entity is a mob, direct == causing | `CHASER` | **ChaserShot** |
| Other explosion (TNT, bed, crystal) | explosion damage type | `EXPLOSION_OTHER` | FallbackOrbitShot focused on source position |
| Environmental (fall, lava, fire, drown, void, cactus, starve) | no causing entity | `ENVIRONMENT` | FallbackOrbitShot |
| Other player (PvP) | causing entity is a player | `PLAYER` | ChaserShot or ProjectileChaseShot if projectile |
| Unknown / data missing | any of the above fails | `UNKNOWN` | FallbackOrbitShot |

**FR-K1** If the killer or projectile is not present in the buffer (outside tracking range, spawned too recently), fall back to `FallbackOrbitShot`. The mod must never crash or show nothing.

### 5.5 Shots (the cinematic library)

All times below are **replay time**; real duration is longer because of slow motion. Values are starting points to tune.

**ProjectileChaseShot** (arrow, trident, etc.)
1. *Establish (≈1.0 s, 0.5x):* low-angle, slightly off-axis frame of the **shooter** (e.g. skeleton) at the moment it begins drawing the bow. Skeleton must visibly use its draw pose.
2. *Chase (until impact, ~0.15x to 0.25x):* camera locks behind and slightly above the **projectile**, aligned with its velocity, following it to the victim. Smooth, with a gentle roll.
3. *Impact (≈1.2 s, ramp 0.25x then 0.1x at the hit):* arrow reaches the player; camera continues a short push-in then settles in an orbit showing the player's hit reaction and fall.
4. *Hold + fade (≈1 s).*

**ChaserShot** (zombie and other melee)
1. *Sense (≈1.0 s, 0.5x):* wide shot of the mob at the first moment it was within notice range and heading toward the player (heuristic: first tick in the window where it is within N blocks and its velocity points at the player).
2. *Track (0.25x to 0.35x):* tracking shot beside or behind the mob as it closes distance, camera lags slightly for weight.
3. *Strike (≈1.2 s, 0.1x to 0.2x):* at the attack swing, switch to a close over-the-shoulder or side shot of the hit.
4. *Hold + fade.*

**CreeperShot**
1. *Approach (0.5x):* creeper walks in, medium shot.
2. *Hiss (0.2x):* when swell state starts, **slow dolly push-in** on the creeper while its swell animation plays.
3. *Blast (0.05x on the flash, then 0.3x):* brief near-freeze at detonation, cut to wide shot of the player flung away.
4. *Hold + fade.*

**FallbackOrbitShot**
- Slow orbit around the player's last ~3 s, 0.3x, ending on the player's collapse. Used for environmental and unknown deaths.

**General shot rules**
- **FR-S1** Every shot has a hard max duration (default 10 s real time), then ends regardless.
- **FR-S2** Speed is controlled by a `SpeedRamp` (keyframed multipliers over replay time with easing), never an instant jump.
- **FR-S3** The camera must **never end up inside blocks**: raycast from the target toward the desired camera position and pull the camera in on collision.
- **FR-S4** If the chosen shot cannot find required data mid-shot, degrade to `FallbackOrbitShot` from the current point.

### 5.6 Playback
- **FR-P1** Replay time advances by `realDelta × currentSpeed` and is **interpolated between recorded ticks** each render frame, so slow motion is smooth rather than 20 FPS stepping.
- **FR-P2** For each recorded entity that matters to the shot (killer, projectile, player, and optionally nearby entities within radius X), spawn a **ghost**: a client-only copy created from the recorded entity type, added to the live `ClientLevel` with a unique negative or reserved id and a fresh UUID. Ghosts are silent, have no physics or AI, and are driven only by recorded frames.
- **FR-P3** Ghost visuals are reproduced by applying recorded rotation, pose, animation fields and synched data (including equipment).
- **FR-P4** The **player ghost** uses the local player's profile and skin and shows the hit reaction and death pose.
- **FR-P5** While replaying, the **live versions** of ghosted entities are hidden (render-cancel via mixin on `EntityRenderDispatcher` and/or `RenderLivingEvent.Pre` for living entities). Entities not ghosted keep rendering live.
- **FR-P6** Ghosts and render overrides are removed **in a `finally`-safe path** on end, skip, disconnect, dimension change and any exception. A failed replay must leave the world and screen state exactly as vanilla.
- **FR-P7** Optional (stretch): spawn approximate impact/explosion particles and play hit and explosion sounds at the recorded positions, pitch-shifted down for slow motion.

### 5.7 Camera
- **FR-C1** Camera control through a mixin at the **tail of `Camera#setup`**, overriding position, yaw, pitch and roll from `CameraRig` while a replay is active. Mixin must be a no-op when inactive.
- **FR-C2** `CameraRig` applies critically-damped smoothing to position and rotation (no hard snaps except deliberate cuts between shot phases).
- **FR-C3** FOV control via Forge's `ViewportEvent.ComputeFov`: slight narrowing during chase for tension, slow zoom on impact.
- **FR-C4** Camera roll is allowed but small (≤ 6°).

### 5.8 Cinematic presentation
- **FR-V1** Letterbox bars (top and bottom, ~12% each), eased in and out.
- **FR-V2** Hide the HUD while active (cancel GUI overlays or toggle `hideGui`, restoring the exact previous value afterward).
- **FR-V3** Fade-in from the death moment and fade-out into the death screen (~0.4 s each).
- **FR-V4** Optional (stretch): slight desaturation or vignette on impact, only if it can be done without shader packs breaking.
- **FR-V5** Skip with a configurable key (default: Space) or Esc. Skip ends the cinematic immediately and shows the death screen.

### 5.9 Controls
- Skip key (default Space; Esc also skips).
- **Stretch:** keybind to re-watch the last death replay from the main menu or in-world while alive (requires keeping the last buffer after respawn).

## 6. Data model (guideline)

```java
record EntityFrame(int id, UUID uuid, EntityType<?> type,
                   double x, double y, double z,
                   float yRot, float xRot, float headYRot, float bodyYRot,
                   Pose pose, float limbPos, float limbSpeed,
                   float swing, int hurtTime, byte flags,
                   @Nullable List<SynchedEntityData.DataValue<?>> dataChanges,
                   @Nullable EquipmentSnapshot equipment) {}

record TickSnapshot(long gameTick, long nanoTime, List<EntityFrame> frames) {}
// RollingRecorder: ArrayDeque<TickSnapshot>, evict by tickAge and byteBudget
// DamageTracker:   ring of DamageRecord(tick, type, causerId, directId, amount, pos)
```

Prefer compact structures. Avoid per-tick `HashMap`s of boxed values. Verify all class and method names (`SynchedEntityData.DataValue`, `Pose`, limb fields) against the decompiled sources before use.

## 7. Non-functional requirements

- **NFR-1 Performance:** under 0.3 ms average per tick for recording at 50 tracked entities; no visible FPS drop while recording.
- **NFR-2 Memory:** buffer under 20 MB at default settings.
- **NFR-3 Safety:** any exception inside DeathCam logs once, aborts the replay safely, shows the vanilla death screen. DeathCam must never cause a crash or soft-lock the player on the death screen.
- **NFR-4 Compatibility:** client-only; joins any vanilla or modded server; avoid mixin `@Overwrite`; use injectors with sensible priorities; tolerate other mods hooking the same classes.
- **NFR-5 Shader packs / Optifine-type renderers:** do not depend on custom shaders; cinematic effects are drawn with vanilla rendering only.
- **NFR-6** Mixins are minimal and each is commented with why an event is not enough.

## 8. Edge cases to handle

- Killer outside tracking distance or not in the buffer → fallback shot.
- Multiple damage sources in the last seconds → fatal hit decides; earlier hits can be ghosted as context.
- Player dies instantly (e.g. fall, void): buffer short on lead-up → FallbackOrbitShot over what exists.
- Player dies within the first seconds after joining: buffer partial, still works.
- Death while the server is lagging or packets are delayed: timing derived from client ticks, so slow motion remains consistent.
- Another death screen replacement (mod) or `DeathScreen` not used: do nothing.
- Totem of Undying popping: not a death, no trigger.
- Hardcore mode: still allowed; death screen shown afterward as usual.
- Window resize, GUI scale change, or alt-tab during the cinematic.
- Entity types that cannot be instantiated on the client or crash the renderer: skip that ghost, keep going.

## 9. Config (`deathcam-client.toml`)

| Key | Default | Notes |
|---|---|---|
| `enabled` | true | master switch |
| `bufferSeconds` | 15 | range 5 to 30 |
| `recordRadius` | 48 | blocks |
| `maxCinematicSeconds` | 10 | real-time hard cap |
| `slowMoStrength` | 1.0 | scales all slow-mo multipliers (0.5 = milder, 1.5 = heavier) |
| `showLetterbox` | true | |
| `hideHud` | true | |
| `allowSkip` | true | |
| `memoryCapMB` | 20 | |
| `debugLogging` | false | |

## 10. Milestones and acceptance tests

| # | Milestone | Done when |
|---|---|---|
| **M0** | Project skeleton (doc 01) | Mod loads, config file generated, build works |
| **M1** | Recorder | Debug log shows ~entity counts per tick; buffer holds 15 s and memory stays flat for 10 min; cleared on dimension change |
| **M2** | Damage + death detection | On death, log shows killer type, killer entity and shot start tick for skeleton, zombie, creeper, fall, lava; death screen is held and re-opened |
| **M3** | Camera takeover | Camera mixin drives a hardcoded orbit on death; HUD hidden; skip works; world restored perfectly afterward |
| **M4** | Ghost playback | Ghosts of player and killer replay at 1x in the correct positions; live duplicates hidden; no ghost remains after end |
| **M5** | Slow-mo + shots | Speed ramps work; ProjectileChase, Chaser, Creeper shots all running on test scenarios |
| **M6** | Polish | Letterbox, fades, FOV, camera collision, config wired, error fallbacks, no crash on any edge case |
| **M7 (stretch)** | Particles/sound, re-watch last death keybind | |

**Test scenarios (manual):**
1. Skeleton at 25 blocks shoots you to death → arrow chase shot.
2. Zombie hits you down from full health in a group → chaser shot on the finishing zombie.
3. Creeper blast → creeper shot.
4. Fall damage, lava, drowning, void → fallback orbit.
5. Die 3 seconds after joining a world.
6. Die, skip at 1 s, respawn, immediately die again.
7. Die with another mod's screen or HUD active.
8. Die on a modded server (no DeathCam on the server) → works.
9. Die in the Nether and End; die right after changing dimension.
10. Disconnect mid-cinematic → no errors on next join.

## 11. Risks

| Risk | Mitigation |
|---|---|
| Ghost entities rendering incorrectly (missing animation state, equipment) | Copy synched data and equipment generically; skip bad ghosts instead of failing |
| Hiding the live entities for all entity types | Mixin on `EntityRenderDispatcher` render-decision plus `RenderLivingEvent.Pre`; keep a per-session set of hidden UUIDs |
| Killer not identified on all servers/plugins | Heuristic fallbacks; always have the orbit shot |
| Camera mixin conflicts with other camera mods | Only act while replay active; avoid `@Overwrite`; document known conflicts |
| Slow-mo looks choppy | Interpolate between recorded ticks per frame, not per tick |
| Adding client-only entities to `ClientLevel` has side effects (collisions, ticking) | Mark ghosts no-physics, silent, no-AI; unregister cleanly; fall back to manual rendering via `RenderLevelStageEvent` if needed |

## 12. Open questions for the human

1. License: GPL-3.0 or MIT?
2. Should the replay also show the final hit location of other nearby mobs for context, or only the killer and player?
3. Keep the death screen suppressed until the cinematic ends (current plan), or show the death screen's Respawn button over the cinematic?
4. Include the "re-watch last death" keybind in v1 or stretch only?
