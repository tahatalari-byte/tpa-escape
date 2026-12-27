package ir.taha.tpaescape.addon;

import java.util.List;
import java.util.Locale;

import meteordevelopment.meteorclient.events.game.ReceiveMessageEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.DoubleSetting;
import meteordevelopment.meteorclient.settings.EnumSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.KeybindSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.settings.StringListSetting;
import meteordevelopment.meteorclient.settings.StringSetting;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.misc.Keybind;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.block.BlockState;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import org.lwjgl.glfw.GLFW;

/**
 * TPA Escape as a Meteor Client module.
 *
 * Detects TPA accepts (manual or auto-accepted) and nearby players, then moves the player
 * away in the configured direction(s). The server stays authoritative: WARP sends a single
 * movement packet, STEPPED walks up to step-size blocks per tick and COMMAND_TP asks the
 * server to teleport the player. NOCLIP disables client-side collisions while escaping.
 */
public class TpaEscapeModule extends Module {
    public enum EscapeMode {
        WARP("Warp packet (instant)"),
        STEPPED("Stepped burst"),
        COMMAND_TP("Server command (/tp)");

        private final String label;

        EscapeMode(String label) {
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    private enum State {
        IDLE,
        RUNNING,
        VERIFYING
    }

    private static final double NEARBY_SCAN_INTERVAL_TICKS = 10.0;

    // ------------------------------------------------------------------
    // Settings
    // ------------------------------------------------------------------

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgEscape = settings.createGroup("Escape");
    private final SettingGroup sgDirections = settings.createGroup("Directions");
    private final SettingGroup sgTpa = settings.createGroup("TPA Detection");

    // General
    private final Setting<Boolean> autoEscapeOnTpa = sgGeneral.add(new BoolSetting.Builder()
            .name("auto-escape-on-tpa")
            .description("Escape automatically when you accept a TPA request.")
            .defaultValue(true)
            .build());

    private final Setting<Boolean> autoAcceptTpa = sgGeneral.add(new BoolSetting.Builder()
            .name("auto-accept-tpa")
            .description("Accept incoming TPA requests automatically, then escape. Works only while auto-escape-on-tpa is ON.")
            .defaultValue(true)
            .build());

    private final Setting<Boolean> escapeOnNearby = sgGeneral.add(new BoolSetting.Builder()
            .name("escape-on-nearby-player")
            .description("Escape automatically when another player comes within trigger-radius blocks.")
            .defaultValue(true)
            .build());

    private final Setting<Double> triggerRadius = sgGeneral.add(new DoubleSetting.Builder()
            .name("trigger-radius")
            .description("Escape when another player is this many blocks away (3D distance).")
            .defaultValue(100.0)
            .min(10.0)
            .max(250.0)
            .sliderRange(10.0, 250.0)
            .build());

    private final Setting<Integer> nearbyCooldownSeconds = sgGeneral.add(new IntSetting.Builder()
            .name("nearby-cooldown")
            .description("Seconds to wait after an escape before nearby-player detection can trigger again.")
            .defaultValue(6)
            .min(0)
            .max(120)
            .sliderRange(0, 60)
            .build());

    private final Setting<Boolean> ignoreSpectators = sgGeneral.add(new BoolSetting.Builder()
            .name("ignore-spectators")
            .description("Ignore spectators when scanning for nearby players.")
            .defaultValue(true)
            .build());

    private final Setting<Boolean> notifyInChat = sgGeneral.add(new BoolSetting.Builder()
            .name("notify-in-chat")
            .description("Show escape progress and results in chat.")
            .defaultValue(true)
            .build());

    // Escape
    private final Setting<EscapeMode> escapeMode = sgEscape.add(new EnumSetting.Builder<EscapeMode>()
            .name("mode")
            .description("WARP sends one movement packet, STEPPED moves in small per-tick steps, COMMAND_TP runs command-template on the server.")
            .defaultValue(EscapeMode.WARP)
            .build());

    private final Setting<Double> distance = sgEscape.add(new DoubleSetting.Builder()
            .name("distance")
            .description("How many blocks to escape (100 - 2000).")
            .defaultValue(400.0)
            .min(100.0)
            .max(2000.0)
            .sliderMax(1200.0)
            .build());

    private final Setting<Double> stepSize = sgEscape.add(new DoubleSetting.Builder()
            .name("step-size")
            .description("Blocks per tick in STEPPED mode (vanilla servers allow up to about 10).")
            .defaultValue(8.0)
            .min(1.0)
            .max(9.5)
            .sliderRange(1.0, 9.5)
            .build());

    private final Setting<Boolean> noclip = sgEscape.add(new BoolSetting.Builder()
            .name("noclip")
            .description("Disable block collisions while escaping so you can pass through blocks.")
            .defaultValue(true)
            .build());

    private final Setting<Boolean> scanBlocksWhenNoclipOff = sgEscape.add(new BoolSetting.Builder()
            .name("stop-at-blocks")
            .description("When noclip is OFF, stop the escape before the first block on the way.")
            .defaultValue(true)
            .build());

    private final Setting<String> commandTemplate = sgEscape.add(new StringSetting.Builder()
            .name("command-template")
            .description("Command used in COMMAND_TP mode. {x} {y} {z} are replaced with target coordinates.")
            .defaultValue("tp @s {x} {y} {z}")
            .build());

    private final Setting<Keybind> manualEscapeKey = sgEscape.add(new KeybindSetting.Builder()
            .name("manual-escape-key")
            .description("Press to escape right now in the selected direction (works while the module is ON).")
            .defaultValue(Keybind.fromKey(GLFW.GLFW_KEY_G))
            .action(this::manualEscape)
            .build());

    // Directions (relative to where the player is facing)
    private final Setting<Boolean> dirForward = sgDirections.add(new BoolSetting.Builder()
            .name("forward")
            .description("Move in the direction you are facing.")
            .defaultValue(true)
            .build());

    private final Setting<Boolean> dirBackward = sgDirections.add(new BoolSetting.Builder()
            .name("backward")
            .description("Move opposite to the direction you are facing.")
            .defaultValue(false)
            .build());

    private final Setting<Boolean> dirLeft = sgDirections.add(new BoolSetting.Builder()
            .name("left")
            .description("Strafe left.")
            .defaultValue(false)
            .build());

    private final Setting<Boolean> dirRight = sgDirections.add(new BoolSetting.Builder()
            .name("right")
            .description("Strafe right.")
            .defaultValue(false)
            .build());

    private final Setting<Boolean> dirUp = sgDirections.add(new BoolSetting.Builder()
            .name("up")
            .description("Move upward (the Y target is clamped to the world height).")
            .defaultValue(false)
            .build());

    private final Setting<Boolean> dirDown = sgDirections.add(new BoolSetting.Builder()
            .name("down")
            .description("Move downward (the Y target is clamped to the world height).")
            .defaultValue(false)
            .build());

    // TPA detection
    private final Setting<String> acceptCommand = sgTpa.add(new StringSetting.Builder()
            .name("accept-command")
            .description("The command sent when auto-accept-tpa is ON (without the leading slash).")
            .defaultValue("tpaccept")
            .build());

    private final Setting<List<String>> acceptCommandAliases = sgTpa.add(new StringListSetting.Builder()
            .name("accept-command-aliases")
            .description("Commands that count as accepting a TPA and trigger the escape when you send them.")
            .defaultValue("tpaccept", "tpyes", "tpaaccept", "tp yes")
            .build());

    private final Setting<List<String>> tpaRequestPatterns = sgTpa.add(new StringListSetting.Builder()
            .name("tpa-request-patterns")
            .description("Chat text fragments (case-insensitive) that mark an incoming TPA request for auto-accept.")
            .defaultValue(
                    "has requested to teleport to you",
                    "wants to teleport to you",
                    "would like to teleport to you",
                    "requested to teleport to your location",
                    "requesting to teleport to you",
                    "درخواست تلپورت به شما",
                    "درخواست تله\u200cپورت به شما",
                    "درخواست کرده به شما تلپورت کند",
                    "درخواست کرده به شما تله\u200cپورت کند",
                    "می\u200cخواهد به شما تلپورت کند",
                    "می\u200cخواهد به شما تله\u200cپورت کند"
            )
            .build());

    // ------------------------------------------------------------------
    // Runtime state
    // ------------------------------------------------------------------

    private State state = State.IDLE;
    private EscapeMode activeMode = EscapeMode.WARP;
    private Vec3d startPos = Vec3d.ZERO;
    private Vec3d targetPos = Vec3d.ZERO;
    private Vec3d lastExpectedPos = null;
    private int totalSteps = 1;
    private int stepsDone = 0;
    private int verifyTicks = 0;
    private double attemptedDistance = 0.0;
    private String reason = "";

    private int nearbyCooldownTicks = 0;
    private double nearbyScanTimer = 0.0;
    private long lastAutoAcceptMillis = 0L;
    private boolean acceptingAutomatically = false;

    private boolean savedNoclip = false;
    private boolean noclipOverridden = false;
    private int noclipHoldTicks = 0;

    public TpaEscapeModule() {
        super(TpaEscapeAddon.CATEGORY, "tpa-escape", "Auto-escapes when a TPA is accepted or another player comes within range.");
    }

    // ------------------------------------------------------------------
    // Module lifecycle
    // ------------------------------------------------------------------

    @Override
    public void onActivate() {
        state = State.IDLE;
        verifyTicks = 0;
        stepsDone = 0;
        nearbyScanTimer = 0.0;
        nearbyCooldownTicks = 0;
        acceptingAutomatically = false;
        lastExpectedPos = null;
    }

    @Override
    public void onDeactivate() {
        if (mc.player != null) restoreNoclip(mc.player);
        state = State.IDLE;
        verifyTicks = 0;
        stepsDone = 0;
        noclipHoldTicks = 0;
        acceptingAutomatically = false;
        lastExpectedPos = null;
    }

    // ------------------------------------------------------------------
    // Events
    // ------------------------------------------------------------------

    @EventHandler
    private void onTick(TickEvent.Post event) {
        tick();
    }

    @EventHandler
    private void onReceiveMessage(ReceiveMessageEvent event) {
        if (!isActive() || mc.player == null || mc.world == null) return;
        if (!autoEscapeOnTpa.get() || !autoAcceptTpa.get() || !canAutoAccept()) return;

        Text message = event.getMessage();
        if (message == null) return;
        String raw = message.getString();
        if (raw == null || raw.isEmpty()) return;

        String lower = raw.toLowerCase(Locale.ROOT);
        // "/tpahere" style requests ask YOU to teleport to them; accepting those is not a TPA to us.
        if (lower.contains("that you teleport to them")) return;

        for (String pattern : tpaRequestPatterns.get()) {
            if (pattern == null || pattern.isBlank()) continue;
            if (lower.contains(pattern.toLowerCase(Locale.ROOT))) {
                autoAcceptTpa();
                return;
            }
        }
    }

    /** Called by the addon when the player (or this module) sends a command. */
    public void onCommandSent(String rawCommand) {
        if (!isActive() || acceptingAutomatically) return;
        if (!autoEscapeOnTpa.get()) return;
        if (isAcceptCommand(rawCommand)) startEscape("TPA accepted");
    }

    private void manualEscape() {
        if (!isActive()) return;
        startEscape("Manual escape");
    }

    // ------------------------------------------------------------------
    // TPA handling
    // ------------------------------------------------------------------

    private boolean canAutoAccept() {
        return state == State.IDLE && !acceptingAutomatically;
    }

    private void autoAcceptTpa() {
        ClientPlayerEntity player = mc.player;
        if (player == null || player.networkHandler == null || state != State.IDLE) return;

        long now = System.currentTimeMillis();
        if (now - lastAutoAcceptMillis < 2000L) return;
        lastAutoAcceptMillis = now;

        String command = normalizeCommand(acceptCommand.get());
        if (command.isEmpty()) return;

        acceptingAutomatically = true;
        try {
            player.networkHandler.sendChatCommand(command);
        } catch (Exception e) {
            notifyPlayer("Could not send /" + command + ": " + e.getMessage());
            return;
        } finally {
            acceptingAutomatically = false;
        }

        notifyPlayer("TPA request detected, sent /" + command + ".");
        startEscape("TPA auto-accepted");
    }

    private boolean isAcceptCommand(String rawCommand) {
        if (rawCommand == null) return false;
        String cleaned = normalizeCommand(rawCommand).toLowerCase(Locale.ROOT);
        if (cleaned.isEmpty()) return false;

        String first = cleaned.split("\\s+", 2)[0];
        for (String alias : acceptCommandAliases.get()) {
            if (alias == null || alias.isBlank()) continue;
            String a = normalizeCommand(alias).toLowerCase(Locale.ROOT);
            if (a.isEmpty()) continue;
            if (first.equals(a) || cleaned.equals(a)) return true;
        }
        return false;
    }

    private static String normalizeCommand(String raw) {
        String command = raw == null ? "" : raw.trim();
        while (command.startsWith("/")) {
            command = command.substring(1).trim();
        }
        return command;
    }

    // ------------------------------------------------------------------
    // Escape state machine
    // ------------------------------------------------------------------

    private boolean startEscape(String why) {
        ClientPlayerEntity player = mc.player;
        if (player == null || mc.world == null || player.networkHandler == null) return false;

        if (!player.isAlive()) {
            notifyPlayer("You are dead; escape cancelled.");
            return false;
        }
        if (player.isSpectator()) {
            notifyPlayer("Spectator mode cannot escape.");
            return false;
        }

        // Start fresh if an escape is already running (e.g. a new TPA request).
        restoreNoclip(player);

        Vec3d start = player.getEntityPos();
        Vec3d direction = directionVector(player.getYaw());
        Vec3d desiredTarget = start.add(direction.multiply(distance.get()));

        double minY = mc.world.getBottomY() + 1.0;
        double maxY = mc.world.getBottomY() + mc.world.getHeight() - 2.0;
        double clampedY = MathHelper.clamp(desiredTarget.y, minY, maxY);
        if (maxY < minY) clampedY = desiredTarget.y;
        Vec3d target = new Vec3d(desiredTarget.x, clampedY, desiredTarget.z);

        boolean pathClamped = false;
        if (!noclip.get() && scanBlocksWhenNoclipOff.get()) {
            Vec3d openTarget = clampToOpenPath(mc.world, start, target);
            pathClamped = openTarget.squaredDistanceTo(target) > 1e-4;
            target = openTarget;
        }

        double actualDistance = start.distanceTo(target);
        if (actualDistance < 2.0) {
            notifyPlayer("Escape blocked immediately. Enable noclip, change direction, or increase the distance.");
            return false;
        }

        this.startPos = start;
        this.targetPos = target;
        this.lastExpectedPos = start;
        this.attemptedDistance = actualDistance;
        this.reason = why == null ? "Escape" : why;
        this.activeMode = escapeMode.get();
        this.nearbyCooldownTicks = Math.max(0, nearbyCooldownSeconds.get()) * 20;
        this.nearbyScanTimer = 0.0;

        String label = directionLabel() + (pathClamped ? " (stopped at a block)" : "");

        switch (activeMode) {
            case WARP -> {
                performWarp(player, target);
                beginVerification(10);
                notifyPlayer("Warp sent: " + fmt(actualDistance) + " blocks [" + label + "], mode=WARP"
                        + (noclip.get() ? ", noclip=ON" : ", noclip=OFF") + ".");
            }
            case COMMAND_TP -> {
                String command = buildCommand(commandTemplate.get(), target);
                try {
                    player.networkHandler.sendChatCommand(command);
                } catch (Exception e) {
                    notifyPlayer("Could not send /" + command + ": " + e.getMessage());
                    state = State.IDLE;
                    return false;
                }
                beginVerification(40);
                notifyPlayer("Server teleport requested: /" + command + " [" + label + "].");
            }
            case STEPPED -> {
                double step = Math.max(1.0, Math.min(9.5, stepSize.get()));
                this.totalSteps = Math.max(1, (int) Math.ceil(actualDistance / step));
                this.stepsDone = 0;
                this.verifyTicks = 0;
                this.state = State.RUNNING;
                if (noclip.get()) enableNoclip(player);
                notifyPlayer("Escaping " + fmt(actualDistance) + " blocks [" + label + "] in " + totalSteps
                        + " steps (" + fmt(step) + "/tick)" + (noclip.get() ? ", noclip=ON." : "."));
            }
        }

        return true;
    }

    private void tick() {
        ClientPlayerEntity player = mc.player;
        if (player == null || mc.world == null) {
            state = State.IDLE;
            noclipHoldTicks = 0;
            noclipOverridden = false;
            return;
        }

        if (nearbyCooldownTicks > 0) nearbyCooldownTicks--;
        if (noclipHoldTicks > 0) {
            noclipHoldTicks--;
            if (noclipHoldTicks == 0 && state != State.RUNNING) restoreNoclip(player);
        }

        switch (state) {
            case RUNNING -> tickRunning(player);
            case VERIFYING -> tickVerifying(player);
            case IDLE -> tickIdle(player);
        }
    }

    private void tickRunning(ClientPlayerEntity player) {
        if (!player.isAlive()) {
            cancelEscape(player, "Escape cancelled (player died).");
            return;
        }
        if (activeMode != EscapeMode.STEPPED) {
            beginVerification(activeMode == EscapeMode.COMMAND_TP ? 40 : 10);
            return;
        }

        // If the server pulled us back to an older position, stop fighting it.
        if (lastExpectedPos != null && player.getEntityPos().squaredDistanceTo(lastExpectedPos) > 9.0) {
            state = State.IDLE;
            verifyTicks = 0;
            if (noclip.get()) noclipHoldTicks = 10;
            else restoreNoclip(player);
            notifyPlayer("Server rejected the movement (rubberband). Try COMMAND_TP mode with OP, or install the server add-on.");
            return;
        }

        if (stepsDone >= totalSteps) {
            completeStepped(player);
            return;
        }

        stepsDone++;
        double progress = (double) stepsDone / totalSteps;
        Vec3d next = startPos.add(targetPos.subtract(startPos).multiply(progress));

        if (noclip.get()) enableNoclip(player);
        movePlayer(player, next);
        lastExpectedPos = next;

        if (stepsDone >= totalSteps) {
            completeStepped(player);
        } else if (stepsDone % 10 == 0) {
            int percent = (int) Math.round(100.0 * stepsDone / totalSteps);
            player.sendMessage(Text.literal("Escaping... " + percent + "%"), true);
        }
    }

    private void completeStepped(ClientPlayerEntity player) {
        if (noclip.get()) noclipHoldTicks = 10;
        beginVerification(10);
        notifyPlayer("Escape movement finished: " + fmt(attemptedDistance) + " blocks. Verifying...");
    }

    private void tickVerifying(ClientPlayerEntity player) {
        if (verifyTicks > 0) verifyTicks--;
        if (verifyTicks > 0) return;

        double allowed = Math.max(24.0, attemptedDistance * 0.5);
        double offBy = Math.sqrt(player.getEntityPos().squaredDistanceTo(targetPos));
        state = State.IDLE;

        if (offBy > allowed) {
            notifyPlayer("Server rejected the escape (still " + fmt(offBy) + " blocks from target). "
                    + "Use COMMAND_TP (/tp) with OP, install the server add-on, or lower expectations for client-only movement.");
        } else {
            notifyPlayer("Escape complete: " + fmt(attemptedDistance) + " blocks from the trigger point (" + reason + ").");
        }

        if (!(noclipHoldTicks > 0 && noclip.get())) {
            restoreNoclip(player);
        }
    }

    private void tickIdle(ClientPlayerEntity player) {
        if (!escapeOnNearby.get() || nearbyCooldownTicks > 0) return;

        nearbyScanTimer += 1.0;
        if (nearbyScanTimer < NEARBY_SCAN_INTERVAL_TICKS) return;
        nearbyScanTimer = 0.0;

        double radius = triggerRadius.get();
        double radiusSq = radius * radius;
        AbstractClientPlayerEntity nearest = null;
        double nearestSq = Double.MAX_VALUE;
        Vec3d pos = player.getEntityPos();

        for (AbstractClientPlayerEntity other : mc.world.getPlayers()) {
            if (other == player) continue;
            if (ignoreSpectators.get() && other.isSpectator()) continue;
            if (!other.isAlive()) continue;

            double dx = other.getX() - pos.x;
            double dy = other.getY() - pos.y;
            double dz = other.getZ() - pos.z;
            double dSq = dx * dx + dy * dy + dz * dz;

            if (dSq <= radiusSq && dSq < nearestSq) {
                nearestSq = dSq;
                nearest = other;
            }
        }

        if (nearest != null) {
            startEscape("Nearby player " + nearest.getName().getString() + " (" + fmt(Math.sqrt(nearestSq)) + " blocks)");
        }
    }

    private void cancelEscape(ClientPlayerEntity player, String message) {
        state = State.IDLE;
        verifyTicks = 0;
        restoreNoclip(player);
        notifyPlayer(message);
    }

    private void beginVerification(int ticks) {
        state = State.VERIFYING;
        verifyTicks = Math.max(1, ticks);
    }

    // ------------------------------------------------------------------
    // Movement helpers
    // ------------------------------------------------------------------

    private void performWarp(ClientPlayerEntity player, Vec3d target) {
        if (noclip.get()) {
            enableNoclip(player);
            noclipHoldTicks = 10;
        }
        movePlayer(player, target);
        lastExpectedPos = target;
    }

    private void movePlayer(ClientPlayerEntity player, Vec3d pos) {
        player.refreshPositionAfterTeleport(pos);
        player.setVelocity(Vec3d.ZERO);
        player.setOnGround(false);
        player.fallDistance = 0.0;
        player.networkHandler.sendPacket(new PlayerMoveC2SPacket.Full(
                pos.x, pos.y, pos.z, player.getYaw(), player.getPitch(), false, false
        ));
    }

    private String buildCommand(String template, Vec3d target) {
        String cmd = (template == null ? "" : template)
                .replace("{x}", coord(target.x))
                .replace("{y}", coord(target.y))
                .replace("{z}", coord(target.z))
                .trim();
        while (cmd.startsWith("/")) {
            cmd = cmd.substring(1).trim();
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
    private Vec3d clampToOpenPath(World world, Vec3d start, Vec3d target) {
        Vec3d delta = target.subtract(start);
        double length = delta.length();
        if (length < 1e-3) return start;

        Vec3d dir = delta.multiply(1.0 / length);
        for (double d = 0.75; d <= length; d += 0.25) {
            Vec3d p = start.add(dir.multiply(d));
            BlockPos pos = new BlockPos(MathHelper.floor(p.x), MathHelper.floor(p.y), MathHelper.floor(p.z));
            if (!world.isChunkLoaded(pos)) continue;

            BlockState state = world.getBlockState(pos);
            if (!state.getCollisionShape(world, pos).isEmpty()) {
                double safe = Math.max(0.0, d - 0.75);
                return start.add(dir.multiply(safe));
            }
        }
        return target;
    }

    /** Turns noclip on for the escape and remembers the player's original setting once. */
    private void enableNoclip(ClientPlayerEntity player) {
        if (!noclipOverridden) {
            savedNoclip = player.noClip;
            noclipOverridden = true;
        }
        player.noClip = true;
    }

    /** Restores the player's original noclip state if this module changed it. */
    private void restoreNoclip(ClientPlayerEntity player) {
        if (noclipOverridden) {
            player.noClip = savedNoclip;
            noclipOverridden = false;
        }
        noclipHoldTicks = 0;
    }

    // ------------------------------------------------------------------
    // Directions
    // ------------------------------------------------------------------

    /**
     * Unit vector for the enabled directions, relative to the player's yaw.
     * Forward is where the player looks; right/left are relative to that.
     * If no direction is enabled, forward is used.
     */
    private Vec3d directionVector(float yaw) {
        double yawRad = Math.toRadians(yaw);
        double forwardX = -Math.sin(yawRad);
        double forwardZ = Math.cos(yawRad);
        double rightX = -Math.cos(yawRad);
        double rightZ = -Math.sin(yawRad);

        double x = 0.0;
        double y = 0.0;
        double z = 0.0;

        if (dirForward.get()) {
            x += forwardX;
            z += forwardZ;
        }
        if (dirBackward.get()) {
            x -= forwardX;
            z -= forwardZ;
        }
        if (dirLeft.get()) {
            x -= rightX;
            z -= rightZ;
        }
        if (dirRight.get()) {
            x += rightX;
            z += rightZ;
        }
        if (dirUp.get()) {
            y += 1.0;
        }
        if (dirDown.get()) {
            y -= 1.0;
        }

        Vec3d v = new Vec3d(x, y, z);
        if (v.lengthSquared() < 1e-9) {
            return new Vec3d(forwardX, 0.0, forwardZ);
        }
        return v.normalize();
    }

    private String directionLabel() {
        StringBuilder sb = new StringBuilder();
        appendDirection(sb, dirForward.get(), "Forward");
        appendDirection(sb, dirBackward.get(), "Backward");
        appendDirection(sb, dirLeft.get(), "Left");
        appendDirection(sb, dirRight.get(), "Right");
        appendDirection(sb, dirUp.get(), "Up");
        appendDirection(sb, dirDown.get(), "Down");
        return sb.length() == 0 ? "Forward" : sb.toString();
    }

    private static void appendDirection(StringBuilder sb, boolean enabled, String name) {
        if (!enabled) return;
        if (sb.length() > 0) sb.append('+');
        sb.append(name);
    }

    // ------------------------------------------------------------------
    // Messaging
    // ------------------------------------------------------------------

    private void notifyPlayer(String message) {
        if (mc.player == null) return;
        if (notifyInChat.get()) {
            mc.player.sendMessage(Text.literal("[" + TpaEscapeAddon.DISPLAY_NAME + "] " + message), false);
        }
    }

    private static String fmt(double value) {
        if (Math.abs(value - Math.rint(value)) < 0.05) {
            return Long.toString(Math.round(value));
        }
        return String.format(Locale.ROOT, "%.1f", value);
    }
}
