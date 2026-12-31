package dev.jpm.format;

import dev.jpm.format.api.Fix;
import dev.jpm.format.api.Formatter;
import dev.jpm.format.api.Lint;
import dev.jpm.format.api.Rules;
import dev.jpm.format.api.Severity;
import dev.jpm.format.rules.MissingContract;
import dev.jpm.format.rules.MissingUnmodifiable;
import dev.jpm.format.rules.OnDemandImport;
import dev.jpm.format.rules.TrailingComma;
import dev.jpm.format.style.StyleRule;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The format config: {@code jpm-format.jsonc} at the project root, and in folders below it (up to 6 deep), each of
 * which applies to the files under it, over the root's; {@code project.jsonc} configures no formatter. The shape
 * follows Biome, with Prettier's option names:
 *
 * <pre>
 * {
 *   "extends": ["config/format.jsonc"],
 *   "ignore": ["src/generated/**"],
 *   "java": { "enabled": true, "lineWidth": 120, "indentWidth": 4, "continuationIndentWidth": 8, "useTabs": false,
 *                  "licenseHeader": "(c) $YEAR Me" },
 *   "imports": { "removeUnused": true, "sort": true, "groups": ["*", ["javax.*", "java.*"], "static *"],
 *                "wildcardThreshold": 0 },
 *   "linter": { "enabled": true, "recommended": true,
 *               "rules": { "style": { "MissingOverrideAnnotation": "error" },
 *                          "custom": { "MyRule": { "level": "warn", "options": { "max": 3 } } } },
 *               "quickFix": { "style": ["MissingOverrideAnnotation"] } },
 *   "overrides": [ { "include": ["test/**"], "linter": { "rules": { "correctness": { "UnusedPrivateMember": "off" } } } } ]
 * }
 * </pre>
 */
public final class Config {
    public static final String FILE = "jpm-format.jsonc";

    static final List<String> DEFAULT_IGNORES = List.of(
            ".git/**",
            ".cache/**",
            "dist/**",
            "build/**",
            "target/**",
            "out/**",
            "node_modules/**",
            ".idea/**",
            ".gradle/**",
            "rules/test/**"
    );

    /**
     * The default groups: all other imports, then javax.* and java.*, then static imports.
     */
    static final List<List<String>> DEFAULT_GROUPS = List.of(
            List.of("*"), List.of("javax.*", "java.*"), List.of("static *")
    );

    /**
     * The rules whose fixes {@code jpm format} applies without {@code linter.quickFix}: their fixes cannot change what
     * the file means. Turning the rule off keeps them as they are.
     */
    static final Set<String> QUICK_FIX_ALWAYS = Set.of(
            TrailingComma.ID,
            "UnnecessaryFullyQualifiedName",
            "UnnecessarySemicolon",
            "MissingOverrideAnnotation",
            "FullyQualifiedNameCanBeImported",
            "RedundantSuppression",
            "RedundantTypeArguments",
            "Convert2Diamond",
            "RedundantCast",
            MissingContract.ID,
            MissingUnmodifiable.ID
    );

    /**
     * The default {@code java.style}, jpm-format's own (ADR 0012).
     */
    static final String OWN_STYLE = "jpm";

    /**
     * A rule's level and options.
     */
    public record RuleSetting(Severity level, Map<String, Object> options) {
    }

