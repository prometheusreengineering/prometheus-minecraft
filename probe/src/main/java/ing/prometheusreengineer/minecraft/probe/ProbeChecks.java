package ing.prometheusreengineer.minecraft.probe;

import ing.prometheusreengineer.minecraft.patch.PatchContext;
import ing.prometheusreengineer.minecraft.util.os.OS;
import ing.prometheusreengineer.verity.api.Verity;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the loader did in this game, checked from inside it for Verity ({@code .github/workflows/verity.yml}); a no-op
 * outside Verity.
 * <br>
 * The game starts with only stage 0 installed, pointed at CI's fake GitHub ({@code .github/scripts/fake_github.py}),
 * which serves the core built from this commit and this probe as the latest release of {@code minecraft-probe}. So
 * every check here is the real path a player's game takes: stage 0 downloads and verifies the core from its fixed
 * URL, the core reads patches.json, downloads and verifies the probe from its release, loads it, registers its mixin
 * config and initializes it on the game's side; the probe's mixin then runs in the game's entry point.
 * <br>
 * The checks run on a thread of their own: they wait for the game's {@code main}, check the loader's logs and caches,
 * let the game run on for {@code prometheus.probe.runSec} seconds (a loader that broke the game's own start crashes it
 * there), write the coverage data and finish.
 */
public final class ProbeChecks {
    private ProbeChecks() {}

    static final String INIT = "prometheus.probe.init";
    private static final String MAIN = "prometheus.probe.main";
    /** The SHA-256 of the core CI serves; the probe's release tag. Set by .github/scripts/verity_profile.sh. */
    private static final String CORE_SHA256 = "prometheus.probe.coreSha256";
    private static final String TAG = "prometheus.probe.tag";
    private static final String MAIN_TIMEOUT = "prometheus.probe.mainTimeoutSec";
    private static final String RUN = "prometheus.probe.runSec";
    private static final Pattern HOOK = Pattern.compile(" stage0: \\S+ on (\\S+), java ");

    /**
     * From the game's entry point ({@code MixinMain}). Records, in system properties (the mixin may run in another
     * class loader's copy of this class), that it ran and whether it sees the {@link PrometheusProbe} the core
     * initialized.
     */
    public static void mainReached() {
        boolean initialized = System.getProperty(INIT) != null;
        boolean sameLoader = PrometheusProbe.context != null;
        System.setProperty(MAIN, initialized + "," + sameLoader + "," + Thread.currentThread().getName());
    }

    static void start(PatchContext context) {
        if (!Verity.isActive()) return;
        Thread thread = new Thread(() -> run(context), "prometheus-probe");
        thread.setDaemon(true);
        thread.start();
    }

    private static void run(PatchContext context) {
        try {
            checks(context);
        } catch (Throwable t) {
            Verity.fail("probe checks", t);
        } finally {
            Verity.log("coverage data " + (Coverage.dump() ? "written" : "not written (no JaCoCo agent)"));
            Verity.finish();
        }
    }

