package com.ayush.deathcam.director;

import com.ayush.deathcam.DeathCamMod;
import com.ayush.deathcam.analysis.DeathContext;
import com.ayush.deathcam.config.DeathCamConfig;
import com.ayush.deathcam.director.shots.ChaserShot;
import com.ayush.deathcam.director.shots.CreeperShot;
import com.ayush.deathcam.director.shots.FallbackOrbitShot;
import com.ayush.deathcam.director.shots.ProjectileChaseShot;
import com.ayush.deathcam.playback.ReplaySession;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

/**
 * Owns the active Shot, looping playback timing, camera mode, and CameraRig.
 * Loops continuously until the user chooses to Respawn or exit to Title.
 */
public final class CinematicDirector {
    public enum CameraMode {
        AUTO("Auto"),
        ORBIT_PLAYER("Player"),
        ORBIT_KILLER("Killer"),
        BYSTANDER("Witness");

        private final String label;

        CameraMode(String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }

        public CameraMode next() {
            CameraMode[] values = values();
            return values[(ordinal() + 1) % values.length];
        }
    }

    private final CameraRig cameraRig = new CameraRig();
    private Shot activeShot;
    private DeathContext context;
    private long lastFrameNano;
    private double shotElapsedSeconds;
    private double totalElapsedSeconds;
    private double maxDurationSeconds;
    private CameraMode cameraMode = CameraMode.AUTO;
    private double orbitAngleRad = 0.0;
    private boolean finished = false;
    private int currentBystanderId = -1;
    private int bystanderIndex = 0;
    private String bystanderName = "";

    public void start(DeathContext context, ReplaySession session) {
        this.context = context;
        this.maxDurationSeconds = DeathCamConfig.MAX_CINEMATIC_SECONDS.get();
        this.cameraMode = CameraMode.AUTO;
        this.cameraRig.reset();
        this.activeShot = selectShot(context, session);
        this.lastFrameNano = System.nanoTime();
        this.shotElapsedSeconds = 0.0;
        this.totalElapsedSeconds = 0.0;
        this.orbitAngleRad = 0.0;
        this.currentBystanderId = -1;
        this.bystanderIndex = 0;
        this.bystanderName = "";
        this.finished = false;

        DeathCamMod.LOGGER.info(
                "[DeathCam] Starting shot={} for killerType={} (looping until user respawns/exits)",
                activeShot.getClass().getSimpleName(), context.killerType()
        );
    }

    public void restart(ReplaySession session) {
        if (context == null) {
            return;
        }
        session.setPaused(false);
        this.shotElapsedSeconds = 0.0;
        this.cameraRig.reset();
        this.activeShot = selectShot(context, session);
        this.lastFrameNano = System.nanoTime();
    }

    public void cycleCameraMode() {
        this.cameraMode = this.cameraMode.next();
    }

    public void nextBystander(ReplaySession session) {
        var candidates = session.getNearbyBystanderIds(16.0);
        if (candidates.isEmpty()) {
            this.currentBystanderId = -1;
            this.bystanderName = "";
            this.cameraMode = CameraMode.ORBIT_PLAYER;
            return;
        }
        this.bystanderIndex = (this.bystanderIndex + 1) % candidates.size();
        this.currentBystanderId = candidates.get(this.bystanderIndex);
        this.bystanderName = session.getEntityTypeName(this.currentBystanderId);
        this.cameraMode = CameraMode.BYSTANDER;
        this.cameraRig.reset();
    }

    public CameraMode getCameraMode() {
        return cameraMode;
    }

    private Shot selectShot(DeathContext context, ReplaySession session) {
        return switch (context.killerType()) {
            case PROJECTILE -> {
                if (session.hasEntity(context.directEntityId()) || session.hasEntity(context.killerEntityId())) {
                    yield new ProjectileChaseShot(context, session);
                }
                yield new FallbackOrbitShot(context, Math.min(7.0, maxDurationSeconds));
            }
            case CREEPER -> {
                if (session.hasEntity(context.killerEntityId())) {
                    yield new CreeperShot(context, session);
                }
                yield new FallbackOrbitShot(context, Math.min(7.0, maxDurationSeconds));
            }
            case CHASER, PLAYER -> {
                if (session.hasEntity(context.killerEntityId())) {
                    yield new ChaserShot(context, session);
                }
                yield new FallbackOrbitShot(context, Math.min(7.0, maxDurationSeconds));
            }
            default -> new FallbackOrbitShot(context, Math.min(7.0, maxDurationSeconds));
        };
    }