    /**
     * The settings for one file.
     */
    public record Settings(
            boolean formatterEnabled,
            int lineWidth,
            int indentWidth,
            int continuationIndentWidth,
            int arrayIndentWidth,
            boolean ownStyle,
            int maxBlankLines,
            boolean useTabs,
            String licenseHeader,
            boolean removeUnusedImports,
            boolean sortImports,
            List<List<String>> importGroups,
            int wildcardThreshold,
            boolean linterEnabled,
            boolean recommended,
            Map<String, RuleSetting> rules,
            Set<String> quickFix,
            String key,
            ExternalFormatter.Spec externalFormatter
    ) {
        /**
         * The level a rule runs at for this file; OFF if it does not run.
         */
        public Severity level(Lint rule, boolean builtin) {
            RuleSetting s = rules.get(rule.id());
            boolean formatting = rule instanceof Formatter;
            boolean on = switch (rule.id()) {
                case "JavaFormat" -> formatterEnabled;
                case "LicenseHeader" -> formatterEnabled && licenseHeader != null;
                case "ImportOrder" -> sortImports;
                case "UnusedImport" -> removeUnusedImports;
                default -> rule instanceof StyleRule
                        ? formatterEnabled && ownStyle
                        : formatting || (linterEnabled && (recommended || !builtin));
            };
            if (s != null) {
                if (s.level() == Severity.OFF) return Severity.OFF;
                if (rule.id().equals("LicenseHeader") && licenseHeader == null) return Severity.OFF;
                if (rule instanceof StyleRule && !(formatterEnabled && ownStyle)) return Severity.OFF;
                if (formatting || linterEnabled) return s.level();
                return Severity.OFF;
            }
            return on ? rule.severity() : Severity.OFF;
        }

        /**
         * True if {@code jpm format} applies the fixes of {@code id}'s findings: those in {@code linter.quickFix},
         * and those of {@link #QUICK_FIX_ALWAYS}.
         */
        public boolean quickFix(String id) {
            return quickFix.contains(id) || QUICK_FIX_ALWAYS.contains(id);
        }

        /**
         * As {@link #quickFix(String)}, for {@code fix}, which may be one that is only applied if the config names the rule.
         */
        boolean quickFix(String id, Fix fix) {
            return fix.onlyIfAsked() ? quickFix.contains(id) : quickFix(id);
        }

        public Map<String, Object> options(String id) {
            RuleSetting s = rules.get(id);
            return s == null ? Map.of() : s.options();
        }
    }

    private record Scoped(Path dir, Map<String, Object> config) {
    }

    public final Path root;
    private final GitIgnore gitIgnore;
    private final Map<String, Object> rootConfig;
    private final List<Scoped> modules;
    private final List<EditorConfig> editors;
    private final List<PathMatcher> ignores = new ArrayList<>();
    private final Rules rules;
    private final Map<String, Settings> settingsByKey = new ConcurrentHashMap<>();
    private final List<SpotlessSteps.Entry> files;
    private Set<Path> sources = Set.of();
    /**
     * A hash of everything that affects results, for the cache.
     */
    public final String hash;

    private Config(Path root, Map<String, Object> rootConfig, Found found, Rules rules, String extraHash) {
        this.root = root;
        this.gitIgnore = new GitIgnore(root);
        this.rootConfig = rootConfig;
        this.modules = found.modules();
        this.editors = found.editors();
        this.rules = rules;
        List<String> ign = new ArrayList<>(DEFAULT_IGNORES);
        for (Object o : list(rootConfig.get("ignore"), "ignore")) ign.add(str(o, "ignore"));
        for (String g : ign) ignores.addAll(matchers(g));
        StringBuilder h = new StringBuilder(Json.write(rootConfig));
        for (Scoped s : modules) h.append(s.dir()).append(Json.write(s.config()));
        for (EditorConfig e : editors) {
            h.append(e.dir()).append(e.root());
            for (EditorConfig.Section x : e.sections()) h.append(x.files()).append(x.properties());
        }
        h.append(ExternalFormatter.commits(rootConfig));
        for (Scoped s : modules) h.append(ExternalFormatter.commits(s.config()));
        h.append(extraHash);
        this.hash = Hashing.sha256(h.toString());
        validate(rootConfig, "config");
        this.files = SpotlessSteps.parse(rootConfig.get("files"));
        for (Scoped s : modules) {
            if (s.config().containsKey("files")) {
                throw new FormatException(s.dir().resolve(FILE)
                        + ": \"files\" goes in the root config, which applies it to the whole project");
            }
        }
        for (Scoped s : modules) validate(s.config(), s.dir().resolve(FILE).toString());
    }

    /**
     * Loads the config of the project at {@code root}, checking rule names against {@code rules}.
     */
    public static Config load(Path root, Rules rules, String extraHash) {
        return load(root, rules, extraHash, Map.of());
    }

