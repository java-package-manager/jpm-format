package dev.jpm.format;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Builds a formatter from a branch, tag or commit of a Git repository that is no jpm project, as Palantir Java Format
 * (Gradle) and google-java-format (Maven) are, with the repository's own build (ADR 0017). The jars are kept by commit in
 * {@link #home}; a branch is looked up again after {@link #FRESH}.
 */
final class GitBuild {
    /**
     * How long the commit of a branch is taken for its newest.
     */
    static final Duration FRESH = Duration.ofDays(1);

    /**
     * Where the jars are kept, beside the native tools; tests replace it.
     */
    static volatile Path home = NativeTools.home.resolveSibling("formatters");

    /**
     * The JDK the builds run on, which Gradle limits to those it knows: {@code JPM_FORMAT_JAVA_HOME}, else jpm's JDK 21; tests
     * replace it.
     */
    static volatile Supplier<String> java = GitBuild::jdk;

    private static final String INIT = """
            allprojects { p ->
                afterEvaluate {
                    if (p.projectDir.canonicalPath == System.getProperty('jpm.format.module')) {
                        p.tasks.register('jpmFormatJars', Copy) {
                            from(p.tasks.named('jar'))
                            from(p.configurations.named('runtimeClasspath'))
                            into(System.getProperty('jpm.format.out'))
                        }
                    }
                }
            }
            """;
    private static final String JPM = "jpm";
    private static final Map<String, String> FAILED = new ConcurrentHashMap<>();

    private GitBuild() {
    }

    /**
     * The jars of the formatter in {@code repository} ({@code github:author/name}) at {@code ref}, or null if it is a jpm
     * project, which jpm builds.
     */
    static List<Path> jars(String repository, String ref) {
        String key = repository + "#" + ref;
        String failed = FAILED.get(key);
        if (failed != null) throw new FormatException(failed);
        try {
            Path dir = folder(repository).resolve(commit(repository, ref));
            if (!Files.isDirectory(dir)) build(repository, ref, dir);
            if (Files.exists(dir.resolve(JPM))) return null;
            try (Stream<Path> files = Files.list(dir)) {
                return files.filter(f -> f.toString().endsWith(".jar")).sorted().toList();
            }
        } catch (IOException e) {
            throw new FormatException("could not build the formatter " + key + ": " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new FormatException("interrupted while building the formatter " + key, e);
        } catch (FormatException e) {
            FAILED.put(key, e.getMessage());
            throw e;
        }
    }

    /**
     * The commit {@code ref} stands for: itself if it is one, else that of the branch or tag, asked for at most once in
     * {@link #FRESH}. Without a connection it is the last one known.
     */
    static String commit(String repository, String ref) throws IOException, InterruptedException {
        if (ref.matches("[0-9a-f]{40}")) return ref;
        Path known = folder(repository).resolve(Hashing.sha256(ref).substring(0, 16) + ".commit");
        boolean had = Files.isRegularFile(known);
        if (had && Files.getLastModifiedTime(known).toInstant().isAfter(Instant.now().minus(FRESH)))
            return Files.readString(known).strip();
        Output listed = run(null, List.of("git", "ls-remote", url(repository), ref, ref + "^{}"));
        if (listed.code() != 0) {
            if (had) return Files.readString(known).strip();
            throw new FormatException("java.style: could not read " + url(repository) + ": " + listed.end());
        }
        String commit = pick(listed.text(), ref);
        if (commit == null) {
            throw new FormatException("java.style: " + repository + " has no branch or tag " + ref
                    + " (a commit needs its full SHA-1)");
        }
        Files.createDirectories(known.getParent());
        Files.writeString(known, commit);
        return commit;
    }

    /**
     * The commit of {@code ref} in what {@code git ls-remote} lists: a branch before a tag, and the commit an annotated tag
     * names.
     */
    static String pick(String listed, String ref) {
        Map<String, String> commits = listed.lines()
                .map(l -> l.split("\\s+", 2))
                .filter(l -> l.length == 2 && l[0].matches("[0-9a-f]{40}"))
                .collect(Collectors.toMap(l -> l[1].strip(), l -> l[0], (a, b) -> a));
        for (String name : List.of("refs/heads/" + ref, "refs/tags/" + ref + "^{}", "refs/tags/" + ref, ref))
            if (commits.containsKey(name)) return commits.get(name);
        return null;
    }

    private static Path folder(String repository) {
        return home.resolve(repository.replaceAll("[^A-Za-z0-9._-]", "-") + "-"
                + Hashing.sha256(repository).substring(0, 8));
    }

    /**
     * The URL Git clones: {@code github:author/name} and what follows, a folder in the repository, is left out.
     */
    static String url(String repository) {
        int colon = repository.indexOf(':');
        String host = repository.substring(0, colon), path = repository.substring(colon + 1);
        if (host.equals("file")) return repository;
        if (host.equals("gitlab")) return "https://gitlab.com/" + path + ".git";
        String[] parts = path.split("/");
        return "https://" + (host.equals("github") ? "github.com" : "codeberg.org") + "/" + parts[0] + "/" + parts[1]
                + ".git";
    }

    private static void build(String repository, String ref, Path target) throws IOException, InterruptedException {
        Files.createDirectories(target.getParent());
        Path work = Files.createTempDirectory(target.getParent(), "build-").toRealPath();
        try {
            Path source = Files.createDirectory(work.resolve("source"));
            Path out = Files.createDirectory(work.resolve("jars"));
            String commit = target.getFileName().toString();
            check(run(source, List.of("git", "init", "-q")), "git init");
            check(
                    run(source, List.of("git", "fetch", "-q", "--depth", "1", url(repository), commit)),
                    "git fetch of " + repository + "#" + ref
            );
            check(run(source, List.of("git", "checkout", "-q", "FETCH_HEAD")), "git checkout");
            if (Files.isRegularFile(source.resolve("project.jsonc"))) {
                Files.createFile(out.resolve(JPM));
            } else {
                Path module = module(source);
                if (module == null) {
                    throw new FormatException("java.style: " + repository + " is no jpm project and has no source of"
                            + " Palantir's or google-java-format's Formatter class");
                }
                boolean gradle = first(source, "settings.gradle", "settings.gradle.kts", "build.gradle",
                        "build.gradle.kts")
                        != null;
                if (!gradle && first(source, "pom.xml") == null)
                    throw new FormatException(
                            "java.style: " + repository + " builds with neither jpm, Gradle nor Maven"
                    );
                System.err.println("Building " + repository + " at " + commit.substring(0, 10) + " with "
                        + (gradle ? "Gradle" : "Maven") + ", once for this commit");
                if (gradle) gradle(repository, source, module, out, work);
                else maven(repository, source, module, out);
            }
            try {
                Files.move(out, target);
            } catch (IOException e) {
                if (!Files.isDirectory(target)) throw e;
            }
        } finally {
            delete(work);
        }
    }

    private static void gradle(String repository, Path source, Path module, Path out, Path work)
            throws IOException, InterruptedException {
        Path init = Files.writeString(work.resolve("init.gradle"), INIT);
        List<String> command = new ArrayList<>(launcher(source, "gradlew", "gradlew.bat", "gradle"));
        command.addAll(List.of(
                "--no-daemon",
                "--console=plain",
                "-q",
                "-Dorg.gradle.configuration-cache=false",
                "-Djpm.format.module=" + module,
                "-Djpm.format.out=" + out,
                "--init-script",
                init.toString(),
                "jpmFormatJars"
        ));
        check(run(source, command, java.get()), "the Gradle build of " + repository);
    }

    private static void maven(String repository, Path source, Path module, Path out)
            throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(launcher(source, "mvnw", "mvnw.cmd", "mvn"));
        command.addAll(List.of("-q", "-B", "-DskipTests", "-Dmaven.javadoc.skip=true", "-DincludeScope=runtime",
                "-DoutputDirectory=" + out));
        if (!module.equals(source)) {
            String path = source.relativize(module).toString().replace('\\', '/');
            command.addAll(List.of("-pl", path, "-am"));
        }
        command.addAll(List.of("package", "dependency:copy-dependencies"));
        check(run(source, command, java.get()), "the Maven build of " + repository);
        try (Stream<Path> made = Files.list(module.resolve("target"))) {
            Path jar = made.filter(f -> f.toString().endsWith(".jar"))
                    .filter(f -> !f.getFileName().toString().startsWith("original-"))
                    .min(Comparator.comparingInt(f -> f.getFileName().toString().length()))
                    .orElseThrow(() -> new FormatException("the Maven build of " + repository + " made no jar"));
            Files.copy(jar, out.resolve("0-" + jar.getFileName()));
        }
    }

    /**
     * The command that starts a build tool: the project's wrapper, else the one on {@code PATH}.
     */
    private static List<String> launcher(Path source, String wrapper, String windows, String installed) {
        boolean win = System.getProperty("os.name").startsWith("Windows");
        Path own = source.resolve(win ? windows : wrapper);
        if (Files.isRegularFile(own)) return win ? List.of(own.toString()) : List.of("sh", own.toString());
        return List.of(win ? installed + (installed.equals("mvn") ? ".cmd" : ".bat") : installed);
    }

    /**
     * The folder of the module with a {@code Formatter} class {@link ExternalFormatter} knows, or null.
     */
    static Path module(Path source) throws IOException {
        List<Path> sources = ExternalFormatter.KNOWN.stream()
                .map(name -> Path.of("src", "main", "java").resolve(name.replace('.', '/') + ".java"))
                .toList();
        try (Stream<Path> files = Files.walk(source)) {
            return files.filter(f -> sources.stream().anyMatch(f::endsWith))
                    .min(Comparator.comparingInt(Path::getNameCount).thenComparing(Comparator.naturalOrder()))
                    .map(f -> f.getRoot().resolve(f.subpath(0, f.getNameCount() - sources.getFirst().getNameCount())))
                    .orElse(null);
        }
    }

    private static String jdk() {
        String home = System.getenv("JPM_FORMAT_JAVA_HOME");
        if (home == null || home.isBlank()) home = Jdks.fromJpm(Jdks.SUPPORTED);
        return home == null ? System.getProperty("java.home") : home;
    }

    private static Path first(Path dir, String... names) {
        for (String name : names)
            if (Files.isRegularFile(dir.resolve(name))) return dir.resolve(name);
        return null;
    }

    private record Output(int code, String text) {
        String end() {
            List<String> lines = text.strip().lines().toList();
            return String.join("\n", lines.subList(Math.max(0, lines.size() - 30), lines.size()));
        }
    }

    private static void check(Output o, String what) {
        if (o.code() != 0) throw new FormatException(what + " failed:\n" + o.end());
    }

    private static Output run(Path dir, List<String> command) throws IOException, InterruptedException {
        return run(dir, command, null);
    }

    private static Output run(Path dir, List<String> command, String jdk) throws IOException, InterruptedException {
        ProcessBuilder pb = new ProcessBuilder(command).redirectErrorStream(true);
        if (dir != null) pb.directory(dir.toFile());
        if (jdk != null) pb.environment().put("JAVA_HOME", jdk);
        pb.environment().put("GIT_TERMINAL_PROMPT", "0");
        Process p;
        try {
            p = pb.start();
        } catch (IOException e) {
            throw new FormatException("a java.style from a branch needs " + command.getFirst() + ", which cannot run: "
                    + e.getMessage(), e);
        }
        p.getOutputStream().close();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return new Output(p.waitFor(), out);
    }

    private static void delete(Path dir) throws IOException {
        Files.walkFileTree(dir, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                file.toFile().setWritable(true);
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path folder, IOException e) throws IOException {
                Files.delete(folder);
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
