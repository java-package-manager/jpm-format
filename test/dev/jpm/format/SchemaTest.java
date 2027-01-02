package dev.jpm.format;

import dev.jpm.format.api.Context;
import dev.jpm.format.api.Lint;
import dev.jpm.format.inspections.Inspection;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * jpm-format.schema.json, the JSON Schema of jpm-format.jsonc that releases carry, against the code: it has every key
 * {@link Config} and {@link SpotlessSteps} accept and no other, every built-in rule in its category, and the README's
 * examples and jpm-format's own config are valid by it and by the code. Its {@code "rules"} definitions are generated
 * from the rule registry, the README's rule table and the inspections' summaries: {@code UPDATE_DOCS=1 jpm test}
 * rewrites them (and the file's layout).
 */
class SchemaTest {
    private static final Path SCHEMA = Path.of("jpm-format.schema.json");
    private static final String NAME = "^[A-Za-z][A-Za-z0-9_-]*$";

    @TempDir
    Path dir;

    @SuppressWarnings("unchecked")
    private static Map<String, Object> schema() throws IOException {
        return (Map<String, Object>) Json.parse(Files.readString(SCHEMA), SCHEMA.toString());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        return (Map<String, Object>) o;
    }

    private static Map<String, Object> def(Map<String, Object> schema, String name) {
        Map<String, Object> d = map(map(schema.get("definitions")).get(name));
        assertNotNull(d, "no definition " + name);
        return d;
    }

    private static Set<String> props(Map<String, Object> s) {
        return new TreeSet<>(map(s.get("properties")).keySet());
    }

    private static Map<String, Object> obj(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    /**
     * The rules' descriptions: from the README's table, else the first sentence of their section in docs/rules.md
     * (or their line in its list), by rule.
     */
    private static Map<String, String> ruleDescriptions() throws IOException {
        Map<String, String> out = new LinkedHashMap<>();
        Matcher m = Pattern.compile("(?m)^\\| `(\\w+)` +\\|[^|]*\\|[^|]*\\| (.*?) +\\|$")
                .matcher(Files.readString(Path.of("README.md")));
        while (m.find()) out.put(m.group(1), m.group(2));
        String docs = Files.readString(Path.of("docs/rules.md"));
        m = Pattern.compile("(?m)^### (\\w+)\\n\\n((?:.+\\n)+)").matcher(docs);
        while (m.find()) {
            String text = m.group(2).strip().replaceAll("\\s+", " ");
            int end = text.indexOf(". ");
            out.putIfAbsent(m.group(1), end < 0 ? text : text.substring(0, end + 1));
        }
        m = Pattern.compile("(?m)^- `\\w+/(\\w+)`[^:]*: (.*)$").matcher(docs);
        while (m.find())
            out.putIfAbsent(m.group(1), Character.toUpperCase(m.group(2).charAt(0)) + m.group(2).substring(1));
        return out;
    }

    /**
     * The schema with its {@code "rules"} definitions generated from the built-in rules.
     */
    private static Map<String, Object> generated(Map<String, Object> schema) throws IOException {
        Map<String, String> descriptions = ruleDescriptions();
        Map<String, Map<String, Object>> byCategory = new LinkedHashMap<>();
        for (Lint l : Registry.builtins().rules.all()) {
            Map<String, Object> rule = new LinkedHashMap<>();
            String text = l instanceof Inspection i ? i.summary() : descriptions.get(l.id());
            assertNotNull(text, l.id() + " is described in neither README.md nor docs/rules.md");
            rule.put("description", l.docs() == null ? text : text + " " + l.docs());
            rule.put("allOf", List.of(obj("$ref", "#/definitions/rule")));
            rule.put("default", l.severity().name().toLowerCase(Locale.ROOT));
            byCategory.computeIfAbsent(l.category(), c -> new LinkedHashMap<>()).put(l.id(), rule);
        }
        Map<String, Object> categories = new LinkedHashMap<>();
        Map<String, Object> defs = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, Object>> c : byCategory.entrySet()) {
            categories.put(c.getKey(), obj("$ref", "#/definitions/rules." + c.getKey()));
            defs.put(
                    "rules." + c.getKey(),
                    obj(
                            "description",
                            "The built-in " + c.getKey() + " rules; custom rules of this category go here too",
                            "type",
                            "object",
                            "propertyNames",
                            obj("pattern", NAME),
                            "properties",
                            c.getValue(),
                            "additionalProperties",
                            obj("$ref", "#/definitions/rule")
                    )
            );
        }
        Map<String, Object> rules = obj(
                "description",
                "Each rule by category: \"off\", \"warn\" or \"error\", or { \"level\": …, \"options\": { … } }."
                        + " Naming an unknown rule or the wrong category is an error; custom rules default to the "
                        + "category \"custom\"",
                "type",
                "object",
                "propertyNames",
                obj("pattern", "^[a-z][a-zA-Z0-9_-]*$"),
                "properties",
                categories,
                "additionalProperties",
                obj("$ref", "#/definitions/category")
        );
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> d : map(schema.get("definitions")).entrySet()) {
            if (d.getKey().startsWith("rules.")) continue;
            if (d.getKey().equals("rules")) {
                out.put("rules", rules);
                out.putAll(defs);
            } else out.put(d.getKey(), d.getValue());
        }
        Map<String, Object> s = new LinkedHashMap<>(schema);
        s.put("definitions", out);
        return s;
    }

    @Test
    void theRulesAreUpToDate() throws IOException {
        String want = Json.pretty(generated(schema())) + "\n";
        if (System.getenv("UPDATE_DOCS") != null) Files.writeString(SCHEMA, want);
        assertEquals(want, Files.readString(SCHEMA), "jpm-format.schema.json is stale: run UPDATE_DOCS=1 jpm test");
    }

    @Test
    void theSchemaHasExactlyTheKeysTheCodeAccepts() throws IOException {
        Map<String, Object> s = schema();
        assertEquals(Boolean.FALSE, s.get("additionalProperties"));
        assertEquals(new TreeSet<>(Config.TOP), props(s));
        assertEquals(new TreeSet<>(Config.DEFAULTS), props(def(s, "default")));
        assertEquals(new TreeSet<>(Config.FORMATTER), props(def(s, "java")));
        for (Map.Entry<String, Set<String>> f : SpotlessSteps.FORMAT_OPTIONS.entrySet()) {
            assertEquals(new TreeSet<>(f.getValue()), props(def(s, f.getKey())), f.getKey());
        }
        assertEquals(new TreeSet<>(Config.IMPORTS), props(def(s, "imports")));
        assertEquals(new TreeSet<>(Config.LINTER), props(def(s, "linter")));
        Set<String> override = new TreeSet<>(Config.TOP);
        override.removeAll(Set.of("$schema", "extends", "ignore", "overrides", "files"));
        override.add("include");
        assertEquals(override, props(def(s, "override")));
        assertEquals(Set.of("include", "steps"), props(def(s, "files")));
        for (String d : List.of(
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
                "groovy",
                "imports",
                "linter",
                "override",
                "files"
        )) {
            assertEquals(Boolean.FALSE, def(s, d).get("additionalProperties"), d + " takes no other keys");
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void theSchemaHasEveryStepWithItsOptions() throws IOException {
        Map<String, Object> s = schema();
        List<Object> forms = (List<Object>) def(s, "step").get("anyOf");
        assertEquals(
                new TreeSet<>(SpotlessSteps.STEPS.keySet()),
                new TreeSet<>((List<String>) map(forms.getFirst()).get("enum"))
        );
        Set<String> versioned = new TreeSet<>(SpotlessSteps.STEPS.keySet());
        versioned.removeAll(SpotlessSteps.NO_VERSION);
        assertEquals(
                "^(" + String.join("|", versioned) + ")@\\S+$",
                sortedPattern((String) map(forms.get(1)).get("pattern"))
        );
        Set<String> refs = new TreeSet<>();
        for (Object f : forms.subList(2, forms.size())) refs.add((String) map(f).get("$ref"));
        Set<String> want = new TreeSet<>();
        for (Map.Entry<String, Set<String>> st : SpotlessSteps.STEPS.entrySet()) {
            want.add("#/definitions/step." + st.getKey());
            Set<String> options = new TreeSet<>(st.getValue());
            options.add("step");
            if (!SpotlessSteps.NO_VERSION.contains(st.getKey())) options.add("version");
            Map<String, Object> d = def(s, "step." + st.getKey());
            assertEquals(options, props(d), st.getKey());
            assertEquals(Boolean.FALSE, d.get("additionalProperties"), st.getKey());
            assertEquals(st.getKey(), map(map(d.get("properties")).get("step")).get("const"));
        }
        assertEquals(want, refs);
    }

    private static String sortedPattern(String p) {
        Matcher m = Pattern.compile("\\^\\((.*)\\)(.*)").matcher(p);
        assertTrue(m.matches(), p);
        return "^(" + String.join("|", new TreeSet<>(List.of(m.group(1).split("\\|")))) + ")" + m.group(2);
    }

    @Test
    void theSchemaHasEveryBuiltInRuleInItsCategory() throws IOException {
        Map<String, Object> s = schema();
        Map<String, Set<String>> want = new LinkedHashMap<>();
        for (Lint l : Registry.builtins().rules.all())
            want.computeIfAbsent(l.category(), c -> new TreeSet<>()).add(l.id());
        Map<String, Set<String>> got = new LinkedHashMap<>();
        for (String c : map(def(s, "rules").get("properties")).keySet()) got.put(c, props(def(s, "rules." + c)));
        assertEquals(want, got);
    }

    @Test
    void theReadmesExamplesAndOwnConfigAreValid() throws IOException {
        Map<String, Object> schema = schema();
        String readme = Files.readString(Path.of("README.md"));
        assertTrue(
                readme.contains("\"$schema\": \"" + schema.get("$id") + "\""),
                "the README's example names the schema"
        );
        Matcher m = Pattern.compile("```jsonc\\n(.*?)```", Pattern.DOTALL).matcher(readme);
        List<String> examples = new ArrayList<>();
        while (m.find()) examples.add(m.group(1).strip().startsWith("\"") ? "{" + m.group(1) + "}" : m.group(1));
        assertTrue(examples.size() >= 4, "the README's jsonc examples");
        String own = Files.readString(Path.of(Config.FILE));
        examples.add(own);
        assertEquals(
                SCHEMA.toString(),
                Json.object(own, Config.FILE).get("$schema"),
                "jpm-format.jsonc names the schema"
        );
        Files.createDirectories(dir.resolve("config"));
        Files.writeString(dir.resolve("config/format.jsonc"), "{}");
        Files.writeString(dir.resolve("LICENSE_HEADER"), "/* (c) */");
        Registry registry = Registry.builtinsAnd(List.of(new Custom("MyRule")));
        for (String e : examples) {
            Map<String, Object> config = Json.object(e, "README.md");
            assertEquals(List.of(), validate(schema, schema, config, ""), e);
            Config.of(dir, config, registry.rules).settings("src/A.java");
        }
    }

    @Test
    void theSchemaAndTheCodeRejectTheSame() throws IOException {
        Map<String, Object> schema = schema();
        Registry registry = Registry.builtins();
        for (String bad : List.of(
                "{ \"formatter\": {} }",
                "{ \"java\": { \"lineWidth\": 10 } }",
                "{ \"java\": { \"tabs\": true } }",
                "{ \"java\": { \"style\": \"prettier\" } }",
                "{ \"java\": { \"licenseHeader\": \"/* Copyright */\" } }",
                "{ \"java\": { \"licenseHeader\": \"// Copyright\" } }",
                "{ \"java\": { \"licenseHeader\": \"a */ b\" } }",
                "{ \"java\": { \"licenseHeader\": \" \" } }",
                "{ \"default\": { \"style\": \"keep\" } }",
                "{ \"yaml\": { \"maxBlankLines\": 1 } }",
                "{ \"imports\": { \"groups\": [1] } }",
                "{ \"linter\": { \"rules\": { \"style\": { \"UnusedImport\": \"loud\" } } } }",
                "{ \"overrides\": [{ \"java\": {} }] }",
                "{ \"overrides\": [{ \"include\": [\"a\"], \"ignore\": [\"b\"] }] }",
                "{ \"files\": [{ \"include\": [\"*.kt\"] }] }",
                "{ \"files\": [{ \"include\": [\"*.kt\"], \"steps\": [\"kotlinfmt\"] }] }",
                "{ \"files\": [{ \"include\": [\"*.kt\"], \"steps\": [\"trimTrailingWhitespace@1\"] }] }",
                "{ \"files\": [{ \"include\": [\"*.json\"], \"steps\": [{ \"step\": \"jsonSimple\", \"width\": 2 }] }] "
                        + "}"
        )) {
            Map<String, Object> config = Json.object(bad, "test");
            assertFalse(validate(schema, schema, config, "").isEmpty(), "the schema accepts " + bad);
            assertThrows(FormatException.class, () -> {
                Config c = Config.of(dir, config, registry.rules);
                c.settings("A.java");
            }, "the code accepts " + bad);
        }
    }

    @Test
    void theValidatorKnowsEveryKeywordTheSchemaUses() throws IOException {
        List<String> unknown = new ArrayList<>();
        keywords(schema(), "", unknown);
        assertEquals(List.of(), unknown);
    }

    private static final Set<String> KEYWORDS = Set.of(
            "$ref",
            "allOf",
            "anyOf",
            "type",
            "enum",
            "const",
            "pattern",
            "minLength",
            "minimum",
            "maximum",
            "properties",
            "additionalProperties",
            "propertyNames",
            "required",
            "items",
            "minItems"
    );
    private static final Set<String> ANNOTATIONS = Set.of(
            "$schema", "$id", "title", "description", "default", "definitions"
    );

    private static void keywords(Map<String, Object> s, String at, List<String> unknown) {
        if (s.containsKey("$ref") && s.size() > 1)
            unknown.add(at + ": $ref with other keywords, which draft-07 ignores");
        for (Map.Entry<String, Object> e : s.entrySet()) {
            String k = e.getKey();
            if (!KEYWORDS.contains(k) && !ANNOTATIONS.contains(k)) unknown.add(at + "/" + k);
            switch (k) {
                case "properties", "definitions" -> {
                    for (Map.Entry<String, Object> p : map(e.getValue()).entrySet())
                        keywords(map(p.getValue()), at + "/" + k + "/" + p.getKey(), unknown);
                }
                case "allOf", "anyOf" -> {
                    for (Object o : (List<?>) e.getValue()) keywords(map(o), at + "/" + k, unknown);
                }
                case "items", "propertyNames" -> keywords(map(e.getValue()), at + "/" + k, unknown);
                case "additionalProperties" -> {
                    if (e.getValue() instanceof Map<?, ?> m) keywords(map(m), at + "/" + k, unknown);
                }
                default -> {
                }
            }
        }
    }

    /**
     * The errors of {@code v} by the subset of JSON Schema (draft-07) the schema uses.
     */
    @SuppressWarnings("unchecked")
    static List<String> validate(Map<String, Object> root, Map<String, Object> s, Object v, String at) {
        List<String> errors = new ArrayList<>();
        if (s.get("$ref") instanceof String ref) {
            return validate(
                    root,
                    map(map(root.get("definitions")).get(ref.substring("#/definitions/".length()))),
                    v,
                    at
            );
        }
        if (s.containsKey("allOf")) {
            for (Object o : (List<Object>) s.get("allOf")) errors.addAll(validate(root, map(o), v, at));
        }
        if (s.containsKey("anyOf")) {
            boolean any = false;
            for (Object o : (List<Object>) s.get("anyOf")) any |= validate(root, map(o), v, at).isEmpty();
            if (!any) errors.add(at + ": matches none of anyOf");
        }
        if (s.containsKey("type")) {
            Object t = s.get("type");
            boolean ok = false;
            for (Object one : t instanceof List<?> l ? l : List.of(t)) ok |= type((String) one, v);
            if (!ok) return List.of(at + ": not " + t);
        }
        if (s.containsKey("enum") && !((List<Object>) s.get("enum")).contains(v))
            errors.add(at + ": not one of " + s.get("enum"));
        if (s.containsKey("const") && !s.get("const").equals(v)) errors.add(at + ": not " + s.get("const"));
        if (v instanceof String str) {
            if (s.get("pattern") instanceof String p && !Pattern.compile(p).matcher(str).find())
                errors.add(at + ": does not match " + p);
            if (s.get("minLength") instanceof Number n && str.length() < n.intValue()) errors.add(at + ": too short");
        }
        if (v instanceof Number n) {
            if (s.get("minimum") instanceof Number min && n.doubleValue() < min.doubleValue())
                errors.add(at + ": below " + min);
            if (s.get("maximum") instanceof Number max && n.doubleValue() > max.doubleValue())
                errors.add(at + ": above " + max);
        }
        if (v instanceof List<?> list) {
            if (s.get("minItems") instanceof Number n && list.size() < n.intValue())
                errors.add(at + ": fewer than " + n + " items");
            if (s.get("items") instanceof Map<?, ?> items) {
                for (int i = 0; i < list.size(); i++)
                    errors.addAll(validate(root, map(items), list.get(i), at + "/" + i));
            }
        }
        if (v instanceof Map<?, ?> m) {
            Map<String, Object> o = map(m);
            for (Object r : (List<Object>) s.getOrDefault("required", List.of())) {
                if (!o.containsKey(r)) errors.add(at + ": needs " + r);
            }
            Map<String, Object> properties = map(s.getOrDefault("properties", Map.of()));
            for (Map.Entry<String, Object> e : o.entrySet()) {
                String p = at + "/" + e.getKey();
                if (s.get("propertyNames") instanceof Map<?, ?> names)
                    errors.addAll(validate(root, map(names), e.getKey(), p));
                if (properties.containsKey(e.getKey()))
                    errors.addAll(validate(root, map(properties.get(e.getKey())), e.getValue(), p));
                else if (Boolean.FALSE.equals(s.get("additionalProperties"))) errors.add(p + ": unknown key");
                else if (s.get("additionalProperties") instanceof Map<?, ?> more)
                    errors.addAll(validate(root, map(more), e.getValue(), p));
            }
        }
        return errors;
    }

    private static boolean type(String t, Object v) {
        return switch (t) {
            case "object" -> v instanceof Map;
            case "array" -> v instanceof List;
            case "string" -> v instanceof String;
            case "boolean" -> v instanceof Boolean;
            case "integer" -> v instanceof Long || v instanceof Integer;
            case "number" -> v instanceof Number;
            default -> throw new AssertionError("unknown type " + t);
        };
    }

    private record Custom(String id) implements Lint {
        @Override
        public void check(Context ctx) {
        }
    }
}