    private static void checks(PatchContext context) throws InterruptedException {
        Path folder = OS.getConfigFolder();
        Verity.log("prometheus folder: " + folder);
        Verity.pass("the core initialized the probe on " + context.platform() + ", core " + context.coreVersion());

        String main = awaitMain(Long.getLong(MAIN_TIMEOUT, 300));
        if (main == null) {
            Verity.fail("the probe's mixin ran in net.minecraft.client.main.Main",
                    "the game's main never ran it: the core didn't register the probe's mixin config where Mixin reads it");
        } else {
            String[] parts = main.split(",", 3);
            Verity.pass("the probe's mixin ran in net.minecraft.client.main.Main (thread " + parts[2] + ")");
            check("the probe was initialized before the game started", Boolean.parseBoolean(parts[0]),
                    "main ran before the probe's init");
            check("the probe was initialized on the game's class loader", Boolean.parseBoolean(parts[1]),
                    "the PrometheusProbe the game sees was never initialized: init ran in another class loader");
        }

        List<String> stage0 = lines(folder.resolve("logs").resolve("stage0.log"));
        List<String> loader = lines(folder.resolve("logs").resolve("loader.log"));
        attach(folder.resolve("logs").resolve("stage0.log"));
        attach(folder.resolve("logs").resolve("loader.log"));

        String hook = null;
        for (String line : stage0) {
            Matcher matcher = HOOK.matcher(line);
            if (matcher.find()) hook = matcher.group(1);
        }
        check("stage 0's " + (hook != null ? hook : "?") + " hook started the core",
                hook != null && hook.equals(context.platform()),
                "stage0.log names hook " + hook + ", the core says platform " + context.platform());

        String sha256 = System.getProperty(CORE_SHA256, "");
        Path core = folder.resolve("cache").resolve("core").resolve("prometheus-core-" + sha256 + ".jar");
        check("stage 0 downloaded the core from core.url and verified it",
                contains(stage0, " core: downloaded prometheus-core-" + sha256 + ".jar") && sha256.equals(sha256(core)),
                "expected the line 'core: downloaded " + core.getFileName() + "' in stage0.log and that jar in the cache");

        check("the core read patches.json from patches.url, and the probe applies",
                contains(loader, " patches: 1 applicable: [probe]"), "no 'patches: 1 applicable: [probe]' in loader.log");

        String tag = System.getProperty(TAG, "");
        Path cache = folder.resolve("cache").resolve("patches").resolve("minecraft-probe");
        Properties release = properties(cache.resolve("release.properties"));
        String file = release.getProperty("file", "");
        check("the core downloaded the probe from its release and verified it",
                contains(loader, " minecraft-probe: downloaded ") && tag.equals(release.getProperty("tag"))
                        && !file.isEmpty() && release.getProperty("sha256", "-").equals(sha256(cache.resolve(file))),
                "expected 'minecraft-probe: downloaded' in loader.log and release " + tag + " in " + cache
                        + "/release.properties, got " + release);

        check("the core loaded the probe", contains(loader, " probe: loaded "), "no 'probe: loaded' in loader.log");

        List<String> problems = new ArrayList<>();
        for (String line : stage0) if (isProblem(line)) problems.add("stage0.log: " + line);
        for (String line : loader) if (isProblem(line)) problems.add("loader.log: " + line);
        check("no warnings or errors in stage0.log and loader.log", problems.isEmpty(), String.join("\n", problems));

        long run = Long.getLong(RUN, 60);
        TimeUnit.SECONDS.sleep(run);
        Verity.pass("the game ran " + run + " s with the loader");
    }

    /** The {@link #MAIN} record, or null if main didn't run within {@code seconds}. */
    private static String awaitMain(long seconds) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        while (System.nanoTime() < end) {
            String main = System.getProperty(MAIN);
            if (main != null) return main;
            TimeUnit.MILLISECONDS.sleep(200);
        }
        return System.getProperty(MAIN);
    }

    private static void check(String name, boolean ok, String failure) {
        if (ok) Verity.pass(name);
        else Verity.fail(name, failure);
    }

    /** The lib's layout: {@code <date> <time> <LEVEL> [thread] (...) message}. */
    private static boolean isProblem(String line) {
        String[] parts = line.trim().split("\\s+", 4);
        return parts.length >= 3 && (parts[2].equals("WARN") || parts[2].equals("ERROR"));
    }

    private static boolean contains(List<String> lines, String text) {
        for (String line : lines) if (line.contains(text)) return true;
        return false;
    }

    private static List<String> lines(Path file) {
        try {
            return Files.readAllLines(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            Verity.log(file.getFileName() + ": unreadable: " + e);
            return new ArrayList<>();
        }
    }

    private static void attach(Path file) {
        try {
            Verity.attach(file.getFileName().toString(), Files.readAllBytes(file));
        } catch (IOException e) {
            Verity.log(file.getFileName() + ": not attached: " + e);
        }
    }

    private static Properties properties(Path file) {
        Properties properties = new Properties();
        try (Reader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            properties.load(in);
        } catch (IOException e) {
            Verity.log(file + ": unreadable: " + e);
        }
        return properties;
    }

    /** Lowercase hex, or null if the file can't be read. */
    private static String sha256(Path file) {
        try (InputStream in = Files.newInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[1 << 16];
            for (int n; (n = in.read(buffer)) != -1; ) digest.update(buffer, 0, n);
            StringBuilder hex = new StringBuilder();
            for (byte b : digest.digest()) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (Exception e) {
            return null;
        }
    }
}
