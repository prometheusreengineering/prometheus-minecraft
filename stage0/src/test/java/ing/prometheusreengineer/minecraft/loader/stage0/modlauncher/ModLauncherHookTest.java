package ing.prometheusreengineer.minecraft.loader.stage0.modlauncher;

import cpw.mods.modlauncher.api.IModuleLayerManager;
import cpw.mods.modlauncher.api.ITransformationService;
import ing.prometheusreengineer.minecraft.loader.stage0.TestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ModLauncherHookTest {
    private final boolean layered = ModLauncherHook.layered;
    private Path folder;
    private Path patch;

    @BeforeEach
    void setUp() throws IOException {
        folder = TestSupport.folder();
        TestSupport.reset(folder);
        TestSupport.fakeCore(folder);
        patch = TestSupport.jar(folder.resolve("patch.jar"), "com/example/patch/A.class", "patch.mixins.json");
    }

    @AfterEach
    void tearDown() {
        ModLauncherHook.layered = layered;
        TestSupport.clear();
    }

    /**
     * A hook after ModLauncher's onLoad and initialize, with the fake core adding {@code patch} and its mixin config.
     */
    private ModLauncherHook loaded() {
        System.setProperty("test.bootstrap.jars", patch.toString());
        System.setProperty("test.bootstrap.configs", "patch.mixins.json");
        ModLauncherHook hook = new ModLauncherHook();
        hook.onLoad(null, Collections.<String>emptySet());
        hook.initialize(null);
        return hook;
    }

    @Test
    void whatModLauncherAsksFirst() {
        ModLauncherHook hook = new ModLauncherHook();
        assertEquals("prometheus-minecraft", hook.name());
        hook.initialize(null);
        assertTrue(hook.transformers().isEmpty());
    }

    @Test
    void anotherHookAlreadyRan() {
        // what Stage0's claim leaves behind
        System.setProperty("prometheus.stage0.claimed", "neoforge");
        ModLauncherHook hook = new ModLauncherHook();
        hook.onLoad(null, Collections.<String>emptySet());

        assertTrue(hook.completeScan(null).isEmpty());
        assertTrue(hook.legacyScan().isEmpty());
        assertNull(hook.additionalClassesLocator());
        assertNull(hook.additionalResourcesLocator());
    }

    @Test
    void scannedBeforeOnLoad() {
        ModLauncherHook hook = new ModLauncherHook();
        assertTrue(hook.completeScan(null).isEmpty());
        assertTrue(hook.legacyScan().isEmpty());
    }

    @Test
    void noPatchesNoMixins() {
        ModLauncherHook hook = new ModLauncherHook();
        hook.onLoad(null, Collections.<String>emptySet());
        assertTrue(hook.completeScan(null).isEmpty());
        assertTrue(hook.legacyScan().isEmpty());
        assertNull(hook.additionalClassesLocator(), "no jars, no locator");
    }

    @Test
    void modLauncher9PutsPatchesInTheGameLayerAfterTheScan() {
        ModLauncherHook.layered = true;
        ModLauncherHook hook = loaded();
        // 9-11 drop GAME resources from beginScanning
        assertTrue(hook.beginScanning(null).isEmpty());
        // without a running game Mixin refuses the config, which is only logged
        List<ITransformationService.Resource> resources = hook.completeScan(null);
        assertEquals(1, resources.size());
        assertEquals(IModuleLayerManager.Layer.GAME, resources.get(0).target());
    }

    @Test
    void olderModLauncherRegistersMixinsInInitialize() {
        ModLauncherHook.layered = false;
        assertEquals(1, loaded().legacyScan().size());
    }

    @Test
    void olderModLauncherWithAPatchWithoutMixins() {
        ModLauncherHook.layered = false;
        System.setProperty("test.bootstrap.jars", patch.toString());
        ModLauncherHook hook = new ModLauncherHook();
        hook.onLoad(null, Collections.<String>emptySet());
        hook.initialize(null);
        assertEquals(1, hook.legacyScan().size());
    }

    @Test
    void modLauncher4To8ScansAndServesTheJars() {
        ModLauncherHook hook = loaded();
        List<Map.Entry<String, Path>> scan = hook.legacyScan();
        assertEquals(1, scan.size());
        assertEquals("patch.jar", scan.get(0).getKey());
        assertEquals(patch, scan.get(0).getValue());

        assertNotNull(hook.additionalClassesLocator());
        assertNotNull(hook.additionalResourcesLocator());
    }

    @Test
    void labyModRegistersThePatchesMixinConfigsItself() throws IOException {
        StackTraceElement hook = new StackTraceElement(ModLauncherHook.class.getName(), "completeScan", null, 144);
        StackTraceElement labyForge = new StackTraceElement(
                "net.labymod.addons.labyforge.core.modern.fml.FmlBootstrap", "discover", null, 181);
        StackTraceElement forge = new StackTraceElement("cpw.mods.modlauncher.TransformationServicesHandler",
                "runScanningTransformationServices", null, 100);
        assertTrue(ModLauncherHook.calledByLabyMod(new StackTraceElement[]{hook, labyForge}));
        assertFalse(ModLauncherHook.calledByLabyMod(new StackTraceElement[]{hook, forge}));
        assertFalse(ModLauncherHook.calledByLabyMod(new Throwable().getStackTrace()));

        // without a running game Mixin refuses the config, so only a registration attempt logs an error
        ModLauncherHook.layered = true;
        ModLauncherHook loaded = loaded();
        Path log = folder.resolve("logs").resolve("stage0.log");
        loaded.addMixinConfigs(new StackTraceElement[]{hook, labyForge});
        assertFalse(TestSupport.read(log).contains("could not register"));
        loaded.addMixinConfigs(new StackTraceElement[]{hook, forge});
        assertTrue(TestSupport.read(log).contains("mixin config patch.mixins.json: could not register"));
    }

    @Test
    void modLauncher9Check() {
        assertTrue(ModLauncherHook.hasClass("cpw.mods.modlauncher.api.IModuleLayerManager"));
        assertFalse(ModLauncherHook.hasClass("cpw.mods.modlauncher.NoSuchClass"));
    }

    /** Mixin before 0.8.7: only addConfiguration(String). */
    public static class OldMixins {
        static final List<String> added = new java.util.ArrayList<>();

        public static void addConfiguration(String config) {
            if (config.equals("broken")) throw new IllegalStateException("broken config");
            added.add(config);
        }
    }

    /** Mixin 0.8.7: the source overload, which uses the default environment. */
    public static class NewMixins {
        static final List<String> added = new java.util.ArrayList<>();

        public static void addConfiguration(String config) {
            throw new AssertionError("addConfiguration(String) has no environment on 0.8.7");
        }

        public static void addConfiguration(String config, org.spongepowered.asm.mixin.extensibility.IMixinConfigSource source) {
            added.add(config + (source == null ? "" : " with a source"));
        }

        public static void addConfiguration(String config, String other) {
            throw new AssertionError("not the source overload");
        }

        public static void addConfiguration(Integer config, org.spongepowered.asm.mixin.extensibility.IMixinConfigSource source) {
            throw new AssertionError("not the source overload");
        }

        public static void addConfiguration(String config, String other, String third) {
            throw new AssertionError("not the source overload");
        }

        public static void addConfigurations(String config, org.spongepowered.asm.mixin.extensibility.IMixinConfigSource source) {
            throw new AssertionError("not addConfiguration");
        }
    }

    @Test
    void mixinBefore087TakesTheConfigAlone() throws Throwable {
        OldMixins.added.clear();
        ModLauncherHook.addConfiguration(OldMixins.class, "patch.mixins.json");
        assertEquals(Collections.singletonList("patch.mixins.json"), OldMixins.added);
    }

    @Test
    void mixin087GetsTheDefaultEnvironmentThroughTheSourceOverload() throws Throwable {
        NewMixins.added.clear();
        ModLauncherHook.addConfiguration(NewMixins.class, "patch.mixins.json");
        assertEquals(Collections.singletonList("patch.mixins.json"), NewMixins.added);
    }

    @Test
    void mixinsOwnFailureIsWhatsThrown() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> ModLauncherHook.addConfiguration(OldMixins.class, "broken"));
        assertEquals("broken config", e.getMessage());
    }
}
