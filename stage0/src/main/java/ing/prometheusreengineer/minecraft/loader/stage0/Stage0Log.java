package ing.prometheusreengineer.minecraft.loader.stage0;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * stdout plus {@code <prometheus folder>/logs/stage0.log}, overwritten once per launch. The core logs to
 * {@code loader.log} with minecraft-lib's {@code Log}; this is only what happens before (or instead of) it.
 * Never throws.
 */
public final class Stage0Log {
    private Stage0Log() {}

    /**
     * A system property, so the two hooks NeoForge 1.21.1 loads with different class loaders share one file.
     */
    private static final String STARTED = "prometheus.stage0.log.started";

    public static void info(String format, Object... args) {
        write("INFO", format(format, args), null);
    }

    public static void warn(String format, Object... args) {
        write("WARN", format(format, args), null);
    }

    public static void error(String message, Throwable t) {
        write("ERROR", message, t);
    }

    private static synchronized void write(String level, String message, Throwable t) {
        // the same layout as minecraft-lib's Log (LogFile.line), which stage 0 can't depend on
        String line = now() + " " + (level.length() == 4 ? level + " " : level) + " ["
                + Thread.currentThread().getName() + "] (Prometheus/stage0) " + message;
        System.out.println(line);
        if (t != null) t.printStackTrace(System.out);

        try {
            Path file = Settings.configFolder().resolve("logs").resolve("stage0.log");
            Files.createDirectories(file.getParent());
            boolean first = System.getProperties().putIfAbsent(STARTED, "true") == null;
            try (Writer out = Files.newBufferedWriter(file, StandardCharsets.UTF_8, StandardOpenOption.CREATE, first ? StandardOpenOption.TRUNCATE_EXISTING : StandardOpenOption.APPEND)) {
                if (first) out.write(header());
                out.write(line + System.lineSeparator());
                if (t != null) out.write(stackTrace(t));
            }
        } catch (IOException | RuntimeException ignored) {
            // stdout already has it
        }
    }

    private static String now() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS").format(new Date());
    }

    /**
     * The same header as minecraft-lib's log files. The hook stands in for their environment: stage 0 knows which one
     * started it, and the core's {@code loader.log} names the loader and client from it.
     */
    static String header() {
        String n = System.lineSeparator();
        return "==== Prometheus/stage0 log, started " + now() + " ====" + n
                + "jar:         " + jar(Stage0Log.class) + n
                + "java:        " + System.getProperty("java.version") + " (" + System.getProperty("java.vendor") + ")" + n
                + "os:          " + System.getProperty("os.name") + " " + System.getProperty("os.version")
                + " (" + System.getProperty("os.arch") + ")" + n
                + "folder:      " + Settings.configFolder() + n
                + "hook:        " + System.getProperty("prometheus.stage0.claimed", "none yet") + n;
    }

    /**
     * Where {@code type} was loaded from: stage 0's jar, for the header.
     */
    static String jar(Class<?> type) {
        try {
            return type.getProtectionDomain().getCodeSource().getLocation().toString();
        } catch (RuntimeException e) { // no code source, or a security manager in the way
            return "unknown";
        }
    }

    private static String format(String format, Object[] args) {
        if (args.length == 0) return format;
        try {
            return String.format(Locale.ROOT, format, args);
        } catch (RuntimeException e) {
            return format;
        }
    }

    private static String stackTrace(Throwable t) {
        StringWriter out = new StringWriter();
        t.printStackTrace(new PrintWriter(out));
        return out.toString();
    }
}
