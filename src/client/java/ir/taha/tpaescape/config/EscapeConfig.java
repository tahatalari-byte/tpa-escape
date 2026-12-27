package ir.taha.tpaescape.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Persistent configuration for TPA Escape. Stored as JSON in config/tpa-escape.json.
 */
public final class EscapeConfig {
    private static final Logger LOGGER = LoggerFactory.getLogger("tpaescape");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("tpa-escape.json");

    private static EscapeConfig instance;

    public enum EscapeMode {
        WARP,
        STEPPED,
        COMMAND_TP;

        public EscapeMode next() {
            EscapeMode[] values = values();
            return values[(ordinal() + 1) % values.length];
        }

        public String displayName() {
            return switch (this) {
                case WARP -> "Warp packet (instant)";
                case STEPPED -> "Stepped burst";
                case COMMAND_TP -> "Server command (/tp)";
            };
        }
    }

    // ---- Feature toggles ----
    public boolean autoEscapeOnTpa = true;
    public boolean autoAcceptTpa = true;
    public boolean escapeOnNearby = true;
    public boolean noclip = true;

    // ---- Direction toggles (relative to where the player is facing) ----
    public boolean dirForward = true;
    public boolean dirBackward = false;
    public boolean dirLeft = false;
    public boolean dirRight = false;
    public boolean dirUp = false;
    public boolean dirDown = false;

    // ---- Movement tuning ----
    public double distance = 400.0;
    public double triggerRadius = 100.0;
    public double stepSize = 8.0;
    public int nearbyCooldownSeconds = 6;
    public EscapeMode escapeMode = EscapeMode.WARP;

    // ---- TPA detection ----
    public String acceptCommand = "tpaccept";
    public List<String> acceptCommandAliases = new ArrayList<>(List.of(
            "tpaccept", "tpyes", "tpaaccept", "tp yes"
    ));
    public List<String> tpaRequestPatterns = new ArrayList<>(List.of(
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
    ));

    // ---- Server-side command mode ----
    // {x} {y} {z} are replaced with absolute coordinates.
    public String commandTemplate = "tp @s {x} {y} {z}";

    // ---- Misc ----
    public boolean notifyInChat = true;
    public boolean ignoreSpectators = true;
    public boolean scanBlocksWhenNoclipOff = true;

    private EscapeConfig() {
    }

    public static synchronized EscapeConfig get() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static synchronized void load() {
        EscapeConfig loaded = null;
        try {
            if (Files.exists(FILE)) {
                loaded = GSON.fromJson(Files.readString(FILE, StandardCharsets.UTF_8), EscapeConfig.class);
            }
        } catch (Exception e) {
            LOGGER.warn("Could not read {}; using defaults: {}", FILE, e.toString());
        }
        if (loaded == null) {
            loaded = new EscapeConfig();
        }
        loaded.normalize();
        instance = loaded;
        save();
    }

