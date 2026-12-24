package dev.jpm.format;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.MalformedInputException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Consumer;

/**
 * Everything a run needs for one project: its rules, config and classpath, and the engine.
 */
public final class Workspace {
    public final Path root;
    public final Project project;
    public final Registry registry;
    public final Config config;
    public final Engine engine;
    final String cacheKey;
    private final String custom;
    private final boolean debug;
    private final Consumer<String> warn;

    private Workspace(
            Path root,
            Project project,
            Registry registry,
            Config config,
            String custom,
            boolean debug,
            Consumer<String> warn
    ) {
        this.root = root;
        this.project = project;
        this.registry = registry;
        this.config = config;
        this.engine = new Engine(project, config, registry, debug, warn);
        this.custom = custom;
        this.debug = debug;
        this.warn = warn;
        String classpath = project.typed() ? project.classpathKey() : "untyped";
        Project.classpath(classpath);
        this.cacheKey = Hashing.sha256(Main.VERSION + "\n" + CODE + "\n" + config.hash + "\n" + classpath);
    }

    /**
     * jpm-format's own code, so a build of it with the same version does not reuse results of another.
     */
    static final String CODE = codeFingerprint();

    /**
     * A hash of the jar jpm-format runs from, or of the size and modification time of every file in the folder it runs
     * from; the version alone if neither can be read. Of the native binary, which is 50 MB and was built on this machine, only
     * its size and modification time: hashing it took most of the time a file is formatted in.
     */
    static String codeFingerprint() {
        try {
            var source = Main.class.getProtectionDomain().getCodeSource();
            if (source == null) return "";
            Path p = Path.of(source.getLocation().toURI());
            if (NativeImage.active()) return Files.size(p) + " " + Files.getLastModifiedTime(p).toMillis();
            if (Files.isRegularFile(p)) return Hashing.sha256(Files.readAllBytes(p));
            if (!Files.isDirectory(p)) return "";
            StringBuilder b = new StringBuilder();
            try (var walk = Files.walk(p)) {
                for (Path f : (Iterable<Path>) walk.filter(Files::isRegularFile).sorted()::iterator) {
                    b.append(p.relativize(f))
                            .append(' ')
                            .append(Files.size(f))
                            .append(' ')
                            .append(Files.getLastModifiedTime(f).toMillis())
                            .append('\n');
                }
            }
            return Hashing.sha256(b.toString());
        } catch (IOException | RuntimeException | URISyntaxException e) {
            return "";
        }
    }

    public static Workspace open(Path root, boolean debug, Consumer<String> warn) {
        Project project = Project.load(root);
        return open(root, project, debug, warn);
    }

    static Workspace open(Path root, Project project, boolean debug, Consumer<String> warn) {
        Registry registry = Registry.builtins();
        String custom = CustomRules.load(root, project, registry);
        Config config = Config.load(root, registry.rules, custom);
        return new Workspace(root, project, registry, config, custom, debug, warn);
    }

    /**
     * This workspace with its config read again, the files in {@code texts} as they are there instead of on disk. The
     * project and the rules stay as they were loaded, which makes this much cheaper than {@link #open}.
     */
    Workspace withConfig(Map<Path, String> texts) {
        Config now = Config.load(root, registry.rules, custom, texts);
        return new Workspace(root, project, registry, now, custom, debug, warn);
    }

    /**
     * The files to process: the Java files under {@code paths} (default: the root) that are not ignored, and those
     * that have formatting steps. Other files are left alone, also when they are named.
     */
    public List<Path> files(List<Path> paths) {
        TreeSet<Path> out = new TreeSet<>();
        List<Path> starts = paths.isEmpty() ? List.of(root) : paths;
        for (Path start : starts) {
            Path abs = start.toAbsolutePath().normalize();
            if (!Files.exists(abs)) throw new FormatException(start + " does not exist");
            if (!abs.startsWith(root)) throw new FormatException(start + " is outside the project at " + root);
            if (Files.isRegularFile(abs)) {
                String file = Config.rel(root, abs);
                if (!config.ignored(file) && (file.endsWith(".java") || !config.steps(file).isEmpty())) out.add(abs);
                continue;
            }
            try {
                Files.walkFileTree(abs, new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                        if (!dir.equals(root) && config.ignored(Config.rel(root, dir) + "/x"))
                            return FileVisitResult.SKIP_SUBTREE;
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                        String rel = Config.rel(root, file);
                        if ((file.toString().endsWith(".java") || !config.steps(rel).isEmpty())
                                && attrs.isRegularFile()
                                && !config.ignored(rel)) {
                            out.add(file);
                        }
                        return FileVisitResult.CONTINUE;
                    }
                });
            } catch (IOException e) {
                throw new FormatException("Could not list " + abs + ": " + e.getMessage());
            }
        }
        return new ArrayList<>(out);
    }

    /**
     * The file's text, or null if it is not UTF-8.
     */
    static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (MalformedInputException e) {
            return null;
        } catch (IOException e) {
            throw new FormatException("Could not read " + file + ": " + e.getMessage());
        }
    }
}