    public void updateFrame(ClientLevel level, LocalPlayer localPlayer, ReplaySession session) {
        if (activeShot == null || finished) {
            return;
        }
        long now = System.nanoTime();
        double delta = (now - lastFrameNano) / 1_000_000_000.0;
        delta = Math.min(delta, 0.1);
        lastFrameNano = now;
        totalElapsedSeconds += delta;

        if (!session.isPaused()) {
            shotElapsedSeconds += delta;
        }

        if (cameraMode == CameraMode.AUTO) {
            activeShot.update(shotElapsedSeconds, delta, cameraRig, session, level);
            // Seamlessly loop the shot when it finishes so the player can keep watching
            if (!session.isPaused() && activeShot.isFinished(shotElapsedSeconds)) {
                shotElapsedSeconds = 0.0;
                cameraRig.reset();
                activeShot = selectShot(context, session);
            }
        } else if (cameraMode == CameraMode.BYSTANDER) {
            // Fun over-the-shoulder "reaction" angle from a nearby animal/entity watching you die!
            session.advance(delta, 0.35);
            double tick = session.getReplayTick();

            if (currentBystanderId < 0) {
                var candidates = session.getNearbyBystanderIds(16.0);
                if (!candidates.isEmpty()) {
                    currentBystanderId = candidates.get(0);
                    bystanderName = session.getEntityTypeName(currentBystanderId);
                }
            }

            Vec3 playerPos = session.getInterpolatedPos(session.getLocalPlayerId(), tick);
            if (playerPos == null && context != null) {
                playerPos = context.deathPos();
            }
            Vec3 bystanderPos = session.getInterpolatedPos(currentBystanderId, tick);
            if (bystanderPos != null && playerPos != null) {
                // Classic cinematic two-shot framing BOTH the witness and the player together
                Vec3 toPlayer = playerPos.subtract(bystanderPos);
                double dist = Math.max(0.5, toPlayer.horizontalDistance());
                Vec3 dir = toPlayer.horizontalDistanceSqr() > 1e-4
                        ? new Vec3(toPlayer.x, 0.0, toPlayer.z).normalize()
                        : new Vec3(1.0, 0.0, 0.0);
                Vec3 side = new Vec3(-dir.z, 0.0, dir.x);

                Vec3 mid = bystanderPos.lerp(playerPos, 0.5).add(0.0, 0.95, 0.0);
                double sideDist = Math.max(4.5, dist * 0.85 + 2.8);
                double height = Math.min(4.2, 1.6 + dist * 0.14);

                Vec3 desired = mid.add(side.scale(sideDist)).subtract(dir.scale(0.8)).add(0.0, height, 0.0);
                float wideFov = dist > 9.0 ? 8.0f : 2.0f;
                cameraRig.setFovOffset(wideFov);
                cameraRig.steerToward(level, desired, mid, 1.2f, delta, 6.5);
            } else if (playerPos != null) {
                orbitAngleRad += delta * 0.45;
                Vec3 desired = playerPos.add(Math.cos(orbitAngleRad) * 4.2, 2.2, Math.sin(orbitAngleRad) * 4.2);
                cameraRig.setFovOffset(-2.0f);
                cameraRig.steerToward(level, desired, playerPos.add(0.0, 0.9, 0.0), 0.0f, delta, 7.0);
            }
        } else {
            // Free orbit around player or killer while replay continues/pauses
            session.advance(delta, 0.35);
            orbitAngleRad += delta * 0.45;
            double tick = session.getReplayTick();

            Vec3 focus;
            if (cameraMode == CameraMode.ORBIT_KILLER && context != null && context.killerEntityId() >= 0) {
                Vec3 kPos = session.getInterpolatedPos(context.killerEntityId(), tick);
                focus = (kPos != null ? kPos : context.focusPos()).add(0.0, 1.0, 0.0);
            } else {
                Vec3 pPos = session.getInterpolatedPos(session.getLocalPlayerId(), tick);
                focus = (pPos != null ? pPos : context.deathPos()).add(0.0, 0.9, 0.0);
            }

            double radius = 4.2;
            Vec3 desired = focus.add(Math.cos(orbitAngleRad) * radius, 1.6, Math.sin(orbitAngleRad) * radius);
            cameraRig.setFovOffset(-2.0f);
            cameraRig.steerToward(level, desired, focus, 0.0f, delta, 8.0);
        }

        session.updateGhosts(level, localPlayer);
    }

    public void stop() {
        activeShot = null;
        context = null;
        finished = true;
        cameraRig.reset();
    }

    public boolean isFinished() {
        return finished;
    }

    public CameraRig getCameraRig() {
        return cameraRig;
    }

    public double getElapsedSeconds() {
        return totalElapsedSeconds;
    }

    public double getShotElapsedSeconds() {
        return shotElapsedSeconds;
    }

    public DeathContext getContext() {
        return context;
    }

    public String getShotName() {
        if (cameraMode == CameraMode.BYSTANDER && !bystanderName.isEmpty()) {
            return "Witness: " + bystanderName;
        }
        if (cameraMode != CameraMode.AUTO) {
            return "Orbit: " + cameraMode.getLabel();
        }
        return activeShot != null ? activeShot.getClass().getSimpleName() : "";
    }
}
