package ir.taha.tpaescape.addon;

import meteordevelopment.meteorclient.addons.AddonManager;
import meteordevelopment.meteorclient.addons.MeteorAddon;
import meteordevelopment.meteorclient.systems.modules.Category;
import meteordevelopment.meteorclient.systems.modules.Modules;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.util.List;

/**
 * Safety net for the TPA Escape module.
 *
 * Runs once on CLIENT_STARTED, which Fabric fires after ALL client initializers (including Meteor's
 * MeteorClient.onInitializeClient) have finished:
 *   - normal case: Meteor's "meteor" entrypoint already called TpaEscapeAddon.onInitialize -> only logs.
 *   - otherwise: registers the category (by adding it to Modules' category list) and the module here,
 *     so the addon still appears in Meteor's Modules tab instead of vanishing silently.
 *
 * Only used when the normal addon path did not register the module; nothing is ever registered twice.
 */
final class TpaEscapeFallback {
    private static final Logger LOG = LoggerFactory.getLogger("tpaescape-addon");

    private TpaEscapeFallback() {}

    @SuppressWarnings("unchecked")
    static void ensureRegistered() {
        if (TpaEscapeAddon.module != null) {
            LOG.info("[003tAhA003] Meteor addon path OK: TpaEscapeModule is registered (category={}).", TpaEscapeAddon.CATEGORY.name);
            return;
        }

        boolean listedInAddonManager = false;
        try {
            for (MeteorAddon addon : AddonManager.ADDONS) {
                if (addon instanceof TpaEscapeAddon) {
                    listedInAddonManager = true;
                    break;
                }
            }
        } catch (Throwable ignored) {
            // AddonManager API missing/changed: continue with the fallback anyway.
        }

        LOG.warn("[003tAhA003] Module was NOT registered by Meteor's addon loader (listedInAddonManager={}); using fallback registration.", listedInAddonManager);

        boolean categoryPresent = false;
        for (Category category : Modules.loopCategories()) {
            if (category.equals(TpaEscapeAddon.CATEGORY)) {
                categoryPresent = true;
                break;
            }
        }

        if (!categoryPresent) {
            try {
                Field field = Modules.class.getDeclaredField("CATEGORIES");
                field.setAccessible(true);
                List<Category> list = (List<Category>) field.get(null);
                synchronized (list) {
                    if (!list.contains(TpaEscapeAddon.CATEGORY)) list.add(TpaEscapeAddon.CATEGORY);
                }
                categoryPresent = true;
                LOG.info("[003tAhA003] Fallback: category '{}' added to Modules.", TpaEscapeAddon.CATEGORY.name);
            } catch (Throwable t) {
                LOG.error("[003tAhA003] Fallback: could not add category", t);
            }
        }

        if (!categoryPresent) {
            LOG.error("[003tAhA003] Fallback registration aborted: category unavailable.");
            return;
        }

        try {
            TpaEscapeModule module = new TpaEscapeModule();
            Modules.get().add(module);
            TpaEscapeAddon.module = module;
            TpaEscapeAddon.ensureCommandListener();
            LOG.info("[003tAhA003] Fallback registration OK: TpaEscapeModule added to category '{}'.", TpaEscapeAddon.CATEGORY.name);
        } catch (Throwable t) {
            LOG.error("[003tAhA003] Fallback registration failed", t);
        }
    }
}
