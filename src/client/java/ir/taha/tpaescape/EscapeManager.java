package ir.taha.tpaescape;

import ir.taha.tpaescape.config.EscapeConfig;
import ir.taha.tpaescape.config.EscapeConfig.EscapeMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.Locale;

/**
 * State machine that detects TPA accept / nearby enemies and performs the escape.
 *
 * The server is always authoritative. WARP sends one movement packet (vanilla/Paper will reject
 * large jumps), STEPPED sends at most stepSize blocks per tick, and COMMAND_TP asks the server to
 * teleport the player through the configured command template.
 */
public final class EscapeManager {
    public enum State {
        IDLE,
        RUNNING,
        VERIFYING
    }

    private static final EscapeManager INSTANCE = new EscapeManager();
    private static final double NEARBY_SCAN_INTERVAL_TICKS = 10.0;

    private State state = State.IDLE;
    private EscapeMode activeMode = EscapeMode.WARP;
    private Vec3 startPos = Vec3.ZERO;
    private Vec3 targetPos = Vec3.ZERO;
    private Vec3 lastExpectedPos = null;
    private int totalSteps = 1;
    private int stepsDone = 0;
    private int verifyTicks = 0;
    private double attemptedDistance = 0.0;
    private String reason = "";

    private int nearbyCooldownTicks = 0;
    private double nearbyScanTimer = 0.0;
    private long lastAutoAcceptMillis = 0L;
    private boolean acceptingAutomatically = false;

    private boolean savedNoPhysics = false;
    private boolean noPhysicsOverridden = false;
    private int noPhysicsHoldTicks = 0;

    private EscapeManager() {
    }

    public static EscapeManager get() {
        return INSTANCE;
    }

    public State state() {
        return state;
    }

    public boolean isBusy() {
        return state != State.IDLE;
    }

    public boolean canAutoAccept() {
        return state == State.IDLE && acceptingAutomatically == false;
    }

    public String statusLine() {
        EscapeConfig cfg = EscapeConfig.get();
        if (state == State.RUNNING && activeMode == EscapeMode.STEPPED) {
            int percent = (int) Math.round(100.0 * stepsDone / Math.max(1, totalSteps));
            return "Escaping... " + percent + "% (" + (int) Math.round(attemptedDistance * stepsDone / Math.max(1, totalSteps))
                    + "/" + (int) Math.round(attemptedDistance) + " blocks)";
        }
        if (state == State.VERIFYING) {
            return "Checking teleport result...";
        }
        if (state == State.RUNNING) {
            return "Sending teleport...";
        }
        String cooldown = nearbyCooldownTicks > 0 ? " | nearby cooldown " + ceilSeconds(nearbyCooldownTicks) + "s" : "";
        return "Idle | " + (int) Math.round(cfg.distance) + " blocks | " + cfg.escapeMode.displayName()
                + " | Noclip " + (cfg.noclip ? "ON" : "OFF") + " | " + cfg.directionLabel() + cooldown;
    }

    private static int ceilSeconds(int ticks) {
        return (ticks + 19) / 20;
    }

    // ------------------------------------------------------------------
    // Events
    // ------------------------------------------------------------------

    /** Called for commands the player sends (through Fabric's ClientSendMessageEvents.COMMAND). */
    public void onCommandSent(String command) {
        if (acceptingAutomatically) {
            return;
        }
        EscapeConfig cfg = EscapeConfig.get();
        if (!cfg.autoEscapeOnTpa) {
            return;
        }
        if (cfg.isAcceptCommand(command)) {
            onTpaAccepted("TPA accepted");
        }
    }

    /** Called for incoming game/chat messages. Handles optional auto-accept of TPA requests. */
    public void onIncomingMessage(String rawMessage) {
        if (rawMessage == null || rawMessage.isEmpty()) {
            return;
        }
        EscapeConfig cfg = EscapeConfig.get();
        if (!cfg.autoEscapeOnTpa || !cfg.autoAcceptTpa || !canAutoAccept()) {
            return;
        }
        String message = rawMessage.toLowerCase(Locale.ROOT);
        for (String pattern : cfg.tpaRequestPatterns) {
            if (pattern == null || pattern.isBlank()) {
                continue;
            }
            if (message.contains(pattern.toLowerCase(Locale.ROOT))) {
                autoAcceptTpa();
                return;
            }
        }
    }

    private void autoAcceptTpa() {
        Minecraft client = Minecraft.getInstance();
        LocalPlayer player = client.player;
        if (player == null || player.connection == null || state != State.IDLE) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastAutoAcceptMillis < 2000L) {
            return;
        }
        lastAutoAcceptMillis = now;

