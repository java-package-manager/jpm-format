package dev.jpm.format;

import dev.jpm.format.api.Finding;
import dev.jpm.format.api.Fix;
import dev.jpm.format.api.LineDiff;
import dev.jpm.format.api.Severity;
import dev.jpm.format.files.JsonFormat;
import dev.jpm.format.files.PropertiesFormat;
import dev.jpm.format.files.XmlFormat;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Spotless's steps for files other than Java, from {@code "files"} in the config: each entry names the files it
 * applies to ({@code include}, globs relative to the project) and the steps that format them, in order. jpm provides
 * Spotless's jars ({@code dependencies/resolve}) and those of the formatters the steps download, as for
 * {@code java.style: "eclipse"}.
 *
 * <p>Five steps are jpm-format's own and need nothing downloaded: {@code properties}, {@code json}, {@code xml},
 * {@code yaml} and {@code toml}
 * ({@code dev.jpm.format.files}). {@code oxfmt}, {@code shell}, {@code dockerfile}, {@code buf},
 * {@code biome}, {@code ruff}, {@code gofumpt}, {@code clangFormat} and {@code sqruff} run native binaries jpm-format
 * downloads itself ({@link NativeTools}). They are on by default for the files they are named after ({@link #defaultStep}) when no
 * entry includes the file; an entry with {@code "steps": []} turns them off for the files it includes.
 *
 * <pre>
 * "files": [
 *   { "include": ["**&#47;*.kt", "**&#47;*.kts"], "steps": ["ktfmt", "trimTrailingWhitespace", "endWithNewline"] },
 *   { "include": ["**&#47;*.json"], "steps": [{ "step": "jsonSimple", "indent": 2 }] }
 * ]
 * </pre>
 */
final class SpotlessSteps {
    /**
     * The rule findings of these files are reported under.
     */
    static final String RULE = "SpotlessSteps";

    /**
     * A step: its name, the version of the formatter it runs (null for Spotless's default) and its options.
     */
    record Step(String name, String version, Map<String, Object> options) {
    }

    /**
     * Files and the steps that format them.
     */
    record Entry(List<String> include, List<PathMatcher> matchers, List<Step> steps) {
    }

    /**
     * The steps jpm-format knows, with the options each takes besides {@code step} and {@code version}.
     */
    static final Map<String, Set<String>> STEPS = Map.ofEntries(
            Map.entry("kotlin", Set.of("indent", "lineWidth")),
            Map.entry("groovy", Set.of("indent", "lineWidth", "useTabs")),
            Map.entry("prettier", Set.of()),
            Map.entry("eslint", Set.of()),
            Map.entry("ktfmt", Set.of()),
            Map.entry("ktlint", Set.of()),
            Map.entry("scalafmt", Set.of("config")),
            Map.entry("jacksonJson", Set.of()),
            Map.entry("jsonSimple", Set.of("indent")),
            Map.entry("jacksonYaml", Set.of()),
            Map.entry("dbeaverSql", Set.of("config")),
            Map.entry("oxfmt", Set.of("config", "options")),
            Map.entry("buf", Set.of()),
            Map.entry("gherkinUtils", Set.of("indent")),
            Map.entry("greclipse", Set.of("config")),
            Map.entry(
                    "sortPom",
                    Set.of(
                            "encoding",
                            "lineSeparator",
                            "expandEmptyElements",
                            "spaceBeforeCloseEmptyElement",
                            "keepBlankLines",
                            "endWithNewline",
                            "nrOfIndentSpace",
                            "indentBlankLines",
                            "indentSchemaLocation",
                            "indentAttribute",
                            "predefinedSortOrder",
                            "sortOrderFile",
                            "sortDependencies",
                            "sortDependencyManagement",
                            "sortDependencyExclusions",
                            "sortPlugins",
                            "sortProperties",
                            "sortModules",
                            "sortExecutions"
                    )
            ),
            Map.entry("trimTrailingWhitespace", Set.of()),
            Map.entry("endWithNewline", Set.of()),
            Map.entry("removeSemicolons", Set.of()),
            Map.entry("indent", Set.of("type", "width")),
            Map.entry("properties", Set.of("maxBlankLines", "lineWidth", "indent", "wrap", "encoding")),
            Map.entry("json", Set.of("indent", "maxBlankLines", "lineWidth", "style")),
            Map.entry("xml", Set.of("indent", "maxBlankLines")),
            Map.entry("toml", Set.of("indent", "lineWidth", "useTabs")),
            Map.entry("yaml", Set.of("indent", "lineWidth", "useTabs")),
            Map.entry("shell", Set.of("indent", "useTabs", "binaryNextLine", "caseIndent", "spaceRedirects")),
            Map.entry("dockerfile", Set.of("indent", "useTabs", "spaceRedirects")),
            Map.entry("biome", Set.of("config", "options")),
            Map.entry("ruff", Set.of("config")),
            Map.entry("gofumpt", Set.of()),
            Map.entry("clangFormat", Set.of("config", "style")),
            Map.entry("sqruff", Set.of("config", "dialect", "lineWidth", "indent"))
    );

    /**
     * The options of jpm-format's own formats in their config sections ({@code "json": {"indentWidth": 2}}), with
     * the names of the {@code formatter} settings.
     */
    static final Map<String, Set<String>> FORMAT_OPTIONS = Map.of(
            "kotlin",
            Set.of("indentWidth", "lineWidth"),
            "groovy",
            Set.of("indentWidth", "lineWidth", "useTabs"),
            "properties",
            Set.of("maxBlankLines", "lineWidth", "indentWidth", "wrap", "encoding"),
            "json",
            Set.of("indentWidth", "maxBlankLines", "lineWidth", "style"),
            "xml",
            Set.of("indentWidth", "maxBlankLines"),
            "toml",
            Set.of("indentWidth", "lineWidth", "useTabs"),
            "yaml",
            Set.of("indentWidth", "lineWidth", "useTabs"),
            "shell",
            Set.of("indentWidth", "useTabs", "binaryNextLine", "caseIndent", "spaceRedirects"),
            "dockerfile",
            Set.of("indentWidth", "useTabs", "spaceRedirects")
    );

    /**
     * The built-in steps files get by their extension when no {@code "files"} entry includes them.
     */
    static final Map<String, String> DEFAULTS = Map.ofEntries(
            Map.entry("properties", "properties"),
            Map.entry("json", "json"),
            Map.entry("jsonc", "json"),
            Map.entry("xml", "xml"),
            Map.entry("xsd", "xml"),
            Map.entry("xsl", "xml"),
            Map.entry("xslt", "xml"),
            Map.entry("wsdl", "xml"),
            Map.entry("fxml", "xml"),
            Map.entry("toml", "toml"),
            Map.entry("yml", "yaml"),
            Map.entry("yaml", "yaml"),
            Map.entry("md", "oxfmt"),
            Map.entry("markdown", "oxfmt"),
            Map.entry("sh", "shell"),
            Map.entry("bash", "shell"),
            Map.entry("feature", "gherkinUtils"),
            Map.entry("kt", "kotlin"),
            Map.entry("kts", "kotlin"),
            Map.entry("groovy", "groovy"),
            Map.entry("dockerfile", "dockerfile")
    );

    private static final Set<String> NOT_DOCKERFILES = Set.of(
            "dockerignore",
            "bak",
            "orig",
            "in",
            "erb",
            "ftl",
            "hbs",
            "j2",
            "jinja",
            "jinja2",
            "mustache",
            "template",
            "tmpl",
            "tpl",
            "txt"
    );

    /**
     * The built-in step a file gets when no {@code "files"} entry includes it: by its extension ({@link #DEFAULTS}), or
     * by its name for {@code Dockerfile}, {@code Containerfile} and those with a suffix ({@code Dockerfile.jvm}), but not
     * templates of them, which are no Dockerfiles yet. Null for none.
     */
    static String defaultStep(String rel) {
        String name = rel.substring(rel.lastIndexOf('/') + 1);
        int dot = name.lastIndexOf('.');
        String extension = dot < 0 ? "" : name.substring(dot + 1);
        String step = extension.equals("Dockerfile") ? "dockerfile" : DEFAULTS.get(extension);
        if (step != null || NOT_DOCKERFILES.contains(extension)) return step;
        int first = name.indexOf('.');
        String base = first < 0 ? name : name.substring(0, first);
        return base.equals("Dockerfile") || base.equals("Containerfile") ? "dockerfile" : null;
    }

    static final Set<String> NO_VERSION = Set.of(
            "kotlin",
            "groovy",
            "prettier",
            "eslint",
            "jsonSimple",
            "jacksonJson",
            "jacksonYaml",
            "dbeaverSql",
            "trimTrailingWhitespace",
            "endWithNewline",
            "removeSemicolons",
            "indent",
            "properties",
            "json",
            "xml",
            "toml",
            "yaml",
            "oxfmt",
            "shell",
            "buf",
            "dockerfile",
            "biome",
            "ruff",
            "gofumpt",
            "clangFormat",
            "sqruff"
    );

    /**
     * Formats text with one step; the plugin's steps run Spotless, tests replace them.
     */
    interface Fn {
        String format(String text, File file) throws Exception;
    }

    /**
     * A step that formats many files at once faster than one by one: {@link #prepare} takes files it will be asked to
     * format next.
     */
    interface Batch extends Fn {
        void prepare(Map<File, String> files);
    }

    /**
     * A step made when a file needs it, which is skipped as a native tool is when its jars cannot be had, and tried again
     * later ({@link NativeTools#RETRY_NANOS}). Spotless gets a formatter's jars with the first file, so the first failure
     * to download counts too.
     */
    static final class OnDemand implements Fn {
        private final Supplier<Fn> maker;
        private Fn made;
        private String failure;
        private long failedAt;

        OnDemand(Supplier<Fn> maker) {
            this.maker = maker;
        }

        @Override
        public String format(String text, File file) throws Exception {
            try {
                return made().format(text, file);
            } catch (Exception e) {
                String reason = unavailable(e);
                if (reason == null) throw e;
                synchronized (this) {
                    made = null;
                    failure = reason;
                    failedAt = System.nanoTime();
                }
                throw new NativeTools.Unavailable(reason);
            }
        }

        private synchronized Fn made() {
            if (failure != null && System.nanoTime() - failedAt < NativeTools.RETRY_NANOS)
                throw new NativeTools.Unavailable(failure);
            failure = null;
            if (made == null) made = maker.get();
            return made;
        }

        private static String unavailable(Throwable e) {
            for (Throwable t = e; t != null; t = t.getCause()) {
                if (t instanceof FormatException || t instanceof IOException || t instanceof NativeTools.Unavailable)
                    return t.getMessage() == null ? t.toString() : t.getMessage();
                if (t.getCause() == t) break;
            }
            return null;
        }
    }

    /**
     * A step that also reports what it cannot fix. {@code check} is true when the messages belong to the text given and
     * not to the one it made. Its results depend on files jpm-format does not know, so they are never cached.
     */
    interface Linting extends Fn {
        Linted lint(String text, File file, boolean check) throws Exception;
    }

    /**
     * The text a {@link Linting} step made and what it reports.
     */
    record Linted(String text, List<Message> messages) {
    }

    /**
     * Something a {@link Linting} step reports at a 1-based line and column.
     */
    record Message(int line, int column, Severity severity, String text) {
    }

    /**
     * The steps that run oxfmt, the only {@link Batch}.
     */
    private static final Set<String> BATCHED = Set.of("oxfmt", "yaml", "toml");

    /**
     * What the files whose first step formats many at once share ({@link Batch}), or null for other files.
     */
    static Step batch(List<Step> steps) {
        return steps.isEmpty() || !BATCHED.contains(steps.getFirst().name()) ? null : steps.getFirst();
    }

    /**
     * Has the first step of these files format those that share it in one run, before {@link #run} is called for each.
     */
    static void prepare(Path root, Config config, List<Map.Entry<String, String>> files) {
        Map<Step, Map<File, String>> groups = new LinkedHashMap<>();
        for (Map.Entry<String, String> f : files) {
            Step step = f.getKey().endsWith(".java") ? null : batch(config.steps(f.getKey()));
            if (step != null)
                groups.computeIfAbsent(step, s -> new LinkedHashMap<>())
                        .put(root.resolve(f.getKey()).toAbsolutePath().toFile(), f.getValue().replace("\r\n", "\n"));
        }
        groups.forEach((step, group) -> {
            if (group.size() > 1 && made(root, step) instanceof Batch b) b.prepare(group);
        });
    }

    private static Fn made(Path root, Step s) {
        return MADE.computeIfAbsent(root + "\n" + s, k -> factory.apply(root, s));
    }

    /**
     * A file a step cannot parse, at a 1-based line and column; the file is left as it is and reported as a syntax
     * error.
     */
    static final class SyntaxError extends RuntimeException {
        final int line;
        final int column;

        SyntaxError(String message, int line, int column) {
            super(message);
            this.line = line;
            this.column = column;
        }
    }

    /**
     * How a step is made; tests replace it.
     */
    static volatile BiFunction<Path, Step, Fn> factory = SpotlessSteps::create;

    private static final Map<String, Fn> MADE = new ConcurrentHashMap<>();
    private static final Set<String> WARNED = ConcurrentHashMap.newKeySet();

    private SpotlessSteps() {
    }

    /**
     * Forgets the steps made, for tests.
     */
    static void reset() {
        MADE.clear();
        WARNED.clear();
    }

    /**
     * The {@code "files"} entries of a config.
     */
    static List<Entry> parse(Object files) {
        if (files == null) return List.of();
        if (!(files instanceof List<?> list))
            throw new FormatException("\"files\" must be an array of {\"include\": [...], \"steps\": [...]}");
        List<Entry> out = new ArrayList<>();
        for (Object o : list) {
            if (!(o instanceof Map<?, ?> m))
                throw new FormatException("\"files\" entries must be objects with \"include\" and \"steps\"");
            for (Object k : m.keySet()) {
                if (!k.equals("include") && !k.equals("steps"))
                    throw new FormatException("files: unknown key \"" + k + "\" (\"include\", \"steps\")");
            }
            List<String> include = new ArrayList<>();
            List<PathMatcher> matchers = new ArrayList<>();
            if (!(m.get("include") instanceof List<?> inc) || inc.isEmpty())
                throw new FormatException("files: \"include\" must be a non-empty array of globs");
            for (Object g : inc) {
                if (!(g instanceof String glob)) throw new FormatException("files.include must be globs");
                include.add(glob);
                matchers.addAll(Config.matchers(glob));
                if (glob.startsWith("**/")) matchers.addAll(Config.matchers(glob.substring(3)));
            }
            if (!(m.get("steps") instanceof List<?> st))
                throw new FormatException("files: \"steps\" must be an array ([] for none)");
            List<Step> steps = new ArrayList<>();
            for (Object s : st) steps.add(step(s));
            out.add(new Entry(List.copyOf(include), List.copyOf(matchers), List.copyOf(steps)));
        }
        return List.copyOf(out);
    }

    private static Step step(Object s) {
        String name, version = null;
        Map<String, Object> options = new LinkedHashMap<>();
        if (s instanceof String text) {
            int at = text.indexOf('@');
            name = at < 0 ? text : text.substring(0, at);
            if (at >= 0) version = text.substring(at + 1);
        } else if (s instanceof Map<?, ?> m && m.get("step") instanceof String n) {
            name = n;
            for (Map.Entry<?, ?> e : m.entrySet()) {
                String k = String.valueOf(e.getKey());
                if (k.equals("step")) continue;
                if (k.equals("version")) {
                    if (!(e.getValue() instanceof String v))
                        throw new FormatException("files.steps: \"version\" of " + n + " must be a string");
                    version = v;
                } else {
                    options.put(k, e.getValue());
                }
            }
        } else {
            throw new FormatException(
                    "files.steps entries are a step's name (\"ktfmt\", \"ktfmt@0.53\") or {\"step\": \"...\", ...}"
            );
        }
        Set<String> allowed = STEPS.get(name);
        if (allowed == null) {
            throw new FormatException("files.steps: no step named \"" + name
                    + "\"; the steps are " + String.join(", ", new TreeSet<>(STEPS.keySet())));
        }
        if (version != null && (version.isBlank() || NO_VERSION.contains(name))) {
            throw new FormatException("files.steps: " + name
                    + (NO_VERSION.contains(name) ? " takes no version" : " needs a version after @"));
        }
        for (String k : options.keySet()) {
            if (!allowed.contains(k)) {
                throw new FormatException("files.steps: " + name + " has no option \"" + k
                        + "\"" + (allowed.isEmpty() ? "" : " (" + String.join(", ", new TreeSet<>(allowed)) + ")"));
            }
        }
        return new Step(name, version, Map.copyOf(options));
    }

    /**
     * The steps for a file, from every entry that includes it, in order; empty for Java files, which the engine formats.
     */
    static List<Step> stepsFor(List<Entry> entries, String rel) {
        return stepsFor(entries, rel, format -> Map.of());
    }

    /**
     * The same, with the options of jpm-format's own formats from their config sections under a step's own.
     */
    static List<Step> stepsFor(List<Entry> entries, String rel, Function<String, Map<String, Object>> formats) {
        if (rel.endsWith(".java")) return List.of();
        Path p = Path.of(rel);
        List<Step> out = new ArrayList<>();
        boolean included = false;
        for (Entry e : entries) {
            for (PathMatcher m : e.matchers()) {
                if (m.matches(p)) {
                    for (Step s : e.steps()) out.add(withFormat(s, formats));
                    included = true;
                    break;
                }
            }
        }
        if (included) return out;
        String step = defaultStep(rel);
        return step == null ? List.of() : List.of(withFormat(new Step(step, null, Map.of()), formats));
    }

    private static Step withFormat(Step s, Function<String, Map<String, Object>> formats) {
        if (!FORMAT_OPTIONS.containsKey(s.name())) return s;
        Map<String, Object> options = new LinkedHashMap<>(formats.apply(s.name()));
        options.putAll(s.options());
        return new Step(s.name(), s.version(), Map.copyOf(options));
    }

    /**
     * Formats a file with its steps; in check mode, each block of lines the steps would change is a finding, with
     * the formatted lines as its fix. A step whose native tool cannot be had ({@link NativeTools.Unavailable}) is skipped with one
     * warning per tool and run, and the result is {@code partial}, so it is not cached; a file a step cannot parse is
     * left as it is, with a syntax error.
     */
    static Engine.Result run(
            Path root,
            List<Step> steps,
            String rel,
            String text,
            Engine.Mode mode,
            Consumer<String> warn
    ) {
        boolean crlf = text.contains("\r\n");
        String cur = crlf ? text.replace("\r\n", "\n") : text;
        File file = root.resolve(rel).toAbsolutePath().toFile();
        boolean partial = false;
        String unix = cur;
        List<String> ran = new ArrayList<>();
        Map<Message, String> messages = new LinkedHashMap<>();
        for (Step s : steps) {
            Fn fn = made(root, s);
            try {
                if (fn instanceof Linting linting) {
                    partial = true;
                    boolean check = mode == Engine.Mode.CHECK;
                    Linted linted = linting.lint(cur, file, check);
                    String at = check ? cur : linted.text();
                    for (Message m : linted.messages()) {
                        String message = s.name() + ": " + m.text();
                        messages.put(new Message(m.line(), m.column(), m.severity(), message), at);
                    }
                    cur = linted.text();
                } else {
                    String next = fn.format(cur, file);
                    if (next != null) cur = next;
                }
                ran.add(s.name());
            } catch (NativeTools.Unavailable e) {
                partial = true;
                if (WARNED.add(s.name() + "\n" + e.getMessage()))
                    warn.accept(
                            s.name() + " is not available, so files it formats are left as they are: " + e.getMessage()
                    );
            } catch (SyntaxError e) {
                return syntaxError(s, rel, text, cur, e);
            } catch (FormatException e) {
                throw e;
            } catch (Exception e) {
                Throwable cause = e;
                while (cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
                String message = cause.getMessage() == null ? cause.toString() : cause.getMessage();
                Matcher parse = KTFMT_ERROR.matcher(message);
                if (parse.find()) {
                    int line = Integer.parseInt(parse.group(1)), column = Integer.parseInt(parse.group(2));
                    return syntaxError(s, rel, text, cur, new SyntaxError(parse.group(3), line, column));
                }
                return new Engine.Result(rel, text, text, failed(s.name(), rel, cur, message), false, true);
            }
        }
        String out = crlf ? cur.replace("\n", "\r\n") : cur;
        List<Finding> findings = new ArrayList<>();
        if (mode == Engine.Mode.CHECK) {
            String message = "Not formatted by " + String.join(", ", ran);
            for (LineDiff.Hunk h : LineDiff.hunks(text, out)) {
                int to = lineEnd(text, h.start(), h.end());
                int[] start = position(text, h.start());
                int[] end = position(text, to);
                findings.add(new Finding(
                        RULE,
                        "style",
                        Severity.ERROR,
                        rel,
                        h.start(),
                        to,
                        start[0],
                        start[1],
                        end[0],
                        end[1],
                        message,
                        Fix.replace("Format", h.start(), h.end(), h.replacement())
                ));
            }
        }
        String shown = mode == Engine.Mode.CHECK ? unix : cur;
        messages.forEach((m, in) -> findings.add(finding(rel, m, in, shown, crlf)));
        return new Engine.Result(rel, text, mode == Engine.Mode.FORMAT ? out : text, findings, false, partial);
    }

    /**
     * The finding of a message about the text {@code in}, at the same place of {@code shown}, the text of the file as the
     * run leaves it.
     */
    private static Finding finding(String rel, Message m, String in, String shown, boolean crlf) {
        int start = moved(in, shown, offset(in, m.line(), m.column()));
        int[] at = position(shown, start);
        int real = crlf ? start + at[0] - 1 : start;
        return new Finding(RULE, "style", m.severity(), rel, real, real, at[0], at[1], at[0], at[1], m.text(), null);
    }

    /**
     * Where the character at {@code offset} of {@code from} is in {@code to}: if its line changed, the start of the line
     * at the same place among those that replaced it.
     */
    static int moved(String from, String to, int offset) {
        int shift = 0;
        for (LineDiff.Hunk h : LineDiff.hunks(from, to)) {
            if (h.start() > offset || h.start() == offset && h.end() == offset) break;
            if (offset < h.end()) {
                int line = position(from.substring(h.start(), h.end()), offset - h.start())[0];
                int lines = (int) h.replacement().lines().count();
                return h.start() + shift + offset(h.replacement(), Math.min(line, Math.max(1, lines)), 1);
            }
            shift += h.replacement().length() - (h.end() - h.start());
        }
        return Math.min(to.length(), offset + shift);
    }

    private static final Pattern KTFMT_ERROR = Pattern.compile("^(\\d+):(\\d+): error: (.+)");

    private static Engine.Result syntaxError(Step s, String rel, String text, String cur, SyntaxError e) {
        int start = offset(cur, e.line, e.column);
        int[] at = position(cur, start);
        Finding f = new Finding(
                Registry.PARSE_ERROR,
                "syntax",
                Severity.ERROR,
                rel,
                start,
                start,
                at[0],
                at[1],
                at[0],
                at[1],
                s.name() + ": " + e.getMessage(),
                null
        );
        return new Engine.Result(rel, text, text, List.of(f), true);
    }

    private static final Pattern AT_LINE = Pattern.compile("L(\\d+)(?::(\\d+))?: (.+)");

    /**
     * The findings of a step that failed on a file: one per {@code L<line>[:<column>]: } line of its message, which is
     * how ktlint reports what it cannot fix, else one for the whole message at the file's start.
     */
    static List<Finding> failed(String step, String rel, String text, String message) {
        List<Finding> out = new ArrayList<>();
        for (String line : message.split("\\R")) {
            Matcher m = AT_LINE.matcher(line.strip());
            if (!m.matches()) continue;
            int start =
                    offset(text, Integer.parseInt(m.group(1)), m.group(2) == null ? 1 : Integer.parseInt(m.group(2)));
            int[] at = position(text, start);
            out.add(new Finding(
                    RULE,
                    "style",
                    Severity.ERROR,
                    rel,
                    start,
                    start,
                    at[0],
                    at[1],
                    at[0],
                    at[1],
                    step + ": " + m.group(3),
                    null
            ));
        }
        if (out.isEmpty()) {
            out.add(new Finding(
                    RULE,
                    "style",
                    Severity.ERROR,
                    rel,
                    0,
                    0,
                    1,
                    1,
                    1,
                    1,
                    "the " + step + " step failed: " + message.strip(),
                    null
            ));
        }
        return out;
    }

    private static int offset(String text, int line, int column) {
        int i = 0;
        for (int l = 1; l < line && i < text.length(); i++)
            if (text.charAt(i) == '\n') l++;
        return Math.min(text.length(), i + Math.max(0, column - 1));
    }

    /**
     * The end of {@code [start, end)}, whole lines of {@code text}, before its last line break, so that editors
     * underline only the lines formatting changes and not the start of the next one.
     */
    static int lineEnd(String text, int start, int end) {
        if (end > start && text.charAt(end - 1) == '\n') end--;
        if (end > start && text.charAt(end - 1) == '\r') end--;
        return end;
    }

    static int[] position(String text, int offset) {
        int line = 1, col = 1;
        for (int i = 0; i < offset; i++) {
            if (text.charAt(i) == '\n') {
                line++;
                col = 1;
            } else {
                col++;
            }
        }
        return new int[]{line, col};
    }

    /**
     * The oxfmt options of the {@code yaml} and {@code toml} steps, which run oxfmt: {@code indent} is its
     * {@code tabWidth}, {@code lineWidth} its {@code printWidth}; what they do not set is oxfmt's default.
     */
    static Map<String, Object> oxfmtOptions(Step s) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (s.options().containsKey("indent")) out.put("tabWidth", number(s, "indent", 2));
        if (s.options().containsKey("lineWidth")) out.put("printWidth", width(s));
        if (s.options().containsKey("useTabs")) out.put("useTabs", Boolean.TRUE.equals(flag(s, "useTabs")));
        return out;
    }

    /**
     * The shfmt flags of the {@code shell} step: {@code indent} spaces (2 by default) or tabs, and shfmt's own options.
     */
    static List<String> shfmtFlags(Step s) {
        List<String> out = new ArrayList<>();
        out.add("--indent=" + (Boolean.TRUE.equals(flag(s, "useTabs")) ? 0 : number(s, "indent", 2)));
        if (Boolean.TRUE.equals(flag(s, "binaryNextLine"))) out.add("--binary-next-line");
        if (Boolean.TRUE.equals(flag(s, "caseIndent"))) out.add("--case-indent");
        if (Boolean.TRUE.equals(flag(s, "spaceRedirects"))) out.add("--space-redirects");
        return out;
    }

    /**
     * The dockerfmt flags of the {@code dockerfile} step: {@code indent} spaces (4 by default) or tabs, and no space
     * after redirect operators unless {@code spaceRedirects} asks for it, as in shell scripts.
     */
    static List<String> dockerfmtFlags(Step s) {
        return List.of(
                Boolean.TRUE.equals(flag(s, "useTabs")) ? "--use-tabs" : "--indent=" + number(s, "indent", 4),
                "--space-redirects=" + Boolean.TRUE.equals(flag(s, "spaceRedirects"))
        );
    }

    private static Path config(Path root, Step s, String... instead) {
        File config = configFile(root, s);
        if (config == null) return null;
        for (String option : instead) {
            if (s.options().containsKey(option))
                throw new FormatException(
                        "files.steps: " + s.name() + " takes \"config\" or \"" + option + "\", not both"
                );
        }
        return config.toPath();
    }

    private static String word(Step s, String option, String fallback) {
        Object v = s.options().get(option);
        if (v == null) return fallback;
        if (!(v instanceof String w) || !w.matches("[A-Za-z0-9_-]+"))
            throw new FormatException("files.steps: \"" + option + "\" of " + s.name() + " must be a name");
        return w;
    }

    private static Fn create(Path root, Step s) {
        int blank = number(s, "maxBlankLines", 2);
        switch (s.name()) {
            case "properties" -> {
                int width = Boolean.TRUE.equals(flag(s, "wrap")) ? width(s) : 0;
                int indent = number(s, "indent", 4);
                String encoding = choice(s, "encoding", null, "ISO-8859-1", "UTF-8");
                return (text, file) -> PropertiesFormat.format(text, blank, width, indent, encoding);
            }
            case "json" -> {
                int indent = number(s, "indent", 2);
                int width = width(s);
                String style = choice(s, "style", "keep", "keep", "compact", "pretty");
                return (text, file) -> JsonFormat.format(text, style, indent, blank, width);
            }
            case "xml" -> {
                int indent = number(s, "indent", 4);
                return (text, file) -> XmlFormat.format(text, indent, blank);
            }
            case "yaml", "toml" -> {
                return Oxfmt.fn(
                        root,
                        new Step("oxfmt", null, Map.of("options", oxfmtOptions(s))),
                        () -> NativeTools.binary(Oxfmt.TOOL)
                );
            }
            case "shell" -> {
                return Shfmt.fn(shfmtFlags(s), () -> NativeTools.binary(Shfmt.TOOL));
            }
            case "buf" -> {
                return Buf.fn(() -> NativeTools.binary(Buf.TOOL));
            }
            case "dockerfile" -> {
                return Dockerfmt.fn(dockerfmtFlags(s), () -> NativeTools.binary(Dockerfmt.TOOL));
            }
            case "biome" -> {
                Path config = config(root, s, "options");
                Object options = s.options().get("options");
                if (options != null && !(options instanceof Map<?, ?>))
                    throw new FormatException(
                            "files.steps: \"options\" of biome must be an object, as in a biome.json"
                    );
                return Biome.fn(config, (Map<?, ?>) options, () -> NativeTools.binary(Biome.TOOL));
            }
            case "ruff" -> {
                return Ruff.fn(config(root, s), () -> NativeTools.binary(Ruff.TOOL));
            }
            case "gofumpt" -> {
                return Gofumpt.fn(() -> NativeTools.binary(Gofumpt.TOOL));
            }
            case "clangFormat" -> {
                Path config = config(root, s, "style");
                return ClangFormat.fn(config, word(s, "style", "LLVM"), () -> NativeTools.binary(ClangFormat.TOOL));
            }
            case "sqruff" -> {
                Path config = config(root, s, "dialect", "lineWidth", "indent");
                String settings = Sqruff.settings(word(s, "dialect", "ansi"), width(s), number(s, "indent", 4));
                return Sqruff.fn(config, settings, () -> NativeTools.binary(Sqruff.TOOL));
            }
            case "prettier" -> {
                return NodeTools.prettier(root);
            }
            case "eslint" -> {
                return NodeTools.eslint(root);
            }
            case "oxfmt" -> {
                return Oxfmt.fn(root, s, () -> NativeTools.binary(Oxfmt.TOOL));
            }
            default -> {
            }
        }
        if (s.name().equals("kotlin")) ktfmtOptions(s);
        if (s.name().equals("groovy")) greclipsePreferences(s);
        if (s.name().equals("gherkinUtils")) number(s, "indent", 2);
        return isDefault(s) ? new OnDemand(() -> spotless(root, s)) : spotless(root, s);
    }

    /**
     * True for the steps on a JVM that files get unasked, whose jars may be impossible to have without failing the run.
     */
    private static boolean isDefault(Step s) {
        return s.version() == null && Set.of("kotlin", "groovy", "gherkinUtils").contains(s.name());
    }

    /**
     * The indent and line width the {@code kotlin} step gives ktfmt; null is that of Kotlin's own style, 4 and 100.
     */
    static Integer[] ktfmtOptions(Step s) {
        Integer indent = s.options().containsKey("indent") ? number(s, "indent", 4) : null;
        return new Integer[]{indent, s.options().containsKey("lineWidth") ? width(s) : null};
    }

    /**
     * The preferences the {@code groovy} step gives Groovy-Eclipse, whose own indent is a tab.
     */
    static List<String> greclipsePreferences(Step s) {
        int indent = number(s, "indent", 4);
        String jdt = "org.eclipse.jdt.core.formatter.";
        return List.of(
                jdt + "tabulation.char=" + (Boolean.TRUE.equals(flag(s, "useTabs")) ? "tab" : "space"),
                jdt + "tabulation.size=" + indent,
                jdt + "indentation.size=" + indent,
                jdt + "lineSplit=" + width(s)
        );
    }

    private static Fn spotless(Path root, Step s) {
        if (NativeImage.active()) return SpotlessWorker.fn(root, s);
        ClassLoader loader = Set.of("greclipse", "groovy").contains(s.name())
                ? ExternalFormatter.spotlessExtra(root)
                : ExternalFormatter.spotless(root);
        Object provisioner = ExternalFormatter.provisioner(loader, root);
        Class<?> prov;
        try {
            prov = loader.loadClass("com.diffplug.spotless.Provisioner");
            Object step = switch (s.name()) {
                case "kotlin" -> {
                    Class<?> c = loader.loadClass("com.diffplug.spotless.kotlin.KtfmtStep");
                    Class<?> style = loader.loadClass(c.getName() + "$Style");
                    Class<?> commas = loader.loadClass(c.getName() + "$TrailingCommaManagementStrategy");
                    Class<?> options = loader.loadClass(c.getName() + "$KtfmtFormattingOptions");
                    Integer[] own = ktfmtOptions(s);
                    Object o = options.getConstructor(
                                    Integer.class,
                                    Integer.class,
                                    Integer.class,
                                    Boolean.class,
                                    commas
                            )
                            .newInstance(own[1], own[0], own[0], null, null);
                    yield c.getMethod("create", String.class, prov, style, options)
                            .invoke(
                                    null,
                                    c.getMethod("defaultVersion").invoke(null),
                                    provisioner,
                                    style.getField("KOTLINLANG").get(null),
                                    o
                            );
                }
                case "ktfmt" -> versioned(loader, "kotlin.KtfmtStep", s, prov, provisioner);
                case "ktlint" -> versioned(loader, "kotlin.KtLintStep", s, prov, provisioner);
                case "scalafmt" -> {
                    Class<?> c = loader.loadClass("com.diffplug.spotless.scala.ScalaFmtStep");
                    String v = s.version() != null ? s.version() : (String) c.getMethod("defaultVersion").invoke(null);
                    yield c.getMethod("create", String.class, prov, File.class)
                            .invoke(null, v, provisioner, configFile(root, s));
                }
                case "jacksonJson" -> staticCall(loader, "json.JacksonJsonStep", new Class<?>[]{prov}, provisioner);
                case "jacksonYaml" -> staticCall(loader, "yaml.JacksonYamlStep", new Class<?>[]{prov}, provisioner);
                case "jsonSimple" -> staticCall(
                        loader,
                        "json.JsonSimpleStep",
                        new Class<?>[]{int.class, prov},
                        number(s, "indent", 4),
                        provisioner
                );
                case "dbeaverSql" -> {
                    File config = configFile(root, s);
                    yield staticCall(
                            loader,
                            "sql.DBeaverSQLFormatterStep",
                            new Class<?>[]{Iterable.class},
                            config == null ? List.of() : List.of(config)
                    );
                }
                case "gherkinUtils" -> {
                    Class<?> c = loader.loadClass("com.diffplug.spotless.gherkin.GherkinUtilsConfig");
                    Class<?> gherkin = loader.loadClass("com.diffplug.spotless.gherkin.GherkinUtilsStep");
                    Object config = c.getConstructor(int.class)
                            .newInstance(number(s, "indent", (int) c.getMethod("defaultIndentSpaces").invoke(null)));
                    String v = s.version() != null
                            ? s.version()
                            : (String) gherkin.getMethod("defaultVersion").invoke(null);
                    yield gherkin.getMethod("create", c, String.class, prov).invoke(null, config, v, provisioner);
                }
                case "greclipse", "groovy" -> {
                    Class<?> p2 = loader.loadClass("com.diffplug.spotless.extra.P2Provisioner");
                    Object builder =
                            loader.loadClass("com.diffplug.spotless.extra.groovy.GrEclipseFormatterStep")
                                    .getMethod("createBuilder", prov, p2)
                                    .invoke(null, provisioner, p2.getMethod("createDefault").invoke(null));
                    Class<?> b = loader.loadClass("com.diffplug.spotless.extra.EquoBasedStepBuilder");
                    if (s.version() != null) b.getMethod("setVersion", String.class).invoke(builder, s.version());
                    File config = configFile(root, s);
                    if (config != null) b.getMethod("setPreferences", Iterable.class).invoke(builder, List.of(config));
                    if (s.name().equals("groovy"))
                        b.getMethod("setPropertyPreferences", List.class).invoke(builder, greclipsePreferences(s));
                    yield b.getMethod("build").invoke(builder);
                }
                case "sortPom" -> {
                    Class<?> c = loader.loadClass("com.diffplug.spotless.pom.SortPomCfg");
                    Object config = c.getConstructor().newInstance();
                    if (s.version() != null) c.getField("version").set(config, s.version());
                    c.getField("quiet").setBoolean(config, true);
                    for (Map.Entry<String, Object> o : s.options().entrySet())
                        sortPomOption(root, c.getField(o.getKey()), config, o.getValue());
                    yield staticCall(loader, "pom.SortPomStep", new Class<?>[]{c, prov}, config, provisioner);
                }
                case "trimTrailingWhitespace" -> staticCall(
                        loader,
                        "generic.TrimTrailingWhitespaceStep",
                        new Class<?>[0]
                );
                case "endWithNewline" -> staticCall(loader, "generic.EndWithNewlineStep", new Class<?>[0]);
                case "removeSemicolons" -> staticCall(loader, "groovy.RemoveSemicolonsStep", new Class<?>[0]);
                case "indent" -> {
                    Class<?> type = loader.loadClass("com.diffplug.spotless.generic.IndentStep$Type");
                    Object t = "tab".equals(s.options().get("type"))
                            ? type.getField("TAB").get(null)
                            : type.getField("SPACE").get(null);
                    yield staticCall(
                            loader,
                            "generic.IndentStep",
                            new Class<?>[]{type, int.class},
                            t,
                            number(s, "width", 4)
                    );
                }
                default -> throw new FormatException("no step named " + s.name());
            };
            Method format = loader.loadClass("com.diffplug.spotless.FormatterStep")
                    .getMethod("format", String.class, File.class);
            return (text, file) -> {
                try {
                    return (String) format.invoke(step, text, file);
                } catch (InvocationTargetException e) {
                    throw e.getCause() instanceof Exception ex ? ex : new IllegalStateException(e.getCause());
                }
            };
        } catch (InvocationTargetException e) {
            throw new FormatException("could not make the " + s.name() + " step: " + e.getCause(), e.getCause());
        } catch (ReflectiveOperationException | LinkageError e) {
            throw new FormatException("could not make the " + s.name() + " step: " + e, e);
        }
    }

    /**
     * Sets one of SortPom's options, which are the fields of Spotless's {@code SortPomCfg}, checked against the
     * field's type; {@code sortOrderFile} is a path relative to the project root.
     */
    private static void sortPomOption(Path root, Field field, Object config, Object value)
            throws IllegalAccessException {
        String name = field.getName();
        if (field.getType() == boolean.class) {
            if (!(value instanceof Boolean b))
                throw new FormatException("\"" + name + "\" of sortPom must be true or false");
            field.setBoolean(config, b);
        } else if (field.getType() == int.class) {
            if (!(value instanceof Number n) || n.intValue() < 0)
                throw new FormatException("\"" + name + "\" of sortPom must be a number");
            field.setInt(config, n.intValue());
        } else {
            if (!(value instanceof String v)) throw new FormatException("\"" + name + "\" of sortPom must be a string");
            field.set(config, name.equals("sortOrderFile") ? root.resolve(v).toAbsolutePath().toString() : v);
        }
    }

    private static Object versioned(ClassLoader loader, String cls, Step s, Class<?> prov, Object provisioner)
            throws ReflectiveOperationException {
        return s.version() == null
                ? staticCall(loader, cls, new Class<?>[]{prov}, provisioner)
                : staticCall(loader, cls, new Class<?>[]{String.class, prov}, s.version(), provisioner);
    }

    private static Object staticCall(ClassLoader loader, String cls, Class<?>[] types, Object... args)
            throws ReflectiveOperationException {
        return loader.loadClass("com.diffplug.spotless." + cls)
                .getMethod("create", types)
                .invoke(null, args);
    }

    private static File configFile(Path root, Step s) {
        Object v = s.options().get("config");
        if (v == null) return null;
        if (!(v instanceof String path))
            throw new FormatException("files.steps: \"config\" of " + s.name() + " must be a path");
        return root.resolve(path).toAbsolutePath().toFile();
    }

    private static int width(Step s) {
        Object v = s.options().get("lineWidth");
        if (v == null) return 120;
        if (!(v instanceof Number n) || n.intValue() < 20 || n.intValue() > 1000) {
            throw new FormatException("\"lineWidth\" of " + s.name() + " must be a number from 20 to 1000");
        }
        return n.intValue();
    }

    private static Boolean flag(Step s, String option) {
        Object v = s.options().get(option);
        if (v != null && !(v instanceof Boolean))
            throw new FormatException("\"" + option + "\" of " + s.name() + " must be true or false");
        return (Boolean) v;
    }

    private static String choice(Step s, String option, String fallback, String... values) {
        Object v = s.options().get(option);
        if (v == null) return fallback;
        for (String c : values)
            if (c.equals(v)) return c;
        throw new FormatException("\"" + option + "\" of " + s.name() + " must be " + String.join(", ", values));
    }

    private static int number(Step s, String option, int fallback) {
        Object v = s.options().get(option);
        if (v == null) return fallback;
        if (!(v instanceof Number n) || n.intValue() < 0 || n.intValue() > 16) {
            throw new FormatException(
                    "files.steps: \"" + option + "\" of " + s.name() + " must be a number from 0 to 16"
            );
        }
        return n.intValue();
    }
}
