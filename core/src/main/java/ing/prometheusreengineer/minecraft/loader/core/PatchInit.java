package ing.prometheusreengineer.minecraft.loader.core;

import ing.prometheusreengineer.minecraft.log.Log;
import ing.prometheusreengineer.minecraft.patch.PatchContext;
import ing.prometheusreengineer.minecraft.patch.PrometheusPatch;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Calls each patch's {@link PrometheusPatch#init}. Runs on the game's side: loaded by the game's class loader, where
 * the patches and their copy of the lib are, never in stage 0's child-first loader (whose {@code PrometheusPatch} is a
 * different class from the one the patches implement).
 * <br>
 * {@link Bootstrap} leaves the work in system properties (the one thing both sides share) and then either calls
 * {@link #runPending()} through the game's class loader itself, where stage 0 provides it (Fabric, LaunchWrapper), or
 * leaves it to {@link PatchInitPlugin}, which Mixin loads with the game's class loader once that exists (ModLauncher,
 * NeoForge). Whichever comes first does the work; the other finds nothing left.
 */
public final class PatchInit {
    private PatchInit() {}

    /**
     * One {@code <project>=<class>} per line: the {@link PrometheusPatch} implementations still to call.
     */
    static final String PENDING = "prometheus.loader.pending";
    static final String PLATFORM = "prometheus.loader.platform";
    static final String CORE_VERSION = "prometheus.loader.coreVersion";

    /**
     * Never throws: a patch whose init fails is only logged, and the others still run.
     */
    @SuppressWarnings("unused") //called by Bootstrap through the game's class loader, and by PatchInitPlugin
    public static void runPending() {
        // remove, not get: two callers (or two class loaders' copies of this class) must not init a patch twice
        Object pending = System.getProperties().remove(PENDING);
        if (!(pending instanceof String)) return;
        Log log = Log.get("loader", "init");
        String platform = System.getProperty(PLATFORM, "unknown");
        String coreVersion = System.getProperty(CORE_VERSION, "unknown");
        for (String[] entry : entries((String) pending)) {
            String project = entry[0];
            String className = entry[1];
            try {
                Class<?> type = Class.forName(className, true, PatchInit.class.getClassLoader());
                if (!PrometheusPatch.class.isAssignableFrom(type)) {
                    log.error("%s: %s is not a PrometheusPatch here, skipped", project, className);
                    continue;
                }
                PrometheusPatch patch = (PrometheusPatch) type.getDeclaredConstructor().newInstance();
                patch.init(new PatchContext(project, platform, coreVersion));
                log.info("%s: initialized %s", project, className);
            } catch (Throwable t) {
                log.error("%s: %s failed to initialize", project, className, t);
            }
        }
    }

    /**
     * The lines of {@link #PENDING}, each split at its first {@code =}; anything else is skipped.
     */
    static @NotNull List<String[]> entries(@Nullable String pending) {
        List<String[]> entries = new ArrayList<>();
        if (pending == null) return entries;
        for (String line : pending.split("\n")) {
            int split = line.indexOf('=');
            if (split > 0 && split < line.length() - 1) {
                entries.add(new String[]{line.substring(0, split), line.substring(split + 1)});
            }
        }
        return entries;
    }

    /**
     * The value of {@link #PENDING} for these entries.
     */
    static @NotNull String encode(@NotNull List<String[]> entries) {
        StringBuilder out = new StringBuilder();
        for (String[] entry : entries) {
            if (out.length() > 0) out.append('\n');
            out.append(entry[0]).append('=').append(entry[1]);
        }
        return out.toString();
    }
}
