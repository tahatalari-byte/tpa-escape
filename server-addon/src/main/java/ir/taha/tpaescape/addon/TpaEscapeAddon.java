package ir.taha.tpaescape.addon;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

/**
 * Optional server-side add-on for TPA Escape.
 *
 * The client mod can request "/escapewarp <x> <y> <z>" in COMMAND_TP mode. This command performs
 * a real server-side teleport (the server remains authoritative, so there is no rubber-banding).
 * Permission: tpaescape.escape (default: op).
 */
public final class TpaEscapeAddon extends JavaPlugin {
    @Override
    public void onEnable() {
        PluginCommand command = getCommand("escapewarp");
        if (command == null) {
            getLogger().severe("Command 'escapewarp' is missing from plugin.yml");
            return;
        }
        command.setExecutor(new EscapeWarpCommand());
        getLogger().info("TpaEscapeAddon enabled.");
    }

    private static final class EscapeWarpCommand implements CommandExecutor {
        private static final double MAX_COORD = 29_999_984.0;

        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage("[TPA Escape] This command can only be used by a player.");
                return true;
            }
            if (!player.hasPermission("tpaescape.escape")) {
                player.sendMessage("[TPA Escape] You do not have permission (tpaescape.escape).");
                return true;
            }
            if (args.length != 3) {
                player.sendMessage("[TPA Escape] Usage: /" + label + " <x> <y> <z>");
                return true;
            }

            double x;
            double y;
            double z;
            try {
                x = Double.parseDouble(args[0]);
                y = Double.parseDouble(args[1]);
                z = Double.parseDouble(args[2]);
            } catch (NumberFormatException e) {
                player.sendMessage("[TPA Escape] Coordinates must be numbers.");
                return true;
            }
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                    || Math.abs(x) > MAX_COORD || Math.abs(z) > MAX_COORD) {
                player.sendMessage("[TPA Escape] Coordinates are out of range.");
                return true;
            }

            World world = player.getWorld();
            double minY = world.getMinHeight() + 1.0;
            double maxY = world.getMaxHeight() - 2.0;
            if (y < minY || y > maxY) {
                y = Math.max(minY, Math.min(maxY, y));
            }

            Location target = new Location(world, x, y, z, player.getLocation().getYaw(), player.getLocation().getPitch());
            if (!world.getWorldBorder().isInside(target)) {
                player.sendMessage("[TPA Escape] Target is outside the world border.");
                return true;
            }

            // Ensure the destination chunk is loaded before searching for an open spot.
            target.getChunk().load(true);
            double safeY = findOpenY(world, x, y, z, minY, maxY);
            if (!Double.isNaN(safeY)) {
                target.setY(safeY);
            }

            Vector zero = new Vector(0, 0, 0);
            player.setVelocity(zero);
            player.setFallDistance(0.0F);
            player.setFireTicks(0);

            boolean success = player.teleport(target, org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.PLUGIN);
            if (success) {
                player.setVelocity(zero);
                player.setFallDistance(0.0F);
                player.sendMessage("[TPA Escape] Teleported to "
                        + format(target.getX()) + ", " + format(target.getY()) + ", " + format(target.getZ()) + ".");
            } else {
                player.sendMessage("[TPA Escape] Teleport failed.");
            }
            return true;
        }

        /**
         * Looks for two consecutive passable blocks at or above the requested Y (up to 32 blocks)
         * so the player does not land inside solid terrain. Returns NaN if nothing suitable is found.
         */
        private static double findOpenY(World world, double x, double y, double z, double minY, double maxY) {
            int startY = (int) Math.floor(y);
            int top = (int) Math.min(Math.floor(maxY) - 1, startY + 32);
            for (int cy = Math.max((int) Math.floor(minY), startY); cy <= top; cy++) {
                Block feet = world.getBlockAt((int) Math.floor(x), cy, (int) Math.floor(z));
                Block head = feet.getRelative(0, 1, 0);
                if (feet.isPassable() && head.isPassable()) {
                    return cy;
                }
            }
            return Double.NaN;
        }

        private static String format(double value) {
            return String.format(java.util.Locale.ROOT, "%.1f", value);
        }
    }
}
