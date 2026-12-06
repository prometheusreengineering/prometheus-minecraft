package ing.prometheusreengineer.minecraft.loader.stage0.fabric;

import ing.prometheusreengineer.minecraft.loader.stage0.Loader;
import ing.prometheusreengineer.minecraft.loader.stage0.Stage0;
import ing.prometheusreengineer.minecraft.loader.stage0.Stage0Log;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.LanguageAdapter;
import net.fabricmc.loader.api.LanguageAdapterException;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;
import net.fabricmc.loader.impl.launch.FabricLauncherBase;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.Mixins;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.ConcurrentModificationException;
import java.util.List;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * Language adapter for early booting, and the {@code preLaunch} entrypoint that registers the patches' mixin configs.
 * <br>
 * Fabric sets up language adapters before it starts Mixin, so a config added then is refused ("you didn't call
 * MixinBootstrap.init()", checked on Fabric 1.21.4 with Loader 0.17.3). The patch jars go on the class path right
 * away, and their configs wait for {@code preLaunch}.
 */
public class FabricHook implements LanguageAdapter, PreLaunchEntrypoint {
    private static final List<String> pendingMixinConfigs = new ArrayList<>();

    /**
     * Never throws: it runs from the static block below, where anything thrown would crash the launch.
     */
    public static void onLanguageAdapterInit() {
        try {
            Stage0.run(Loader.FABRIC, FabricLoader.getInstance().getGameDir(),
                    jar -> FabricLauncherBase.getLauncher().addToClassPath(jar),
                    pendingMixinConfigs::add,
                    () -> FabricLauncherBase.getLauncher().getTargetClassLoader());
        } catch (Throwable t) {
            Stage0Log.error("fabric hook: could not start", t);
        }
    }

    @Override
    public void onPreLaunch() {
        for (String config : pendingMixinConfigs) {
            try {
                Mixins.addConfiguration(config);
            } catch (Throwable t) {
                Stage0Log.error("mixin config " + config + ": could not register", t);
            }
        }
        pendingMixinConfigs.clear();
        selectNewConfigs();
    }

    /**
     * Mixin only picks up a config added after it applied its first mixin when the environment changes, which on
     * Fabric it no longer does after {@code preLaunch} starts. Another mod's {@code preLaunch} (Essential's, which loads
     * its own mixed-in classes) may run before ours, so the new configs are selected by hand, as Essential's own loader
     * does (EssentialLoader stage2, {@code chainLoadMixins}). Never throws.
     */
    static void selectNewConfigs() {
        selectNewConfigs(Mixins::getUnvisitedCount, MixinEnvironment::getDefaultEnvironment);
    }

    /**
     * With Mixin's own calls as parameters, so tests can stand in for a running Mixin.
     * <br>
     * Selecting runs every new config's plugin, and another mod's plugin may register more configs right then (seen
     * with Essential on Fabric 1.20.1), which ends Mixin's pass with a ConcurrentModificationException. The configs it
     * already took are only prepared by a later pass, so it runs again.
     */
    static void selectNewConfigs(IntSupplier unvisited, Supplier<Object> defaultEnvironment) {
        try {
            if (unvisited.getAsInt() == 0) return;
            Object environment = defaultEnvironment.get();
            Object transformer = environment.getClass().getMethod("getActiveTransformer").invoke(environment);
            Field processorField = transformer.getClass().getDeclaredField("processor");
            processorField.setAccessible(true);
            Object processor = processorField.get(transformer);
            Method select = processor.getClass().getDeclaredMethod("select", environment.getClass());
            select.setAccessible(true);
            for (int pass = 1; ; pass++) {
                try {
                    select.invoke(processor, environment);
                    return;
                } catch (InvocationTargetException e) {
                    if (!(e.getCause() instanceof ConcurrentModificationException) || pass == SELECT_PASSES) throw e;
                }
            }
        } catch (Throwable t) {
            Stage0Log.error("mixin configs: could not select the patches' ones", t);
        }
    }

    private static final int SELECT_PASSES = 5;

    @Override
    public <T> T create(ModContainer mod, String value, Class<T> type) throws LanguageAdapterException {
        throw new LanguageAdapterException("Prometheus called as a language adapter!");
    }

    static {
        onLanguageAdapterInit();
    }
}