    /**
     * Like {@link #load(Path, Rules, String)}, with the files in {@code texts} as they are there instead of on disk, such
     * as those with unsaved changes in an editor.
     */
    static Config load(Path root, Rules rules, String extraHash, Map<Path, String> texts) {
        Reader reader = new Reader(texts, new LinkedHashSet<>());
        Config c = new Config(root, rootConfig(root, reader), find(root, reader), rules, extraHash);
        c.sources = Set.copyOf(reader.read());
        return c;
    }

    /**
     * The files this config was read from.
     */
    Set<Path> sources() {
        return sources;
    }

    private record Reader(Map<Path, String> texts, Set<Path> read) {
        String text(Path p) {
            read.add(p);
            String text = texts.get(p);
            return text != null ? text : readString(p);
        }

        Map<String, Object> object(Path p) {
            return Json.object(text(p), p.toString());
        }

        static Reader disk() {
            return new Reader(Map.of(), new LinkedHashSet<>());
        }
    }

    /**
     * Whether any part of the project's config picks a {@code java.style} other than {@code "jpm"}: those
     * formatters (Palantir Java Format, google-java-format, a jar) may read javac's internals, which then have to be
     * exported, on a JDK they support (ADR 0003). The {@code jpm} style uses javac's public API only.
     */
    public static boolean otherStyle(Path root) {
        if (otherStyle((Object) rootConfig(root, Reader.disk()))) return true;
        for (Scoped s : find(root, Reader.disk()).modules())
            if (otherStyle((Object) s.config())) return true;
        return false;
    }

