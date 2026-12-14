package ing.prometheusreengineer.minecraft.loader.core;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;
import ing.prometheusreengineer.minecraft.log.Log;
import ing.prometheusreengineer.minecraft.util.Settings;
import ing.prometheusreengineer.minecraft.util.http.Http;
import ing.prometheusreengineer.minecraft.util.io.AtomicFiles;
import ing.prometheusreengineer.minecraft.util.os.OS;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.CodeSource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;

/**
 * The core's entry point, called by stage 0 through {@link #run(Map)} with only JDK types (see stage 0's
 * {@code Stage0.CONTRACT} for the keys).
 * <br>
 * Puts its own jar (and so minecraft-lib) on the game's class path for the patches, then does what the loader always
 * did: read patches.json, keep the patches whose target class is present (or in a mod's jar), fetch each one's latest release, add it to
 * the game's class path and register its mixin configs. Then each patch's {@code PrometheusPatch} is initialized on
 * the game's side ({@link PatchInit}). Runs inside stage 0's child-first class loader.
 */
public final class Bootstrap {
    private static final Log log = Log.get("loader");
    private static final Gson GSON = new Gson();
    private static final String PATCHES_URL = "https://raw.githubusercontent.com/prometheusreengineering/prometheus-minecraft/main/patches.json";
    private static final String SERVICES = "META-INF/services/ing.prometheusreengineer.minecraft.patch.PrometheusPatch";
    /**
     * The core's own config (no mixins, only {@link PatchInitPlugin}). Also in the jar's {@code MixinConfigs} manifest
     * entry, for NeoForge without ModLauncher, where stage 0 can't register configs.
     */
    static final String CORE_MIXIN_CONFIG = "prometheus-core.mixins.json";

    private final Map<String, Object> context;
    private final Consumer<Path> addToClasspath;
    private final Consumer<String> addMixinConfig;

    @SuppressWarnings("unchecked") //checked by stage0
    private Bootstrap(@NotNull Map<String, Object> context) {
        this.context = context;
        addToClasspath = (Consumer<Path>) context.get("addToClasspath");
        addMixinConfig = (Consumer<String>) context.get("addMixinConfig");
    }

    /**
     * Never throws: the worst case is no patches this launch.
     */
    @SuppressWarnings("unused") //used by stage0
    public static void run(@NotNull Map<String, Object> context) {
        // this copy of the lib only serves the core (patches see the one on the game's class path), so its lines are the loader's
        Log.setOwner("loader");
        try {
            new Bootstrap(context).patch();
        } catch (Throwable t) {
            log.error("core: failed, no patches this launch", t);
        }
    }

    private void patch() {
        log.info("core: %s, stage0 %s (contract %s) on %s", version(), context.get("stage0Version"), context.get("contract"), context.get("platform"));

        // patches compile against minecraft-lib as provided, so it has to be where their classes are
        Path coreJar = (Path) context.get("coreJar");
        addToClasspath.accept(coreJar);
        log.info("class path: added %s for the patches", coreJar.getFileName());

        List<Patch> applicable = new ArrayList<>();
        Set<String> repositories = new HashSet<>();
        List<Path> modJars = modJars();
        for (Patch patch : patches()) {
            // one jar per repo, even if two entries point at it
            if (isTargetPresent(patch, modJars) && repositories.add(patch.repositoryName)) applicable.add(patch);
        }
        log.info("patches: %d applicable: %s", applicable.size(), names(applicable));

        String version = version();
        List<String[]> inits = new ArrayList<>();
        for (Patch patch : applicable) {
            try {
                if (!isCoreRecentEnough(version, patch.minCore)) {
                    log.warn("%s: skipped, needs core %s or newer (this is %s)", patch.project(), patch.minCore, version);
                    continue;
                }
                Path jar = ReleaseResolver.resolve(patch.repositoryName);
                if (jar == null) {
                    log.warn("%s: skipped, no jar", patch.project());
                    continue;
                }
                List<String> entryPoints = services(jar);
                addToClasspath.accept(jar);
                for (String config : mixinConfigs(jar)) addMixinConfig.accept(config);
                for (String entryPoint : entryPoints) inits.add(new String[]{patch.project(), entryPoint});
                log.info("%s: loaded %s", patch.project(), jar.getFileName());
            } catch (Throwable t) {
                // one broken patch must not take the others down
                log.error("%s: failed to load", patch.project(), t);
            }
        }
        if (!inits.isEmpty()) init(inits, version);
    }

