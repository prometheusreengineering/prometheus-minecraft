package ing.prometheusreengineer.minecraft.loader.core;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class BootstrapTest {
    private Path folder;
    private FakeGitHub github;
    private Path coreJar;

    private final List<Path> classpath = new ArrayList<>();
    private final List<String> configs = new ArrayList<>();

    @BeforeEach
    void setUp() throws IOException {
        folder = TestSupport.folder();
        TestSupport.reset(folder);
        github = new FakeGitHub();
        System.setProperty("prometheus.github.api", github.api());
        System.setProperty("prometheus.github.web", github.api());
        System.setProperty("prometheus.patches.url", github.api() + "/patches.json");
        coreJar = TestSupport.jar(folder.resolve("prometheus-core-test.jar"), "ing/prometheusreengineer/minecraft/loader/core/Bootstrap.class");
    }

    @AfterEach
    void tearDown() {
        github.close();
        TestSupport.clear();
    }

    private Map<String, Object> context() {
        Map<String, Object> context = new HashMap<>();
        context.put("contract", 1);
        context.put("stage0Version", "test");
        context.put("platform", "test");
        context.put("gameDir", folder);
        context.put("coreJar", coreJar);
        context.put("addToClasspath", (Consumer<Path>) jar -> {
            if (jar.getFileName().toString().startsWith("broken")) throw new IllegalStateException("can't add " + jar);
            classpath.add(jar);
        });
        context.put("addMixinConfig", (Consumer<String>) configs::add);
        return context;
    }

    private void release(String repo, String jarName, String... entries) throws IOException {
        Path jar = TestSupport.jar(folder.resolve("releases").resolve(jarName), entries);
        github.release(repo, "v1", jarName, TestSupport.bytes(jar), null);
    }

    private void release(String repo, String jarName, Map<String, String> entries) throws IOException {
        Path jar = TestSupport.jar(folder.resolve("releases").resolve(jarName), entries);
        github.release(repo, "v1", jarName, TestSupport.bytes(jar), null);
    }

    /**
     * A patch jar declaring {@link TestPatches.Working}, as the release of minecraft-present.
     */
    private void releaseAPatch() throws IOException {
        github.patchesJson = "[{\"name\":\"Present\",\"classPaths\":[\"java.lang.String\"],\"repositoryName\":\"minecraft-present\"}]";
        Map<String, String> entries = new LinkedHashMap<>();
        entries.put("present.mixins.json", "{}");
        entries.put("META-INF/services/ing.prometheusreengineer.minecraft.patch.PrometheusPatch",
                "# the entry point\n\n" + TestPatches.Working.class.getName() + " # trailing comment\n");
        release("minecraft-present", "present-1.jar", entries);
    }

    private List<String> loaded() {
        List<String> names = new ArrayList<>();
        for (Path jar : classpath) names.add(jar.getFileName().toString());
        return names;
    }

    @Test
    void loadsThePatchesWhoseTargetIsPresent() throws IOException {
        github.patchesJson = "["
                + "{\"name\":\"Present\",\"classPaths\":[\"com.example.Missing\",\"java.lang.String\"],\"repositoryName\":\"minecraft-present\"},"
                + "{\"name\":\"Same repo again\",\"classPaths\":[\"java.lang.Integer\"],\"repositoryName\":\"minecraft-present\"},"
                + "{\"name\":\"Absent\",\"classPaths\":[null,\"com.example.Missing\"],\"repositoryName\":\"minecraft-absent\"},"
                + "{\"name\":\"No classes\",\"repositoryName\":\"minecraft-none\"},"
                + "{\"name\":\"No release\",\"classPaths\":[\"java.lang.Long\"],\"repositoryName\":\"minecraft-unreleased\"},"
                + "{\"name\":\"Broken\",\"classPaths\":[\"java.lang.Short\"],\"repositoryName\":\"minecraft-broken\"}"
                + "]";
        release("minecraft-present", "present-1.jar", "present.mixins.json", "present/A.class");
        release("minecraft-broken", "broken-1.jar", "broken/A.class");

        Bootstrap.run(context());

        assertEquals(java.util.Arrays.asList("prometheus-core-test.jar", "present-1.jar"), loaded(), "core first, then the patches");
        assertEquals(Collections.singletonList("present.mixins.json"), configs);
    }

    @Test
    void readsTheSingleClassOfTheOldFormat() throws IOException {
        github.patchesJson = "["
                + "{\"name\":\"Old\",\"classPath\":\"java.lang.String\",\"repositoryName\":\"minecraft-present\"},"
                + "{\"name\":\"Old, absent\",\"classPath\":\"com.example.Missing\",\"repositoryName\":\"minecraft-absent\"}"
                + "]";
        release("minecraft-present", "present-1.jar", "present/A.class");

        Bootstrap.run(context());

        assertEquals(java.util.Arrays.asList("prometheus-core-test.jar", "present-1.jar"), loaded());
    }

    @Test
    void offlineUsesTheLastPatchList() throws IOException {
        github.patchesJson = "[{\"name\":\"Present\",\"classPaths\":[\"java.lang.String\"],\"repositoryName\":\"minecraft-present\"}]";
        release("minecraft-present", "present-1.jar", "present/A.class");
        Bootstrap.run(context());
        classpath.clear();

        System.setProperty("prometheus.offline", "true");
        Bootstrap.run(context());
        assertEquals(java.util.Arrays.asList("prometheus-core-test.jar", "present-1.jar"), loaded());
    }

    @Test
    void noPatchListAtAll() {
        // patches.json answers 404 and nothing is cached
        Bootstrap.run(context());
        assertEquals(Collections.singletonList("prometheus-core-test.jar"), loaded());

        classpath.clear();
        System.setProperty("prometheus.offline", "true");
        Bootstrap.run(context());
        assertEquals(Collections.singletonList("prometheus-core-test.jar"), loaded());
    }

    @Test
    void anUnreadablePatchList() {
        github.patchesJson = "{ not a list";
        Bootstrap.run(context());
        assertEquals(Collections.singletonList("prometheus-core-test.jar"), loaded());

        classpath.clear();
        github.patchesJson = "null";
        Bootstrap.run(context());
        assertEquals(Collections.singletonList("prometheus-core-test.jar"), loaded());
    }

    @Test
    void findsTargetsInTheModsFolder() throws IOException {
        // NeoForge runs stage 0 while it's still finding mods: Dawn's client is only a jar there
        github.patchesJson = "["
                + "{\"name\":\"Mod\",\"classPaths\":[\"com.example.dawn.Client\"],\"repositoryName\":\"minecraft-present\"},"
                + "{\"name\":\"Absent\",\"classPaths\":[\"com.example.Missing\"],\"repositoryName\":\"minecraft-absent\"}"
                + "]";
        Files.createDirectories(folder.resolve("mods"));
        Files.write(folder.resolve("mods").resolve("broken.jar"), new byte[]{1, 2, 3});
        TestSupport.jar(folder.resolve("mods").resolve("client.jar"), "com/example/dawn/Client.class");
        release("minecraft-present", "present-1.jar", "present/A.class");
        release("minecraft-absent", "absent-1.jar", "absent/A.class");

        Bootstrap.run(context());

        assertEquals(Arrays.asList("prometheus-core-test.jar", "present-1.jar"), loaded());
    }

    @Test
    void findsTargetsBesideStage0() throws Exception {
        // Dawn's launcher keeps its client, and Prometheus, in a folder of the profile's, not in the mods folder
        github.patchesJson = "[{\"name\":\"Mod\",\"classPaths\":[\"com.example.dawn.Client\"],\"repositoryName\":\"minecraft-present\"}]";
        Path beside = Files.createDirectories(folder.resolve("launcher"));
        TestSupport.jar(beside.resolve("client.jar"), "com/example/dawn/Client.class");
        Path stage0 = TestSupport.jar(beside.resolve("prometheus-minecraft.jar"), "a/A.class");
        release("minecraft-present", "present-1.jar", "present/A.class");
        Object callback = JarCallback.from(stage0.toUri().toURL());
        Map<String, Object> context = context();
        context.remove("gameDir");
        context.put("addToClasspath", callback);

        Bootstrap.run(context);

        List<String> names = new ArrayList<>();
        for (Path jar : JarCallback.added(callback)) names.add(jar.getFileName().toString());
        assertEquals(Arrays.asList("prometheus-core-test.jar", "present-1.jar"), names);
    }

    @Test
    void aFolderThatCantBeListedHasNoJars() throws IOException {
        Files.createDirectories(folder.resolve("mods"));
        assertEquals(Collections.emptyList(), Bootstrap.jarsIn(folder.resolve("mods"), (dir, glob) -> {
            throw new IOException("access denied");
        }));
        assertEquals(Collections.emptyList(), Bootstrap.jarsIn(folder.resolve("missing"), Files::newDirectoryStream));
    }

    @Test
    void findsTargetsInAJarList() throws IOException {
        Path jar = TestSupport.jar(folder.resolve("client.jar"), "com/example/dawn/Client.class");
        assertTrue(Bootstrap.isInJars("com.example.dawn.Client", Collections.singletonList(jar)));
        assertFalse(Bootstrap.isInJars("com.example.dawn.Other", Collections.singletonList(jar)));
        assertFalse(Bootstrap.isInJars("com.example.dawn.Client", Collections.singletonList(folder.resolve("missing.jar"))));
    }

    @Test
    void stage0sFolderIsWhereItsCallbacksComeFrom() throws Exception {
        // a class from a jar: its folder; from the JDK or a classes folder: none
        Object fromJar = new org.opentest4j.AssertionFailedError();
        Path jar = Paths.get(fromJar.getClass().getProtectionDomain().getCodeSource().getLocation().toURI());
        assertEquals(jar.toAbsolutePath().getParent(), Bootstrap.stage0Folder(fromJar));
        assertNull(Bootstrap.stage0Folder(new Object()));
        assertNull(Bootstrap.stage0Folder((Runnable) () -> { }));
        // a code source without a location, or somewhere that isn't a file
        assertNull(Bootstrap.stage0Folder(JarCallback.from(null)));
        assertNull(Bootstrap.stage0Folder(JarCallback.from(new URL("http://127.0.0.1/prometheus-minecraft.jar"))));
    }

    @Test
    void lookingForTargetsWithoutAContextClassLoader() throws IOException {
        github.patchesJson = "[{\"name\":\"Present\",\"classPaths\":[\"java.lang.String\"],\"repositoryName\":\"minecraft-present\"}]";
        release("minecraft-present", "present-1.jar", "present/A.class");
        Thread thread = Thread.currentThread();
        ClassLoader original = thread.getContextClassLoader();
        thread.setContextClassLoader(null);
        try {
            Bootstrap.run(context());
        } finally {
            thread.setContextClassLoader(original);
        }
        assertTrue(loaded().contains("present-1.jar"));
    }

    @Test
    void aBrokenContextIsOnlyLogged() {
        Map<String, Object> context = context();
        context.remove("coreJar");
        assertDoesNotThrow(() -> Bootstrap.run(context));
        assertTrue(classpath.isEmpty());
    }

    @Test
    void initializesPatchesThroughTheGamesClassLoader() throws IOException {
        TestPatches.calls.clear();
        releaseAPatch();
        Map<String, Object> context = context();
        context.put("contract", 2);
        context.put("gameClassLoader", (Supplier<ClassLoader>) BootstrapTest.class::getClassLoader);

        Bootstrap.run(context);

        assertEquals(Collections.singletonList("present test " + System.getProperty("test.version")), TestPatches.calls);
        assertEquals(Arrays.asList("present.mixins.json", Bootstrap.CORE_MIXIN_CONFIG), configs);
        assertNull(System.getProperty(PatchInit.PENDING));
    }

    @Test
    void withoutTheGamesClassLoaderMixinInitializesThem() throws IOException {
        TestPatches.calls.clear();
        releaseAPatch();
        Map<String, Object> context = context(); // contract 1: no gameClassLoader
        Bootstrap.run(context);
        assertTrue(TestPatches.calls.isEmpty());
        assertEquals(Arrays.asList("present.mixins.json", Bootstrap.CORE_MIXIN_CONFIG), configs);

        new PatchInitPlugin().onLoad("");
        assertEquals(Collections.singletonList("present test " + System.getProperty("test.version")), TestPatches.calls);
    }

    @Test
    void aGameClassLoaderThatIsntThereYet() throws IOException {
        TestPatches.calls.clear();
        releaseAPatch();
        Map<String, Object> context = context();
        context.put("gameClassLoader", (Supplier<ClassLoader>) () -> null);
        Bootstrap.run(context);
        assertTrue(TestPatches.calls.isEmpty());
        assertTrue(System.getProperty(PatchInit.PENDING).endsWith(TestPatches.Working.class.getName()));
    }

    @Test
    void aGameClassLoaderWithoutTheCoreLeavesItToMixin() throws IOException {
        TestPatches.calls.clear();
        releaseAPatch();
        Map<String, Object> context = context();
        context.put("gameClassLoader", (Supplier<ClassLoader>) () -> new URLClassLoader(new URL[0], null));
        Bootstrap.run(context);
        assertTrue(TestPatches.calls.isEmpty());
        assertTrue(System.getProperty(PatchInit.PENDING).endsWith(TestPatches.Working.class.getName()));
    }

    @Test
    void skipsPatchesThatNeedANewerCore() throws IOException {
        github.patchesJson = "["
                + "{\"name\":\"Too new\",\"classPaths\":[\"java.lang.String\"],\"repositoryName\":\"minecraft-new\",\"minCore\":\"99\"},"
                + "{\"name\":\"Fine\",\"classPaths\":[\"java.lang.String\"],\"repositoryName\":\"minecraft-fine\",\"minCore\":\"2.0\"}"
                + "]";
        release("minecraft-new", "new-1.jar", "new/A.class");
        release("minecraft-fine", "fine-1.jar", "fine/A.class");
        Bootstrap.run(context());
        assertEquals(Arrays.asList("prometheus-core-test.jar", "fine-1.jar"), loaded());
        assertTrue(configs.isEmpty(), "no entry points, so no core config either");
    }

    @Test
    void comparingCoreVersions() {
        assertTrue(Bootstrap.isCoreRecentEnough("2.0.0", null));
        assertTrue(Bootstrap.isCoreRecentEnough("2.0.0", "2.0"));
        assertTrue(Bootstrap.isCoreRecentEnough("2.1", "2.0.5"));
        assertTrue(Bootstrap.isCoreRecentEnough("2.0.0-SNAPSHOT", "2.0.0"));
        assertFalse(Bootstrap.isCoreRecentEnough("2.0.0", "2.0.1"));
        assertFalse(Bootstrap.isCoreRecentEnough("1.9", "2"));
        assertFalse(Bootstrap.isCoreRecentEnough("2", "2.0.1"));
        assertTrue(Bootstrap.isCoreRecentEnough("2", "2.0"));
        assertTrue(Bootstrap.isCoreRecentEnough("unknown", "2.0"), "a development core skips nothing");
        assertTrue(Bootstrap.isCoreRecentEnough("2.0.0", "two"));
    }

    @Test
    void servicesOfAJarWithout() throws IOException {
        assertTrue(Bootstrap.services(TestSupport.jar(folder.resolve("plain.jar"), "a/B.class")).isEmpty());
    }

    @Test
    void version() throws IOException {
        assertEquals(System.getProperty("test.version"), Bootstrap.version(Bootstrap.class.getResourceAsStream("core.properties")));
        assertEquals("unknown", Bootstrap.version(null));
        assertEquals("unknown", Bootstrap.version(new ByteArrayInputStream("other=1".getBytes(StandardCharsets.UTF_8))));
        assertEquals("unknown", Bootstrap.version(new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("unreadable");
            }
        }));
    }

    @Test
    void patchEntries() {
        Patch patch = new Patch("Essential", Collections.singletonList("gg.essential.Essential"), "minecraft-essential");
        assertEquals("Essential", patch.name);
        assertEquals("minecraft-essential", patch.repositoryName);
        assertEquals(1, patch.classPaths.size());
        assertTrue(Files.exists(coreJar));
        assertEquals("essential", patch.project());
        patch.project = "";
        assertEquals("essential", patch.project());
        patch.project = "custom";
        assertEquals("custom", patch.project());
        assertEquals("dawn", new Patch("Dawn", null, "dawn").project());
    }
}
