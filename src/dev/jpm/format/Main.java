package dev.jpm.format;

import dev.jpm.format.api.Finding;
import dev.jpm.format.api.Formatter;
import dev.jpm.format.api.Lint;
import dev.jpm.format.api.Severity;

import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ForkJoinPool;

/**
 * {@code jpm format}: formats and lints jpm projects. jpm runs it as an extension: the {@code "extension"} block in
 * project.jsonc maps each command onto this class, {@code jpm format check} onto {@code --check} and the other
 * subcommands onto their first argument.
 */
public final class Main {
    /**
     * The version in project.jsonc, from the {@code BuildConfig} class jpm generates ({@code "defineClass"}).
     */
    public static final String VERSION = BuildConfig.VERSION;

    static final String HELP = """
            jpm format - format and lint Java code

            Usage:
              jpm format [paths...]          Format every file and apply every safe fix (such as removing unused imports)
              jpm format check [paths...]    Change nothing; report formatting differences and lint findings,
                                             and exit 1 if any is an error (for CI; also jpm lint and
                                             jpm format --check)
              jpm format --stdin <path>      Format standard input as if it were <path>; print the result
              jpm format lsp                 Run the language server (stdio)
              jpm format test [--update]     Run the rule tests in rules/test/ (input .java files with
                                             .expected.java and .findings snapshots)
              jpm format rules               List the rules and how they are configured

            Options:
              --reporter <name>   pretty (default), json, sarif or github (the default in GitHub Actions)
              --debug             Run every formatter twice and report those whose output changes
              --lines <a>:<b>     Only what touches these lines of the one file given (may be repeated)
              --changed           Only what touches lines changed since the last commit in git
              --since <ref>       Only what touches lines changed since the branch left <ref>, such as origin/main
              --all               With --check, run every lint rule, also those that are off; without it, apply
                                  the fixes of every rule that is on, not only those in linter.quickFix
              --no-cache          Ignore and do not write .cache/format/
              --threads <n>       Files processed in parallel (default: one per CPU)
              --version, --help

            Configuration: jpm-format.jsonc at the project root (and in folders below it, for the files there).
            Suppress a finding with // jpm-ignore lint/<category>/<rule>: <reason>, @SuppressWarnings("<rule>")
            or //noinspection <rule>; protect code from the formatter with // jpm-ignore format or
            // @formatter:off ... // @formatter:on.
            """;

    private Main() {
    }

    @SuppressWarnings("ThrowablePrintStackTrace")
    public static void main(String[] argv) {
        int code;
        try {
            code = start(new ArrayList<>(Arrays.asList(argv)));
        } catch (FormatException e) {
            System.err.println("error: " + e.getMessage());
            code = 2;
        } catch (RuntimeException | LinkageError e) {
            StringBuilder msg = new StringBuilder("error: unexpected failure: " + e);
            for (Throwable c = e.getCause(); c != null && c != c.getCause(); c = c.getCause())
                msg.append("\n  caused by: ").append(c);
            System.err.println(msg);
            if (System.getenv("JPM_VERBOSE") != null) e.printStackTrace();
            code = 70;
        }
        System.out.flush();
        System.exit(code);
    }

