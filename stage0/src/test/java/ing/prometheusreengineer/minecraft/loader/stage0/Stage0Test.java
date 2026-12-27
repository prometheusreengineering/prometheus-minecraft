package ing.prometheusreengineer.minecraft.loader.stage0;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

class Stage0Test {
    private Path folder;

    private final List<Path> classpath = new ArrayList<>();
    private final List<String> configs = new ArrayList<>();

    @BeforeEach
    void setUp() throws IOException {
        folder = TestSupport.folder();
        TestSupport.reset(folder);
    }

    @AfterEach
    void tearDown() {
        TestSupport.clear();
    }

    private void run() {
        Stage0.run(Loader.FABRIC, Paths.get("game"), classpath::add, configs::add);
    }

    @Test
    void theFirstHookClaimsTheJvm() throws IOException {
        TestSupport.fakeCore(folder);
        Stage0.run(Loader.MODLAUNCHER, Paths.get("game"), classpath::add, configs::add);
        Object first = System.getProperties().remove("test.bootstrap.context");
        assertEquals("modlauncher", ((Map<?, ?>) first).get("platform"));

        Stage0.run(Loader.NEOFORGE, Paths.get("game"), classpath::add, configs::add);
        assertNull(System.getProperties().get("test.bootstrap.context"), "the second hook starts nothing");
        assertEquals("modlauncher", System.getProperty("prometheus.stage0.claimed"));
    }

    @Test
    void startsTheCoreWithTheContract() throws IOException {
        Path core = TestSupport.fakeCore(folder);
        System.setProperty("test.bootstrap.jars", core.toString());
        System.setProperty("test.bootstrap.configs", "a.mixins.json,b.mixins.json");

        run();

        Map<?, ?> context = (Map<?, ?>) System.getProperties().get("test.bootstrap.context");
        assertEquals(Stage0.CONTRACT, context.get("contract"));
        assertEquals(System.getProperty("test.version"), context.get("stage0Version"));
        assertEquals("fabric", context.get("platform"));
        assertEquals(Paths.get("game"), context.get("gameDir"));
        assertEquals(core, context.get("coreJar"));
        assertEquals(1, classpath.size());
        assertEquals(2, configs.size());
        assertFalse(context.containsKey("gameClassLoader"), "only hooks that have one pass it");
    }

    @Test
    void passesTheGamesClassLoader() throws IOException {
        TestSupport.fakeCore(folder);
        ClassLoader game = getClass().getClassLoader();
        Stage0.run(Loader.FABRIC, Paths.get("game"), classpath::add, configs::add, () -> game);
        Map<?, ?> context = (Map<?, ?>) System.getProperties().get("test.bootstrap.context");
        assertEquals(game, ((java.util.function.Supplier<?>) context.get("gameClassLoader")).get());
    }

    @Test
    void noCoreMeansOff() {
        System.setProperty("prometheus.core.path", folder.resolve("missing.jar").toString());
        run();
        assertNull(System.getProperties().get("test.bootstrap.context"));
    }

    @Test
    void aFailingCoreDoesNotEscape() throws IOException {
        TestSupport.fakeCore(folder);
        System.setProperty("test.bootstrap.throw", "true");
        run();
        assertTrue(TestSupport.read(folder.resolve("logs").resolve("stage0.log")).contains("core: failed"));
    }

    @Test
    void aCoreThatCantLoadDoesNotEscape() throws IOException {
        TestSupport.fakeCore(folder);
        System.setProperty("test.bootstrap.broken", "true");
        run();
        assertTrue(TestSupport.read(folder.resolve("logs").resolve("stage0.log")).contains("core: could not start"));
    }

    /** What each mod loader lists us as: a version typed in by hand is forgotten in a release. */
    @Test
    void everyModFileHasTheVersion() throws IOException {
        String version = System.getProperty("test.version");
        for (String file : new String[]{"META-INF/mods.toml", "META-INF/neoforge.mods.toml", "fabric.mod.json", "mcmod.info"}) {
            assertTrue(modFile(file).matches("(?s).*\\bversion\"? ?[=:] \"" + Pattern.quote(version) + "\".*"), file);
        }
    }

    /** An older jar left in the mods folder has neither the same file name nor the same mod id. */
    @Test
    void startsNextToAnOlderJar() throws IOException {
        String manifest = TestSupport.read(Paths.get("..", "src", "main", "resources", "META-INF", "MANIFEST.MF"));
        assertTrue(manifest.contains("Automatic-Module-Name: prometheus.minecraft"), "or Forge finds the same packages in two modules");
        assertFalse(modFile("fabric.mod.json").contains("\"prometheus\":"), "the older jar's language adapter key");
    }

    private static String modFile(String name) throws IOException {
        try (InputStream in = Stage0.class.getClassLoader().getResourceAsStream(name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            for (int b = in.read(); b != -1; b = in.read()) out.write(b);
            return out.toString("UTF-8");
        }
    }

    @Test
    void version() {
        assertEquals(System.getProperty("test.version"), Stage0.version());
        assertEquals("unknown", Stage0.version(null));
        assertEquals("unknown", Stage0.version(new ByteArrayInputStream("other=1".getBytes(StandardCharsets.UTF_8))));
        assertEquals("unknown", Stage0.version(new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("unreadable");
            }
        }));
    }
}
