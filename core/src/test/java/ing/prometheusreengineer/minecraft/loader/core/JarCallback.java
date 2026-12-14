package ing.prometheusreengineer.minecraft.loader.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.file.Path;
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.security.cert.Certificate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * An {@code addToClasspath} callback as stage 0 passes one: a class loaded from a jar, so {@link Bootstrap#stage0Folder}
 * finds that jar's folder. {@link #from} defines a copy of this class with any code source; public, since that copy is
 * in another class loader's package.
 */
public final class JarCallback implements Consumer<Path> {
    public final List<Path> added = new ArrayList<>();

    @Override
    public void accept(Path jar) {
        added.add(jar);
    }

    /**
     * A new instance of a copy of this class whose code source is {@code location} (null for none).
     */
    static Object from(URL location) throws Exception {
        byte[] bytes;
        try (InputStream in = JarCallback.class.getResourceAsStream("JarCallback.class")) {
            bytes = readAll(in);
        }
        ProtectionDomain domain = new ProtectionDomain(new CodeSource(location, (Certificate[]) null), null);
        Class<?> copy = new ClassLoader(JarCallback.class.getClassLoader()) {
            Class<?> define() {
                return defineClass(JarCallback.class.getName(), bytes, 0, bytes.length, domain);
            }
        }.define();
        return copy.getDeclaredConstructor().newInstance();
    }

    @SuppressWarnings("unchecked")
    static List<Path> added(Object callback) throws ReflectiveOperationException {
        return (List<Path>) callback.getClass().getField("added").get(callback);
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int n; (n = in.read(buffer)) != -1; ) out.write(buffer, 0, n);
        return out.toByteArray();
    }
}
