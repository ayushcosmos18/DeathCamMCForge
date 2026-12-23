# DeathCam Agent Rules

1. **Use the Gradle wrapper only** (`./gradlew` on macOS/Linux, `gradlew.bat` on Windows). Never invoke a separately installed system `gradle`.
2. **Java 17 only.** Verify with `java -version` before any build.
3. Use the **Forge and ForgeGradle versions already in the MDK** (Forge 1.20.1-47.4.32, ForgeGradle 7). Do not bump them.
4. **Official Mojang mappings** (`mapping_channel=official`, `mapping_version=1.20.1`).
5. Never guess class or method names. Verify against the decompiled 1.20.1 sources in the IDE's External Libraries.
6. Client-side only: keep all client classes isolated under `Dist.CLIENT` and never reference `Minecraft` from common code.
