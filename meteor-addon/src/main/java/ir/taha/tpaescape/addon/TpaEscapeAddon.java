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

    @Override
    public void onInitialize() {
        LOG.info("Initializing {} (Meteor Client addon)", DISPLAY_NAME);

        module = new TpaEscapeModule();
        Modules.get().add(module);

        // Fires for commands the client sends (including sendChatCommand from auto-accept).
        ClientSendMessageEvents.COMMAND.register(command -> {
            TpaEscapeModule m = module;
            if (m != null && m.isActive()) m.onCommandSent(command);
        });
    }

    @Override
    public void onRegisterCategories() {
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