    private static boolean otherStyle(Object o) {
        if (o instanceof Map<?, ?> m) {
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if ("java".equals(e.getKey())
                        && e.getValue() instanceof Map<?, ?> f
                        && f.get("style") instanceof String st
                        && !OWN_STYLE.equals(st)) {
                    return true;
                }
                if (otherStyle(e.getValue())) return true;
            }
        } else if (o instanceof List<?> l) {
            for (Object x : l)
                if (otherStyle(x)) return true;
        }
        return false;
    }

    /**
     * The configs in the folders of a project: each {@code jpm-format.jsonc} but the root's, the innermost first, and each
     * {@code .editorconfig}, the innermost last.
     */
    private record Found(List<Scoped> modules, List<EditorConfig> editors) {
    }

    private static Found find(Path root, Reader reader) {
        List<Scoped> mods = new ArrayList<>();
        List<EditorConfig> editors = new ArrayList<>();
        try {
            Files.walkFileTree(root, Set.of(), 6, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes a) {
                    String name = dir.equals(root) ? "" : dir.getFileName().toString();
                    boolean skip = name.startsWith(".")
                            || dir.getNameCount() == root.getNameCount() + 1
                                    && (name.equals("dist") || name.equals("node_modules"));
                    return skip ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path p, BasicFileAttributes a) {
                    String name = p.getFileName().toString();
                    if (name.equals(EditorConfig.FILE) && Files.isRegularFile(p)) {
                        editors.add(EditorConfig.parse(p.getParent(), reader.text(p)));
                    } else if (name.equals(FILE) && !p.getParent().equals(root)) {
                        mods.add(new Scoped(
                                p.getParent(),
                                resolveExtends(reader.object(p), p.getParent(), new LinkedHashSet<>(), reader)
                        ));
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path p, IOException e) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            throw new FormatException("Could not read " + root + ": " + e.getMessage());
        }
        mods.sort((a, b) -> b.dir().getNameCount() - a.dir().getNameCount());
        editors.sort(Comparator.comparingInt(e -> e.dir().getNameCount()));
        return new Found(mods, editors);
    }

    /**
     * A config from JSON, for tests and the test kit.
     */
    public static Config of(Path root, Map<String, Object> config, Rules rules) {
        return new Config(
                root,
                resolveExtends(config, root, new LinkedHashSet<>(), Reader.disk()),
                new Found(List.of(), List.of()),
                rules,
                ""
        );
    }

    private static Map<String, Object> rootConfig(Path root, Reader reader) {
        Path own = root.resolve(FILE);
        Map<String, Object> cfg = Files.isRegularFile(own) ? reader.object(own) : new LinkedHashMap<>();
        return resolveExtends(cfg, root, new LinkedHashSet<>(), reader);
    }

    private static Map<String, Object> resolveExtends(
            Map<String, Object> cfg,
            Path dir,
            Set<Path> seen,
            Reader reader
    ) {
        Object ext = cfg.get("extends");
        if (ext == null) return cfg;
        List<Object> list = ext instanceof String s ? List.of(s) : list(ext, "extends");
        Map<String, Object> base = new LinkedHashMap<>();
        for (Object o : list) {
            Path p = dir.resolve(str(o, "extends")).normalize();
            if (!seen.add(p)) throw new FormatException("\"extends\" loops through " + p);
            if (!Files.isRegularFile(p)) throw new FormatException("\"extends\": " + p + " does not exist");
            base = merge(base, resolveExtends(reader.object(p), p.getParent(), seen, reader));
        }
        Map<String, Object> own = new LinkedHashMap<>(cfg);
        own.remove("extends");
        return merge(base, own);
    }

    private static String readString(Path p) {
        try {
            return Files.readString(p, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new FormatException("Could not read " + p + ": " + e.getMessage());
        }
    }

    /**
     * Deep merge: objects merge key by key, anything else is replaced.
     */
    @SuppressWarnings("unchecked")
    static Map<String, Object> merge(Map<String, Object> base, Map<String, Object> over) {
        Map<String, Object> out = new LinkedHashMap<>(base);
        for (Map.Entry<String, Object> e : over.entrySet()) {
            Object b = out.get(e.getKey());
            if (b instanceof Map && e.getValue() instanceof Map) {
                out.put(e.getKey(), merge((Map<String, Object>) b, (Map<String, Object>) e.getValue()));
            } else {
                out.put(e.getKey(), e.getValue());
            }
        }
        return out;
    }

    static String rel(Path root, Path p) {
        return root.relativize(p.toAbsolutePath().normalize()).toString().replace('\\', '/');
    }

    /**
     * The Spotless steps for a file that is not Java (relative to the root), from {@code "files"}; empty when none apply.
     */
    List<SpotlessSteps.Step> steps(String rel) {
        return SpotlessSteps.stepsFor(files, rel, format -> formatOptions(rel, format));
    }

    /**
     * True if the file (relative to the root) is ignored: by {@code "ignore"}, the folders that always are, or git.
     */
    public boolean ignored(String rel) {
        Path p = Path.of(rel);
        for (PathMatcher m : ignores)
            if (m.matches(p)) return true;
        return gitIgnore.ignored(rel);
    }

    /**
     * The settings for a file, relative to the root.
     */
    public Settings settings(String rel) {
        Map<String, Object> eff = effective(rel);
        Map<String, Object> f = editorConfig(rel);
        f.keySet().retainAll(DEFAULTS);
        f.putAll(obj(eff.get("default"), "default"));
        f.putAll(obj(eff.get("java"), "java"));
        eff = new LinkedHashMap<>(eff);
        eff.put("formatter", f);
        Map<String, Object> e = eff;
        String key = Json.write(e);
        return settingsByKey.computeIfAbsent(key, k -> parse(e, k));
    }

    /**
     * The options of one of jpm-format's own formats ({@code properties}, {@code json}, {@code xml}, {@code yaml},
     * {@code toml}, {@code shell}, {@code dockerfile}) for a file, as its steps take them: those of the {@code default} section the format has, then
     * the format's own section. What neither sets is the format's own default.
     */
    Map<String, Object> formatOptions(String rel, String format) {
        Map<String, Object> eff = effective(rel);
        Set<String> known = SpotlessSteps.FORMAT_OPTIONS.get(format);
        Map<String, Object> out = new LinkedHashMap<>();
        Map<String, Object> editor = editorConfig(rel);
        if (format.equals("yaml")) editor.remove("useTabs");
        for (Map<String, Object> m : List.of(
                editor,
                obj(eff.get("default"), "default"),
                obj(eff.get(format), format)
        )) {
            for (Map.Entry<String, Object> e : m.entrySet()) {
                if (known.contains(e.getKey()))
                    out.put(e.getKey().equals("indentWidth") ? "indent" : e.getKey(), e.getValue());
            }
        }
        return out;
    }

    private Map<String, Object> editorConfig(String rel) {
        return editors.isEmpty()
                ? new LinkedHashMap<>()
                : EditorConfig.settings(editors, root.resolve(rel).normalize());
    }

    /**
     * What {@code "default"} takes: the settings every file type has, which apply to each type that does not set them
     * itself.
     */
    static final Set<String> DEFAULTS = Set.of(
            "lineWidth", "indentWidth", "continuationIndentWidth", "maxBlankLines", "useTabs"
    );

    @SuppressWarnings("unchecked")
    private Map<String, Object> effective(String rel) {
        Map<String, Object> cfg = rootConfig;
        Path abs = root.resolve(rel).normalize();
        for (int k = modules.size() - 1; k >= 0; k--) {
            Scoped s = modules.get(k);
            if (abs.startsWith(s.dir())) cfg = merge(cfg, s.config());
        }
        for (Object o : list(cfg.get("overrides"), "overrides")) {
            if (!(o instanceof Map<?, ?> ov)) throw new FormatException("\"overrides\" entries must be objects");
            Map<String, Object> m = (Map<String, Object>) ov;
            boolean match = false;
            for (Object g : list(m.get("include"), "overrides.include")) {
                for (PathMatcher pm : matchers(str(g, "overrides.include")))
                    if (pm.matches(Path.of(rel))) match = true;
            }
            if (match) {
                Map<String, Object> without = new LinkedHashMap<>(m);
                without.remove("include");
                cfg = merge(cfg, without);
            }
        }
        return cfg;
    }

    private Settings parse(Map<String, Object> c, String key) {
        Map<String, Object> f = obj(c.get("formatter"), "formatter");
        Map<String, Object> im = obj(c.get("imports"), "imports");
        Map<String, Object> li = obj(c.get("linter"), "linter");
        int width = range(f.getOrDefault("lineWidth", 120L), "java.lineWidth", 20, 1000);
        int indent = range(f.getOrDefault("indentWidth", 4L), "java.indentWidth", 1, 16);
        int continuation = range(
                f.getOrDefault("continuationIndentWidth", (long) (2 * indent)),
                "java.continuationIndentWidth",
                1,
                32
        );
        int array = range(f.getOrDefault("arrayIndentWidth", (long) indent), "java.arrayIndentWidth", 1, 32);
        Object st = f.getOrDefault("style", OWN_STYLE);
        if (!(st instanceof String style)) {
            throw new FormatException("java.style must be a string, not " + Json.write(st));
        }
        Object ec = f.get("eclipseConfig");
        if (ec != null && !(ec instanceof String)) throw new FormatException("java.eclipseConfig must be a path");
        ExternalFormatter.Spec external = ExternalFormatter.parse(
                style, root, ec == null ? null : root.resolve((String) ec)
        );
        int maxBlank = range(f.getOrDefault("maxBlankLines", 1L), "java.maxBlankLines", 1, 10);
        String header = null;
        Object h = f.get("licenseHeader");
        if (h instanceof String s) header = s;
        else if (h instanceof Map<?, ?> hm && hm.get("file") instanceof String file)
            header = readString(root.resolve(file));
        else if (h != null) throw new FormatException("java.licenseHeader must be a string or {\"file\": \"...\"}");
        if (header != null) {
            header = header.replace("\r\n", "\n").strip();
            if (header.startsWith("/*") || header.startsWith("//") || header.contains("*/")) {
                throw new FormatException("java.licenseHeader is only the text: jpm-format makes it a comment, "
                        + "so leave out /*, */ and //");
            }
            if (header.isEmpty()) throw new FormatException("java.licenseHeader is empty");
        }
        List<List<String>> groups = new ArrayList<>();
        if (im.containsKey("groups")) {
            for (Object g : list(im.get("groups"), "imports.groups")) {
                if (g instanceof String s) groups.add(List.of(s));
                else {
                    List<String> l = new ArrayList<>();
                    for (Object x : list(g, "imports.groups")) l.add(str(x, "imports.groups"));
                    groups.add(l);
                }
            }
        } else groups.addAll(DEFAULT_GROUPS);

        Map<String, RuleSetting> rs = new LinkedHashMap<>();
        Map<String, Object> byCat = obj(li.get("rules"), "linter.rules");
        for (Map.Entry<String, Object> cat : byCat.entrySet()) {
            for (Map.Entry<String, Object> r : obj(cat.getValue(), "linter.rules." + cat.getKey()).entrySet()) {
                String where = "linter.rules." + cat.getKey() + "." + r.getKey();
                Severity level;
                Map<String, Object> opts = Map.of();
                if (r.getValue() instanceof String s) level = Severity.parse(s);
                else if (r.getValue() instanceof Map<?, ?> m) {
                    Object l = m.get("level");
                    level = l == null ? null : Severity.parse(String.valueOf(l));
                    if (l == null) {
                        Lint rule = rules.get(r.getKey());
                        level = rule == null ? Severity.WARN : rule.severity();
                    }
                    opts = obj(m.get("options"), where + ".options");
                } else level = null;
                if (level == null)
                    throw new FormatException(
                            where + " must be \"off\", \"warn\", \"error\" or {\"level\": ..., \"options\": {...}}"
                    );
                rs.put(r.getKey(), new RuleSetting(level, opts));
            }
        }
        long wildcards = num(im.getOrDefault("wildcardThreshold", 0L), "imports.wildcardThreshold");
        RuleSetting onDemand = rs.get(OnDemandImport.ID);
        if (wildcards > 0 && onDemand != null && onDemand.level() != Severity.OFF) {
            throw new FormatException("imports.wildcardThreshold makes the wildcard imports " + OnDemandImport.ID
                    + " reports: turn one of them off");
        }
        Set<String> quickFix = new LinkedHashSet<>();
        for (Map.Entry<String, Object> cat : obj(li.get("quickFix"), "linter.quickFix").entrySet()) {
            for (Object id : list(cat.getValue(), "linter.quickFix." + cat.getKey()))
                quickFix.add(str(id, "linter.quickFix." + cat.getKey()));
        }
        return new Settings(
                bool(f.getOrDefault("enabled", true), "java.enabled"),
                width,
                indent,
                continuation,
                array,
                OWN_STYLE.equals(st),
                maxBlank,
                bool(f.getOrDefault("useTabs", false), "java.useTabs"),
                header,
                bool(im.getOrDefault("removeUnused", true), "imports.removeUnused"),
                bool(im.getOrDefault("sort", true), "imports.sort"),
                List.copyOf(groups),
                (int) wildcards,
                bool(li.getOrDefault("enabled", true), "linter.enabled"),
                bool(li.getOrDefault("recommended", true), "linter.recommended"),
                rs,
                Set.copyOf(quickFix),
                Hashing.sha256(key),
                external
        );
    }

    static final Set<String> TOP = Set.of(
            "$schema",
            "extends",
            "ignore",
            "imports",
            "linter",
            "overrides",
            "files",
            "default",
            "java",
            "json",
            "xml",
            "properties",
            "toml",
            "yaml",
            "shell",
            "dockerfile",
            "kotlin",
            "groovy"
    );
    static final Set<String> FORMATTER = Set.of(
            "enabled",
            "style",
            "eclipseConfig",
            "lineWidth",
            "indentWidth",
            "continuationIndentWidth",
            "arrayIndentWidth",
            "maxBlankLines",
            "useTabs",
            "licenseHeader"
    );
    static final Set<String> IMPORTS = Set.of("removeUnused", "sort", "groups", "wildcardThreshold");
    static final Set<String> LINTER = Set.of("enabled", "recommended", "rules", "quickFix");

    private void known(String id, String category, String where) {
        Lint r = rules.get(id);
        if (r == null)
            throw new FormatException(where + ": no rule named " + id + " (run `jpm format rules` to list them)");
        if (!r.category().equals(category)) {
            throw new FormatException(
                    where + ": " + id + " is in category \"" + r.category() + "\", not \"" + category + "\""
            );
        }
    }

    @SuppressWarnings("unchecked")
    private void validate(Map<String, Object> c, String where) {
        if (c.containsKey("formatter")) {
            throw new FormatException(where
                    + ": \"formatter\" is gone: Java's settings go in \"java\", and those for every"
                    + " file type in \"default\"");
        }
        keys(c, TOP, where);
        keys(obj(c.get("default"), "default"), DEFAULTS, where + ": default");
        keys(obj(c.get("java"), "java"), FORMATTER, where + ": java");
        SpotlessSteps.FORMAT_OPTIONS.forEach((format, known) ->
                keys(obj(c.get(format), format), known, where + ": " + format));
        keys(obj(c.get("imports"), "imports"), IMPORTS, where + ": imports");
        Map<String, Object> li = obj(c.get("linter"), "linter");
        keys(li, LINTER, where + ": linter");
        for (Map.Entry<String, Object> cat : obj(li.get("rules"), "linter.rules").entrySet()) {
            for (String id : obj(cat.getValue(), "linter.rules." + cat.getKey()).keySet())
                known(id, cat.getKey(), where);
        }
        for (Map.Entry<String, Object> cat : obj(li.get("quickFix"), "linter.quickFix").entrySet()) {
            for (Object id : list(cat.getValue(), "linter.quickFix." + cat.getKey()))
                known(str(id, "linter.quickFix." + cat.getKey()), cat.getKey(), where + ": linter.quickFix");
        }
        for (Object o : list(c.get("overrides"), "overrides")) {
            if (o instanceof Map<?, ?> m) {
                Map<String, Object> ov = new LinkedHashMap<>((Map<String, Object>) m);
                if (!ov.containsKey("include"))
                    throw new FormatException(where + ": each of \"overrides\" needs \"include\"");
                ov.remove("include");
                for (String k : List.of("extends", "ignore", "overrides")) {
                    if (ov.containsKey(k))
                        throw new FormatException(where + ": \"" + k + "\" is not allowed in \"overrides\"");
                }
                validate(ov, where + ": overrides");
            }
        }
    }

    private static void keys(Map<String, Object> m, Set<String> allowed, String where) {
        for (String k : m.keySet()) {
            if (!allowed.contains(k))
                throw new FormatException(where + ": unknown key \"" + k + "\" (expected one of " + allowed + ")");
        }
    }

    static List<PathMatcher> matchers(String glob) {
        String g = glob.startsWith("./") ? glob.substring(2) : glob;
        if (g.endsWith("/")) g = g + "**";
        List<String> pats = new ArrayList<>();
        pats.add(g);
        if (!g.contains("*")) pats.add(g + "/**");
        if (!g.contains("/")) pats.add("**/" + g);
        List<PathMatcher> out = new ArrayList<>();
        for (String p : pats) out.add(FileSystems.getDefault().getPathMatcher("glob:" + p));
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> obj(Object o, String where) {
        if (o == null) return Map.of();
        if (o instanceof Map) return (Map<String, Object>) o;
        throw new FormatException(where + " must be an object");
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object o, String where) {
        if (o == null) return List.of();
        if (o instanceof List) return (List<Object>) o;
        throw new FormatException(where + " must be a list");
    }

    private static String str(Object o, String where) {
        if (o instanceof String s) return s;
        throw new FormatException(where + " must contain strings");
    }

    private static boolean bool(Object o, String where) {
        if (o instanceof Boolean b) return b;
        throw new FormatException(where + " must be true or false");
    }

    private static int range(Object o, String where, int min, int max) {
        long n = num(o, where);
        if (n < min || n > max) throw new FormatException(where + " must be from " + min + " to " + max + ", not " + n);
        return (int) n;
    }

    private static long num(Object o, String where) {
        if (o instanceof Number n) return n.longValue();
        throw new FormatException(where + " must be a number");
    }
}