    /**
     * Leaves the patches' {@code PrometheusPatch} classes for {@link PatchInit}, then has it called on the game's side:
     * right away where stage 0 gives the game's class loader (contract 2+), and in any case through the core's own
     * mixin config, whose plugin runs it once Mixin prepares the configs. Whichever runs first does it.
     */
    private void init(@NotNull List<String[]> inits, @NotNull String version) {
        System.setProperty(PatchInit.PLATFORM, String.valueOf(context.get("platform")));
        System.setProperty(PatchInit.CORE_VERSION, version);
        System.setProperty(PatchInit.PENDING, PatchInit.encode(inits));
        addMixinConfig.accept(CORE_MIXIN_CONFIG);

        ClassLoader game = gameClassLoader();
        if (game == null) {
            log.info("init: %d patch(es) wait for Mixin to load the game's class loader", inits.size());
            return;
        }
        try {
            // runPending catches everything itself, so what lands here is the game's loader not having it
            Class.forName(PatchInit.class.getName(), true, game).getMethod("runPending").invoke(null);
        } catch (Throwable t) {
            log.warn("init: not run through the game's class loader, Mixin will run it", t);
        }
    }

    @SuppressWarnings("unchecked") //checked by stage0
    private @Nullable ClassLoader gameClassLoader() {
        Object supplier = context.get("gameClassLoader");
        return supplier instanceof Supplier ? ((Supplier<ClassLoader>) supplier).get() : null;
    }

    /**
     * The entry points a patch jar declares in {@code META-INF/services}, one class per line, {@code #} comments
     * allowed (as {@link java.util.ServiceLoader} reads them).
     */
    static @NotNull List<String> services(@NotNull Path jar) throws IOException {
        List<String> classes = new ArrayList<>();
        try (JarFile file = new JarFile(jar.toFile())) {
            ZipEntry entry = file.getEntry(SERVICES);
            if (entry == null) return classes;
            try (InputStream in = file.getInputStream(entry)) {
                for (String line : new String(readAll(in), StandardCharsets.UTF_8).split("\n")) {
                    int comment = line.indexOf('#');
                    String name = (comment >= 0 ? line.substring(0, comment) : line).trim();
                    if (!name.isEmpty()) classes.add(name);
                }
            }
        }
        return classes;
    }

