package dev.jpm.format;

import dev.jpm.format.api.Context;
import dev.jpm.format.api.Finding;
import dev.jpm.format.api.Fix;
import dev.jpm.format.api.Formatter;
import dev.jpm.format.api.Lint;
import dev.jpm.format.api.Severity;
import dev.jpm.format.api.TypeInfo;
import dev.jpm.format.rules.Builtins;
import dev.jpm.format.rules.DuplicateKey;
import dev.jpm.format.rules.JavaFormat;
import dev.jpm.format.rules.JsonComment;
import dev.jpm.format.rules.TrailingComma;
import dev.jpm.format.rules.UnnecessaryModifier;
import dev.jpm.format.rules.UnusedDeclaration;
import dev.jpm.format.rules.UnusedImport;
import dev.jpm.format.rules.WeakerAccess;

import javax.lang.model.element.Element;
import javax.lang.model.util.Elements;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Runs the rules on one file. {@link Mode#FORMAT} runs every formatter in order, each on the previous one's
 * output, then lints the result. {@link Mode#CHECK} changes nothing: it runs {@code check} on every rule, so
 * formatters report where their output would differ. In {@link Mode#FORMAT}, the fixes of findings by the rules in
 * {@code linter.quickFix} are applied too, and the file is formatted and linted again, until none is left that
 * can be applied (at most {@value #QUICK_FIX_ROUNDS} rounds).
 */
public final class Engine {
    public enum Mode {
        FORMAT,
        CHECK
    }

    /**
     * What happened to one file; {@code partial} if a formatter was skipped because its native tool could not be had,
     * so the result is not cached.
     */
    public record Result(
            String path,
            String original,
            String output,
            List<Finding> findings,
            boolean syntaxError,
            boolean partial
    ) {
        public Result(String path, String original, String output, List<Finding> findings, boolean syntaxError) {
            this(path, original, output, findings, syntaxError, false);
        }

        public boolean changed() {
            return !original.equals(output);
        }
    }

    static final int QUICK_FIX_ROUNDS = 5;

    final Project project;
    final Config config;
    final Registry registry;
    private final boolean debug;
    private final Consumer<String> warn;
    private final AtomicBoolean warnedTypes = new AtomicBoolean();
    private final AtomicBoolean warnedProject = new AtomicBoolean();

    public Engine(Project project, Config config, Registry registry, boolean debug, Consumer<String> warn) {
        this.project = project;
        this.config = config;
        this.registry = registry;
        this.debug = debug;
        this.warn = warn;
    }

    /**
     * The rules that run on a file at their levels, formatters in order.
     */
    private record Active(Lint rule, Severity level) {
    }

    private List<Active> active(Config.Settings s) {
        List<Active> out = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        for (Lint r : registry.rules.all()) {
            if (Registry.internal(r)) continue;
            Severity lv = s.level(r, registry.builtin(r));
            if (lv == Severity.OFF) continue;
            if (r.typeAware() && !project.typed()) {
                skipped.add(r.id());
                continue;
            }
            out.add(new Active(r, lv));
        }
        if (!skipped.isEmpty() && warnedTypes.compareAndSet(false, true)) {
            warn.accept("type-aware rules skipped (" + String.join(", ", skipped) + "): " + project.noTypesReason);
        }
        return out;
    }

    public Result run(String rel, String text, Mode mode) {
        Result r = once(rel, text, mode);
        return mode == Mode.FORMAT ? quickFix(r) : r;
    }

    private Result once(String rel, String text, Mode mode) {
        Pending p = prepare(new Source(rel, text), mode);
        return p.done() != null ? p.done() : finish(p, typesFor(p.cur()));
    }

    /**
     * Applies the fixes of the findings whose rules are in {@code linter.quickFix}, and formats and lints the result
     * again, for as long as that changes the file. A fix that overlaps one applied before it waits for the next
     * round; one that leaves code that does not parse is dropped. {@code r} is a {@link Mode#FORMAT} result or
     * returned as it is.
     */
    private Result quickFix(Result r) {
        if (r.syntaxError() || r.findings().isEmpty() || !r.path().endsWith(".java")) return r;
        Config.Settings settings = config.settings(r.path());
        if (edits(r, settings).isEmpty()) return r;
        Result cur = r;
        String source = r.original();
        for (int round = 0; round < QUICK_FIX_ROUNDS; round++) {
            Result asItIs = once(r.path(), source, Mode.CHECK);
            List<Fix.Edit> edits = asItIs.syntaxError() ? List.of() : edits(asItIs, settings);
            String fixed = Fix.apply(source, edits);
            if (fixed.equals(source) || !new Source(r.path(), fixed).errors().isEmpty()) break;
            source = fixed;
        }
        if (!source.equals(r.original())) {
            Result next = once(r.path(), source, Mode.FORMAT);
            if (!next.syntaxError())
                cur = new Result(r.path(), r.original(), next.output(), next.findings(), false);
        }
        for (int round = 0; round < QUICK_FIX_ROUNDS; round++) {
            List<Fix.Edit> edits = edits(cur, settings);
            if (edits.isEmpty()) return cur;
            String fixed = Fix.apply(cur.output(), edits);
            if (fixed.equals(cur.output()) || !new Source(r.path(), fixed).errors().isEmpty()) return cur;
            Result next = once(r.path(), fixed, Mode.FORMAT);
            if (next.syntaxError()) return cur;
            cur = new Result(r.path(), r.original(), next.output(), next.findings(), false);
        }
        return cur;
    }

    /**
     * The edits of the fixes in {@code r} that are applied without asking, but of those that overlap only the first.
     */
    private static List<Fix.Edit> edits(Result r, Config.Settings settings) {
        List<Fix.Edit> edits = new ArrayList<>();
        for (Finding f : r.findings()) {
            if (f.fix() == null || !settings.quickFix(f.rule(), f.fix())) continue;
            List<Fix.Edit> all = new ArrayList<>(edits);
            all.addAll(f.fix().edits());
            if (disjoint(all)) edits.addAll(f.fix().edits());
        }
        return edits;
    }

    /**
     * Runs several files, attributing them in as few javac tasks as {@link Project#batchKey} allows: the first rule
     * that asks for types attributes every file of the batch that has the same key. javac is not thread-safe, so
     * the files of one call run one after another on the calling thread.
     */
    public List<Result> runAll(List<Map.Entry<String, String>> files, Mode mode) {
        SpotlessSteps.prepare(config.root, config, files);
        List<Pending> pending = new ArrayList<>();
        List<Source> sources = files.stream()
                .map(f -> new Source(f.getKey(), f.getValue()))
                .toList();
        Source.parseAll(sources.stream().filter(s -> config.steps(s.path).isEmpty()).toList());
        for (Source s : sources) pending.add(prepare(s, mode));
        Map<String, Map<Path, String>> byKey = new HashMap<>();
        if (project.typed()) {
            for (Pending p : pending) {
                if (p.done() != null) continue;
                Path abs = project.root.resolve(p.cur().path).toAbsolutePath().normalize();
                String key = project.batchKey(abs);
                if (key != null) byKey.computeIfAbsent(key, k -> new LinkedHashMap<>()).put(abs, p.cur().text);
            }
        }
        Map<String, Map<Path, TypeInfo>> attributed = new HashMap<>();
        List<Result> out = new ArrayList<>();
        for (int i = 0; i < pending.size(); i++) {
            Pending p = pending.set(i, null);
            if (p.done() != null) {
                out.add(p.done());
                continue;
            }
            Supplier<TypeInfo> single = typesFor(p.cur());
            Path abs = project.root.resolve(p.cur().path).toAbsolutePath().normalize();
            String key = project.typed() ? project.batchKey(abs) : null;
            Map<Path, String> batch = key == null ? null : byKey.get(key);
            Supplier<TypeInfo> types = single == null
                    ? null
                    : () -> {
                        if (batch == null || batch.size() < 2) return single.get();
                        TypeInfo t = attributed.computeIfAbsent(key, k -> project.attributeAll(batch)).get(abs);
                        return t != null ? t : single.get();
                    };
            Result result = finish(p, types);
            out.add(mode == Mode.FORMAT ? quickFix(result) : result);
        }
        return out;
    }

    /**
     * A file whose formatters have run and whose lint rules have not; {@code done} if nothing is left to run.
     */
    private record Pending(
            String rel,
            String text,
            Mode mode,
            Result done,
            Source src,
            Source cur,
            Config.Settings settings,
            List<Active> rules,
            List<Finding> findings,
            Pipeline formatted,
            boolean clean
    ) {
        static Pending done(Result r) {
            return new Pending(r.path(), r.original(), null, r, null, null, null, null, null, null, false);
        }
    }

    private Pending prepare(Source src, Mode mode) {
        String rel = src.path, text = src.text;
        List<SpotlessSteps.Step> steps = config.steps(rel);
        if (!steps.isEmpty()) return Pending.done(steps(rel, text, steps, mode));
        Config.Settings settings = config.settings(rel);
        List<Finding> findings = new ArrayList<>();
        if (!src.errors().isEmpty()) {
            for (Source.SyntaxError e : src.errors()) {
                findings.add(FileContext.finding(
                        src,
                        Registry.PARSE_ERROR,
                        "syntax",
                        Severity.ERROR,
                        e.start(),
                        e.end(),
                        e.message(),
                        null
                ));
            }
            return Pending.done(new Result(rel, text, text, findings, true));
        }
        List<Active> rules = active(settings);
        Source cur = src;
        List<Finding> piped = new ArrayList<>();
        Pipeline formatted = pipeline(src, settings, rules, mode == Mode.FORMAT ? findings : piped);
        if (mode == Mode.FORMAT) cur = formatted.out();
        boolean clean = formatted.out().text.equals(src.text);
        if (clean) findings.addAll(piped);
        return new Pending(rel, text, mode, null, src, cur, settings, rules, findings, formatted, clean);
    }

    /**
     * A file that is not Java, formatted by its steps, then linted by the rules for such files ({@link #fileLints}). In
     * {@link Mode#FORMAT} a JSON file's trailing commas are removed before the steps run if {@link TrailingComma} is in
     * {@code linter.quickFix}, and what is left is linted on the output; {@link Mode#CHECK} lints the file as it is.
     */
    private Result steps(String rel, String text, List<SpotlessSteps.Step> steps, Mode mode) {
        Config.Settings settings = config.settings(rel);
        Lint comma = registry.rules.get(TrailingComma.ID);
        boolean removeCommas = mode == Mode.FORMAT
                && comma != null
                && TrailingComma.applies(rel)
                && settings.level(comma, registry.builtin(comma)) != Severity.OFF
                && settings.quickFix(TrailingComma.ID);
        Result formatted = SpotlessSteps.run(
                config.root,
                steps,
                rel,
                removeCommas ? TrailingComma.remove(text) : text,
                mode,
                warn
        );
        String linted = mode == Mode.FORMAT ? formatted.output() : text;
        List<Finding> findings = new ArrayList<>(formatted.findings());
        if (!formatted.syntaxError()) findings.addAll(fileLints(rel, linted, settings));
        findings.sort(Comparator.comparingInt(Finding::start).thenComparing(Finding::rule));
        return new Result(
                rel,
                text,
                mode == Mode.FORMAT ? formatted.output() : text,
                findings,
                formatted.syntaxError(),
                formatted.partial()
        );
    }

    /**
     * The findings of the rules for files that are not Java ({@link TrailingComma}, {@link DuplicateKey},
     * {@link JsonComment}) on {@code text}, with the file's {@code jpm-ignore} comments applied: {@code //} and
     * {@code /* *}{@code /} in JSON, {@code #} lines in YAML, TOML and {@code .properties} ({@code !} too).
     */
    private List<Finding> fileLints(String rel, String text, Config.Settings settings) {
        List<Active> ran = new ArrayList<>();
        List<Finding> out = new ArrayList<>();
        for (String id : List.of(TrailingComma.ID, DuplicateKey.ID, JsonComment.ID)) {
            Lint rule = registry.rules.get(id);
            if (rule == null) continue;
            boolean applies = switch (id) {
                case TrailingComma.ID -> TrailingComma.applies(rel);
                case DuplicateKey.ID -> DuplicateKey.applies(rel);
                default -> JsonComment.applies(rel);
            };
            Severity level = applies ? settings.level(rule, registry.builtin(rule)) : Severity.OFF;
            if (level == Severity.OFF) continue;
            ran.add(new Active(rule, level));
            List<TrailingComma.Problem> problems = switch (id) {
                case TrailingComma.ID -> TrailingComma.lint(rel, text, level);
                case DuplicateKey.ID -> DuplicateKey.lint(rel, text, level);
                default -> JsonComment.lint(text);
            };
            for (TrailingComma.Problem p : problems) {
                int[] start = SpotlessSteps.position(text, p.offset());
                int[] end = SpotlessSteps.position(text, p.offset() + p.length());
                out.add(new Finding(
                        id,
                        rule.category(),
                        p.severity(),
                        rel,
                        p.offset(),
                        p.offset() + p.length(),
                        start[0],
                        start[1],
                        end[0],
                        end[1],
                        p.message(),
                        p.fix()
                ));
            }
        }
        if (ran.isEmpty()) return out;
        String lower = rel.toLowerCase(Locale.ROOT);
        List<Comments.Comment> comments = lower.endsWith(".json") || lower.endsWith(".jsonc")
                ? Comments.scan(text)
                : Comments.lineComments(text, lower.endsWith(".properties") ? "#!" : "#");
        return suppress(Source.plain(rel, text, comments), settings, ran, out);
    }

    /**
     * The lint findings of a file that is not Java: its rules run on {@code text} as it is, and its steps (which may
     * start a native tool or a JVM) do not.
     */
    public List<Finding> lintFile(String rel, String text) {
        if (config.steps(rel).isEmpty()) return List.of();
        List<Finding> out = new ArrayList<>(fileLints(rel, text, config.settings(rel)));
        out.sort(Comparator.comparingInt(Finding::start).thenComparing(Finding::rule));
        return out;
    }

    private Result finish(Pending p, Supplier<TypeInfo> types) {
        Result r = finishTyped(p, types);
        String problem = project.takeTypeProblem();
        if (problem != null) warn.accept(problem);
        return r;
    }

    private Result finishTyped(Pending p, Supplier<TypeInfo> types) {
        String rel = p.rel(), text = p.text();
        Mode mode = p.mode();
        Source src = p.src(), cur = p.cur();
        Config.Settings settings = p.settings();
        List<Active> rules = p.rules();
        List<Finding> findings = p.findings();
        Pipeline formatted = p.formatted();
        boolean clean = p.clean();
        List<int[]> protectedRegions = null;
        List<Finding> formatting = new ArrayList<>();
        FileContext.Javac javac = javac(cur, types);
        for (Active a : rules) {
            if (a.rule() instanceof Formatter && (mode == Mode.FORMAT || clean)) continue;
            List<Finding> sink = new ArrayList<>();
            FileContext ctx = new FileContext(cur, a.rule(), a.level(), settings, types, sink, javac);
            try {
                if (a.rule() instanceof Formatter f && defaultCheck(f)) {
                    Source at = cur;
                    wrap(f, () -> apply(f, at, null, settings, findings)).check(ctx);
                } else {
                    a.rule().check(ctx);
                    if (a.rule() instanceof Formatter f) {
                        if (protectedRegions == null) protectedRegions = Regions.find(cur);
                        List<int[]> pr = protectedRegions;
                        sink.removeIf(fd -> pr.stream().anyMatch(r -> fd.start() < r[1] && fd.end() > r[0]));
                        if (debug) apply(f, cur, null, settings, findings);
                    }
                }
            } catch (RuntimeException | StackOverflowError e) {
                findings.add(internal(cur, Registry.RULE_CRASH, a.rule().id() + " failed: " + e));
            }
            (a.rule() instanceof Formatter ? formatting : findings).addAll(sink);
        }
        if (mode == Mode.CHECK && !clean) findings.addAll(attribute(src, settings, formatted, formatting));
        List<Finding> result = suppress(cur, settings, rules, findings);
        result.sort(Comparator.comparingInt(Finding::start).thenComparing(Finding::rule));
        return new Result(rel, text, cur.text, result, false);
    }

    /**
     * The result of running every formatter in order, and the last one that changed the text.
     */
    private record Pipeline(Source out, Formatter lastChange) {
    }

    private Pipeline pipeline(Source src, Config.Settings settings, List<Active> rules, List<Finding> findings) {
        Source cur = src, layoutInput = null;
        Formatter last = null;
        for (Active a : rules) {
            if (!(a.rule() instanceof Formatter f)) continue;
            if (f instanceof JavaFormat) layoutInput = cur;
            String out = apply(f, cur, layoutInput, settings, findings);
            if (out.equals(cur.text)) continue;
            Source next = new Source(src.path, out);
            if (!next.errors().isEmpty()) {
                findings.add(internal(
                        cur,
                        Registry.RULE_CRASH,
                        f.id() + " produced code that does not parse (" + next.errors().getFirst().message()
                                + "); its changes were dropped"
                ));
                continue;
            }
            cur = next;
            last = f;
        }
        return new Pipeline(cur, last);
    }

    /**
     * Formatting findings for {@code --check}: each formatter judged on its own would also flag what a later
     * formatter changes on purpose, so its findings count only where the file differs from what the whole pipeline
     * makes of it: a difference is reported by the formatters whose fixes make exactly that change. A difference
     * no single formatter explains (formatters working together) is reported with the pipeline's text, for the
     * first formatter that touched it.
     */
    private List<Finding> attribute(Source src, Config.Settings settings, Pipeline formatted, List<Finding> own) {
        List<Finding> differences = new ArrayList<>();
        Formatter blame = formatted.lastChange();
        if (blame == null) return differences;
        Lint rule = registry.rules.get(blame.id());
        FileContext ctx = new FileContext(
                src, rule, settings.level(rule, registry.builtin(rule)), settings, null, differences
        );
        wrap(blame, () -> formatted.out().text).check(ctx);
        List<String> order = registry.rules.all().stream().map(Lint::id).toList();
        List<Finding> ordered = new ArrayList<>(own);
        ordered.sort(Comparator.comparingInt(f -> order.indexOf(f.rule())));
        List<Finding> out = new ArrayList<>();
        for (Finding d : differences) {
            List<Finding> here = ordered.stream().filter(f -> overlaps(f, d)).toList();
            String want = d.fix().apply(src.text);
            List<Finding> exact = new ArrayList<>();
            List<Fix.Edit> together = new ArrayList<>();
            for (Finding f : here)
                if (f.fix() != null) together.addAll(f.fix().edits());
            if (!together.isEmpty() && disjoint(together) && Fix.apply(src.text, together).equals(want)) {
                exact.addAll(here.stream().filter(f -> f.fix() != null).toList());
            } else {
                for (Finding f : here)
                    if (f.fix() != null && f.fix().apply(src.text).equals(want)) exact.add(f);
            }
            if (!exact.isEmpty()) {
                for (Finding f : exact)
                    if (!out.contains(f)) out.add(f);
                continue;
            }
            Finding by = here.isEmpty() ? d : here.getFirst();
            out.add(new Finding(
                    by.rule(),
                    by.category(),
                    by.severity(),
                    d.path(),
                    d.start(),
                    d.end(),
                    d.line(),
                    d.column(),
                    d.endLine(),
                    d.endColumn(),
                    d.message(),
                    d.fix()
            ));
        }
        return out;
    }

    /**
     * True if no two edits overlap, so applying them together is well defined.
     */
    private static boolean disjoint(List<Fix.Edit> edits) {
        List<Fix.Edit> sorted = new ArrayList<>(edits);
        sorted.sort(Comparator.comparingInt(Fix.Edit::start).thenComparingInt(Fix.Edit::end));
        for (int k = 1; k < sorted.size(); k++)
            if (sorted.get(k).start() < sorted.get(k - 1).end()) return false;
        return true;
    }

    /**
     * True if two findings touch; an insertion (empty range) touches what is right next to it.
     */
    private static boolean overlaps(Finding a, Finding b) {
        if (a.start() == a.end() || b.start() == b.end()) return a.start() <= b.end() && b.start() <= a.end();
        return a.start() < b.end() && b.start() < a.end();
    }

    /**
     * True if one of the project-wide rules is on in the file {@code rel}.
     */
    boolean projectWide(String rel) {
        return !projectLevels(rel).isEmpty();
    }

    /**
     * The levels of the project-wide rules ({@link Builtins#PROJECT}) that are on in the file {@code rel}, by id; empty if
     * none is.
     */
    private Map<String, Severity> projectLevels(String rel) {
        if (!rel.endsWith(".java") || !project.typed()) return Map.of();
        Config.Settings settings = config.settings(rel);
        Map<String, Severity> out = new HashMap<>();
        for (String id : Builtins.PROJECT) {
            Lint rule = registry.rules.get(id);
            Severity level = rule == null ? Severity.OFF : settings.level(rule, registry.builtin(rule));
            if (level != Severity.OFF) out.put(id, level);
        }
        return out;
    }

    /**
     * As {@link #projectFindings(List, ProjectIndex, Map)}, of the files as they are on disk and without an index.
     */
    public Map<String, List<Finding>> projectFindings(List<String> report) {
        return projectFindings(report, new ProjectIndex(), Map.of());
    }

    /**
     * The findings of the project-wide rules ({@link Builtins#PROJECT}) in the files
     * {@code report}, by path, for those files that have one of them on. Every Java file of the project's modules is
     * read from disk, unless {@code open} has its text by absolute path, and those that {@code index} has no entry for that
     * still holds are attributed, in as many javac tasks as {@link Project#batchKey} and the threads allow, in
     * parallel; when javac reports an error in any of them, or cannot attribute one, nothing is reported, as a use
     * may be missing. A change to {@code private} is checked with javac in its file. Fixes are offered, never applied.
     */
    Map<String, List<Finding>> projectFindings(List<String> report, ProjectIndex index, Map<Path, String> open) {
        Map<String, Map<String, Severity>> levels = new HashMap<>();
        for (String rel : report) {
            Map<String, Severity> of = projectLevels(rel);
            if (!of.isEmpty()) levels.put(rel, of);
        }
        if (levels.isEmpty()) return Map.of();
        String classpath = project.classpathKey();
        Project.classpath(classpath);
        Map<Path, String> sources = new HashMap<>();
        Map<String, Path> files = new LinkedHashMap<>();
        Map<String, String> texts = new LinkedHashMap<>(), batches = new HashMap<>();
        Set<Path> all = projectSources();
        if (all == null) return Map.of();
        for (Path f : all) {
            String text = open.containsKey(f) ? open.get(f) : Workspace.read(f);
            if (text == null) return unjudged(f);
            sources.put(f, text);
            String batch = f.getFileName().toString().equals("module-info.java") ? null : project.batchKey(f);
            if (batch == null) continue;
            String rel = Config.rel(config.root, f);
            files.put(rel, f);
            texts.put(rel, text);
            batches.put(rel, batch);
        }
        StringBuilder modules = new StringBuilder(classpath);
        sources.entrySet().stream()
                .filter(e -> e.getKey().endsWith("module-info.java"))
                .sorted(Map.Entry.comparingByKey())
                .forEach(e -> modules.append('\n').append(e.getKey()).append('\n').append(e.getValue()));
        String shared = Hashing.sha256(modules.toString());
        ProjectIndex.Keys keys = index.keys(texts, rel -> shared + "\n" + batches.get(rel));
        if (keys == null) return unjudged(null);
        Project snapshot = project.withSources(sources);
        Map<String, List<String>> todo = new LinkedHashMap<>();
        for (String rel : texts.keySet().parallelStream().filter(r -> !keys.holds(r)).toList())
            todo.computeIfAbsent(batches.get(rel), k -> new ArrayList<>()).add(rel);
        int size = Math.clamp(
                todo.values().stream().mapToInt(List::size).sum() / Runtime.getRuntime().availableProcessors(),
                MIN_BATCH,
                MAX_BATCH
        );
        List<List<String>> chunks = new ArrayList<>();
        for (List<String> g : todo.values())
            for (int k = 0; k < g.size(); k += size) chunks.add(g.subList(k, Math.min(g.size(), k + size)));
        Map<String, ProjectIndex.Entry> fresh = new ConcurrentHashMap<>();
        boolean attributed = chunks.parallelStream().allMatch(
                c -> attributeFacts(snapshot, keys, c, files, texts, fresh)
        );
        if (!attributed) return unjudged(null);
        boolean unchanged = files.values().stream().allMatch(Files::isRegularFile)
                && classpath.equals(project.classpathKey());
        ProjectIndex known = unchanged ? index : new ProjectIndex();
        if (!unchanged)
            for (String rel : texts.keySet())
                if (!fresh.containsKey(rel)) known.put(rel, index.get(rel));
        fresh.forEach(known::put);
        List<ProjectRules.Facts> facts = new ArrayList<>();
        for (String rel : texts.keySet()) {
            ProjectIndex.Entry e = known.get(rel);
            if (e.facts() == null) return unjudged(files.get(rel));
            facts.add(e.facts());
        }
        warnedProject.set(false);
        Map<String, List<ProjectRules.Verdict>> byFile = new LinkedHashMap<>();
        for (ProjectRules.Verdict v : ProjectRules.judge(facts, levels.keySet()))
            byFile.computeIfAbsent(v.decl().rel(), k -> new ArrayList<>()).add(v);
        Map<String, List<ProjectRules.Problem>> problems = new LinkedHashMap<>();
        for (ProjectRules.Problem p : ProjectRules.problems(facts, levels.keySet()))
            if (levels.get(p.rel()).containsKey(p.rule()))
                problems.computeIfAbsent(p.rel(), k -> new ArrayList<>()).add(p);
        Set<String> judged = new LinkedHashSet<>(byFile.keySet());
        judged.addAll(problems.keySet());
        Map<String, List<Finding>> out = new LinkedHashMap<>();
        for (String rel : judged) {
            String text = texts.get(rel);
            Map<String, Severity> lv = levels.get(rel);
            List<ProjectRules.Verdict> verdicts = byFile.getOrDefault(rel, List.of())
                    .stream()
                    .filter(v -> lv.containsKey(v.unused() ? UnusedDeclaration.ID : WeakerAccess.ID))
                    .toList();
            Source src = new Source(rel, text);
            Set<String> compiles = privateCompiles(snapshot, known, rel, text, verdicts);
            Suppressions sup = Suppressions.of(src, registry);
            List<Finding> found = new ArrayList<>();
            for (ProjectRules.Verdict v : verdicts) {
                ProjectRules.Decl d = v.decl();
                String what = (d.method() ? "Method '" + d.name() + "()'" : "Field '" + d.name() + "'");
                if (v.unused()) {
                    Fix fix = d.removable()
                            ? new Fix("Delete " + d.name(), List.of(deletion(text, d.from(), d.to())))
                            : null;
                    found.add(projectFinding(
                            src,
                            UnusedDeclaration.ID,
                            lv,
                            d.start(),
                            d.end(),
                            what + " is never used",
                            fix
                    ));
                } else if (v.access() != ProjectRules.Access.PRIVATE || compiles.contains(d.key())) {
                    String to = v.access() == ProjectRules.Access.PRIVATE ? "private" : "package-private";
                    found.add(projectFinding(
                            src,
                            WeakerAccess.ID,
                            lv,
                            d.start(),
                            d.end(),
                            what + " can be " + to,
                            new Fix("Make " + d.name() + " " + to, ProjectRules.access(text, d, v.access()))
                    ));
                }
            }
            for (ProjectRules.Problem p : problems.getOrDefault(rel, List.of()))
                found.add(projectFinding(src, p.rule(), lv, p.start(), p.end(), p.message(), null));
            found.removeIf(f -> sup.suppressed(f, registry.rules.get(f.rule())));
            found.sort(Comparator.comparingInt(Finding::start).thenComparing(Finding::rule));
            if (!found.isEmpty()) out.put(rel, found);
        }
        return out;
    }

    private Finding projectFinding(
            Source src,
            String rule,
            Map<String, Severity> levels,
            int start,
            int end,
            String message,
            Fix fix
    ) {
        String category = registry.rules.get(rule).category();
        return FileContext.finding(src, rule, category, levels.get(rule), start, end, message, fix);
    }

    /**
     * The fewest and the most files the project-wide rules attribute in one javac task: every thread gets files, but not so
     * few that reading the classpath is most of the work.
     */
    private static final int MIN_BATCH = 16, MAX_BATCH = 512;

    /**
     * What the findings in each Java file of the project depend on besides its own text ({@link ProjectIndex#uses}), by
     * path; empty without types, as rules then look at nothing else. The declarations of modules and packages count for all
     * files, as an annotation such as {@code @NullMarked} there does.
     */
    Map<String, String> uses(ProjectIndex index) {
        Set<Path> all = project.typed() ? projectSources() : Set.of();
        if (all == null) return Map.of();
        Map<String, String> texts = new LinkedHashMap<>();
        StringBuilder shared = new StringBuilder();
        for (Path f : all) {
            String text = Workspace.read(f), rel = Config.rel(config.root, f);
            if (text == null) continue;
            if (f.endsWith("module-info.java") || f.endsWith("package-info.java"))
                shared.append(rel).append('\n').append(text).append('\n');
            else texts.put(rel, text);
        }
        return index.uses(texts, Hashing.sha256(shared.toString()));
    }

    /**
     * Every source file of the project's modules, by absolute path; null, with a warning, if a folder cannot be listed.
     */
    private Set<Path> projectSources() {
        Set<Path> out = new TreeSet<>();
        for (Project.Module m : project.modules) {
            for (Path dir : m.sourceDirs()) {
                if (!Files.isDirectory(dir)) continue;
                try (var walk = Files.walk(dir)) {
                    walk.filter(f -> f.toString().endsWith(".java") && Files.isRegularFile(f))
                            .forEach(f -> out.add(f.toAbsolutePath().normalize()));
                } catch (IOException | UncheckedIOException e) {
                    warn.accept(
                            "project-wide rules skipped, and results of files that did not change may be out of date: "
                                    + "could not list " + dir + ": " + e.getMessage()
                    );
                    return null;
                }
            }
        }
        return out;
    }

    /**
     * Attributes the files {@code rels} together and puts what the project-wide rules need to know of them into
     * {@code out}; false if that is not possible.
     */
    private boolean attributeFacts(
            Project snapshot,
            ProjectIndex.Keys keys,
            List<String> rels,
            Map<String, Path> files,
            Map<String, String> texts,
            Map<String, ProjectIndex.Entry> out
    ) {
        Map<Path, String> in = new LinkedHashMap<>();
        for (String rel : rels) in.put(files.get(rel), texts.get(rel));
        Project.Attributed a = snapshot.attributeWithErrors(in);
        if (a == null || a.unread()) return false;
        for (String rel : rels) {
            TypeInfo ti = a.types().get(files.get(rel));
            Set<String> seen = ProjectRules.seen(ti);
            ProjectRules.Facts facts = a.errors().contains(files.get(rel))
                    ? null
                    : ProjectRules.facts(ti, rel, texts.get(rel), keys.types());
            out.put(rel, new ProjectIndex.Entry(keys.key(rel, seen), seen, facts, null, null));
        }
        return true;
    }

    /**
     * No findings, as the project-wide rules cannot tell; warns the first time in a row, and names {@code file} if that is
     * where the error is.
     */
    private Map<String, List<Finding>> unjudged(Path file) {
        if (warnedProject.compareAndSet(false, true)) {
            warn.accept("project-wide rules (UnusedDeclaration and others) skipped: javac reported errors in "
                    + (file == null ? "the project's sources" : Config.rel(config.root, file))
                    + ", or could not read them");
        }
        return Map.of();
    }

    /**
     * The keys of the members that {@code verdicts} make {@code private} and with which the file still compiles:
     * all of them if it compiles with all, else each that does on its own (at most 16). {@code index} keeps the answer.
     */
    private Set<String> privateCompiles(
            Project snapshot,
            ProjectIndex index,
            String rel,
            String text,
            List<ProjectRules.Verdict> verdicts
    ) {
        List<ProjectRules.Verdict> todo = verdicts.stream()
                .filter(v -> !v.unused() && v.access() == ProjectRules.Access.PRIVATE)
                .toList();
        if (todo.isEmpty()) return Set.of();
        Set<String> asked = todo.stream().map(v -> v.decl().key()).collect(Collectors.toSet());
        ProjectIndex.Entry entry = index.get(rel);
        if (asked.equals(entry.asked())) return entry.compiles();
        Path abs = config.root.resolve(rel).toAbsolutePath().normalize();
        Predicate<List<ProjectRules.Verdict>> ok = vs -> {
            Set<Fix.Edit> edits = new LinkedHashSet<>();
            for (ProjectRules.Verdict v : vs) edits.addAll(ProjectRules.access(text, v.decl(), v.access()));
            Project.Checked c = snapshot.check(abs, Fix.apply(text, List.copyOf(edits)));
            return c != null && !c.errors();
        };
        Set<String> out = new HashSet<>();
        if (ok.test(todo)) out.addAll(asked);
        else
            for (ProjectRules.Verdict v : todo.subList(0, Math.min(16, todo.size())))
                if (ok.test(List.of(v))) out.add(v.decl().key());
        index.put(rel, new ProjectIndex.Entry(entry.key(), entry.seen(), entry.facts(), asked, out));
        return out;
    }

    /**
     * Deletes {@code [from, to)} with the line it is on, and the blank line before it, when nothing else is on it.
     */
    private static Fix.Edit deletion(String text, int from, int to) {
        int ls = text.lastIndexOf('\n', from - 1) + 1;
        int le = to;
        while (le < text.length() && (text.charAt(le) == ' ' || text.charAt(le) == '\t')) le++;
        if (!text.substring(ls, from).isBlank() || le < text.length() && text.charAt(le) != '\n')
            return new Fix.Edit(from, to, "");
        le = Math.min(text.length(), le + 1);
        int prev = text.lastIndexOf('\n', ls - 2) + 1;
        if (ls > 0 && text.substring(prev, ls).isBlank()) ls = prev;
        return new Fix.Edit(ls, le, "");
    }

    /**
     * Formats only {@code [start, end)} with the core formatter, for editors.
     */
    public String formatRange(String rel, String text, int start, int end) {
        Source src = new Source(rel, text);
        if (!src.errors().isEmpty()) return text;
        Config.Settings settings = config.settings(rel);
        Lint jf = registry.rules.get(JavaFormat.ID);
        if (!(jf instanceof JavaFormat f) || settings.level(jf, true) == Severity.OFF) return text;
        FileContext ctx = new FileContext(src, f, Severity.ERROR, settings, null, new ArrayList<>());
        return Regions.restore(src, f.formatRange(ctx, start, end));
    }

    /**
     * Runs one formatter on {@code cur}, keeping protected regions; in debug mode, checks idempotence.
     * {@code layoutInput}: what the layout engine received, once it has run in this pipeline, else null.
     */
    @SuppressWarnings({"SynchronizationOnLocalVariableOrMethodParameter", "ThrowablePrintStackTrace"})
    private String apply(
            Formatter f,
            Source cur,
            Source layoutInput,
            Config.Settings settings,
            List<Finding> findings
    ) {
        FileContext ctx = new FileContext(cur, f, Severity.ERROR, settings, typesFor(cur), new ArrayList<>())
                .layoutInput(layoutInput);
        String out;
        try {
            out = f.format(ctx);
        } catch (RuntimeException | StackOverflowError e) {
            synchronized (findings) {
                if (System.getenv("JPM_VERBOSE") != null) e.printStackTrace();
                findings.add(internal(cur, Registry.RULE_CRASH, f.id() + " failed: " + e));
            }
            return cur.text;
        }
        if (out == null) return cur.text;
        out = Regions.restore(cur, out);
        if (debug && !out.equals(cur.text)) {
            Source once = new Source(cur.path, out);
            if (once.errors().isEmpty()) {
                FileContext c2 = new FileContext(once, f, Severity.ERROR, settings, typesFor(once), new ArrayList<>())
                        .layoutInput(layoutInput);
                String twice;
                try {
                    twice = Regions.restore(once, f.format(c2));
                } catch (RuntimeException e) {
                    twice = out;
                }
                if (twice != null && !twice.equals(out)) {
                    synchronized (findings) {
                        findings.add(internal(
                                cur,
                                Registry.NOT_IDEMPOTENT,
                                f.id() + " is not idempotent: formatting its output again changes it"
                        ));
                    }
                }
            }
        }
        return out;
    }

    private static Formatter wrap(Formatter f, Supplier<String> format) {
        return new Formatter() {
            @Override
            public String id() {
                return f.id();
            }

            @Override
            public String format(Context ctx) {
                return format.get();
            }
        };
    }

    /**
     * The built-in formatters with a {@code check} of their own. The native image has no reflection metadata to find
     * that out, so they are listed; reflection still answers for formatters of rule sets, which only run on a JVM.
     */
    static final Set<Class<? extends Formatter>> OWN_CHECK = Set.of(UnusedImport.class, UnnecessaryModifier.class);

    static boolean defaultCheck(Formatter f) {
        if (OWN_CHECK.contains(f.getClass())) return false;
        try {
            return f.getClass().getMethod("check", Context.class).getDeclaringClass() == Formatter.class;
        } catch (NoSuchMethodException e) {
            return true;
        }
    }

    /**
     * The versions of a file {@link FileContext.Javac#check} keeps the result for, so that rules asking for the same
     * version (as {@code UnnecessaryFullyQualifiedName} and {@code FullyQualifiedNameCanBeImported} do) start one
     * javac task for it, not one each.
     */
    static final int CHECKS_KEPT = 4;

    /**
     * After this many versions of a file with errors, the file itself is checked: javac may report one in another file that
     * it uses, or have stopped reporting them.
     */
    private static final int CHECKS_BEFORE_ORIGINAL = 2;

    /**
     * {@link FileContext.Javac} for a file, shared by the rules that run on it; null without types. No warnings are
     * given for a lint category that a rule of the run is named after or reads as an alias, since its suppressions are
     * that rule's too. The last {@value #CHECKS_KEPT} versions checked are kept. A file javac reports errors in is not checked
     * at all: every version of it has them too, and the rules need one that has none.
     */
    FileContext.Javac javac(Source s, Supplier<TypeInfo> types) {
        if (!project.typed()) return null;
        Path file = project.root.resolve(s.path);
        Map<String, Project.Checked> checked = new LinkedHashMap<>(CHECKS_KEPT * 2, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Project.Checked> eldest) {
                return size() > CHECKS_KEPT;
            }
        };
        return new FileContext.Javac() {
            private int failed;
            private Boolean broken;

            @Override
            public List<Long> warnings(String text, String lint) {
                for (Lint r : registry.rules.all())
                    if (r.id().equals(lint) || r.aliases().contains(lint)) return null;
                return project.warnings(file, text, lint);
            }

            @Override
            public List<Project.Error> flowErrors(String text) {
                return project.flowErrors(file, text);
            }

            @Override
            public String javadoc(Element e, Elements elements) {
                return project.librarySources.javadoc(e, elements);
            }

            @Override
            public Integer release() {
                Project.Module m = project.moduleOf(file);
                return m == null ? null : m.release();
            }

            @Override
            public synchronized Project.Checked check(String text) {
                if (broken == null && types != null && project.hasErrors(types.get())) broken = true;
                if (Boolean.TRUE.equals(broken)) return null;
                if (checked.containsKey(text)) return checked.get(text);
                Project.Checked c = project.check(file, text);
                checked.put(text, c);
                if (broken == null && (c == null || c.errors()) && ++failed == CHECKS_BEFORE_ORIGINAL) {
                    Project.Checked original = project.check(file, s.text);
                    broken = original == null || original.errors();
                }
                return c;
            }
        };
    }

    private Supplier<TypeInfo> typesFor(Source s) {
        if (!project.typed()) return null;
        Path file = project.root.resolve(s.path);
        return new Supplier<>() {
            private TypeInfo value;
            private boolean done;

            @Override
            public synchronized TypeInfo get() {
                if (!done) {
                    value = project.attribute(file, s.text);
                    done = true;
                }
                return value;
            }
        };
    }

    private Finding internal(Source s, String rule, String message) {
        return FileContext.finding(s, rule, registry.rules.get(rule).category(), Severity.ERROR, 0, 0, message, null);
    }

    private List<Finding> suppress(Source src, Config.Settings settings, List<Active> rules, List<Finding> findings) {
        Suppressions sup = Suppressions.of(src, registry);
        List<Finding> out = new ArrayList<>();
        for (Finding f : findings) {
            if (f.rule().equals(Registry.PARSE_ERROR) || f.category().equals("internal")) {
                out.add(f);
                continue;
            }
            if (!sup.suppressed(f, registry.rules.get(f.rule()))) out.add(f);
        }
        Set<String> ran = new TreeSet<>();
        for (Active a : rules)
            if (!Builtins.PROJECT.contains(a.rule().id())) ran.add(a.rule().id());
        List<Suppressions.Problem> problems = new ArrayList<>(sup.problems);
        Lint unusedRule = registry.rules.get(Suppressions.UNUSED);
        if (settings.level(unusedRule, true) != Severity.OFF) {
            problems.addAll(sup.unused(target -> {
                String[] p = target.split("/");
                if (p.length < 3) return true;
                return ran.contains(p[2]);
            }));
        }
        for (Suppressions.Problem p : problems) {
            Lint r = registry.rules.get(p.rule());
            Severity lv = settings.level(r, true);
            if (lv == Severity.OFF) continue;
            out.add(FileContext.finding(src, p.rule(), r.category(), lv, p.start(), p.end(), p.message(), null));
        }
        return out;
    }
}
