package dev.jpm.format;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TaskEvent;
import com.sun.source.util.TaskListener;
import com.sun.source.util.Trees;
import dev.jpm.api.client.JpmClient;
import dev.jpm.api.client.JpmError;
import dev.jpm.api.client.JpmNotInstalled;
import dev.jpm.api.client.LoadOptions;
import dev.jpm.api.client.ProtocolMismatch;
import dev.jpm.api.model.Classpaths;
import dev.jpm.api.model.ModuleSplit;
import dev.jpm.api.model.Package;
import dev.jpm.api.model.Problem;
import dev.jpm.format.api.TypeInfo;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.FileObject;
import javax.tools.ForwardingJavaFileManager;
import javax.tools.ForwardingJavaFileObject;
import javax.tools.JavaFileManager;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.StandardLocation;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The project being formatted: its root folder and, when known, each module's classpath for type-aware rules.
 *
 * <p>The classpath comes from {@code JPM_CLASSPATH} when jpm passes it, and otherwise from jpm over its protocol
 * ({@code jpm api}, with jpm's client dev.jpm:jpm-api). Outside a jpm project, or when its dependencies are not installed,
 * there is none: type-aware rules are skipped and everything else still runs.
 */
public final class Project {
    /**
     * A module: its folder, the folders its sources live in, its compile classpath, the {@code "javacArgs"} jpm
     * compiles it with (the workspace root's, then its own), and for a named module ({@code module-info.java}) which of
     * the classpath goes on the module path, as jpm reports them; {@code split} is null when jpm reports none. {@code release}
     * is the Java version it is compiled for, or null if that is not known.
     */
    public record Module(
            Path dir,
            List<Path> sourceDirs,
            List<Path> classpath,
            List<String> javacArgs,
            Split split,
            Integer release
    ) {
        public Module {
            javacArgs = List.copyOf(javacArgs);
        }

        /**
         * A module without {@code "javacArgs"} and without a split.
         */
        public Module(Path dir, List<Path> sourceDirs, List<Path> classpath) {
            this(dir, sourceDirs, classpath, List.of(), null);
        }

        /**
         * A module without a split.
         */
        public Module(Path dir, List<Path> sourceDirs, List<Path> classpath, List<String> javacArgs) {
            this(dir, sourceDirs, classpath, javacArgs, null);
        }

        /**
         * A module without a known Java version.
         */
        public Module(Path dir, List<Path> sourceDirs, List<Path> classpath, List<String> javacArgs, Split split) {
            this(dir, sourceDirs, classpath, javacArgs, split, null);
        }
    }

    /**
     * How jpm compiles a named module: its name (null if javac could not read it) and the entries of the classpath
     * that go on the module path; the rest go on the class path, which the module reads.
     */
    public record Split(String name, List<Path> modulePath) {
        public Split {
            modulePath = List.copyOf(modulePath);
        }
    }

    public final Path root;
    /**
     * Modules with a known classpath, deepest folder first; empty when unknown.
     */
    public final List<Module> modules;
    /**
     * Why there is no classpath, or null.
     */
    public final String noTypesReason;

    /**
     * The sources of the libraries on the classpaths, as far as jpm has them.
     */
    final LibrarySources librarySources;

    private final AtomicReference<String> typeProblem;
    private final AtomicBoolean typeProblemTaken;
    private final Map<Path, String> sources;

    public Project(Path root, List<Module> modules, String noTypesReason) {
        this(root, modules, noTypesReason, Map.of());
    }

    /**
     * {@code librarySources}: the sources jar or folder of each library's jar that has one.
     */
    Project(Path root, List<Module> modules, String noTypesReason, Map<Path, Path> librarySources) {
        this(
                root,
                modules,
                noTypesReason,
                null,
                new LibrarySources(librarySources),
                new AtomicReference<>(),
                new AtomicBoolean()
        );
    }

    private Project(
            Path root,
            List<Module> modules,
            String noTypesReason,
            Map<Path, String> sources,
            LibrarySources librarySources,
            AtomicReference<String> typeProblem,
            AtomicBoolean typeProblemTaken
    ) {
        this.root = root;
        this.sources = sources;
        this.librarySources = librarySources;
        this.typeProblem = typeProblem;
        this.typeProblemTaken = typeProblemTaken;
        List<Module> sorted = new ArrayList<>(modules);
        sorted.sort(Comparator.comparingInt((Module m) -> m.dir().getNameCount()).reversed());
        this.modules = List.copyOf(sorted);
        this.noTypesReason = noTypesReason;
    }

    /**
     * This project with the text of each source file, by absolute path, as {@code sources} has it, whatever is on disk by
     * now; javac finds no other source files.
     */
    Project withSources(Map<Path, String> sources) {
        return new Project(root, modules, noTypesReason, Map.copyOf(sources), librarySources, typeProblem,
                typeProblemTaken);
    }

    /**
     * A project without type information.
     */
    public static Project untyped(Path root, String reason) {
        return new Project(root, List.of(), reason);
    }

    /**
     * The folder with a project.jsonc at or above {@code from}, the outermost of a workspace; else {@code from}.
     */
    public static Path findRoot(Path from) {
        String env = System.getenv("JPM_PROJECT_DIR");
        if (env != null && !env.isBlank()) return Path.of(env).toAbsolutePath().normalize();
        Path found = null;
        for (Path p = from.toAbsolutePath().normalize(); p != null; p = p.getParent()) {
            if (Files.isRegularFile(p.resolve("project.jsonc"))) found = p;
            if (Files.isDirectory(p.resolve(".git"))) break;
        }
        return found != null ? found : from.toAbsolutePath().normalize();
    }

    /**
     * Loads the classpath: {@code JPM_CLASSPATH}, else jpm's {@code project/load} and {@code project/classpaths}. Never throws.
     */
    public static Project load(Path root) {
        String cp = System.getenv("JPM_CLASSPATH");
        if (cp != null && !cp.isBlank()) {
            List<Path> entries = new ArrayList<>();
            for (String e : cp.split(File.pathSeparator))
                if (!e.isBlank()) entries.add(Path.of(e));
            List<Path> srcs = new ArrayList<>();
            for (String d : new String[]{"src", "test", "src/main/java", "src/test/java"}) {
                if (Files.isDirectory(root.resolve(d))) srcs.add(root.resolve(d));
            }
            return new Project(root, List.of(new Module(root, srcs, entries)), null);
        }
        if (!Files.isRegularFile(root.resolve("project.jsonc"))) {
            return untyped(root, "not in a jpm project (no project.jsonc)");
        }
        String jpm = System.getenv("JPM_EXE");
        if (jpm == null || jpm.isBlank()) jpm = "jpm";
        try {
            return load(root, jpm);
        } catch (JpmNotInstalled e) {
            return untyped(root, System.getenv("JPM_EXE") == null ? "jpm is not on PATH" : "could not run " + jpm);
        } catch (ProtocolMismatch e) {
            return untyped(root, e.getMessage());
        } catch (JpmError e) {
            return untyped(root, "jpm could not load the project: " + e.getMessage());
        }
    }

    /**
     * The project as {@code project.lock} has it, from what jpm has cached; if the lock is out of date or something is not cached,
     * as jpm resolves it. Even with a current lock, jpm asks the project's repositories otherwise, which took 12 of 16 seconds
     * for one with 35 of them.
     */
    private static Project load(Path root, String jpm) {
        if (Files.isRegularFile(root.resolve("project.lock"))) {
            try {
                return load(root, jpm, Map.of("JPM_OFFLINE", "1"), new LoadOptions(true, false));
            } catch (JpmNotInstalled | ProtocolMismatch e) {
                throw e;
            } catch (JpmError e) {
                if (System.getenv("JPM_VERBOSE") != null)
                    System.err.println("jpm needs its repositories for this project: " + e.getMessage());
            }
        }
        return load(root, jpm, Map.of(), LoadOptions.defaults());
    }

    private static Project load(Path root, String jpm, Map<String, String> env, LoadOptions options) {
        try (JpmClient client = JpmClient.start(List.of(jpm, "api"), root, env, "jpm-format", Main.VERSION)) {
            dev.jpm.api.model.Project p = client.load(root, options);
            return fromModel(root, p, client.classpaths(root, List.of()));
        }
    }

    /**
     * jpm's warnings and errors about the project at {@code dir}: {@code jpm check} with only {@code checks}, over jpm's
     * protocol ({@code check/run}). A problem jpm stops at, such as a manifest that does not parse, is the only one.
     *
     * @throws IllegalStateException when jpm cannot be run or does not answer
     */
    static List<Problem> check(Path dir, List<String> checks) {
        String jpm = System.getenv("JPM_EXE");
        if (jpm == null || jpm.isBlank()) jpm = "jpm";
        try (JpmClient client = JpmClient.start(List.of(jpm, "api"), dir, Map.of(), "jpm-format", Main.VERSION)) {
            return client.check(dir, checks, false).problems();
        } catch (JpmNotInstalled e) {
            throw new IllegalStateException("could not run " + jpm, e);
        } catch (JpmError e) {
            if (e.problem() != null) return List.of(e.problem());
            throw new IllegalStateException(e.getMessage(), e);
        }
    }

    /**
     * The modules jpm reports, each with its source folders and the classpath its main and test sources compile against.
     */
    static Project fromModel(Path root, dev.jpm.api.model.Project p, Map<String, Classpaths> classpaths) {
        List<Module> mods = new ArrayList<>();
        Map<Path, Path> librarySources = new HashMap<>();
        for (dev.jpm.api.model.Module m : p.modules()) {
            Classpaths c = classpaths.get(m.name());
            if (c == null) continue;
            for (Package pkg : m.packages())
                if (pkg.sources() != null)
                    for (Path jar : pkg.jars()) librarySources.put(jar, pkg.sources());
            List<Path> srcs = new ArrayList<>();
            srcs.addAll(m.folders().sources());
            srcs.addAll(m.folders().tests());
            srcs.addAll(m.folders().generatedSources());
            List<Path> cp = new ArrayList<>();
            for (Package pkg : c.testCompile()) {
                if (pkg.classes() != null) cp.add(pkg.classes());
                cp.addAll(pkg.jars());
            }
            ModuleSplit ms = m.modulePath() != null ? m.modulePath() : c.modulePath();
            Split split = ms == null ? null : new Split(ms.name(), ms.modulePath());
            mods.add(new Module(m.dir(), srcs, cp, m.javacArgs(), split, m.jdk() == null ? null : m.jdk().release()));
        }
        if (mods.isEmpty()) return untyped(root, "jpm reported no modules");
        return new Project(root, mods, null, librarySources);
    }

    /**
     * The {@code "javacArgs"} that change which names and types javac resolves, and the values they take: module
     * graph options and {@code --enable-preview}. The rest (lint, {@code -Werror}, annotation processing, output
     * folders) would make attribution report what is not an error, run what it should not, or write files.
     */
    private static final List<String> RESOLVING = List.of(
            "--add-reads", "--add-exports", "--add-modules", "--limit-modules"
    );

    /**
     * Of {@code args}, those of {@link #RESOLVING}, as separate option and value; {@code --enable-preview} with
     * {@code --source} of this javac, which javac requires with it.
     */
    static List<String> resolvingArgs(List<String> args) {
        List<String> out = new ArrayList<>();
        boolean preview = false;
        for (int i = 0; i < args.size(); i++) {
            String a = args.get(i);
            if (a.equals("--enable-preview")) {
                preview = true;
                continue;
            }
            int eq = a.indexOf('=');
            String name = a.startsWith("--") && eq > 0 ? a.substring(0, eq) : a;
            if (!RESOLVING.contains(name)) continue;
            if (eq > 0 && name.length() < a.length()) {
                out.add(name);
                out.add(a.substring(eq + 1));
            } else if (i + 1 < args.size()) {
                out.add(name);
                out.add(args.get(++i));
            }
        }
        if (preview) {
            out.add("--enable-preview");
            out.add("--source");
            out.add(Integer.toString(Runtime.version().feature()));
        }
        return out;
    }

    /**
     * The module a file belongs to, or null.
     */
    public Module moduleOf(Path file) {
        Path abs = file.toAbsolutePath().normalize();
        for (Module m : modules)
            if (abs.startsWith(m.dir())) return m;
        return null;
    }

    /**
     * True if type information can be computed for files of this project.
     */
    public boolean typed() {
        return !modules.isEmpty();
    }

    /**
     * A hash of every classpath, for the cache: the time each jar was changed, and each file in a folder, such as the
     * classes of another module. The libraries' sources count, too: messages quote their Javadoc.
     */
    public String classpathKey() {
        StringBuilder sb = new StringBuilder();
        Map<Path, String> stamps = new HashMap<>();
        for (Module m : modules) {
            sb.append(m.dir()).append('\n').append(m.release()).append('\n');
            for (String a : m.javacArgs()) sb.append(a).append('\0');
            sb.append('\n');
            for (Path p : m.classpath()) {
                sb.append(p);
                sb.append(stamps.computeIfAbsent(p, Project::stamp));
                sb.append('\n');
            }
        }
        new TreeMap<>(librarySources.byJar).forEach(
                (jar, src) -> sb.append(jar).append('\0').append(src).append(stamp(src))
        );
        return Hashing.sha256(sb.toString());
    }

    private static String stamp(Path p) {
        try {
            if (!Files.isDirectory(p)) return "@" + Files.getLastModifiedTime(p).toMillis();
            StringBuilder sb = new StringBuilder("@");
            try (var walk = Files.walk(p)) {
                for (Path f : (Iterable<Path>) walk.filter(Files::isRegularFile).sorted()::iterator) {
                    sb.append(p.relativize(f))
                            .append(' ')
                            .append(Files.size(f))
                            .append(' ')
                            .append(Files.getLastModifiedTime(f).toMillis())
                            .append('\n');
                }
            }
            return sb.toString();
        } catch (IOException | UncheckedIOException e) {
            return "@missing";
        }
    }

    /**
     * A thread's file managers, which keep the jars they have read open: those of an earlier {@link #classpath} are not
     * used again. {@code patched}: file managers with a module patched, by {@code --patch-module} value: javac's file
     * manager keeps a patch once given and refuses the same module's patch again, so each patch gets a file manager of its
     * own.
     */
    private record FileManagers(String classpath, InMemoryAware plain, Map<String, InMemoryAware> patched) {
    }

    private static final ThreadLocal<FileManagers> FILE_MANAGERS = new ThreadLocal<>();

    private static volatile String classpath = "";

    /**
     * Reads the classpath's jars again from now on if {@code key} ({@link #classpathKey}) is not the one given last; true
     * if so.
     */
    static boolean classpath(String key) {
        if (classpath.equals(key)) return false;
        classpath = key;
        return true;
    }

    private static FileManagers fileManagers() {
        String now = classpath;
        FileManagers known = FILE_MANAGERS.get();
        if (known != null && known.classpath().equals(now)) return known;
        FileManagers out = new FileManagers(
                now,
                new InMemoryAware(Source.JAVAC.getStandardFileManager(null, null, StandardCharsets.UTF_8)),
                new HashMap<>()
        );
        FILE_MANAGERS.set(out);
        return out;
    }

    /**
     * A javac task for {@code units} with {@link #options}; a {@code --patch-module} among them is given to its own
     * file manager, once, instead of to every task.
     */
    private JavacTask task(
            DiagnosticCollector<JavaFileObject> diags,
            List<String> opts,
            Iterable<? extends JavaFileObject> units
    ) {
        InMemoryAware fm = fileManagers().plain();
        int i = opts.indexOf("--patch-module");
        if (i >= 0) {
            String patch = opts.get(i + 1);
            List<String> rest = new ArrayList<>(opts);
            rest.subList(i, i + 2).clear();
            opts = rest;
            fm = fileManagers().patched().computeIfAbsent(patch, p -> {
                StandardJavaFileManager s = Source.JAVAC.getStandardFileManager(null, null, StandardCharsets.UTF_8);
                s.handleOption("--patch-module", List.of(p).iterator());
                return new InMemoryAware(s);
            });
        }
        fm.sources = sources;
        return (JavacTask) Source.JAVAC.getTask(Source.quiet(), fm, diags, opts, null, units);
    }

    /**
     * javac's file manager only knows its own file objects: in module mode it asks which source folder holds
     * each file, and throws for the in-memory ones we attribute (their text may not be on disk yet). This
     * answers from the file's path instead. With {@code sources}, it gives the source files their text from there and
     * leaves out those that are not in it.
     */
    private static final class InMemoryAware extends ForwardingJavaFileManager<StandardJavaFileManager> {
        private Map<Path, String> sources;

        InMemoryAware(StandardJavaFileManager fm) {
            super(fm);
        }

        @Override
        public Iterable<JavaFileObject> list(
                Location location,
                String packageName,
                Set<JavaFileObject.Kind> kinds,
                boolean recurse
        ) throws IOException {
            Iterable<JavaFileObject> all = super.list(location, packageName, kinds, recurse);
            if (sources == null || !kinds.contains(JavaFileObject.Kind.SOURCE)) return all;
            List<JavaFileObject> out = new ArrayList<>();
            for (JavaFileObject f : all) {
                if (f.getKind() != JavaFileObject.Kind.SOURCE) {
                    out.add(f);
                    continue;
                }
                String text = sources.get(Path.of(f.toUri()));
                if (text != null) out.add(new Snapshot(f, text));
            }
            return out;
        }

        @Override
        public String inferBinaryName(Location location, JavaFileObject file) {
            return super.inferBinaryName(location, file instanceof Snapshot s ? s.onDisk() : file);
        }

        @Override
        public boolean contains(Location location, FileObject fo) throws IOException {
            if (!(fo instanceof Source.InMemory))
                return super.contains(location, fo instanceof Snapshot s ? s.onDisk() : fo);
            Path p = Path.of(fo.toUri());
            Iterable<? extends Path> dirs = fileManager.getLocationAsPaths(location);
            if (dirs == null) return false;
            for (Path dir : dirs)
                if (p.startsWith(dir)) return true;
            return false;
        }

        @Override
        public boolean isSameFile(FileObject a, FileObject b) {
            if (inMemory(a) || inMemory(b)) return a.toUri().equals(b.toUri());
            return super.isSameFile(a, b);
        }

        private static boolean inMemory(FileObject f) {
            return f instanceof Source.InMemory || f instanceof Snapshot;
        }
    }

    /**
     * A source file with the text it had when it was read ({@link #withSources}).
     */
    private static final class Snapshot extends ForwardingJavaFileObject<JavaFileObject> {
        private final String text;

        Snapshot(JavaFileObject onDisk, String text) {
            super(onDisk);
            this.text = text;
        }

        JavaFileObject onDisk() {
            return fileObject;
        }

        @Override
        public CharSequence getCharContent(boolean ignoreEncodingErrors) {
            return text;
        }
    }

    /**
     * Attributes one file's text against its module's classpath; null if the file has no module.
     */
    public TypeInfo attribute(Path file, String text) {
        Path abs = file.toAbsolutePath().normalize();
        return attributeAll(Map.of(abs, text)).get(abs);
    }

    /**
     * What decides how a file is attributed (its module's classpath and source folders), or null if it has no
     * module: files with the same key can be attributed together, by {@link #attributeAll}.
     */
    public String batchKey(Path file) {
        List<String> opts = options(file);
        return opts == null ? null : String.join("\0", opts);
    }

    /**
     * Attributes several files in one javac task, by absolute path; they must have the same {@link #batchKey}.
     * javac then reads the classpath and enters the sources the files share once for all of them, not once per
     * file. A file javac could not attribute is missing from the result; if javac fails, the result is empty.
     */
    public Map<Path, TypeInfo> attributeAll(Map<Path, String> texts) {
        return attributeAll(texts, false);
    }

    /**
     * As {@link #attributeAll(Map)}; if {@code complete}, the result is empty when javac reports an error, as some
     * names may then not resolve.
     */
    public Map<Path, TypeInfo> attributeAll(Map<Path, String> texts, boolean complete) {
        if (texts.isEmpty()) return Map.of();
        List<String> opts = options(texts.keySet().iterator().next());
        if (opts == null) return Map.of();
        DiagnosticCollector<JavaFileObject> diags = new DiagnosticCollector<>();
        Map<Path, TypeInfo> out = attribute(opts, texts, diags);
        return complete && diags.getDiagnostics().stream().anyMatch(d -> d.getKind() == Diagnostic.Kind.ERROR)
                ? Map.of()
                : out;
    }

    private Map<Path, TypeInfo> attribute(
            List<String> opts,
            Map<Path, String> texts,
            DiagnosticCollector<JavaFileObject> diags
    ) {
        List<JavaFileObject> units = new ArrayList<>();
        for (Map.Entry<Path, String> e : texts.entrySet())
            units.add(Source.fileObject(e.getKey().toAbsolutePath().normalize(), e.getValue()));
        JavacTask task = task(diags, opts, units);
        try {
            List<CompilationUnitTree> cus = new ArrayList<>();
            for (CompilationUnitTree u : task.parse()) cus.add(u);
            attributeOnly(task, cus);
            noteUnreadable(diags);
            Trees trees = Trees.instance(task);
            Map<Path, TypeInfo> out = new HashMap<>();
            Set<URI> wrong = new HashSet<>();
            for (Diagnostic<? extends JavaFileObject> d : diags.getDiagnostics())
                if (d.getKind() == Diagnostic.Kind.ERROR && d.getSource() != null) wrong.add(d.getSource().toUri());
            for (CompilationUnitTree cu : cus) {
                if (wrong.contains(cu.getSourceFile().toUri())) withErrors.add(cu);
                out.put(
                        Path.of(cu.getSourceFile().toUri()),
                        new TypeInfo(cu, trees, task.getTypes(), task.getElements())
                );
            }
            return out;
        } catch (IOException | RuntimeException e) {
            noteFailure(e);
            return Map.of();
        }
    }

    /**
     * The files javac reported an error in when it attributed them.
     */
    private final Set<CompilationUnitTree> withErrors = Collections.synchronizedSet(
            Collections.newSetFromMap(new WeakHashMap<>())
    );

    /**
     * True if javac reported an error in a file when it attributed it for {@code types}.
     */
    boolean hasErrors(TypeInfo types) {
        return types != null && withErrors.contains(types.tree());
    }

    /**
     * Thrown out of javac when it starts on a file that was not asked for ({@link #attributeOnly}).
     */
    private static final class NotAsked extends RuntimeException {
        NotAsked() {
            super(null, null, false, false);
        }
    }

    /**
     * Attributes and flow-analyzes {@code unit}, the file {@code task} was given; false if javac fails. javac takes one
     * class after another and goes on with those of the files the first ones use, as {@link #attributeOnly} says; as its
     * exception ends the task here, it is thrown once no class of {@code unit} is left.
     */
    private boolean flow(JavacTask task, JavaFileObject unit, DiagnosticCollector<JavaFileObject> diags) {
        task.addTaskListener(new TaskListener() {
            private int left = -1;

            @Override
            public void finished(TaskEvent e) {
                if (e.getKind() != TaskEvent.Kind.PARSE || !same(e)) return;
                left = (int) e.getCompilationUnit().getTypeDecls().stream().filter(ClassTree.class::isInstance).count();
                if (left == 0) task.removeTaskListener(this);
            }

            @Override
            public void started(TaskEvent e) {
                if (e.getKind() != TaskEvent.Kind.ANALYZE) return;
                if (same(e)) left--;
                else if (left == 0) throw new NotAsked();
            }

            private boolean same(TaskEvent e) {
                return e.getSourceFile().toUri().equals(unit.toUri());
            }
        });
        boolean ok = true;
        try {
            ok = task.call();
        } catch (RuntimeException e) {
            if (!(e.getCause() instanceof NotAsked)) {
                noteFailure(e);
                return false;
            }
        }
        noteUnreadable(diags);
        if (ok || diags.getDiagnostics().stream().anyMatch(d -> d.getKind() == Diagnostic.Kind.ERROR)) return true;
        noteFailure(new IllegalStateException("javac gave no reason"));
        return false;
    }

    /**
     * Attributes {@code units} and no other file. {@link JavacTask#analyze} goes on with every source file these use, and
     * the files those use, which is most of a project for one file. A listener's exception makes it give up the file it is
     * about to start on, and the next call goes on with the one after it. The bodies in the files left out are still there,
     * without types; {@link TypeInfo#attributed} attributes one that is needed. A module declaration outside a
     * {@code module-info.java} is an error that javac has no event for: it fails when there is a listener.
     */
    private static void attributeOnly(JavacTask task, List<CompilationUnitTree> units) throws IOException {
        Set<CompilationUnitTree> asked = Collections.newSetFromMap(new IdentityHashMap<>());
        asked.addAll(units);
        if (units.stream().anyMatch(u -> u.getModule() != null
                && !u.getSourceFile().isNameCompatible("module-info", JavaFileObject.Kind.SOURCE))) {
            task.analyze();
            return;
        }
        task.addTaskListener(new TaskListener() {
            @Override
            public void started(TaskEvent e) {
                if (e.getKind() == TaskEvent.Kind.ANALYZE && !asked.contains(e.getCompilationUnit()))
                    throw new NotAsked();
            }
        });
        while (true) {
            try {
                task.analyze();
                return;
            } catch (RuntimeException e) {
                if (!(e.getCause() instanceof NotAsked)) throw e;
            }
        }
    }

    /**
     * Files attributed together: what is known of each, and those javac reports an error in. {@code unread} if it reports
     * one that is in no source file, such as a class file it cannot read, so that names may not resolve in any.
     */
    record Attributed(Map<Path, TypeInfo> types, Set<Path> errors, boolean unread) {
    }

    /**
     * As {@link #attributeAll(Map)}, and says where javac reported errors; null if javac fails.
     */
    Attributed attributeWithErrors(Map<Path, String> texts) {
        List<String> opts = options(texts.keySet().iterator().next());
        if (opts == null) return null;
        DiagnosticCollector<JavaFileObject> diags = new DiagnosticCollector<>();
        Map<Path, TypeInfo> types = attribute(opts, texts, diags);
        if (types.size() != texts.size()) return null;
        Set<Path> errors = new HashSet<>();
        boolean unread = false;
        for (Diagnostic<? extends JavaFileObject> d : diags.getDiagnostics()) {
            if (d.getKind() != Diagnostic.Kind.ERROR) continue;
            if (d.getSource() == null || d.getSource().getKind() != JavaFileObject.Kind.SOURCE) unread = true;
            else errors.add(Path.of(d.getSource().toUri()));
        }
        return new Attributed(types, errors, unread);
    }

    /**
     * The offsets of javac's warnings in one file's text with the lint category {@code lint} on and every other off,
     * attributed and flow-analyzed against its module's classpath; -1 for a warning in the file without a position.
     * Null when the list may be incomplete: the file has no module, javac reports an error (in any file), or javac
     * fails.
     */
    public List<Long> warnings(Path file, String text, String lint) {
        Path abs = file.toAbsolutePath().normalize();
        List<String> base = options(abs);
        if (base == null) return null;
        List<String> opts = new ArrayList<>();
        for (String o : base) {
            if (o.equals("-XDshould-stop.ifNoError=ATTR")) {
                opts.add("-XDshould-stop.ifNoError=FLOW");
                continue;
            }
            opts.add(o);
            if (o.equals("-Xlint:none")) opts.add("-Xlint:" + lint);
        }
        opts.add("-Xmaxwarns");
        opts.add(String.valueOf(Integer.MAX_VALUE));
        JavaFileObject unit = Source.fileObject(abs, text);
        DiagnosticCollector<JavaFileObject> diags = new DiagnosticCollector<>();
        JavacTask task = task(diags, opts, List.of(unit));
        if (!flow(task, unit, diags)) return null;
        List<Long> out = new ArrayList<>();
        for (Diagnostic<? extends JavaFileObject> d : diags.getDiagnostics()) {
            if (d.getKind() == Diagnostic.Kind.ERROR) return null;
            if (d.getKind() != Diagnostic.Kind.WARNING && d.getKind() != Diagnostic.Kind.MANDATORY_WARNING) continue;
            if (d.getSource() == null || !d.getSource().toUri().equals(unit.toUri())) continue;
            out.add(d.getPosition() == Diagnostic.NOPOS ? -1L : d.getPosition());
        }
        return out;
    }

    /**
     * An error javac reports: where, and its message in the root locale.
     */
    public record Error(long position, String message) {
    }

    /**
     * The errors javac reports in one file's text, attributed and flow-analyzed (definite assignment, say) against its
     * module's classpath. Null when the file has no module, javac fails, or it reports an error in another file.
     */
    public List<Error> flowErrors(Path file, String text) {
        Path abs = file.toAbsolutePath().normalize();
        List<String> base = options(abs);
        if (base == null) return null;
        List<String> opts = new ArrayList<>();
        for (String o : base) opts.add(o.equals("-XDshould-stop.ifNoError=ATTR") ? "-XDshould-stop.ifNoError=FLOW" : o);
        JavaFileObject unit = Source.fileObject(abs, text);
        DiagnosticCollector<JavaFileObject> diags = new DiagnosticCollector<>();
        JavacTask task = task(diags, opts, List.of(unit));
        if (!flow(task, unit, diags)) return null;
        List<Error> out = new ArrayList<>();
        for (Diagnostic<? extends JavaFileObject> d : List.copyOf(diags.getDiagnostics())) {
            if (d.getKind() != Diagnostic.Kind.ERROR) continue;
            if (d.getSource() == null || !d.getSource().toUri().equals(unit.toUri())) return null;
            out.add(new Error(d.getPosition(), d.getMessage(Locale.ROOT)));
        }
        return out;
    }

    /**
     * One version of a file attributed on its own, and whether javac reported an error (in any file).
     */
    public record Checked(TypeInfo types, boolean errors) {
    }

    /**
     * Attributes one version of a file against its module's classpath, as {@link #attribute} does, and says whether
     * javac reported an error; null if the file has no module or javac fails.
     */
    public Checked check(Path file, String text) {
        Path abs = file.toAbsolutePath().normalize();
        List<String> opts = options(abs);
        if (opts == null) return null;
        DiagnosticCollector<JavaFileObject> diags = new DiagnosticCollector<>();
        JavacTask task = task(diags, opts, List.of(Source.fileObject(abs, text)));
        try {
            CompilationUnitTree cu = task.parse().iterator().next();
            attributeOnly(task, List.of(cu));
            noteUnreadable(diags);
            boolean errors = diags.getDiagnostics().stream().anyMatch(d -> d.getKind() == Diagnostic.Kind.ERROR);
            return new Checked(new TypeInfo(cu, Trees.instance(task), task.getTypes(), task.getElements()), errors);
        } catch (IOException | RuntimeException e) {
            noteFailure(e);
            return null;
        }
    }

    /**
     * Why type-aware rules may have found less than they should, the first time it is asked after javac could not
     * read the classpath (a class file of a newer Java, say) or failed; null otherwise, and on every later call.
     */
    public String takeTypeProblem() {
        String p = typeProblem.get();
        return p != null && typeProblemTaken.compareAndSet(false, true) ? p : null;
    }

    /**
     * Records the first class file javac could not read among {@code diags}. Writing out the message of one may make javac load
     * a class and report another.
     */
    private void noteUnreadable(DiagnosticCollector<JavaFileObject> diags) {
        if (typeProblem.get() != null) return;
        for (Diagnostic<? extends JavaFileObject> d : List.copyOf(diags.getDiagnostics())) {
            String code = d.getCode() == null ? "" : d.getCode();
            String msg = d.getMessage(Locale.ROOT);
            if (code.equals("compiler.err.cant.access") || msg.contains("bad class file")) {
                typeProblem.compareAndSet(
                        null,
                        "javac " + Runtime.version().feature()
                                + " could not read the classpath, so type-aware rules may miss findings: "
                                + msg.replaceAll("\\s*Please remove.*", "").replaceAll("\\s+", " ").strip()
                );
                return;
            }
        }
    }

    private void noteFailure(Exception e) {
        typeProblem.compareAndSet(null, "javac failed, so type-aware rules may miss findings: " + e);
    }

    /**
     * javac's options for attributing a file, or null if the file has no module. A file of a plain folder (the tests)
     * beside a modular one joins that module with {@code --patch-module}, so it sees the main sources; the libraries
     * only the tests use are read from the classpath. jpm runs tests on the class path, so they see every module of the JDK,
     * whatever the module requires.
     */
    private List<String> options(Path file) {
        Module m = moduleOf(file);
        if (m == null) return null;
        List<String> opts = new ArrayList<>(List.of(
                "-proc:none",
                "-Xlint:none",
                "-Xmaxerrs",
                "0",
                "-implicit:none",
                "-XDshould-stop.ifError=ATTR",
                "-XDshould-stop.ifNoError=ATTR"
        ));
        Path abs = file.toAbsolutePath().normalize();
        List<Path> srcs = m.sourceDirs().stream().filter(Files::isDirectory).toList();
        Path modular = srcs.stream()
                .filter(d -> abs.startsWith(d) && Files.isRegularFile(d.resolve("module-info.java")))
                .findFirst()
                .orElse(null);
        List<Path> plain = srcs.stream()
                .filter(d -> !Files.isRegularFile(d.resolve("module-info.java")))
                .toList();
        if (modular != null) {
            String name = m.split() != null && m.split().name() != null ? m.split().name() : moduleName(modular);
            modulePaths(opts, m, name, false);
            List<Path> path = new ArrayList<>();
            path.add(modular);
            path.addAll(plain);
            opts.add("-sourcepath");
            opts.add(join(path));
        } else if (!plain.isEmpty() && patchedModule(srcs) instanceof Map.Entry<Path, String> main) {
            String name = m.split() != null && m.split().name() != null ? m.split().name() : main.getValue();
            modulePaths(opts, m, name, true);
            opts.add("-sourcepath");
            opts.add(main.getKey().toString());
            opts.add("--patch-module");
            opts.add(name + "=" + join(plain));
            opts.add("--add-modules");
            opts.add("ALL-SYSTEM");
            opts.add("--add-reads");
            opts.add(name + "=ALL-UNNAMED" + SystemModules.LIST);
        } else {
            opts.add("-classpath");
            opts.add(join(m.classpath()));
            if (!plain.isEmpty()) {
                opts.add("-sourcepath");
                opts.add(join(plain));
            }
        }
        opts.addAll(resolvingArgs(m.javacArgs()));
        return opts;
    }

    /**
     * The module path and class path of a named module's sources: jpm's split of the classpath, with the module reading
     * the class path; without a split, the whole classpath on the module path, and on the class path too if
     * {@code patched} (tests compiled into the module), as before jpm reported one. Putting every jar on the
     * module path makes javac resolve jars that are not modules as automatic modules, and two of those with a package
     * in common are an error that stops attribution.
     */
    private static void modulePaths(List<String> opts, Module m, String name, boolean patched) {
        if (m.split() == null) {
            opts.add("--module-path");
            opts.add(join(m.classpath()));
            if (patched) {
                opts.add("-classpath");
                opts.add(join(m.classpath()));
            }
            return;
        }
        List<Path> onModulePath = m.split().modulePath();
        List<Path> onClassPath = m.classpath().stream()
                .filter(p -> !onModulePath.contains(p))
                .toList();
        if (!onModulePath.isEmpty()) {
            opts.add("--module-path");
            opts.add(join(onModulePath));
        }
        if (!onClassPath.isEmpty()) {
            opts.add("-classpath");
            opts.add(join(onClassPath));
            if (name != null) {
                opts.add("--add-reads");
                opts.add(name + "=ALL-UNNAMED");
            }
        }
    }

    /**
     * The name of the module {@code dir}'s {@code module-info.java} declares, or null.
     */
    private static String moduleName(Path dir) {
        Map.Entry<Path, String> e = patchedModule(List.of(dir));
        return e == null ? null : e.getValue();
    }

    private static final Pattern MODULE_NAME = Pattern.compile("\\bmodule\\s+([\\w.]+)\\s*\\{");

    /**
     * The first of {@code srcs} with a {@code module-info.java}, and the name of the module it declares; null if there
     * is none or its name cannot be read.
     */
    private static Map.Entry<Path, String> patchedModule(List<Path> srcs) {
        for (Path d : srcs) {
            Path info = d.resolve("module-info.java");
            if (!Files.isRegularFile(info)) continue;
            String text = Workspace.read(info);
            if (text == null) return null;
            String code = text.replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("//[^\\n]*", " ");
            Matcher name = MODULE_NAME.matcher(code);
            return name.find() ? Map.entry(d, name.group(1)) : null;
        }
        return null;
    }

    /**
     * The names of the JDK's modules, each after a comma.
     */
    private static final class SystemModules {
        private static final String LIST = list();

        private static String list() {
            StringBuilder out = new StringBuilder();
            try (StandardJavaFileManager fm = Source.JAVAC.getStandardFileManager(null, null, StandardCharsets.UTF_8)) {
                for (Set<JavaFileManager.Location> s : fm.listLocationsForModules(StandardLocation.SYSTEM_MODULES))
                    for (JavaFileManager.Location l : s) out.append(',').append(fm.inferModuleName(l));
            } catch (IOException e) {
                return "";
            }
            return out.toString();
        }
    }

    private static String join(List<Path> ps) {
        StringBuilder sb = new StringBuilder();
        for (Path p : ps) {
            if (!sb.isEmpty()) sb.append(File.pathSeparator);
            sb.append(p);
        }
        return sb.toString();
    }
}
