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
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.ConcurrentModificationException;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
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
            Object processor = processor(environment.getClass().getMethod("getActiveTransformer").invoke(environment));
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

    /**
     * The processor of Mixin's own transformer. Another mod may have made a wrapper around it the active one (LibJF's
     * {@code AsmTransformer}, seen with 26.4.3 on Fabric 26.4.1), so this follows the transformers each one holds.
     */
    private static Object processor(Object active) throws ReflectiveOperationException {
        Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Deque<Object> transformers = new ArrayDeque<>();
        transformers.add(active);
        while (!transformers.isEmpty()) {
            Object transformer = transformers.remove();
            if (!seen.add(transformer)) continue;
            for (Field field : transformer.getClass().getDeclaredFields()) {
                boolean processor = field.getName().equals("processor");
                if (!processor && !IMixinTransformer.class.isAssignableFrom(field.getType())) continue;
                field.setAccessible(true);
                Object value = field.get(transformer);
                if (processor) return value;
                if (value != null) transformers.add(value);
            }
        }
        throw new NoSuchFieldException("processor, in " + active.getClass().getName() + " or a transformer it wraps");
    }

    @Override
    public <T> T create(ModContainer mod, String value, Class<T> type) throws LanguageAdapterException {
        throw new LanguageAdapterException("Prometheus called as a language adapter!");
    }

    static {
        onLanguageAdapterInit();
    }
}