    public static synchronized void save() {
        if (instance == null) {
            return;
        }
        try {
            Files.createDirectories(FILE.getParent());
            Path tmp = FILE.resolveSibling(FILE.getFileName() + ".tmp");
            Files.writeString(tmp, GSON.toJson(instance), StandardCharsets.UTF_8);
            try {
                Files.move(tmp, FILE, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicNotSupported) {
                Files.move(tmp, FILE, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            LOGGER.warn("Could not save {}: {}", FILE, e.toString());
        }
    }

    public static Path file() {
        return FILE;
    }

    public void resetToDefaults() {
        EscapeConfig d = new EscapeConfig();
        autoEscapeOnTpa = d.autoEscapeOnTpa;
        autoAcceptTpa = d.autoAcceptTpa;
        escapeOnNearby = d.escapeOnNearby;
        noclip = d.noclip;
        dirForward = d.dirForward;
        dirBackward = d.dirBackward;
        dirLeft = d.dirLeft;
        dirRight = d.dirRight;
        dirUp = d.dirUp;
        dirDown = d.dirDown;
        distance = d.distance;
        triggerRadius = d.triggerRadius;
        stepSize = d.stepSize;
        nearbyCooldownSeconds = d.nearbyCooldownSeconds;
        escapeMode = d.escapeMode;
        acceptCommand = d.acceptCommand;
        acceptCommandAliases = new ArrayList<>(d.acceptCommandAliases);
        tpaRequestPatterns = new ArrayList<>(d.tpaRequestPatterns);
        commandTemplate = d.commandTemplate;
        notifyInChat = d.notifyInChat;
        ignoreSpectators = d.ignoreSpectators;
        scanBlocksWhenNoclipOff = d.scanBlocksWhenNoclipOff;
    }

    public void normalize() {
        distance = clamp(distance, 100.0, 2000.0);
        triggerRadius = clamp(triggerRadius, 10.0, 250.0);
        stepSize = clamp(stepSize, 1.0, 9.5);
        nearbyCooldownSeconds = Math.max(0, Math.min(120, nearbyCooldownSeconds));

        if (escapeMode == null) {
            escapeMode = EscapeMode.WARP;
        }
        if (!dirForward && !dirBackward && !dirLeft && !dirRight && !dirUp && !dirDown) {
            dirForward = true;
        }
        if (!autoEscapeOnTpa) {
            // Auto-accepting without escaping would pull the attacker straight to us.
            autoAcceptTpa = false;
        }

        if (acceptCommand == null || acceptCommand.isBlank()) {
            acceptCommand = "tpaccept";
        }
        acceptCommand = acceptCommand.trim();
        if (acceptCommand.startsWith("/")) {
            acceptCommand = acceptCommand.substring(1).trim();
        }
        if (commandTemplate == null || commandTemplate.isBlank()) {
            commandTemplate = "tp @s {x} {y} {z}";
        }
        if (acceptCommandAliases == null || acceptCommandAliases.isEmpty()) {
            acceptCommandAliases = new ArrayList<>(List.of("tpaccept", "tpyes", "tpaaccept"));
        }
        if (tpaRequestPatterns == null) {
            tpaRequestPatterns = new ArrayList<>();
        }

        // This common request phrase is for /tpahere (it would teleport US to THEM), so never match it.
        tpaRequestPatterns.removeIf(p -> p != null && p.toLowerCase(Locale.ROOT).contains("that you teleport to them"));
    }

    public boolean isAcceptCommand(String rawCommand) {
        if (rawCommand == null) {
            return false;
        }
        String cleaned = rawCommand.trim().toLowerCase(Locale.ROOT);
        if (cleaned.startsWith("/")) {
            cleaned = cleaned.substring(1).trim();
        }
        if (cleaned.isEmpty()) {
            return false;
        }
        String first = cleaned.split("\\s+", 2)[0];
        for (String alias : acceptCommandAliases) {
            if (alias == null || alias.isBlank()) {
                continue;
            }
            String a = alias.trim().toLowerCase(Locale.ROOT);
            if (a.startsWith("/")) {
                a = a.substring(1).trim();
            }
            if (first.equals(a) || cleaned.equals(a)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Unit vector for the enabled directions, relative to the player's yaw.
     * Forward is where the player looks; right/left are relative to that.
     */
    public Vec3 directionVector(float yaw) {
        double yawRad = Math.toRadians(yaw);
        double forwardX = -Math.sin(yawRad);
        double forwardZ = Math.cos(yawRad);
        double rightX = -Math.cos(yawRad);
        double rightZ = -Math.sin(yawRad);

        double x = 0.0;
        double y = 0.0;
        double z = 0.0;

        if (dirForward) {
            x += forwardX;
            z += forwardZ;
        }
        if (dirBackward) {
            x -= forwardX;
            z -= forwardZ;
        }
        if (dirLeft) {
            x -= rightX;
            z -= rightZ;
        }
        if (dirRight) {
            x += rightX;
            z += rightZ;
        }
        if (dirUp) {
            y += 1.0;
        }
        if (dirDown) {
            y -= 1.0;
        }

        Vec3 v = new Vec3(x, y, z);
        if (v.lengthSqr() < 1e-9) {
            return new Vec3(forwardX, 0.0, forwardZ);
        }
        return v.normalize();
    }

    public String directionLabel() {
        List<String> parts = new ArrayList<>();
        if (dirForward) parts.add("Forward");
        if (dirBackward) parts.add("Backward");
        if (dirLeft) parts.add("Left");
        if (dirRight) parts.add("Right");
        if (dirUp) parts.add("Up");
        if (dirDown) parts.add("Down");
        return parts.isEmpty() ? "Forward" : String.join("+", parts);
    }

    public boolean[] directionFlags() {
        return new boolean[]{dirForward, dirBackward, dirLeft, dirRight, dirUp, dirDown};
    }

    /** Returns false if the caller tried to disable the last remaining direction. */
    public boolean toggleDirection(int index) {
        boolean[] d = directionFlags();
        if (index < 0 || index >= d.length) {
            return true;
        }
        d[index] = !d[index];
        int enabled = 0;
        for (boolean b : d) {
            if (b) enabled++;
        }
        if (enabled == 0) {
            return false;
        }
        dirForward = d[0];
        dirBackward = d[1];
        dirLeft = d[2];
        dirRight = d[3];
        dirUp = d[4];
        dirDown = d[5];
        return true;
    }

    private static double clamp(double v, double min, double max) {
        if (Double.isNaN(v)) {
            return min;
        }
        return Math.max(min, Math.min(max, v));
    }
}
