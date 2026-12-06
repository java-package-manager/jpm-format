package dev.jpm.format;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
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
 * {@code jpm build --bundle --native} writes to {@code dist/}), else, when jpm built the binary as a native extension
 * and started it, the classpath jpm runs jpm-format with on the JVM ({@link #fromJpm}). {@link Main} moves the whole command there for
 * custom rules and another {@code java.style}; Spotless's steps run in a {@link SpotlessWorker}.
 */
final class NativeImage {
    /**
     * The Java version of the javac in the image.
     */
    static final int JAVAC = Runtime.version().feature();

    /**
     * The environment variable that makes jpm-format on the JVM write its classpath to a file and exit.
     */
    static final String CLASSPATH_TO = "JPM_FORMAT_CLASSPATH_TO";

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
     * jpm-format's jar classpath for a JVM, for {@code what}, which needs one: {@code JPM_FORMAT_CLASSPATH}, else
     * the bundle next to the binary, else the classpath jpm runs jpm-format with on the JVM ({@link #fromJpm}).
     * Throws if there is none.
     */
    static String classpath(String what) {
        String cp = System.getenv("JPM_FORMAT_CLASSPATH");
        if (cp != null && !cp.isBlank()) return cp;
        Path self = ProcessHandle.current().info().command().map(c -> Path.of(c).toAbsolutePath()).orElse(null);
        if (self != null) {
            Path bundle = self.resolveSibling("jpm-format-" + Main.VERSION + "-bundle.jar");
            if (Files.isRegularFile(bundle)) return bundle.toString();
        }
        String jpm = System.getenv("JPM_EXE");
        if (self != null && jpm != null && !jpm.isBlank()) {
            return fromJpm(jpm, self, Path.of(System.getProperty("user.home"), ".cache", "jpm-format"), what);
        }
        throw new FormatException(what + ": this runs on a JVM, which jpm-format's native binary starts from jpm-format-"
                + Main.VERSION + "-bundle.jar next to it or from the classpath in JPM_FORMAT_CLASSPATH; neither is there");
    }

    /**
     * The classpath jpm runs jpm-format with on the JVM, when jpm built this binary as a native extension (its ADR
     * 0024) and started it: {@code jpm format --version} with {@code JPM_NATIVE_EXTENSIONS=0} runs the JVM build,
     * which writes its classpath to the file in {@link #CLASSPATH_TO} ({@link #writeClasspath}). It is kept in
     * {@code cacheDir} ({@code ~/.cache/jpm-format/}) per binary, until the binary changes or an entry is gone.
     */
    static String fromJpm(String jpm, Path self, Path cacheDir, String what) {
        Path cache = null;
        try {
            String key = self + "\n" + Files.getLastModifiedTime(self).toMillis() + "\n" + Files.size(self);
            cache = cacheDir.resolve("classpath-" + Main.VERSION + "-" + Hashing.sha256(key).substring(0, 12) + ".txt");
            String cp = Files.isRegularFile(cache) ? Files.readString(cache, StandardCharsets.UTF_8).strip() : "";
            if (!cp.isEmpty() && Arrays.stream(cp.split(File.pathSeparator)).allMatch(e -> Files.exists(Path.of(e))))
                return cp;
        } catch (IOException | RuntimeException e) {
            cache = null;
        }
        String cp = probe(jpm, what);
        if (cache != null) {
            try {
                Files.createDirectories(cache.getParent());
                Path tmp = Files.createTempFile(cache.getParent(), "classpath-", ".tmp");
                Files.writeString(tmp, cp, StandardCharsets.UTF_8);
                Files.move(tmp, cache, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException | RuntimeException ignored) {
            }
        }
        return cp;
    }

    private static String probe(String jpm, String what) {
        Path out = null;
        try {
            out = Files.createTempFile("jpm-format-classpath-", ".txt");
            ProcessBuilder pb = new ProcessBuilder(jpm, "format", "--version").redirectErrorStream(true);
            pb.environment().put("JPM_NATIVE_EXTENSIONS", "0");
            pb.environment().put(CLASSPATH_TO, out.toString());
            Process p = pb.start();
            p.getOutputStream().close();
            String log = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
            int code = p.waitFor();
            String cp = Files.readString(out, StandardCharsets.UTF_8).strip();
            if (code == 0 && !cp.isEmpty()) return cp;
            throw new FormatException(what + ": this runs on a JVM, and `" + jpm + " format --version` with"
                    + " JPM_NATIVE_EXTENSIONS=0 did not name jpm-format's classpath (exit " + code + ")"
                    + (log.isEmpty() ? "" : ":\n" + log));
        } catch (IOException e) {
            throw new FormatException(what + ": this runs on a JVM, whose classpath jpm-format could not get from "
                    + jpm + ": " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new FormatException(what + ": interrupted while asking jpm for jpm-format's classpath");
        } finally {
            if (out != null) {
                try {
                    Files.deleteIfExists(out);
                } catch (IOException ignored) {
                }
            }
        }
    }

    /**
     * On the JVM, with {@link #CLASSPATH_TO} set: writes this JVM's classpath there and returns true. The native
     * binary, which has none, refuses, so that a jpm that ignores {@code JPM_NATIVE_EXTENSIONS=0} cannot make the
     * question go round in a loop.
     */
    static boolean writeClasspath() {
        String to = System.getenv(CLASSPATH_TO);
        if (to == null || to.isBlank()) return false;
        if (active()) throw new FormatException("jpm started jpm-format's native binary with JPM_NATIVE_EXTENSIONS=0");
        try {
            Files.writeString(Path.of(to), System.getProperty("java.class.path"), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new FormatException("could not write the classpath to " + to + ": " + e.getMessage());
        }
        return true;
    }

    private static boolean windows() {
        return System.getProperty("os.name").toLowerCase().contains("win");
    }
}
