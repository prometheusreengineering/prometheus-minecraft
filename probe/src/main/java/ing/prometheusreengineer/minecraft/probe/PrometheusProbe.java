package ing.prometheusreengineer.minecraft.probe;

import ing.prometheusreengineer.minecraft.patch.PatchContext;
import ing.prometheusreengineer.minecraft.patch.PrometheusPatch;

/**
 * The probe's entry point, called by the core like any patch's. Records that it ran, and where, and starts the checks.
 * It never waits for them: on ModLauncher and NeoForge this runs inside Mixin's lock.
 */
public final class PrometheusProbe implements PrometheusPatch {
    /** Set by {@link #init}; null where this class isn't the one the core initialized (another class loader). */
    static volatile PatchContext context;

    @Override
    public void init(PatchContext context) {
        PrometheusProbe.context = context;
        // a system property, unlike the field, is seen from every class loader
        System.setProperty(ProbeChecks.INIT, context.platform());
        context.log().info("init: on %s, core %s, thread %s", context.platform(), context.coreVersion(),
                Thread.currentThread().getName());
        ProbeChecks.start(context);
    }
}
