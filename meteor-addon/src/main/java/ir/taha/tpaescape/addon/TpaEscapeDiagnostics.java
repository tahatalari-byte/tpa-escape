package ir.taha.tpaescape.addon;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.metadata.ModMetadata;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Plain Fabric client entrypoint, independent of Meteor's addon loader.
 *
 * 1. Logs one line as soon as Fabric loads the jar (addon / Meteor / loader / MC / Fabric API versions).
 * 2. On CLIENT_STARTED (after every Fabric client initializer, i.e. after Meteor finished its init)
 *    asks TpaEscapeFallback to make sure the module is really registered.
 *
 * This class deliberately does NOT import any Meteor type, so the jar still loads if Meteor is absent.
 */
@Environment(EnvType.CLIENT)
public class TpaEscapeDiagnostics implements ClientModInitializer {
    private static final Logger LOG = LoggerFactory.getLogger("tpaescape-addon");

    private static String versionOf(FabricLoader loader, String modId) {
        return loader.getModContainer(modId)
                .map(c -> c.getMetadata().getVersion().getFriendlyString())
                .orElse("NOT-FOUND");
    }

    private static String meteorBuild(FabricLoader loader) {
        try {
            ModContainer container = loader.getModContainer("meteor-client").orElse(null);
            if (container == null) return "NOT-FOUND";

            ModMetadata meta = container.getMetadata();
            if (meta.containsCustomValue("meteor-client:build_number")) {
                return meta.getCustomValue("meteor-client:build_number").getAsString();
            }
            return "no-build_number";
        } catch (Throwable t) {
            return "ERR:" + t.getClass().getSimpleName();
        }
    }

    @Override
    public void onInitializeClient() {
        FabricLoader loader = FabricLoader.getInstance();

        LOG.info("[003tAhA003] Fabric loaded the addon jar: addon={}, meteor-client={} (build {}), fabricloader={}, minecraft={}, fabric-api={}",
                versionOf(loader, "tpaescape-addon"),
                versionOf(loader, "meteor-client"),
                meteorBuild(loader),
                versionOf(loader, "fabricloader"),
                versionOf(loader, "minecraft"),
                versionOf(loader, "fabric-api"));

        if (!loader.isModLoaded("meteor-client")) {
            LOG.warn("[003tAhA003] meteor-client is not loaded; the Tpa Escape module only shows up inside Meteor Client's menu.");
            return;
        }

        ClientLifecycleEvents.CLIENT_STARTED.register(client -> {
            try {
                TpaEscapeFallback.ensureRegistered();
            } catch (Throwable t) {
                LOG.error("[003tAhA003] Fallback check failed", t);
            }
        });
    }
}
