package ir.taha.tpaescape;

import com.mojang.blaze3d.platform.InputConstants;
import ir.taha.tpaescape.config.EscapeConfig;
import ir.taha.tpaescape.gui.EscapeSettingsScreen;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class TpaEscapeClient implements ClientModInitializer {
    public static final String MOD_ID = "tpaescape";
    public static final String DISPLAY_NAME = "003tAhA003";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    public static final KeyMapping.Category CATEGORY =
            KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "general"));

    public static KeyMapping openSettingsKey;
    public static KeyMapping manualEscapeKey;

    @Override
    public void onInitializeClient() {
        EscapeConfig.load();

        openSettingsKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.tpaescape.open_settings",
                InputConstants.Type.KEYSYM,
                InputConstants.KEY_K,
                CATEGORY
        ));
        manualEscapeKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.tpaescape.manual_escape",
                InputConstants.Type.KEYSYM,
                InputConstants.KEY_G,
                CATEGORY
        ));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (openSettingsKey.consumeClick()) {
                if (client.screen == null) {
                    client.setScreen(new EscapeSettingsScreen(null));
                }
            }
            while (manualEscapeKey.consumeClick()) {
                if (client.player != null) {
                    EscapeManager.get().startEscape("Manual keybind");
                }
            }
            EscapeManager.get().tick(client);
        });

        // Manual /tpaccept (and aliases) typed by the player.
        ClientSendMessageEvents.COMMAND.register(EscapeManager.get()::onCommandSent);

        // Auto-accept TPA request messages (system and player chat).
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (!overlay) {
                EscapeManager.get().onIncomingMessage(message.getString());
            }
        });
        ClientReceiveMessageEvents.CHAT.register((message, signedMessage, sender, params, receptionTimestamp) ->
                EscapeManager.get().onIncomingMessage(message.getString()));

        LOGGER.info("{} (mod id {}) loaded. Config: {}", DISPLAY_NAME, MOD_ID, EscapeConfig.file());
    }
}
