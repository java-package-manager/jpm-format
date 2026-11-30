package dev.jpm.format;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * What differs when jpm-format runs as a native image ({@code jpm build --native}).
 *
 * <p>javac is compiled into the image, but it reads the platform classes ({@code java.base} and the rest) from a
 * JDK's {@code lib/modules}, through the image's {@code jrt:} file system, so the image still needs a JDK on disk:
 * {@code JPM_JAVA_HOME} or {@code JAVA_HOME} when it is the image's Java version, else the one
 * {@code jpm java home} names (jpm installs it if needed), else {@code JPM_JAVA_HOME} or {@code JAVA_HOME} of an
 * older version. The image cannot read the class files of a newer JDK.
 *
 * <p>A native image cannot load jars at run time, so what does runs on that JDK's JVM from jpm-format's jar:
 * {@code JPM_FORMAT_CLASSPATH}, else {@code jpm-format-<version>-bundle.jar} next to the binary (what
 * {@code jpm build --bundle --native} writes to {@code dist/}). {@link Main} moves the whole command there for
 * custom rules and another {@code java.style}; Spotless's steps run in a {@link SpotlessWorker}.
 */
final class NativeImage {
    /**
     * The Java version of the javac in the image.
     */
    static final int JAVAC = Runtime.version().feature();

    /**
     * A JDK: its folder and Java version.
     */
    record Jdk(Path home, int major) {
        String java() {
            return home.resolve("bin").resolve(windows() ? "java.exe" : "java").toString();
        }
    }

    private static volatile Jdk jdk;

    private NativeImage() {
    }

    /**
     * True when this is the native image.
     */
    static boolean active() {
        return System.getProperty("org.graalvm.nativeimage.imagecode") != null;
    }

    /**
     * The JDK javac reads the platform classes from and Spotless's steps run on. Throws if there is none.
     */
    static Jdk jdk() {
        Jdk j = jdk;
        if (j != null) return j;
        List<Jdk> env = new ArrayList<>();
        for (String var : List.of("JPM_JAVA_HOME", "JAVA_HOME")) {
            Jdk e = read(System.getenv(var));
            if (e != null && e.major() <= JAVAC) env.add(e);
        }
        j = env.stream().filter(e -> e.major() == JAVAC).findFirst().orElse(null);
        if (j == null) j = read(Jdks.fromJpm(Integer.toString(JAVAC)));
        if (j == null && !env.isEmpty()) j = env.get(0);
        if (j == null) {
            throw new FormatException("jpm-format's native binary needs a JDK " + JAVAC
                    + " (or older, from 9 on) for javac's platform classes; set JAVA_HOME to one");
        }
        return jdk = j;
    }

    /**
     * The JDK in a folder, or null if it is not one the image can use: it needs {@code lib/modules} (Java 9 or
     * newer) and the version in its {@code release} file.
     */
    static Jdk read(String home) {
        if (home == null || home.isBlank()) return null;
        Path dir = Path.of(home);
        if (!Files.isRegularFile(dir.resolve("lib").resolve("modules"))) return null;
        try {
            for (String line : Files.readAllLines(dir.resolve("release"), StandardCharsets.UTF_8)) {
                if (!line.startsWith("JAVA_VERSION=")) continue;
                String v = line.substring("JAVA_VERSION=".length()).replace("\"", "").strip();
                int end = 0;
                while (end < v.length() && Character.isDigit(v.charAt(end))) end++;
                return end == 0 ? null : new Jdk(dir, Integer.parseInt(v.substring(0, end)));
            }
        } catch (IOException | RuntimeException e) {
            return null;
        }
        return null;
    }

    /**
     * Makes javac read the platform classes from {@link #jdk()}. Must run before javac's classes are first used.
     */
    static void useJdk() {
        System.setProperty("java.home", jdk().home().toString());
    }

    /**
     * jpm-format's jar classpath for a JVM, for {@code what}, which needs one. Throws if there is none.
     */
    static String classpath(String what) {
        String cp = System.getenv("JPM_FORMAT_CLASSPATH");
        if (cp != null && !cp.isBlank()) return cp;
        Path bundle = ProcessHandle.current()
                .info()
                .command()
                .map(c -> Path.of(c).toAbsolutePath().resolveSibling("jpm-format-" + Main.VERSION + "-bundle.jar"))
                .orElse(null);
        if (bundle != null && Files.isRegularFile(bundle)) return bundle.toString();
        throw new FormatException(what + ": this runs on a JVM, which jpm-format's native binary starts from jpm-format-"
                + Main.VERSION + "-bundle.jar next to it or from the classpath in JPM_FORMAT_CLASSPATH; neither is there");
    }

    private static boolean windows() {
        return System.getProperty("os.name").toLowerCase().contains("win");
    }
}