    static int start(List<String> args) {
        if (args.contains("--help") || args.contains("-h") || (!args.isEmpty() && args.getFirst().equals("help"))) {
            System.out.print(HELP);
            return 0;
        }
        if (args.contains("--version")) {
            System.out.println("jpm-format " + VERSION);
            return 0;
        }
        if (args.size() == 1 && args.getFirst().equals(SpotlessWorker.FLAG)) {
            try {
                return SpotlessWorker.serve();
            } catch (IOException e) {
                throw new FormatException("the Spotless worker failed: " + e.getMessage());
            }
        }
        if (NativeImage.active()) {
            String jvm = needsJvm(args);
            if (jvm != null) {
                NativeImage.Jvm to = NativeImage.jvm(jvm);
                return relaunch(args, to.classpath(), to.javaOrJdk(), false);
            }
            int java = NativeImage.projectJava(Project.findRoot(Path.of("")));
            if (java > NativeImage.JAVAC) {
                String exe = NativeImage.javaOf(java);
                if (exe != null) {
                    NativeImage.Jvm to = NativeImage.jvm("a project on Java " + java);
                    return relaunch(args, to.classpath(), exe, false);
                }
            }
            List<String> heap = formatsMany(args)
                    ? NativeImage.heap(Runtime.getRuntime().maxMemory(), System.getenv(HEAP) != null)
                    : List.of();
            if (!heap.isEmpty()) {
                Integer code = again(args, heap);
                if (code != null) return code;
            }
            NativeImage.useJdk();
        }
        boolean child = System.getenv("JPM_FORMAT_CHILD") != null;
        boolean javac = !NativeImage.active() && otherStyle();
        if (javac && !Jdks.formatterSupported()) {
            if (child) throw new FormatException(Jdks.unsupportedMessage());
            return relaunch(args, System.getProperty("java.class.path"), Jdks.supportedJava(), true);
        }
        if (javac && !Exports.open() && !child) {
            return relaunch(args, System.getProperty("java.class.path"), javaExecutable(), true);
        }
        String cmd = args.isEmpty() ? "" : args.getFirst();
        return switch (cmd) {
            case "lsp" -> new Lsp(System.in, System.out).run();
            case "test" -> SnapshotTests.run(args.subList(1, args.size()));
            case "rules" -> rules();
            default -> run(args);
        };
    }

    /**
     * Set for the native image that {@link #again} started.
     */
    private static final String HEAP = "JPM_FORMAT_HEAP";

