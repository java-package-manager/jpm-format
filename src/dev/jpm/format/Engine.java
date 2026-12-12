package dev.jpm.format;

import dev.jpm.format.api.Context;
import dev.jpm.format.api.Finding;
import dev.jpm.format.api.Fix;
import dev.jpm.format.api.Formatter;
import dev.jpm.format.api.Lint;
import dev.jpm.format.api.Severity;
import dev.jpm.format.api.TypeInfo;
import dev.jpm.format.rules.JavaFormat;
import dev.jpm.format.rules.TrailingComma;
import dev.jpm.format.rules.UnnecessaryModifier;
import dev.jpm.format.rules.UnusedImport;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;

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
    public record Result(String path, String original, String output, List<Finding> findings, boolean syntaxError,
                         boolean partial) {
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

    /**
     * {@code --all}: in {@link Mode#CHECK}, every lint rule runs, those that are off at a warning (or their own
     * severity); in {@link Mode#FORMAT}, the fixes of every rule that is on are applied, as if all were in
     * {@code linter.quickFix}. Formatters keep their levels.
     */
    volatile boolean all;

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

    /**
     * The level {@code r} runs at for a file in {@code mode}, with {@link #all}.
     */
    private Severity level(Config.Settings s, Lint r, Mode mode) {
        Severity lv = s.level(r, registry.builtin(r));
        if (lv != Severity.OFF || !all || mode != Mode.CHECK || r instanceof Formatter) return lv;
        return r.severity() == Severity.OFF ? Severity.WARN : r.severity();
    }

    private List<Active> active(Config.Settings s, Mode mode) {
        List<Active> out = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        for (Lint r : registry.rules.all()) {
            if (Registry.internal(r)) continue;
            Severity lv = level(s, r, mode);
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
        Pending p = prepare(rel, text, mode);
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
        Result cur = r;
        for (int round = 0; round < QUICK_FIX_ROUNDS; round++) {
            List<Fix.Edit> edits = new ArrayList<>();
            for (Finding f : cur.findings()) {
                if (f.fix() == null || !(all || settings.quickFix(f.rule()))) continue;
                List<Fix.Edit> all = new ArrayList<>(edits);
                all.addAll(f.fix().edits());
                if (disjoint(all)) edits.addAll(f.fix().edits());
            }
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
     * Runs several files, attributing them in as few javac tasks as {@link Project#batchKey} allows: the first rule
     * that asks for types attributes every file of the batch that has the same key. javac is not thread-safe, so
     * the files of one call run one after another on the calling thread.
     */
    public List<Result> runAll(List<Map.Entry<String, String>> files, Mode mode) {
        List<Pending> pending = new ArrayList<>();
        for (Map.Entry<String, String> f : files) pending.add(prepare(f.getKey(), f.getValue(), mode));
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
        for (Pending p : pending) {
            if (p.done() != null) {
                out.add(p.done());
                continue;
            }
            Supplier<TypeInfo> single = typesFor(p.cur());
            Path abs = project.root.resolve(p.cur().path).toAbsolutePath().normalize();
            String key = project.typed() ? project.batchKey(abs) : null;
            Map<Path, String> batch = key == null ? null : byKey.get(key);
            Supplier<TypeInfo> types = single == null ? null : () -> {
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
            boolean clean) {
        static Pending done(Result r) {
            return new Pending(r.path(), r.original(), null, r, null, null, null, null, null, null, false);
        }
    }

    private Pending prepare(String rel, String text, Mode mode) {
        List<SpotlessSteps.Step> steps = config.steps(rel);
        if (!steps.isEmpty()) return Pending.done(steps(rel, text, steps, mode));
        Source src = new Source(rel, text);
        Config.Settings settings = config.settings(rel);
        List<Finding> findings = new ArrayList<>();
        if (!src.errors().isEmpty()) {
            for (Source.SyntaxError e : src.errors()) {
                findings.add(FileContext.finding(
                        src, Registry.PARSE_ERROR, "syntax", Severity.ERROR, e.start(), e.end(), e.message(), null));
            }
            return Pending.done(new Result(rel, text, text, findings, true));
        }
        List<Active> rules = active(settings, mode);
        Source cur = src;
        List<Finding> piped = new ArrayList<>();
        Pipeline formatted = pipeline(src, settings, rules, mode == Mode.FORMAT ? findings : piped);
        if (mode == Mode.FORMAT) cur = formatted.out();
        boolean clean = formatted.out().text.equals(src.text);
        if (clean) findings.addAll(piped);
        return new Pending(rel, text, mode, null, src, cur, settings, rules, findings, formatted, clean);
    }

    /**
     * A file that is not Java, formatted by its steps. A JSON file is linted for {@link TrailingComma} too: in
     * {@link Mode#FORMAT} its trailing commas are removed before the steps run if the rule is in
     * {@code linter.quickFix}, and the ones left are reported on the output; {@link Mode#CHECK} reports them on the
     * file as it is.
     */
    private Result steps(String rel, String text, List<SpotlessSteps.Step> steps, Mode mode) {
        Lint rule = registry.rules.get(TrailingComma.ID);
        if (rule == null || !TrailingComma.applies(rel))
            return SpotlessSteps.run(config.root, steps, rel, text, mode, warn);
        Config.Settings settings = config.settings(rel);
        Severity level = level(settings, rule, mode);
        if (level == Severity.OFF) return SpotlessSteps.run(config.root, steps, rel, text, mode, warn);
        String in = mode == Mode.FORMAT && (all || settings.quickFix(TrailingComma.ID)) ? TrailingComma.remove(text) : text;
        Result formatted = SpotlessSteps.run(config.root, steps, rel, in, mode, warn);
        String linted = mode == Mode.FORMAT ? formatted.output() : text;
        List<Finding> findings = new ArrayList<>(formatted.findings());
        for (TrailingComma.Problem p : TrailingComma.lint(rel, linted, level)) {
            int[] start = SpotlessSteps.position(linted, p.offset());
            findings.add(new Finding(TrailingComma.ID, rule.category(), p.severity(), rel, p.offset(), p.offset() + 1,
                    start[0], start[1], start[0], start[1] + 1, p.message(), p.fix()));
        }
        findings.sort(Comparator.comparingInt(Finding::start).thenComparing(Finding::rule));
        return new Result(rel, text, mode == Mode.FORMAT ? formatted.output() : text, findings, formatted.syntaxError(), formatted.partial());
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
        FileContext.Javac javac = javac(cur);
        for (Active a : rules) {
            if (a.rule() instanceof Formatter && (mode == Mode.FORMAT || clean)) continue;
            List<Finding> sink = new ArrayList<>();
            FileContext ctx = new FileContext(cur, a.rule(), a.level(), settings, types, sink, null, javac);
            try {
                if (a.rule() instanceof Formatter f && defaultCheck(f)) {
                    Source at = cur;
                    wrap(f, () -> apply(f, at, settings, findings)).check(ctx);
                } else {
                    a.rule().check(ctx);
                    if (a.rule() instanceof Formatter f) {
                        if (protectedRegions == null) protectedRegions = Regions.find(cur);
                        List<int[]> pr = protectedRegions;
                        sink.removeIf(fd -> pr.stream().anyMatch(r -> fd.start() < r[1] && fd.end() > r[0]));
                        if (debug) apply(f, cur, settings, findings);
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
        Source cur = src;
        Source layoutInput = null;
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
                        f.id() + " produced code that does not parse ("
                                + next.errors().getFirst().message() + "); its changes were dropped"));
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
        FileContext ctx =
                new FileContext(src, rule, settings.level(rule, registry.builtin(rule)), settings, null, differences);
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
            for (Finding f : here) if (f.fix() != null) together.addAll(f.fix().edits());
            if (!together.isEmpty()
                    && disjoint(together)
                    && Fix.apply(src.text, together).equals(want)) {
                exact.addAll(here.stream().filter(f -> f.fix() != null).toList());
            } else {
                for (Finding f : here)
                    if (f.fix() != null && f.fix().apply(src.text).equals(want)) exact.add(f);
            }
            if (!exact.isEmpty()) {
                for (Finding f : exact) if (!out.contains(f)) out.add(f);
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
                    d.fix()));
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
     */
    private String apply(Formatter f, Source cur, Config.Settings settings, List<Finding> findings) {
        return apply(f, cur, null, settings, findings);
    }

    /**
     * {@code layoutInput}: what the layout engine received, once it has run in this pipeline (else null). Formatters
     * run in parallel, so {@code findings} is shared and locked.
     */
    @SuppressWarnings({"SynchronizationOnLocalVariableOrMethodParameter", "ThrowablePrintStackTrace"})
    private String apply(
            Formatter f, Source cur, Source layoutInput, Config.Settings settings, List<Finding> findings) {
        FileContext ctx =
                new FileContext(cur, f, Severity.ERROR, settings, typesFor(cur), new ArrayList<>(), layoutInput);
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
                FileContext c2 = new FileContext(
                        once, f, Severity.ERROR, settings, typesFor(once), new ArrayList<>(), layoutInput);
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
                                f.id() + " is not idempotent: formatting its output again changes it"));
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
     * {@link FileContext.Javac} for a file, shared by the rules that run on it; null without types. No warnings are
     * given for a lint category that a rule of the run is named after or reads as an alias, since its suppressions are
     * that rule's too. The last {@value #CHECKS_KEPT} versions checked are kept.
     */
    FileContext.Javac javac(Source s) {
        if (!project.typed()) return null;
        Path file = project.root.resolve(s.path);
        Map<String, Project.Checked> checked = new LinkedHashMap<>(CHECKS_KEPT * 2, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Project.Checked> eldest) {
                return size() > CHECKS_KEPT;
            }
        };
        return new FileContext.Javac() {
            @Override
            public List<Long> warnings(String text, String lint) {
                for (Lint r : registry.rules.all()) if (r.id().equals(lint) || r.aliases().contains(lint)) return null;
                return project.warnings(file, text, lint);
            }

            @Override
            public synchronized Project.Checked check(String text) {
                if (checked.containsKey(text)) return checked.get(text);
                Project.Checked c = project.check(file, text);
                checked.put(text, c);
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
        for (Active a : rules) ran.add(a.rule().id());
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