        String command = EscapeConfig.get().acceptCommand;
        while (command.startsWith("/")) {
            command = command.substring(1);
        }
        command = command.trim();
        if (command.isEmpty()) {
            return;
        }

        acceptingAutomatically = true;
        try {
            player.connection.sendCommand(command);
        } catch (Exception e) {
            notifyPlayer(client, "Could not send /" + command + ": " + e.getMessage());
            return;
        } finally {
            acceptingAutomatically = false;
        }

        notifyPlayer(client, "TPA request detected, sent /" + command + ".");
        startEscape("TPA auto-accepted");
    }

    public void onTpaAccepted(String why) {
        if (!EscapeConfig.get().autoEscapeOnTpa) {
            return;
        }
        startEscape(why);
    }

    /** Performs the actual escape. Can also be called manually (keybind/button) even if auto toggles are off. */
    public boolean startEscape(String why) {
        Minecraft client = Minecraft.getInstance();
        LocalPlayer player = client.player;
        EscapeConfig cfg = EscapeConfig.get();
        if (player == null || client.level == null || player.connection == null) {
            return false;
        }
        if (!player.isAlive()) {
            notifyPlayer(client, "You are dead; escape cancelled.");
            return false;
        }
        if (player.isSpectator()) {
            notifyPlayer(client, "Spectator mode cannot escape.");
            return false;
        }

        // Start fresh if an escape is already running (e.g. a new TPA request).
        restoreNoPhysics(player);

        Vec3 start = player.position();
        Vec3 direction = cfg.directionVector(player.getYRot());
        Vec3 desiredTarget = start.add(direction.scale(cfg.distance));

        double minY = client.level.getMinY() + 1.0;
        double maxY = client.level.getMaxY() - 1.0;
        double clampedY = Mth.clamp(desiredTarget.y, minY, maxY);
        Vec3 target = new Vec3(desiredTarget.x, clampedY, desiredTarget.z);

        boolean pathClamped = false;
        if (!cfg.noclip && cfg.scanBlocksWhenNoclipOff) {
            Vec3 openTarget = clampToOpenPath(client.level, start, target);
            pathClamped = openTarget.distanceToSqr(target) > 1e-4;
            target = openTarget;
        }

        double actualDistance = start.distanceTo(target);
        if (actualDistance < 2.0) {
            notifyPlayer(client, "Escape blocked immediately. Enable Noclip, change direction, or increase the distance.");
            return false;
        }

        this.startPos = start;
        this.targetPos = target;
        this.lastExpectedPos = start;
        this.attemptedDistance = actualDistance;
        this.reason = why == null ? "Escape" : why;
        this.activeMode = cfg.escapeMode;
        this.nearbyCooldownTicks = Math.max(0, cfg.nearbyCooldownSeconds) * 20;
        this.nearbyScanTimer = 0.0;

        String label = cfg.directionLabel() + (pathClamped ? " (stopped at a block)" : "");

        switch (activeMode) {
            case WARP -> {
                performWarp(client, player, target, cfg);
                beginVerification(10);
                notifyPlayer(client, "Warp sent: " + fmt(actualDistance) + " blocks [" + label + "], mode=WARP"
                        + (cfg.noclip ? ", noclip=ON" : ", noclip=OFF") + ".");
            }
            case COMMAND_TP -> {
                String command = buildCommand(cfg.commandTemplate, target);
                try {
                    player.connection.sendCommand(command);
                } catch (Exception e) {
                    notifyPlayer(client, "Could not send /" + command + ": " + e.getMessage());
                    state = State.IDLE;
                    return false;
                }
                beginVerification(40);
                notifyPlayer(client, "Server teleport requested: /" + command + " [" + label + "].");
            }
            case STEPPED -> {
                double step = Math.max(1.0, Math.min(9.5, cfg.stepSize));
                this.totalSteps = Math.max(1, (int) Math.ceil(actualDistance / step));
                this.stepsDone = 0;
                this.verifyTicks = 0;
                this.state = State.RUNNING;
                if (cfg.noclip) {
                    enableNoPhysics(player);
                }
                notifyPlayer(client, "Escaping " + fmt(actualDistance) + " blocks [" + label + "] in "
                        + totalSteps + " steps (" + fmt(step) + "/tick)" + (cfg.noclip ? ", noclip=ON." : "."));
                // First step happens this tick, immediately after this method returns.
            }
        }
        return true;
    }

    // ------------------------------------------------------------------
    // Per-tick processing (END_CLIENT_TICK)
    // ------------------------------------------------------------------

    public void tick(Minecraft client) {
        LocalPlayer player = client.player;
        if (player == null || client.level == null) {
            state = State.IDLE;
            noPhysicsHoldTicks = 0;
            noPhysicsOverridden = false;
            return;
        }

        if (nearbyCooldownTicks > 0) {
            nearbyCooldownTicks--;
        }
        if (noPhysicsHoldTicks > 0) {
            noPhysicsHoldTicks--;
            if (noPhysicsHoldTicks == 0 && state != State.RUNNING) {
                restoreNoPhysics(player);
            }
        }

        switch (state) {
            case RUNNING -> tickRunning(client, player);
            case VERIFYING -> tickVerifying(client, player);
            case IDLE -> tickIdle(client, player);
        }
    }

    private void tickRunning(Minecraft client, LocalPlayer player) {
        EscapeConfig cfg = EscapeConfig.get();
        if (!player.isAlive()) {
            cancelEscape(client, player, "Escape cancelled (player died).");
            return;
        }
        if (activeMode != EscapeMode.STEPPED) {
            beginVerification(activeMode == EscapeMode.COMMAND_TP ? 40 : 10);
            return;
        }

        // If the server pulled us back to an older position, stop fighting it.
        if (lastExpectedPos != null && player.position().distanceToSqr(lastExpectedPos) > 9.0) {
            state = State.IDLE;
            verifyTicks = 0;
            if (cfg.noclip) {
                noPhysicsHoldTicks = 10;
            } else {
                restoreNoPhysics(player);
            }
            notifyPlayer(client, "Server rejected the movement (rubberband). Try COMMAND_TP mode with OP, or install the server add-on.");
            return;
        }

        if (stepsDone >= totalSteps) {
            completeStepped(client, player);
            return;
        }

        stepsDone++;
        double progress = (double) stepsDone / totalSteps;
        Vec3 next = startPos.add(targetPos.subtract(startPos).scale(progress));

        if (cfg.noclip) {
            enableNoPhysics(player);
        }
        player.setPos(next.x, next.y, next.z);
        player.setOldPosAndRot();
        player.setDeltaMovement(Vec3.ZERO);
        player.setOnGround(false);
        player.resetFallDistance();
        lastExpectedPos = next;
        player.connection.send(new ServerboundMovePlayerPacket.PosRot(
                next.x, next.y, next.z, player.getYRot(), player.getXRot(), false, false
        ));

        if (stepsDone >= totalSteps) {
            completeStepped(client, player);
        } else if (stepsDone % 10 == 0) {
            int percent = (int) Math.round(100.0 * stepsDone / totalSteps);
            player.displayClientMessage(Component.literal("Escaping... " + percent + "%"), true);
        }
    }

    private void completeStepped(Minecraft client, LocalPlayer player) {
        EscapeConfig cfg = EscapeConfig.get();
        if (cfg.noclip) {
            noPhysicsHoldTicks = 10;
        }
        beginVerification(10);
        notifyPlayer(client, "Escape movement finished: " + fmt(attemptedDistance) + " blocks. Verifying...");
    }

    private void tickVerifying(Minecraft client, LocalPlayer player) {
        if (verifyTicks > 0) {
            verifyTicks--;
        }
        if (verifyTicks > 0) {
            return;
        }
        EscapeConfig cfg = EscapeConfig.get();
        double allowed = Math.max(24.0, attemptedDistance * 0.5);
        double offBy = Math.sqrt(player.position().distanceToSqr(targetPos));
        state = State.IDLE;

        if (offBy > allowed) {
            notifyPlayer(client, "Server rejected the escape (still " + fmt(offBy) + " blocks from target). "
                    + "Use COMMAND_TP (/tp) with OP, install the server add-on, or lower expectations for client-only movement.");
        } else {
            notifyPlayer(client, "Escape complete: " + fmt(attemptedDistance) + " blocks from the trigger point ("
                    + reason + ").");
        }
        if (noPhysicsHoldTicks > 0 && cfg.noclip) {
            // noPhysics is restored by the hold timer once it reaches zero.
        } else {
            restoreNoPhysics(player);
        }
    }

    private void tickIdle(Minecraft client, LocalPlayer player) {
        EscapeConfig cfg = EscapeConfig.get();
        if (!cfg.escapeOnNearby || nearbyCooldownTicks > 0) {
            return;
        }
        nearbyScanTimer += 1.0;
        if (nearbyScanTimer < NEARBY_SCAN_INTERVAL_TICKS) {
            return;
        }
        nearbyScanTimer = 0.0;

        double radiusSq = cfg.triggerRadius * cfg.triggerRadius;
        AbstractClientPlayer nearest = null;
        double nearestSq = Double.MAX_VALUE;
        for (AbstractClientPlayer other : client.level.players()) {
            if (other == player) {
                continue;
            }
            if (cfg.ignoreSpectators && other.isSpectator()) {
                continue;
            }
            if (!other.isAlive()) {
                continue;
            }
            double dSq = other.distanceToSqr(player);
            if (dSq <= radiusSq && dSq < nearestSq) {
                nearestSq = dSq;
                nearest = other;
            }
        }

        if (nearest != null) {
            startEscape("Nearby player " + nearest.getName().getString() + " (" + fmt(Math.sqrt(nearestSq)) + " blocks)");
        }
    }

    private void cancelEscape(Minecraft client, LocalPlayer player, String message) {
        state = State.IDLE;
        verifyTicks = 0;
        restoreNoPhysics(player);
        notifyPlayer(client, message);
    }

    private void beginVerification(int ticks) {
        state = State.VERIFYING;
        verifyTicks = Math.max(1, ticks);
    }

    // ------------------------------------------------------------------
    // Movement helpers
    // ------------------------------------------------------------------

    private void performWarp(Minecraft client, LocalPlayer player, Vec3 target, EscapeConfig cfg) {
        if (cfg.noclip) {
            enableNoPhysics(player);
            noPhysicsHoldTicks = 10;
        }
        player.setPos(target.x, target.y, target.z);
        player.setOldPosAndRot();
        player.setDeltaMovement(Vec3.ZERO);
        player.setOnGround(false);
        player.resetFallDistance();
        lastExpectedPos = target;
        player.connection.send(new ServerboundMovePlayerPacket.PosRot(
                target.x, target.y, target.z, player.getYRot(), player.getXRot(), false, false
        ));
    }

    private String buildCommand(String template, Vec3 target) {
        String cmd = template
                .replace("{x}", coord(target.x))
                .replace("{y}", coord(target.y))
                .replace("{z}", coord(target.z))
                .trim();
        while (cmd.startsWith("/")) {
            cmd = cmd.substring(1);
        }
        return cmd;
    }

    private static String coord(double v) {
        return String.format(Locale.ROOT, "%.2f", v);
    }

    /**
     * Walks from start to target in 0.25-block samples and truncates at the first loaded block
     * that has a collision shape. Unloaded chunks are treated as open because the client has no
     * block data for them.
     */
    private Vec3 clampToOpenPath(ClientLevel level, Vec3 start, Vec3 target) {
        Vec3 delta = target.subtract(start);
        double length = delta.length();
        if (length < 1e-3) {
            return start;
        }
        Vec3 dir = delta.scale(1.0 / length);
        for (double d = 0.75; d <= length; d += 0.25) {
            Vec3 p = start.add(dir.scale(d));
            BlockPos pos = new BlockPos(Mth.floor(p.x), Mth.floor(p.y), Mth.floor(p.z));
            if (!level.hasChunkAt(pos)) {
                continue;
            }
            BlockState state = level.getBlockState(pos);
            if (!state.getCollisionShape(level, pos).isEmpty()) {
                double safe = Math.max(0.0, d - 0.75);
                return start.add(dir.scale(safe));
            }
        }
        return target;
    }

    /** Turns noclip on for the escape and remembers the player's original setting once. */
    private void enableNoPhysics(LocalPlayer player) {
        if (!noPhysicsOverridden) {
            savedNoPhysics = player.noPhysics;
            noPhysicsOverridden = true;
        }
        player.noPhysics = true;
    }

    /** Restores the player's original noclip state if this mod changed it. */
    private void restoreNoPhysics(LocalPlayer player) {
        if (noPhysicsOverridden) {
            player.noPhysics = savedNoPhysics;
            noPhysicsOverridden = false;
        }
        noPhysicsHoldTicks = 0;
    }

    private void notifyPlayer(Minecraft client, String message) {
        if (client.player == null) {
            return;
        }
        if (EscapeConfig.get().notifyInChat) {
            client.player.displayClientMessage(Component.literal("[TPA Escape] " + message), false);
        }
    }

    private static String fmt(double value) {
        if (Math.abs(value - Math.rint(value)) < 0.05) {
            return Long.toString(Math.round(value));
        }
        return String.format(Locale.ROOT, "%.1f", value);
    }
}
