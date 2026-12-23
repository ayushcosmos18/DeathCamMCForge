# DeathCam: Project Setup Guide (for Antigravity)

> **Audience:** the AI coding agent. Do the steps **in order**. Do not write any DeathCam feature code yet; this document only gets a clean, building, client-only Forge 1.20.1 mod skeleton on disk.
> Feature scope lives in `02_DEATHCAM_MOD_REQUIREMENTS.md`. Read it for context, but do not implement from it until setup is verified.

---

## 0. Ground rules

1. **Use the Gradle wrapper only** (`./gradlew` on macOS/Linux, `gradlew.bat` on Windows). A separately installed system Gradle is **not needed** and must never be invoked as `gradle`. Different versions will break ForgeGradle.
2. **Java 17 only.** Verify with `java -version` before any build. If it is not 17, stop and tell the human.
3. Use the **Forge and ForgeGradle versions already in the MDK**. Do not bump them.
4. **Official Mojang mappings** (`mapping_channel=official`, `mapping_version=1.20.1`).
5. Never guess class or method names. Verify against the decompiled 1.20.1 sources in the IDE's External Libraries.
6. Stop and report at each **checkpoint** (marked ✅) before continuing.

## 1. Reset policy: "erase and restart if not needed"

Before touching anything, inspect the project folder and decide:

**Keep (these come from the MDK and are what we want):**
`gradlew`, `gradlew.bat`, `gradle/wrapper/*`, `build.gradle`, `settings.gradle`, `gradle.properties`, `src/main/resources/META-INF/mods.toml`, `src/main/resources/pack.mcmeta`

