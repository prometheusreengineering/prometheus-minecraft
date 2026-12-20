package ing.prometheusreengineer.minecraft.loader.stage0.fabric;

import ing.prometheusreengineer.minecraft.loader.stage0.TestSupport;
import net.fabricmc.loader.api.LanguageAdapterException;
import net.fabricmc.loader.impl.FabricLoaderImpl;
import net.fabricmc.loader.impl.launch.FabricLauncher;
import net.fabricmc.loader.impl.launch.FabricLauncherBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;
import org.spongepowered.asm.mixin.transformer.ext.IExtensionRegistry;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class FabricHookTest {
    private Path folder;
    private Path patch;
    private final List<Path> added = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        folder = TestSupport.folder();
        TestSupport.reset(folder);
        TestSupport.fakeCore(folder);
        patch = TestSupport.jar(folder.resolve("patch.jar"), "com/example/patch/A.class");

        // what Fabric has set up by the time it loads language adapters: the game dir and its launcher
        Field gameDir = FabricLoaderImpl.class.getDeclaredField("gameDir");
        gameDir.setAccessible(true);
        gameDir.set(FabricLoaderImpl.INSTANCE, folder);
        launcher((FabricLauncher) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{FabricLauncher.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("addToClassPath")) added.add((Path) args[0]);
                    return null;
                }));
    }

    @AfterEach
    void tearDown() throws Exception {
        launcher(null);
        TestSupport.clear();
    }

    /**
     * FabricLauncherBase.setLauncher only allows one call per JVM.
     */
    private static void launcher(FabricLauncher launcher) throws Exception {
        Field field = FabricLauncherBase.class.getDeclaredField("launcher");
        field.setAccessible(true);
        field.set(null, launcher);
    }

    private static Map<?, ?> context() {
        return (Map<?, ?>) System.getProperties().get("test.bootstrap.context");
    }

    /**
     * What stage 0 prints while {@code run} does its work.
     */
    private static String console(Runnable run) {
        PrintStream stdout = System.out;
        ByteArrayOutputStream console = new ByteArrayOutputStream();
        System.setOut(new PrintStream(console, true));
        try {
            run.run();
        } finally {
            System.setOut(stdout);
        }
        return new String(console.toByteArray(), StandardCharsets.UTF_8);
    }

    @Test
    void addsPatchesThroughFabricsLauncher() throws IOException {
        System.setProperty("test.bootstrap.jars", patch.toString());
        FabricHook.onLanguageAdapterInit();
        assertEquals(folder, context().get("gameDir"));
        assertEquals(1, added.size());
        assertEquals(patch, added.get(0));
        // Knot's, through the launcher (null from this fake)
        assertNull(((java.util.function.Supplier<?>) context().get("gameClassLoader")).get());
    }

    @Test
    void mixinConfigsWaitForPreLaunch() {
        System.setProperty("test.bootstrap.configs", "patch.mixins.json");
        FabricHook.onLanguageAdapterInit();
        assertTrue(context() != null);

        // without a running game Mixin refuses the config, which is only logged
        String log = console(() -> {
            new FabricHook().onPreLaunch();
            new FabricHook().onPreLaunch();
        });
        assertTrue(log.contains("mixin config patch.mixins.json: could not register"), log);
        assertEquals(log.indexOf("could not register"), log.lastIndexOf("could not register"), "registered once, then forgotten");
    }

    @Test
    void anotherHookAlreadyRan() {
        // what Stage0's claim leaves behind
        System.setProperty("prometheus.stage0.claimed", "modlauncher");
        FabricHook.onLanguageAdapterInit();
        assertNull(context());
    }

    @Test
    void aFailureOutsideStage0DoesNotCrashTheLaunch() throws Exception {
        new FabricHook(); // the static block has run
        Field gameDir = FabricLoaderImpl.class.getDeclaredField("gameDir");
        gameDir.setAccessible(true);
        gameDir.set(FabricLoaderImpl.INSTANCE, null);
        String log = console(FabricHook::onLanguageAdapterInit);
        assertTrue(log.contains("fabric hook: could not start"), log);
    }

    @Test
    void neverCreatesAnything() {
        // stage 0 is only a language adapter to run early, no mod uses it
        assertThrows(LanguageAdapterException.class, () -> new FabricHook().create(null, "", Object.class));
    }

    /**
     * Mixin's MixinEnvironment, its transformer and the transformer's processor, as far as selectNewConfigs uses them.
     */
    public static class FakeEnvironment {
        final FakeTransformer transformer = new FakeTransformer();
        Object active = transformer;

        public Object getActiveTransformer() {
            return active;
        }
    }

    static class FakeTransformer extends NoTransformer {
        @SuppressWarnings("unused") //read by reflection
        private final FakeProcessor processor = new FakeProcessor();
    }

    /**
     * Another mod's transformer around others, as LibJF's AsmTransformer.
     */
    @SuppressWarnings({"unused", "FieldCanBeLocal"}) //read by reflection
    static class FakeWrapper extends NoTransformer {
        private final String name = "wrapper";
        private final IMixinTransformer missing = null;
        private IMixinTransformer delegate;

        FakeWrapper(IMixinTransformer delegate) {
            this.delegate = delegate;
        }
    }

    /**
     * IMixinTransformer's methods, none of which stage 0 calls.
     */
    abstract static class NoTransformer implements IMixinTransformer {
        @Override
        public void audit(MixinEnvironment environment) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<String> reload(String mixinClass, ClassNode classNode) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean computeFramesForClass(MixinEnvironment environment, String name, ClassNode classNode) {
            throw new UnsupportedOperationException();
        }

        @Override
        public byte[] transformClassBytes(String name, String transformedName, byte[] basicClass) {
            throw new UnsupportedOperationException();
        }

        @Override
        public byte[] transformClass(MixinEnvironment environment, String name, byte[] classBytes) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean transformClass(MixinEnvironment environment, String name, ClassNode classNode) {
            throw new UnsupportedOperationException();
        }

        @Override
        public byte[] generateClass(MixinEnvironment environment, String name) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean generateClass(MixinEnvironment environment, String name, ClassNode classNode) {
            throw new UnsupportedOperationException();
        }

        @Override
        public IExtensionRegistry getExtensions() {
            throw new UnsupportedOperationException();
        }
    }

    static class FakeProcessor {
        final List<Object> selected = new ArrayList<>();
        int interrupted;
        RuntimeException failure;

        @SuppressWarnings("unused") //called by reflection
        private void select(FakeEnvironment environment) {
            selected.add(environment);
            if (failure != null) throw failure;
            // what another mod's config plugin adding configs mid-pass does to Mixin's loop
            if (interrupted-- > 0) throw new java.util.ConcurrentModificationException();
        }
    }

    @Test
    void selectsConfigsAddedAfterMixinStarted() {
        FakeEnvironment environment = new FakeEnvironment();
        FabricHook.selectNewConfigs(() -> 0, () -> environment);
        assertTrue(environment.transformer.processor.selected.isEmpty(), "nothing new, nothing to select");

        FabricHook.selectNewConfigs(() -> 2, () -> environment);
        assertEquals(1, environment.transformer.processor.selected.size());
        assertEquals(environment, environment.transformer.processor.selected.get(0));
    }

    @Test
    void anInterruptedPassRunsAgain() {
        FakeEnvironment environment = new FakeEnvironment();
        environment.transformer.processor.interrupted = 2;
        String log = console(() -> FabricHook.selectNewConfigs(() -> 1, () -> environment));
        assertEquals(3, environment.transformer.processor.selected.size(), "two interrupted passes, then a full one");
        assertTrue(log.isEmpty(), log);
    }

    @Test
    void passesStopAfterAFewTries() {
        FakeEnvironment environment = new FakeEnvironment();
        environment.transformer.processor.interrupted = 100;
        String log = console(() -> FabricHook.selectNewConfigs(() -> 1, () -> environment));
        assertEquals(5, environment.transformer.processor.selected.size());
        assertTrue(log.contains("mixin configs: could not select the patches' ones"), log);
    }

    @Test
    void otherFailuresArentRetried() {
        FakeEnvironment environment = new FakeEnvironment();
        environment.transformer.processor.failure = new IllegalStateException("broken");
        String log = console(() -> FabricHook.selectNewConfigs(() -> 1, () -> environment));
        assertEquals(1, environment.transformer.processor.selected.size());
        assertTrue(log.contains("mixin configs: could not select the patches' ones"), log);
    }

    @Test
    void looksInsideOtherModsTransformers() {
        FakeEnvironment environment = new FakeEnvironment();
        environment.active = new FakeWrapper(new FakeWrapper(environment.transformer));
        String log = console(() -> FabricHook.selectNewConfigs(() -> 1, () -> environment));
        assertEquals(1, environment.transformer.processor.selected.size());
        assertTrue(log.isEmpty(), log);
    }

    @Test
    void transformersAroundNothingAreOnlyLogged() {
        FakeEnvironment environment = new FakeEnvironment();
        FakeWrapper circular = new FakeWrapper(null);
        circular.delegate = new FakeWrapper(circular);
        environment.active = circular;
        String log = console(() -> FabricHook.selectNewConfigs(() -> 1, () -> environment));
        assertTrue(environment.transformer.processor.selected.isEmpty());
        assertTrue(log.contains("mixin configs: could not select the patches' ones"), log);
        assertTrue(log.contains("FakeWrapper or a transformer it wraps"), log);
    }

    @Test
    void aMixinWithoutThoseInternalsIsOnlyLogged() {
        String log = console(() -> FabricHook.selectNewConfigs(() -> 1, Object::new));
        assertTrue(log.contains("mixin configs: could not select the patches' ones"), log);
    }
}
