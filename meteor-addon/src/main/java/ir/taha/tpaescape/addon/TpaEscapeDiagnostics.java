package ir.taha.tpaescape.addon;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Plain Fabric client entrypoint, completely independent of Meteor's addon loader.
 *
 * Its only job is to print one line in logs/latest.log when the jar is loaded by Fabric,
 * so we can tell whether Fabric loaded the jar at all and which Meteor / loader versions
 * are actually running (build 86 is the version this addon was compiled against).
 */
public class TpaEscapeDiagnostics implements ClientModInitializer {
    private static final Logger LOG = LoggerFactory.getLogger("tpaescape-addon");

    private static String versionOf(FabricLoader loader, String modId) {
        return loader.getModContainer(modId)
                .map(c -> c.getMetadata().getVersion().getFriendlyString())
                .orElse("NOT-FOUND");
    }

    @Override
    public void onInitializeClient() {
        FabricLoader loader = FabricLoader.getInstance();
        LOG.info("[003tAhA003] Fabric loaded the addon jar. addon={}, meteor-client={}, fabricloader={}, minecraft={}, fabric-api={}",
                versionOf(loader, "tpaescape-addon"),
                versionOf(loader, "meteor-client"),
                versionOf(loader, "fabricloader"),
                versionOf(loader, "minecraft"),
                versionOf(loader, "fabric-api"));
    }
}