    /**
     * Whether {@code args} format or check a project or folder, and not only the files they name.
     */
    static boolean formatsMany(List<String> args) {
        if (!args.isEmpty() && Set.of("lsp", "test", "rules").contains(args.getFirst())) return false;
        try {
            Options o = parse(args);
            return o.stdinPath() == null && (o.paths().isEmpty() || !o.paths().stream().allMatch(Files::isRegularFile));
        } catch (FormatException | IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * Runs this command in a new process of the native image with the options {@code heap}, and ends it if this one is asked to
     * end. Null if it cannot be started.
     */
    private static Integer again(List<String> args, List<String> heap) {
        List<String> cmd = new ArrayList<>();
        cmd.add(javaExecutable());
        cmd.addAll(heap);
        cmd.addAll(args);
        ProcessBuilder pb = new ProcessBuilder(cmd).inheritIO();
        pb.environment().put(HEAP, "1");
        try {
            return waitFor(pb.start());
        } catch (IOException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return 130;
        }
    }

    /**
     * Waits for {@code child}, which is told to end when this process is.
     */
    private static int waitFor(Process child) throws InterruptedException {
        Runtime.getRuntime().addShutdownHook(new Thread(child::destroy));
        return child.waitFor();
    }

    /**
     * Why the native image runs this command on a JVM instead ({@link NativeImage}), or null if it runs it itself.
     */
    private static String needsJvm(List<String> args) {
        if (!args.isEmpty() && args.getFirst().equals("test")) return "jpm format test";
        if (otherStyle()) return "a java.style that is another formatter";
        try {
            if (!CustomRules.sources(Project.findRoot(Path.of(""))).isEmpty()) return "this project's custom rules";
        } catch (FormatException | IllegalArgumentException e) {
            return null;
        }
        return null;
    }

    /**
     * Runs this command again on the JVM {@code java} (JDK 19 or newer) with javac's internals exported. A
     * {@code child} may not move to another JDK again; the native binary's JVM may, as a JVM jpm starts does.
     */
    static int relaunch(List<String> args, String classpath, String java, boolean child) {
        List<String> cmd = jvm(classpath, java);
        cmd.addAll(args);
        ProcessBuilder pb = new ProcessBuilder(cmd).inheritIO();
        if (child) pb.environment().put("JPM_FORMAT_CHILD", "1");
        try {
            return waitFor(pb.start());
        } catch (IOException e) {
            throw new FormatException("could not start " + java + ": " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return 130;
        }
    }

    /**
     * The command that starts {@code Main} on the JVM {@code java} from {@code classpath}, before its arguments:
     * {@code -jar} for a bundle, from the bundle itself or from the native image.
     */
    static List<String> jvm(String classpath, String java) {
        List<String> cmd = new ArrayList<>();
        cmd.add(java);
        cmd.addAll(Exports.flags());
        boolean jarsOnly = Arrays.stream(classpath.split(File.pathSeparator)).allMatch(e -> e.endsWith(".jar"));
        if (jarsOnly) {
            Path cds = Path.of(
                    System.getProperty("user.home"),
                    ".cache",
                    "jpm-format",
                    VERSION + "-" + Hashing.sha256(classpath + java).substring(0, 12) + ".jsa"
            );
            try {
                Files.createDirectories(cds.getParent());
                cmd.add("-XX:+AutoCreateSharedArchive");
                cmd.add("-XX:SharedArchiveFile=" + cds);
                cmd.add("-Xlog:cds*=off");
            } catch (IOException ignored) {
            }
        }
        cmd.add("-Xshare:auto");
        boolean bundle = Main.class.getClassLoader() != ClassLoader.getSystemClassLoader()
                || (NativeImage.active() && classpath.endsWith("-bundle.jar"));
        if (bundle && classpath.endsWith(".jar") && !classpath.contains(File.pathSeparator)) {
            cmd.add("-jar");
            cmd.add(classpath);
        } else {
            cmd.add("-cp");
            cmd.add(classpath);
            cmd.add(Main.class.getName());
        }
        return cmd;
    }

    /**
     * Whether the project's config picks a formatter that may read javac's internals ({@link Config#otherStyle}); a
     * config that does not load is reported later, by the command.
     */
    private static boolean otherStyle() {
        try {
            return Config.otherStyle(Project.findRoot(Path.of("")));
        } catch (FormatException | IllegalArgumentException e) {
            return false;
        }
    }

    private static String javaExecutable() {
        var cmd = ProcessHandle.current().info().command();
        if (cmd.isPresent()) return cmd.get();
        String home = System.getProperty("java.home");
        if (home == null || home.isBlank()) return "java";
        boolean win = System.getProperty("os.name").toLowerCase().contains("win");
        return Path.of(home, "bin", win ? "java.exe" : "java").toString();
    }

    record Options(
            boolean check,
            String reporter,
            boolean debug,
            boolean cache,
            int threads,
            String stdinPath,
            List<Path> paths,
            boolean all,
            List<Lines.Range> lines,
            boolean changed,
            String since
    ) {
    }

    static Options parse(List<String> args) {
        boolean check = false, debug = false, cache = true, all = false;
        boolean changed = false;
        String reporter = null, stdin = null, since = null;
        List<Lines.Range> lines = new ArrayList<>();
        int threads = Runtime.getRuntime().availableProcessors();
        List<Path> paths = new ArrayList<>();
        for (int i = 0; i < args.size(); i++) {
            String a = args.get(i);
            switch (a) {
                case "--check" -> check = true;
                case "--debug" -> debug = true;
                case "--all" -> all = true;
                case "--no-cache" -> cache = false;
                case "--changed" -> changed = true;
                case "--since" -> since = value(args, ++i, a);
                case "--lines" -> lines.add(Lines.parse(value(args, ++i, a)));
                case "--reporter" -> reporter = value(args, ++i, a);
                case "--threads" -> threads = Integer.parseInt(value(args, ++i, a));
                case "--stdin", "--stdin-filepath" -> stdin = value(args, ++i, a);
                default -> {
                    if (a.startsWith("--reporter=")) reporter = a.substring(11);
                    else if (a.startsWith("--threads=")) threads = Integer.parseInt(a.substring(10));
                    else if (a.startsWith("--since=")) since = a.substring(8);
                    else if (a.startsWith("--lines=")) lines.add(Lines.parse(a.substring(8)));
                    else if (a.startsWith("-"))
                        throw new FormatException("Unknown option " + a + ". Run `jpm format --help`.");
                    else paths.add(Path.of(a));
                }
            }
        }
        if (reporter == null) reporter = "true".equals(System.getenv("GITHUB_ACTIONS")) ? "github" : "pretty";
        Reporter.named(reporter);
        if (!lines.isEmpty() && (changed || since != null || stdin == null && paths.size() != 1)) {
            throw new FormatException("--lines goes with one file, and not with --changed or --since");
        }
        if (stdin != null && (changed || since != null)) {
            throw new FormatException("--changed and --since do not go with --stdin, which takes --lines");
        }
        return new Options(
                check,
                reporter,
                debug,
                cache && !debug && !all,
                Math.max(1, threads),
                stdin,
                paths,
                all,
                lines,
                changed || since != null,
                since
        );
    }

    private static String value(List<String> args, int i, String opt) {
        if (i >= args.size()) throw new FormatException(opt + " needs a value");
        return args.get(i);
    }

    static void warn(String msg) {
        System.err.println("warning: " + msg);
    }

    static int run(List<String> args) {
        Options o = parse(args);
        long t0 = System.nanoTime();
        Path cwd = Path.of("").toAbsolutePath();
        Path root = Project.findRoot(cwd);
        Workspace ws = Workspace.open(root, o.debug(), Main::warn);
        ws.engine.all = o.all();

        if (o.stdinPath() != null) {
            String text;
            try {
                text = new String(System.in.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new FormatException("Could not read standard input: " + e.getMessage());
            }
            String rel = Config.rel(root, cwd.resolve(o.stdinPath()));
            Engine.Result r = ws.engine.run(rel, text, Engine.Mode.FORMAT);
            if (!o.lines().isEmpty()) r = only(r, o.lines(), Engine.Mode.FORMAT);
            System.out.print(r.output());
            Reporter.named("pretty").report(
                    List.of(r),
                    new Reporter.Summary(1, r.changed() ? 1 : 0, false, 0),
                    ws.registry,
                    System.err
            );
            return r.syntaxError() ? 1 : 0;
        }

        List<Path> files = ws.files(o.paths());
        Map<Path, List<Lines.Range>> lines = null;
        if (!o.lines().isEmpty()) {
            Path file = o.paths().getFirst().toAbsolutePath().normalize();
            if (!Files.isRegularFile(file))
                throw new FormatException("--lines goes with one file, not a folder: " + file);
            lines = Map.of(file, o.lines());
        } else if (o.changed()) {
            lines = Lines.changed(root, o.since());
            files = files.stream().filter(lines::containsKey).toList();
        }
        return run(o, ws, files, lines, t0);
    }

    /**
     * Formats or checks {@code files}; of those in {@code lines}, only what touches these, unless it is null.
     */
    private static int run(Options o, Workspace ws, List<Path> files, Map<Path, List<Lines.Range>> lines, long t0) {
        Path root = ws.root;
        ProjectIndex index = o.cache() ? ProjectIndex.open(root) : new ProjectIndex();
        Cache cache = o.cache() ? Cache.open(root, ws.cacheKey, ws.engine.uses(index)) : null;
        Engine.Mode mode = o.check() ? Engine.Mode.CHECK : Engine.Mode.FORMAT;
        List<Engine.Result> results;
        ForkJoinPool pool = new ForkJoinPool(o.threads());
        try {
            List<List<Path>> chunks = chunks(ws, files, o.threads());
            Map<Path, Engine.Result> byFile = new ConcurrentHashMap<>();
            pool.submit(() -> chunks.parallelStream().forEach(c -> byFile.putAll(process(ws, cache, c, mode, lines))))
                    .get();
            results = files.stream().map(byFile::get).toList();
            List<String> rels = results.stream().map(Engine.Result::path).toList();
            Map<String, List<Finding>> project =
                    pool.submit(() -> ws.engine.projectFindings(rels, mode, index, Map.of())).get();
            if (!project.isEmpty())
                results = results.stream().map(r -> withFindings(r, project.get(r.path()))).toList();
            if (lines != null)
                results = results.stream()
                        .map(r -> only(r, lines.get(root.resolve(r.path())), mode))
                        .toList();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return 130;
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException re) throw re;
            if (e.getCause() instanceof Error err) throw err;
            throw new IllegalStateException(e.getCause());
        } finally {
            pool.shutdown();
        }
        if (cache != null) cache.save();
        index.save();

        int changed = (int) results.stream().filter(r -> o.check() ? hasFormatFinding(r, ws) : r.changed()).count();
        long ms = (System.nanoTime() - t0) / 1_000_000;
        PrintStream out = System.out;
        Reporter.named(o.reporter())
                .report(results, new Reporter.Summary(files.size(), changed, o.check(), ms), ws.registry, out);
        out.flush();

        List<Finding> all = Reporter.all(results);
        long errors = all.stream().filter(f -> f.severity() == Severity.ERROR).count();
        long warnings = all.size() - errors;
        String counts = (errors > 0 ? errors + " error" + (errors == 1 ? "" : "s") : "")
                + (errors > 0 && warnings > 0 ? ", " : "")
                + (warnings > 0 ? warnings + " warning" + (warnings == 1 ? "" : "s") : "");
        String time = ms < 1000 ? ms + "ms" : String.format("%.1fs", ms / 1000.0);
        if (o.check()) {
            System.err.println("Checked " + files.size() + " file" + (files.size() == 1 ? "" : "s") + " in " + time
                    + ": "
                    + (all.isEmpty() ? "no problems" : (changed > 0 ? changed + " not formatted, " : "") + counts));
            return errors > 0 || broken(results) ? 1 : 0;
        }
        System.err.println("Formatted " + changed + " of " + files.size() + " file" + (files.size() == 1 ? "" : "s")
                + " in " + time + (all.isEmpty() ? "" : "; " + counts + " left"));
        return broken(results) ? 1 : 0;
    }

    /**
     * {@code r} with the findings of the project-wide rules, {@code more}, if there are any.
     */
    private static Engine.Result withFindings(Engine.Result r, List<Finding> more) {
        if (more == null || more.isEmpty()) return r;
        List<Finding> all = new ArrayList<>(r.findings());
        all.addAll(more);
        all.sort(Comparator.comparingInt(Finding::start).thenComparing(Finding::rule));
        return new Engine.Result(r.path(), r.original(), r.output(), all, r.syntaxError(), r.partial());
    }

    /**
     * What of {@code r} touches {@code lines}: with {@link Engine.Mode#FORMAT} only those changes, after which the findings,
     * whose places are in the file as it would be with all of them, are left out.
     */
    private static Engine.Result only(Engine.Result r, List<Lines.Range> lines, Engine.Mode mode) {
        if (lines == null || r.syntaxError()) return r;
        if (mode == Engine.Mode.CHECK) {
            return new Engine.Result(
                    r.path(),
                    r.original(),
                    r.output(),
                    Lines.only(r.findings(), lines),
                    false,
                    r.partial()
            );
        }
        String output = Lines.apply(r.original(), r.output(), lines);
        if (r.path().endsWith(".java") && !new Source(r.path(), output).errors().isEmpty()) output = r.original();
        return new Engine.Result(
                r.path(),
                r.original(),
                output,
                Lines.only(r.findings(), List.of()),
                false,
                r.partial()
        );
    }

    private static boolean broken(List<Engine.Result> results) {
        return results.stream()
                .anyMatch(r -> r.syntaxError() || r.findings().stream().anyMatch(f -> f.category().equals("internal")));
    }

    private static boolean hasFormatFinding(Engine.Result r, Workspace ws) {
        for (Finding f : r.findings()) {
            if (f.rule().equals(SpotlessSteps.RULE) || ws.registry.rules.get(f.rule()) instanceof Formatter)
                return true;
        }
        return false;
    }

    /**
     * The files split into the units that run in parallel. Files that javac attributes alike ({@link Project#batchKey})
     * stay together, in chunks of equal size, so each javac task reads the classpath and enters the sources the files
     * share once per chunk instead of once per file. Files one run of a tool formats together ({@link SpotlessSteps#batch})
     * are grouped too, Java files without types run {@link #UNTYPED_CHUNK} at a time, and other files run one by one. A chunk holds up to
     * {@link #MAX_CHUNK} files, and fewer when that gives every one of the {@code threads} a chunk, down to
     * {@link #MIN_CHUNK}.
     */
    static List<List<Path>> chunks(Workspace ws, List<Path> files, int threads) {
        Map<String, List<Path>> groups = new LinkedHashMap<>();
        Map<SpotlessSteps.Step, List<Path>> batches = new LinkedHashMap<>();
        List<Path> untyped = new ArrayList<>();
        List<List<Path>> out = new ArrayList<>();
        for (Path f : files) {
            String key = ws.project.typed() ? ws.project.batchKey(f) : null;
            SpotlessSteps.Step batch = key != null || f.toString().endsWith(".java")
                    ? null
                    : SpotlessSteps.batch(ws.config.steps(Config.rel(ws.root, f)));
            if (batch != null) batches.computeIfAbsent(batch, k -> new ArrayList<>()).add(f);
            else if (key == null && f.toString().endsWith(".java")) untyped.add(f);
            else if (key == null) out.add(List.of(f));
            else groups.computeIfAbsent(key, k -> new ArrayList<>()).add(f);
        }
        int typed = groups.values().stream().mapToInt(List::size).sum();
        split(List.of(untyped), UNTYPED_CHUNK, out);
        int batched = batches.values().stream().mapToInt(List::size).sum();
        split(groups.values(), Math.clamp((typed + threads - 1) / Math.max(1, threads), MIN_CHUNK, MAX_CHUNK), out);
        split(batches.values(), Math.clamp((batched + threads - 1) / Math.max(1, threads), MIN_BATCH, MAX_BATCH), out);
        return out;
    }

    private static void split(Collection<List<Path>> groups, int size, List<List<Path>> out) {
        for (List<Path> g : groups) {
            int parts = (g.size() + size - 1) / size;
            for (int k = 0; k < parts; k++) out.add(g.subList(g.size() * k / parts, g.size() * (k + 1) / parts));
        }
    }

    /**
     * The fewest and the most files a step that formats many at once ({@link SpotlessSteps.Batch}) gets in one run. More
     * would not save much, and their names must fit on one command line.
     */
    static final int MIN_BATCH = 8, MAX_BATCH = 128;

    /**
     * The most files attributed in one javac task. On a project of 1,664 files on 20 threads, chunks of 64 took 12.7 s
     * and 4.9 GB of heap, of 512 7.4 s and 1.6 GB: javac tasks that run at once each hold the classpath and the
     * shared sources, so fewer and larger ones save both, while more than this leaves threads idle.
     */
    static final int MAX_CHUNK = 512;

    /**
     * The fewest files a chunk is cut down to so that every thread has one. Rules such as
     * {@code FullyQualifiedNameCanBeImported} attribute a file again on its own, in a javac task of its own, which costs
     * far more than its share of the chunk's task; with only a few chunks those run on a few threads. On jpm's 273
     * files on 20 threads (two modules, four chunks of up to 512), {@code jpm format --check} took 26 s; in chunks of
     * 32, 14 s.
     */
    static final int MIN_CHUNK = 32;

    /**
     * The Java files without types that are parsed together ({@link Source#parseAll}).
     */
    static final int UNTYPED_CHUNK = 8;

    static Map<Path, Engine.Result> process(Workspace ws, Cache cache, List<Path> chunk, Engine.Mode mode) {
        return process(ws, cache, chunk, mode, null);
    }

    private static Map<Path, Engine.Result> process(
            Workspace ws,
            Cache cache,
            List<Path> chunk,
            Engine.Mode mode,
            Map<Path, List<Lines.Range>> lines
    ) {
        Map<Path, Engine.Result> out = new LinkedHashMap<>();
        List<Path> todo = new ArrayList<>();
        List<Map.Entry<String, String>> inputs = new ArrayList<>();
        for (Path file : chunk) {
            String rel = Config.rel(ws.root, file);
            String text = Workspace.read(file);
            if (text == null) {
                Finding f = FileContext.finding(
                        new Source(rel, ""),
                        Registry.PARSE_ERROR,
                        "syntax",
                        Severity.ERROR,
                        0,
                        0,
                        "The file is not UTF-8, which is the only encoding jpm-format reads",
                        null
                );
                out.put(file, new Engine.Result(rel, "", "", List.of(f), true));
                continue;
            }
            Cache.Entry e = cache == null ? null : cache.get(rel, text);
            if (e != null && (mode == Engine.Mode.CHECK || e.formatted())) {
                out.put(file, new Engine.Result(rel, text, text, e.findings(), false));
            } else {
                todo.add(file);
                inputs.add(Map.entry(rel, text));
            }
        }
        List<Engine.Result> results = ws.engine.runAll(inputs, mode);
        for (int i = 0; i < todo.size(); i++) {
            Path file = todo.get(i);
            Engine.Result r = results.get(i);
            boolean part = mode == Engine.Mode.FORMAT && lines != null;
            if (part) r = only(r, lines.get(file), mode);
            if (mode == Engine.Mode.FORMAT && r.changed()) {
                try {
                    Files.writeString(file, r.output(), StandardCharsets.UTF_8);
                } catch (IOException e) {
                    throw new FormatException("Could not write " + file + ": " + e.getMessage());
                }
            }
            if (cache != null
                    && !part
                    && !r.syntaxError()
                    && !r.partial()
                    && r.findings().stream().noneMatch(f -> f.category().equals("internal"))) {
                boolean formatted = mode == Engine.Mode.FORMAT || !hasFormatFinding(r, ws);
                cache.put(r.path(), r.output(), formatted, r.findings());
            }
            out.put(file, r);
        }
        return out;
    }

    static int rules() {
        Path root = Project.findRoot(Path.of(""));
        Workspace ws = Workspace.open(root, Project.untyped(root, "listing rules"), false, Main::warn);
        Config.Settings s = ws.config.settings("x.java");
        List<String[]> rows = new ArrayList<>();
        for (Lint l : ws.registry.rules.all()) {
            if (Registry.internal(l)) continue;
            List<String> notes = new ArrayList<>();
            if (l.typeAware()) notes.add("needs types");
            if (!ws.registry.builtin(l)) notes.add("custom");
            rows.add(new String[]{
                l.category(),
                l.id(),
                s.level(l, ws.registry.builtin(l)).toString(),
                l instanceof Formatter ? "formatter" : "lint",
                String.join(", ", notes)});
        }
        boolean color = System.console() != null && System.getenv("NO_COLOR") == null;
        System.out.print(rulesTable(rows, color));
        return 0;
    }

    /**
     * {@code jpm format rules}' output: each category's rules, in the order the categories first appear, ({@code {category, id, level, kind, notes}}) in
     * columns lined up across the whole table; with {@code color}, the category bold, the level colored and the
     * rules that are off dimmed.
     */
    static String rulesTable(List<String[]> rows, boolean color) {
        int id = 0, level = 0, kind = 0;
        for (String[] r : rows) {
            id = Math.max(id, r[1].length());
            level = Math.max(level, r[2].length());
            kind = Math.max(kind, r[3].length());
        }
        Map<String, List<String[]>> byCategory = new LinkedHashMap<>();
        for (String[] r : rows) byCategory.computeIfAbsent(r[0], k -> new ArrayList<>()).add(r);
        StringBuilder out = new StringBuilder();
        String category = null;
        for (String[] r : byCategory.values().stream().flatMap(List::stream).toList()) {
            if (!r[0].equals(category)) {
                category = r[0];
                out.append(ansi(color, "1", category)).append('\n');
            }
            boolean off = r[2].equals("off");
            String levelCode = switch (r[2]) {
                case "error" -> "31";
                case "warn" -> "33";
                default -> "2";
            };
            String line = "  " + pad(r[1], id) + "  " + ansi(color && !off, levelCode, pad(r[2], level))
                    + "  " + (r[4].isEmpty() ? r[3] : pad(r[3], kind) + "  (" + r[4] + ")");
            out.append(off ? ansi(color, "2", line) : line).append('\n');
        }
        return out.toString();
    }

    private static String pad(String s, int width) {
        return s + " ".repeat(Math.max(0, width - s.length()));
    }

    private static String ansi(boolean color, String code, String s) {
        return color ? "\u001b[" + code + "m" + s + "\u001b[0m" : s;
    }
}