    private static byte @NotNull [] readAll(@NotNull InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int read; (read = in.read(buffer)) != -1; ) out.write(buffer, 0, read);
        return out.toByteArray();
    }

    /**
     * Whether core {@code version} is at least {@code minCore}, comparing dotted numbers. A missing or unparseable
     * side counts as recent enough: a development core shouldn't skip anything.
     */
    static boolean isCoreRecentEnough(@NotNull String version, @Nullable String minCore) {
        if (minCore == null) return true;
        int[] have = numbers(version);
        int[] need = numbers(minCore);
        if (have == null || need == null) return true;
        for (int i = 0; i < Math.max(have.length, need.length); i++) {
            int a = i < have.length ? have[i] : 0;
            int b = i < need.length ? need[i] : 0;
            if (a != b) return a > b;
        }
        return true;
    }

    /**
     * {@code 2.1.0} or {@code 2.1.0-SNAPSHOT} as {@code [2, 1, 0]}; null if it isn't one.
     */
    private static int @Nullable [] numbers(@NotNull String version) {
        String plain = version.split("-", 2)[0];
        if (!plain.matches("\\d+(\\.\\d+)*")) return null;
        String[] parts = plain.split("\\.");
        int[] numbers = new int[parts.length];
        for (int i = 0; i < parts.length; i++) numbers[i] = Integer.parseInt(parts[i]);
        return numbers;
    }

    /**
     * patches.json from GitHub, else the last copy that was fetched.
     */
    private static @NotNull List<Patch> patches() {
        Path cache = OS.getConfigFolder().resolve("cache").resolve("patches.json");
        String json = null;
        if (!Settings.getBoolean("offline", false)) {
            try {
                json = Http.getString(Settings.get("patches.url", PATCHES_URL), Collections.emptyMap());
                AtomicFiles.writeString(cache, json);
            } catch (IOException e) {
                log.warn("patches.json: could not fetch: %s", e.toString()); // expected offline, one line
            }
        }
        try {
            if (json == null && Files.isRegularFile(cache)) {
                json = new String(Files.readAllBytes(cache), StandardCharsets.UTF_8);
                log.info("patches.json: using the cached copy");
            }
            if (json == null) return Collections.emptyList();
            List<Patch> patches = GSON.fromJson(json, new TypeToken<List<Patch>>() {}.getType());
            return patches == null ? Collections.emptyList() : patches;
        } catch (IOException | JsonParseException e) {
            log.error("patches.json: unreadable, no patches this launch: %s", e.toString());
            return Collections.emptyList();
        }
    }

    /**
     * Any of the patch's classes: its target usually has a different entry class on each platform. On a class loader,
     * or in one of the mods' jars.
     */
    private static boolean isTargetPresent(@NotNull Patch patch, @NotNull List<Path> modJars) {
        for (String className : patch.classes()) {
            if (className != null && (isClassPresent(className) || isInJars(className, modJars))) return true;
        }
        return false;
    }

    /**
     * The jars in the game's mods folder and in the folder stage 0 was loaded from. NeoForge runs stage 0 while it's
     * still finding mods, so a mod's classes aren't on any class loader yet; and launchers can keep mods out of the
     * game's mods folder (Dawn's keeps its client, and Prometheus, in a folder of the profile's).
     */
    private @NotNull List<Path> modJars() {
        Set<Path> folders = new LinkedHashSet<>();
        Object gameDir = context.get("gameDir");
        if (gameDir instanceof Path) folders.add(((Path) gameDir).resolve("mods"));
        Path stage0 = stage0Folder(addToClasspath);
        if (stage0 != null) folders.add(stage0);
        List<Path> jars = new ArrayList<>();
        for (Path folder : folders) jars.addAll(jarsIn(folder, Files::newDirectoryStream));
        return jars;
    }

    /**
     * {@link Files#newDirectoryStream(Path, String)}, swappable so tests can reach a folder that can't be listed.
     */
    interface Lister {
        @NotNull DirectoryStream<Path> list(@NotNull Path folder, @NotNull String glob) throws IOException;
    }

    /**
     * The jars in {@code folder}; none when it isn't a folder or can't be listed.
     */
    static @NotNull List<Path> jarsIn(@NotNull Path folder, @NotNull Lister lister) {
        List<Path> jars = new ArrayList<>();
        if (!Files.isDirectory(folder)) return jars;
        try (DirectoryStream<Path> files = lister.list(folder, "*.jar")) {
            for (Path jar : files) jars.add(jar);
        } catch (IOException e) {
            log.warn("mods: can't list %s: %s", folder, e.toString());
        }
        return jars;
    }

    /**
     * The folder of stage 0's jar: where the class of one of its callbacks comes from. Null when it isn't a jar.
     */
    static @Nullable Path stage0Folder(@NotNull Object callback) {
        try {
            CodeSource source = callback.getClass().getProtectionDomain().getCodeSource();
            if (source == null || source.getLocation() == null) return null;
            Path location = Paths.get(source.getLocation().toURI());
            return Files.isRegularFile(location) ? location.toAbsolutePath().getParent() : null;
        } catch (Exception e) {
            return null;
        }
    }

    static boolean isInJars(@NotNull String className, @NotNull List<Path> jars) {
        String entry = className.replace('.', '/') + ".class";
        for (Path jar : jars) {
            try (JarFile file = new JarFile(jar.toFile())) {
                if (file.getEntry(entry) != null) return true;
            } catch (IOException e) {
                // not a jar we can read
            }
        }
        return false;
    }

    /**
     * Several class loaders, because which one can see the target differs between platforms.
     */
    private static boolean isClassPresent(@NotNull String className) {
        ClassLoader[] loaders = {Thread.currentThread().getContextClassLoader(), Bootstrap.class.getClassLoader(), ClassLoader.getSystemClassLoader()};
        for (ClassLoader loader : loaders) {
            if (loader == null) continue;
            try {
                Class.forName(className, false, loader);
                return true;
            } catch (Throwable ignored) {
                // not here
            }
        }
        return false;
    }

    private static @NotNull List<String> mixinConfigs(@NotNull Path jar) throws IOException {
        List<String> configs = new ArrayList<>();
        try (JarFile file = new JarFile(jar.toFile())) {
            for (ZipEntry entry : Collections.list(file.entries())) {
                if (entry.getName().endsWith(".mixins.json")) configs.add(entry.getName());
            }
        }
        return configs;
    }

    private static @NotNull String names(@NotNull List<Patch> patches) {
        List<String> names = new ArrayList<>();
        for (Patch patch : patches) names.add(patch.project());
        return names.toString();
    }

    private static @NotNull String version() {
        return version(Bootstrap.class.getResourceAsStream("core.properties"));
    }

    /**
     * The {@code version} in a core.properties, or "unknown" if there's none or it can't be read.
     */
    static @NotNull String version(@Nullable InputStream properties) {
        try (InputStream in = properties) {
            Properties read = new Properties();
            if (in != null) read.load(in);
            return read.getProperty("version", "unknown");
        } catch (IOException e) {
            return "unknown";
        }
    }
}