**Erase (not needed):**
- Everything under `src/main/java/com/example/examplemod/` (ExampleMod's blocks, items, creative tab, Config boilerplate)
- Any leftover experiments or old files from previous attempts
- Build caches: `.gradle/`, `build/`, `run/` (the game folder is regenerated)
- Any global/system Gradle usage. Ignore it completely.

**Full restart condition:** if `gradle.properties` does not show `minecraft_version=1.20.1`, or the wrapper files are missing/corrupt, or `./gradlew --version` fails, **delete the whole project folder contents and re-extract a fresh Forge 1.20.1 MDK (Recommended build)** into it. Ask the human to re-download if the MDK zip is not available.

Clean commands (project-local only, never delete the global `~/.gradle` folder):
```bash
./gradlew --stop
./gradlew clean
# if the build is still weird:
rm -rf .gradle build run          # Windows (PowerShell): Remove-Item -Recurse -Force .gradle, build, run
./gradlew build --refresh-dependencies
```

✅ **Checkpoint 1:** `./gradlew --version` prints a Gradle version and **JVM: 17.x**. Report the Forge version found in `gradle.properties`.

## 2. Configure `gradle.properties`

Edit only the mod identity fields; leave version fields alone.

```properties
mod_id=deathcam
mod_name=DeathCam
mod_license=GPL-3.0          # or MIT; confirm with the human
mod_version=0.1.0
mod_group_id=com.ayush.deathcam
mod_authors=Ayush
mod_description=A cinematic slow-motion replay of your final moments, following whatever killed you.
```

Keep `minecraft_version=1.20.1`, `minecraft_version_range`, `forge_version`, `forge_version_range`, `loader_version_range`, `mapping_channel=official`, `mapping_version=1.20.1` exactly as the MDK ships them.

Also confirm `build.gradle` uses `archivesBaseName`/`base.archivesName` = `${mod_id}` and Java toolchain 17.

## 3. Target project structure

Create exactly this tree (empty packages get a `package-info.java` or a stub class so they exist in git):

```
deathcam/
├─ build.gradle
├─ gradle.properties
├─ settings.gradle
├─ gradlew / gradlew.bat / gradle/wrapper/
├─ AGENTS.md                              # short agent rules (copy of section 0)
├─ docs/
│  ├─ 01_DEATHCAM_PROJECT_SETUP.md
│  └─ 02_DEATHCAM_MOD_REQUIREMENTS.md
└─ src/main/
   ├─ java/com/ayush/deathcam/
   │  ├─ DeathCamMod.java                 # @Mod entry, config + display-test registration
   │  ├─ config/
   │  │  └─ DeathCamConfig.java           # ForgeConfigSpec (CLIENT)
   │  ├─ record/                          # buffer + per-tick entity snapshots
   │  │  ├─ EntityFrame.java
   │  │  ├─ TickSnapshot.java
   │  │  ├─ RollingRecorder.java
   │  │  └─ DamageTracker.java
   │  ├─ analysis/                        # who killed me, what shot to use
   │  │  ├─ KillerClassifier.java
   │  │  ├─ KillerType.java
   │  │  └─ DeathContext.java
   │  ├─ director/                        # cinematic camera + timing
   │  │  ├─ CinematicDirector.java
   │  │  ├─ Shot.java
   │  │  ├─ shots/                        # ProjectileChaseShot, ChaserShot, CreeperShot, FallbackOrbitShot
   │  │  ├─ CameraRig.java                # smoothing, collision
   │  │  └─ SpeedRamp.java
   │  ├─ playback/
   │  │  ├─ ReplaySession.java
   │  │  └─ GhostManager.java             # spawn/update/remove client-only ghost entities
   │  ├─ client/
   │  │  ├─ ClientEvents.java             # death detection, screen handling, render hooks
   │  │  ├─ CinematicOverlay.java         # letterbox, fades
   │  │  └─ DeathCamKeybinds.java
   │  └─ mixin/
   │     ├─ CameraMixin.java
   │     ├─ ClientPacketListenerMixin.java
   │     └─ EntityRenderDispatcherMixin.java
   └─ resources/
      ├─ META-INF/mods.toml
      ├─ pack.mcmeta
      ├─ deathcam.mixins.json
      └─ assets/deathcam/lang/en_us.json
```

Stub classes only at this stage: a class declaration and a `// TODO(phase X)` comment. No logic.

## 4. `mods.toml`

Edit `META-INF/mods.toml` so that:
- `modId="${mod_id}"`, name, version, authors, license and description are filled from `gradle.properties` via the MDK's existing `${...}` substitutions.
- The mod is **client-side only**, so servers don't require it and clients can join any server: set `displayTest="IGNORE_SERVER_VERSION"` on the mod entry (verify the exact accepted value in the Forge 1.20.1 docs).
- Dependencies are `forge` and `minecraft` only. Remove any example dependency entries.

## 5. Main class skeleton

`DeathCamMod.java` (verify imports against the sources):

```java
package com.ayush.deathcam;

@Mod(DeathCamMod.MOD_ID)
public class DeathCamMod {
    public static final String MOD_ID = "deathcam";
    public static final Logger LOGGER = LogUtils.getLogger();

    public DeathCamMod() {
        // Mod works when installed only on the client; never require it on the server.
        ModLoadingContext.get().registerExtensionPoint(
            IExtensionPoint.DisplayTest.class,
            () -> new IExtensionPoint.DisplayTest(
                () -> IExtensionPoint.DisplayTest.IGNORESERVERONLY,
                (remote, isServer) -> true));

        ModLoadingContext.get().registerConfig(ModConfig.Type.CLIENT, DeathCamConfig.SPEC);
    }
}
```

All client-only classes (`ClientEvents`, overlays, keybinds, mixins) must be isolated so a dedicated server never loads them: use `@Mod.EventBusSubscriber(modid = DeathCamMod.MOD_ID, value = Dist.CLIENT, bus = ...)`, never reference `Minecraft` from common code.

`DeathCamConfig.java`: a `ForgeConfigSpec` with the placeholders listed in the requirements doc section 9, **defaults only, not wired up yet**.

## 6. Mixin setup (isolated step)

The requirements need three small mixins (camera override, damage-event capture, hiding original entities during replay). Forge 1.20.1 needs the Mixin toolchain added to the build:

1. Add the **MixinGradle** plugin and the Mixin annotation processor to `build.gradle`.
2. Add a `mixin { add sourceSets.main, "deathcam.refmap.json"; config "deathcam.mixins.json" }` block.
3. Declare the config to the runtime (via the `MixinConfigs` jar manifest attribute and/or run-config arguments, whichever the current Forge 1.20.1 docs specify) so it loads in both `runClient` and the built jar.
4. Create `deathcam.mixins.json`:
```json
{
  "required": true,
  "minVersion": "0.8",
  "package": "com.ayush.deathcam.mixin",
  "compatibilityLevel": "JAVA_17",
  "refmap": "deathcam.refmap.json",
  "client": ["CameraMixin", "ClientPacketListenerMixin", "EntityRenderDispatcherMixin"],
  "injectors": { "defaultRequire": 1 }
}
```
5. Create the three mixin classes as **empty** `@Mixin(...)` shells that target the right classes (`Camera`, `ClientPacketListener`, `EntityRenderDispatcher`) with no injectors yet, just to prove the pipeline.

**If Mixin setup fights back:** do not burn hours. Leave the mixin config out, finish checkpoints 2 and 3, tell the human, and continue with Phases that don't need mixins. Mixins are first needed at requirements milestone M2.

✅ **Checkpoint 2:** `./gradlew build` succeeds and produces `build/libs/deathcam-0.1.0.jar`.

## 7. Run it

```bash
./gradlew runClient
```

Confirm all of the following, then report:
- Game reaches the main menu
- **DeathCam** appears in the Mods list with the right version
- No Mixin errors in `logs/latest.log` (or the mixin step is documented as skipped)
- Load into a singleplayer world and exit cleanly
- A client config file `deathcam-client.toml` is generated in `run/config/`

✅ **Checkpoint 3:** all of the above verified.

## 8. Git hygiene

```bash
git init
```
`.gitignore` must include: `.gradle/`, `build/`, `run/`, `.idea/`, `*.iml`, `.vscode/`, `out/`, `eclipse/`, `*.log`. Commit as `chore: clean Forge 1.20.1 skeleton (deathcam)`.

✅ **Checkpoint 4:** clean tree committed, `git status` empty.

## 9. Common failures

| Symptom | Likely cause | Fix |
|---|---|---|
| `Unsupported class file major version` or toolchain errors | Wrong JDK | Point `JAVA_HOME` at JDK 17, restart terminal and Gradle daemon (`./gradlew --stop`) |
| First `runClient` takes very long | MC download and decompile | Normal (10+ min). Let it finish. |
| `Could not resolve` dependencies | Network or stale cache | `./gradlew build --refresh-dependencies` |
| Mod missing from Mods list | `mods.toml` id mismatch with `@Mod` id | `mod_id`, `@Mod(...)` and `modId` must all be `deathcam` |
| Server crashes with client class errors | Client code referenced from common code | Move into `Dist.CLIENT` subscriber classes |
| Mixin not applied | Config not declared at runtime | Recheck step 6.3; confirm refmap generated |

## 10. First prompt to paste into Antigravity

> Read `docs/01_DEATHCAM_PROJECT_SETUP.md` fully and execute it step by step. Use only `./gradlew`, never a system Gradle. Apply the reset policy in section 1 (erase ExampleMod and caches; full restart only if the stated condition is met). Stop at each checkpoint and report what you verified. Do not implement any DeathCam features yet. Once checkpoint 4 passes, read `docs/02_DEATHCAM_MOD_REQUIREMENTS.md` and propose a plan for milestone M1 without writing code.
