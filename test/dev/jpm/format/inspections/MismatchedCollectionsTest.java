package dev.jpm.format.inspections;

import dev.jpm.format.api.Finding;
import dev.jpm.format.api.RuleTester;
import org.junit.jupiter.api.Test;

import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;
import java.io.StringWriter;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * {@link MismatchedCollections}: what it reports, and above all what it leaves alone.
 */
class MismatchedCollectionsTest {
    private static final String FILLED = "x: updated, but never queried";
    private static final String READ = "x: queried, but never updated";

    /**
     * What is reported in {@code source}, as {@code name: what}. The source has to compile.
     */
    private static List<String> check(String source) {
        String in = "import java.util.*;\nimport java.util.concurrent.*;\nimport java.util.function.*;\n" + source;
        assertCompiles(in);
        List<String> out = new ArrayList<>();
        for (Finding f : RuleTester.of(new MismatchedCollections()).withTypes().check(in)) {
            assertEquals("MismatchedCollectionQueryUpdate", f.rule(), f::brief);
            out.add(in.substring(f.start(), f.end()) + ": " + f.message().replaceFirst(".* are ", ""));
        }
        return out;
    }

    private static void assertCompiles(String source) {
        JavaFileObject file = new SimpleJavaFileObject(URI.create("mem:///A.java"), JavaFileObject.Kind.SOURCE) {
            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                return source;
            }
        };
        StringWriter errors = new StringWriter();
        List<String> options = List.of("-proc:none", "-nowarn", "-XDshould-stop.ifNoError=FLOW");
        ToolProvider.getSystemJavaCompiler()
                .getTask(errors, null, null, options, null, List.of(file))
                .call();
        assertFalse(errors.toString().contains("error:"), () -> source + errors);
    }

    private static void reports(String expected, String... sources) {
        for (String s : sources) assertEquals(List.of(expected), check(s), s);
    }

    private static void silent(String... sources) {
        for (String s : sources) assertEquals(List.of(), check(s), s);
    }

    /**
     * The statements in a method with a few things to use.
     */
    private static String body(String statements) {
        return """
                class A {
                    static <T> T id(T t) { return t; }
                    static void run(Runnable r) { r.run(); }
                    Object f(String s, List<String> other, Map<String, String> map, boolean b) throws Exception {
                        if (map != null) {
                            %s
                        }
                        return null;
                    }
                }
                """.formatted(
                statements
        );
    }

    private static String field(String members) {
        return "class A {\n" + members + "\n}\n";
    }

    @Test
    void localsThatAreOnlyFilled() {
        for (String s : List.of(
                "List<String> x = new ArrayList<>(); x.add(s);",
                "var x = new ArrayList<String>(16); x.add(s); x.clear();",
                "final Collection<String> x = new TreeSet<>(Comparator.reverseOrder()); x.addAll(other);",
                "List<String> x = new ArrayList<>(other); x.remove(s);",
                "List<String> x; x = new ArrayList<>(); x.add(s);",
                "List<String> x = null; if (b) x = new LinkedList<>(); x.add(s);",
                "List<String> x = new ArrayList<>(); (x).add(s);",
                "Deque<String> x = new ArrayDeque<>(); x.push(s); x.pop();",
                "Map<String, String> x = new HashMap<>(); x.put(s, s); x.putIfAbsent(s, s); x.remove(s);",
                "Map<String, Integer> x = new TreeMap<>(); x.merge(s, 1, Integer::sum);",
                "Map<String, String> x = new HashMap<>(map); x.keySet().remove(s); x.values().removeAll(other);",
                "List<String> x = new ArrayList<>(other); x.subList(0, 1).clear();",
                "List<String> x = new ArrayList<>(); other.forEach(o -> x.add(o));",
                "List<String> x = new ArrayList<>(); run(() -> x.add(s));",
                "List<String> x = new ArrayList<>(); other.forEach(o -> { x.add(o); });",
                "List<String> x = Collections.synchronizedList(new ArrayList<>()); x.add(s);",
                "Set<String> x = ConcurrentHashMap.newKeySet(); x.add(s);",
                "Set<String> x = Collections.newSetFromMap(new IdentityHashMap<>()); x.add(s);",
                "EnumSet<TimeUnit> x = EnumSet.allOf(TimeUnit.class); x.remove(TimeUnit.DAYS);",
                "List<String> x = new ArrayList<>(); for (String o : other) if (b) x.add(o); else x.add(s);",
                "List<String> x = new ArrayList<>(); switch (s) { case \"a\" -> x.add(s); default -> x.clear(); }"
        ))
            reports(FILLED, body(s));
    }

    @Test
    void localsThatAreOnlyRead() {
        for (String s : List.of(
                "List<String> x = new ArrayList<>(); for (String o : x) System.out.println(o);",
                "List<String> x = new ArrayList<>(10); return x.size();",
                "Map<TimeUnit, String> x = new EnumMap<>(TimeUnit.class); return x.get(TimeUnit.DAYS);",
                "Map<String, String> x = new HashMap<>(); for (var e : x.entrySet()) System.out.println(e);",
                "Map<String, String> x = new HashMap<>(); return x.keySet();",
                "Map<String, List<String>> x = new HashMap<>(); x.get(s).add(s);",
                "Set<String> x = new HashSet<>(); if (x.contains(s)) x.remove(s);",
                "List<String> x = new ArrayList<>(); x.removeIf(String::isEmpty);",
                "Deque<String> x = new ArrayDeque<>(); while (!x.isEmpty()) System.out.println(x.pop());",
                "List<String> x = new ArrayList<>(); return x.stream().toList();",
                "List<String> x = new ArrayList<>(); for (String o : x.reversed()) System.out.println(o);",
                "List<String> x = new ArrayList<>(); return new Object() { int n() { return x.size(); } };"
        ))
            reports(READ, body(s));
    }

    @Test
    void updatesWhoseResultIsUsedRead() {
        for (String s : List.of(
                "Set<String> x = new HashSet<>(); if (x.add(s)) return s;",
                "Set<String> x = new HashSet<>(); return other.stream().filter(o -> x.add(o)).count();",
                "Set<String> x = new HashSet<>(); Predicate<String> p = o -> x.add(o); return p;",
                "Set<String> x = new HashSet<>(); boolean y = x.add(s); return y;",
                "Map<String, String> x = new HashMap<>(); return x.put(s, s) != null ? s : null;",
                "Map<String, String> x = new HashMap<>(); String o = x.putIfAbsent(s, s); return o;",
                "Map<String, List<String>> x = new HashMap<>(); x.computeIfAbsent(s, k -> new ArrayList<>()).add(s);",
                "Map<String, String> x = new HashMap<>(); x.computeIfAbsent(s, k -> { run(() -> {}); return k; });",
                "Map<String, String> x = new HashMap<>(); x.compute(s, (k, o) -> { System.out.println(o); return k; "
                        + "});",
                "Map<String, String> x = new HashMap<>(); x.merge(s, s, (o, n) -> { System.out.println(o); return n; "
                        + "});",
                "Deque<String> x = new ArrayDeque<>(); x.push(s); return x.pop();",
                "List<String> x = new ArrayList<>(other); x.removeIf(o -> { System.out.println(o); return true; });",
                "List<String> x = new ArrayList<>(other); x.replaceAll(o -> { System.out.println(o); return o; });",
                "List<String> x = new ArrayList<>(); x.add(s); x.forEach(System.out::println);",
                "Object y = switch (s) { case \"a\" -> { Set<String> x = new HashSet<>(); yield x.add(s); } default -> "
                        + "1; };",
                "List<String> x = new ArrayList<>(); for (x.add(s); b; x.add(s)) if (x.size() > 3) break;"
        ))
            silent(body(s));
    }

    @Test
    void whatGoesElsewhereIsLeftAlone() {
        for (String use : List.of(
                "id(x);",
                "return x;",
                "List<String> y = x; y.add(s);",
                "Object[] y = {x};",
                "Object y = b ? x : other;",
                "Object y = (Collection<String>) x;",
                "((List<String>) x).add(s);",
                "(b ? x : other).add(s);",
                "synchronized (x) { x.add(s); }",
                "if (x == other) x.add(s);",
                "if (x.equals(other)) x.add(s);",
                "if (other.equals(x)) x.size();",
                "String y = \"\" + x;",
                "if (x instanceof RandomAccess) x.add(s);",
                "other.forEach(x::add);",
                "Supplier<Integer> y = x::size;",
                "x.addAll(x);",
                "Collections.addAll(x, s); x.size();",
                "Collections.sort(x);",
                "List<String> y = Collections.unmodifiableList(x); x.add(s);",
                "Runnable y = () -> id(x);",
                "Supplier<List<String>> y = () -> x;",
                "ListIterator<String> y = x.listIterator(); y.add(s);",
                "List<String> y = x.subList(0, 0); y.add(s); x.size();",
                "x.reversed().add(s); x.size();",
                "List<String> y = x.reversed(); y.add(s); x.size();",
                "Object y = new Object() { List<String> z = x; };",
                "List<String> y; y = x = new ArrayList<>(); y.add(s); x.size();",
                "Object y = switch (s) { case \"a\" -> x; default -> null; };",
                "assert x != null; x.add(s);"
        ))
            silent(body((use.contains("Runnable y") || use.contains("Supplier") || use.contains("new Object")
                    ? "final "
                    : "") + "List<String> x = new ArrayList<>(); " + use));
        silent(
                body("ConcurrentHashMap<String, String> x = new ConcurrentHashMap<>(); x.keySet(s).add(s); x.size();"),
                body("ConcurrentHashMap<String, String> x = new ConcurrentHashMap<>(); Set<String> k = x.keySet(s);")
        );
    }

    @Test
    void whatSomethingElseMadeIsLeftAlone() {
        for (String s : List.of(
                "List<String> x = other; x.add(s);",
                "List<String> x = id(other); x.add(s);",
                "List<String> x = new ArrayList<>(); if (b) x = other; x.add(s);",
                "List<String> x = b ? other : new ArrayList<>(); x.add(s);",
                "List<String> x = List.of(); return x.size();",
                "List<String> x = Collections.emptyList(); return x.size();",
                "List<String> x = List.of(s); for (String o : x) System.out.println(o);",
                "List<String> x = new ArrayList<>(other); return x.size();",
                "List<String> x = new ArrayList<>(); if (b) x = new ArrayList<>(other); return x.size();",
                "List<String> x = other.stream().toList(); return x.size();",
                "List<String> x = new ArrayList<>() {{ add(\"a\"); }}; return x.size();",
                "Map<String, String> x = new LinkedHashMap<>() { protected boolean removeEldestEntry(Map.Entry<String, "
                        + "String> e) {"
                        + " System.out.println(e); return true; } }; x.put(s, s);",
                "class L extends ArrayList<String> {} List<String> x = new L(); x.add(s);",
                "class L extends ArrayList<String> {} L x = new L(); return x.size();",
                "EnumSet<TimeUnit> x = EnumSet.allOf(TimeUnit.class); return x.size();",
                "Properties x = new Properties(); x.load(new java.io.StringReader(s)); return x.get(s);",
                "BlockingQueue<String> x = new ArrayBlockingQueue<>(1); x.put(s);",
                "Queue<String> x = new LinkedBlockingQueue<>(); x.add(s);"
        ))
            silent(body(s));
        silent(
                "class A { void f(List<String> x) { x.add(\"\"); } }",
                "class A { void f(List<List<String>> l) { for (List<String> x : l) x.add(\"\"); } }",
                "class A { void f(Object o) { if (o instanceof ArrayList<?> x) x.clear(); } }",
                "class A { Consumer<List<String>> c = x -> x.add(\"\"); }"
        );
    }

    @Test
    void whatIsNeverMentionedIsLeftToOtherRules() {
        silent(
                body("List<String> x = new ArrayList<>();"),
                body("List<String> x; x = new ArrayList<>();"),
                field("private final List<String> x = new ArrayList<>();"),
                body("List<String> ignored = new ArrayList<>(); ignored.add(s);")
        );
    }

    @Test
    void fieldsAreFollowedThroughTheFile() {
        reports(
                FILLED,
                field("private final List<String> x = new ArrayList<>(); void f() { x.add(\"\"); }"),
                field("private List<String> x; A() { this.x = new ArrayList<>(); } void f() { this.x.add(\"\"); }"),
                field("private static final Set<String> x = new HashSet<>(); static { A.x.add(\"\"); }"),
                field("private final List<String> x = new ArrayList<>(); class B { void f() { A.this.x.add(\"\"); } }"),
                field("@Deprecated @SuppressWarnings(\"FieldCanBeLocal\") private final List<String> x = new "
                        + "ArrayList<>();"
                        + " void f() { x.add(\"\"); }"),
                "enum E { P; private final List<String> x = new ArrayList<>(); void f() { x.add(\"\"); } }",
                "record R(int a) { private static final List<String> x = new ArrayList<>(); void f() { x.add(\"\"); } "
                        + "}",
                "class A<T> { private final List<T> x = new ArrayList<>(); void f(A<String> o) { o.x.add(\"\"); } }"
        );
        reports(
                READ,
                field("private final Map<String, String> x = new HashMap<>(); String f(String k) { return x.get(k); }"),
                field("private static Map<String, String> x = new HashMap<>(); String f(String k) { return x.get(k); "
                        + "}"),
                field("private Map<String, String> x; void f() { x = new HashMap<>(); } String g(String k) { return "
                        + "x.get(k); }")
        );
        silent(
                field("private final List<String> x = new ArrayList<>(); void f() { x.add(\"\"); }"
                        + " class B { int g() { return x.size(); } }"),
                field("private final List<String> x = new ArrayList<>(); void f() { x.add(\"\"); }"
                        + " static class B { int g(A a) { return a.x.size(); } }"),
                field("static class B { private final List<String> x = new ArrayList<>(); void f() { x.add(\"\"); } }"
                        + " List<String> g(B b) { return b.x; }"),
                field("private final List<String> x = new ArrayList<>(); int f() { return x.size(); }"
                        + " Object g() { return new Object() { void h() { x.add(\"\"); } }; }"),
                "class A<T> { private final List<T> x = new ArrayList<>(); void f(T t) { x.add(t); } int g(A<String> "
                        + "o) { return o.x.size(); } }",
                field("private List<String> x = new ArrayList<>(); void f() { x.add(\"\"); } void set(List<String> "
                        + "l) { x = l; }"),
                field("private final List<String> x; A(List<String> l) { x = l; } void f() { x.add(\"\"); }"),
                field("List<String> x = new ArrayList<>(); void f() { x.add(\"\"); }"),
                field("protected final List<String> x = new ArrayList<>(); int f() { return x.size(); }")
        );
    }

    @Test
    void fieldsOtherCodeMayUseAreLeftAlone() {
        String filled = "private final List<String> x = new ArrayList<>(); void f() { x.add(\"\"); }";
        silent(
                "@interface Inject {} " + field("@Inject " + filled),
                "@interface Entity {} @Entity " + field(filled),
                "@interface Entity {} @Entity class O { static " + field(filled) + "}",
                "@interface Named {} " + field("@Named String name; " + filled),
                field("@SuppressWarnings(\"unused\") " + filled),
                "class A implements java.io.Serializable {" + filled + "}",
                "class A extends Exception {" + filled + "}",
                field(filled + " static A load(Function<Class<?>, Object> json) { return (A) json.apply(A.class); }"),
                field(filled + " private String name; A(String n) { name = n; }"),
                field(filled + " private int max = 3; int max() { return max; }"),
                field(filled + " static Object g() throws Exception { return A.class.getDeclaredField(\"x\"); }"),
                field("private List<String> x = new ArrayList<>(); boolean f(String s) { return x.contains(s); }")
        );
        reports(
                FILLED,
                "class A implements java.io.Serializable { private final transient List<String> x = new ArrayList<>();"
                        + " void f() { x.add(\"\"); } }",
                "class A { static Object getLogger(Class<?> c) { return c; } static final Object LOG = "
                        + "getLogger(A.class);" + filled + "}",
                field(filled + " private int n; int g() { n = 1; return n; }")
        );
    }

    @Test
    void whatKeepsObjectsAliveForWeakReferencesIsLeftAlone() {
        silent(field("private static final Set<java.lang.ref.WeakReference<A>> x = new HashSet<>();"
                + " void f(java.lang.ref.WeakReference<A> r) { x.add(r); }"));
        silent("import java.lang.ref.WeakReference;\n"
                + field("private final List<Object> x = new ArrayList<>();"
                        + " WeakReference<Object> f(Object o) { x.add(o); return new WeakReference<>(o); }"));
    }

    @Test
    void suppressedAsInIntelliJ() {
        silent(
                field("@SuppressWarnings(\"MismatchedCollectionQueryUpdate\") private final List<String> x = new "
                        + "ArrayList<>();"
                        + " void f() { x.add(\"\"); }"),
                body("""
                        //noinspection MismatchedCollectionQueryUpdate
                        List<String> x = new ArrayList<>();
                        x.add(s);""")
        );
    }
}
