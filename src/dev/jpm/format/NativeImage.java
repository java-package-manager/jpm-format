package dev.jpm.format;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * What differs when jpm-format runs as a native image ({@code jpm build --native}).
 *
 * <p>javac is compiled into the image, but it reads the platform classes ({@code java.base} and the rest) from a
 * JDK's {@code lib/modules}, through the image's {@code jrt:} file system, so the image still needs a JDK on disk:
 * {@code JPM_JAVA_HOME} or {@code JAVA_HOME} when it is the image's Java version, else the one
 * {@code jpm java home} names (jpm installs it if needed), else {@code JPM_JAVA_HOME} or {@code JAVA_HOME} of an
 * older version. The image cannot read the class files of a newer JDK.
 *
 * <p>A native image cannot load jars at run time, so what does runs on a JVM with jpm-format's jars
 * ({@link #jvm(String, Function, Path)}): {@link Main} moves the whole command there for custom rules, another
 * {@code java.style} and {@code jpm format test}; Spotless's steps run in a {@link SpotlessWorker}.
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
        if (j == null && !env.isEmpty()) j = env.getFirst();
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
     * The options with which the image collects garbage rarely, for a run over many files, or none if it has them or the
     * machine has little memory. The image's collector stops every thread and copies on one of them, and starts with room for
     * 50 MB of new objects: over a project of 400 files that took 11 of 15 seconds, and 3 with these. They can only be
     * given when the image starts.
     */
    static List<String> heap(long maxMemory, boolean given) {
        long young = Math.min(4096, maxMemory / 6 >> 20);
        return given || young < 512 ? List.of() : List.of("-Xmn" + young + "m", "-Xms" + 2 * young + "m");
    }

    /**
     * A JVM to hand work to: jpm-format's classpath, and the {@code java} to start it with, or null for the JDK the
     * binary reads javac's platform classes from ({@link #jdk()}).
     */
    record Jvm(String classpath, String java) {
        /**
         * The {@code java} to start: {@link #java} or the one of {@link #jdk()}.
         */
        String javaOrJdk() {
            return java != null ? java : jdk().java();
        }
    }

    /**
     * The JVM for {@code what}, which needs one ({@link #jvm(String, Function, Path)}). Throws if there is none.
     */
    static Jvm jvm(String what) {
        Path self = ProcessHandle.current()
                .info()
                .command()
                .map(c -> Path.of(c).toAbsolutePath())
                .orElse(null);
        return jvm(what, System::getenv, self);
    }

    /**
     * The JVM for {@code what}, from the environment {@code env} and the binary {@code self} (null if unknown):
     * {@code JPM_FORMAT_CLASSPATH}; else {@code JPM_EXTENSION_CLASSPATH} with {@code JPM_EXTENSION_JAVA}, which jpm
     * 0.25.0 and newer set when they start a {@code java:} class of an extension, natively too; else
     * {@code jpm-format-<version>-bundle.jar} next to the binary, which {@code jpm build --bundle --native} writes to
     * {@code dist/}. Throws if there is none.
     */
    static Jvm jvm(String what, Function<String, String> env, Path self) {
        String cp = env.apply("JPM_FORMAT_CLASSPATH");
        if (cp != null && !cp.isBlank()) return new Jvm(cp, null);
        String extension = env.apply("JPM_EXTENSION_CLASSPATH");
        if (extension != null && !extension.isBlank()) {
            String java = env.apply("JPM_EXTENSION_JAVA");
            return new Jvm(extension, java == null || java.isBlank() ? null : java);
        }
        if (self != null) {
            Path bundle = self.resolveSibling("jpm-format-" + Main.VERSION + "-bundle.jar");
            if (Files.isRegularFile(bundle)) return new Jvm(bundle.toString(), null);
        }
        throw new FormatException(what + ": this runs on a JVM, and jpm-format's native binary has no classpath for"
                + " one: jpm 0.25.0 or newer passes it in JPM_EXTENSION_CLASSPATH, `jpm build --bundle --native` puts"
                + " jpm-format-" + Main.VERSION + "-bundle.jar next to the binary, and JPM_FORMAT_CLASSPATH names one");
    }

    /**
     * The newest Java version the project at {@code root} compiles for: the {@code "java"} of its
     * {@code project.jsonc} and of its workspace members' ({@code "workspace"}), or 0 if none names one. javac in the
     * image cannot read class files of a Java newer than {@link #JAVAC}, so type-aware rules would find no types.
     */
    static int projectJava(Path root) {
        Map<String, Object> m = manifest(root);
        if (m == null) return 0;
        int java = javaVersion(m.get("java"));
        if (m.get("workspace") instanceof List<?> members) {
            for (Object member : members) {
                if (!(member instanceof String dir)) continue;
                Map<String, Object> mm = manifest(root.resolve(dir));
                if (mm != null) java = Math.max(java, javaVersion(mm.get("java")));
            }
        }
        return java;
    }

    private static Map<String, Object> manifest(Path dir) {
        Path file = dir.resolve("project.jsonc");
        if (!Files.isRegularFile(file)) return null;
        try {
            return Json.object(Files.readString(file, StandardCharsets.UTF_8), file.toString());
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    static int javaVersion(Object v) {
        String s = v instanceof Number n ? Long.toString(n.longValue()) : v instanceof String str ? str.strip() : "";
        int end = 0;
        while (end < s.length() && Character.isDigit(s.charAt(end))) end++;
        if (end == 0 || end > 4) return 0;
        return Integer.parseInt(s.substring(0, end));
    }

    /**
     * The {@code java} of the JDK {@code jpm java home <java>} names (jpm installs it if missing), or null.
     */
    static String javaOf(int java) {
        String home = Jdks.fromJpm(Integer.toString(java));
        if (home == null) return null;
        Path exe = Path.of(home, "bin", windows() ? "java.exe" : "java");
        return Files.isRegularFile(exe) ? exe.toString() : null;
    }

    private static boolean windows() {
        return System.getProperty("os.name").toLowerCase().contains("win");
    }
}
