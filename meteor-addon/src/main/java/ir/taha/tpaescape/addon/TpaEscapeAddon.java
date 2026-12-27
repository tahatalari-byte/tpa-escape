package ir.taha.tpaescape.addon;

import meteordevelopment.meteorclient.addons.MeteorAddon;
import meteordevelopment.meteorclient.systems.modules.Category;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Meteor Client addon entrypoint for 003tAhA003 (TPA Escape).
 * Registered from fabric.mod.json under the "meteor" entrypoint.
 */
public class TpaEscapeAddon extends MeteorAddon {
    public static final String MOD_ID = "tpaescape-addon";
    public static final String DISPLAY_NAME = "003tAhA003";
    public static final Logger LOG = LoggerFactory.getLogger(MOD_ID);

    public static final Category CATEGORY = new Category(DISPLAY_NAME, new ItemStack(Items.ENDER_PEARL));

    public static TpaEscapeModule module;

    private static boolean commandListenerRegistered = false;

    @Override
    public void onInitialize() {
        LOG.info("[003tAhA003] Meteor addon entrypoint reached (TpaEscapeAddon.onInitialize)");

        try {
            module = new TpaEscapeModule();
            Modules.get().add(module);
            LOG.info("[003tAhA003] Tpa Escape module registered in category {}", DISPLAY_NAME);
        } catch (Throwable t) {
            // Never crash Meteor's init: the CLIENT_STARTED fallback (TpaEscapeFallback) retries registration.
            LOG.error("[003tAhA003] Failed to register the Tpa Escape module in onInitialize; fallback will retry", t);
        }

        ensureCommandListener();
    }

    /** Registers the outgoing-command listener exactly once. Also called by the fallback registrar. */
    public static synchronized void ensureCommandListener() {
        if (commandListenerRegistered) return;

        try {
            // Fires for commands the client sends (including sendChatCommand from auto-accept).
            ClientSendMessageEvents.COMMAND.register(command -> {
                TpaEscapeModule m = module;
                if (m != null && m.isActive()) m.onCommandSent(command);
            });
            commandListenerRegistered = true;
            LOG.info("[003tAhA003] Outgoing command listener registered");
        } catch (Throwable t) {
            LOG.error("[003tAhA003] Command listener registration failed", t);
        }
    }

    @Override
    public void onRegisterCategories() {
        LOG.info("[003tAhA003] Registering Meteor category {}", DISPLAY_NAME);
        Modules.registerCategory(CATEGORY);
    }

    @Override
    public String getPackage() {
        return "ir.taha.tpaescape.addon";
    }

    @Override
    public String getWebsite() {
        return "https://github.com/tahatalari-byte/tpa-escape";
    }
}
