package dev.jpm.format.inspections;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The inspections of {@link Shorthands} and {@link Mistakes}: cases as in {@link InspectionsTest}, and what the fixes write.
 */
class ShorthandsAndMistakesTest {
    static final Map<String, String> CASES = new LinkedHashMap<>();

    static {
        CASES.put("SimplifiableBooleanExpression", """
                typed:class A { boolean f(boolean a, boolean b, Boolean c, int i) { boolean r = »!(a ^ b); r = !(a ^ c); r = !(i > 1); r = »a && b || !a; r = »!a || a && b;
                    r = a && b || !b; r = g() && b || !g(); return a || !a && b; } boolean g() { return true; } }""");
        CASES.put("ExcessiveRangeCheck", """
                typed:class A { boolean f(int x, int y, double d, long l) { boolean r = »x > 2 && x < 4; r = »x < 3 || x > 3; r = »3 <= x && x <= 3; r = »l > 0 && l < 2;
                    r = x > 2 && x < 5; r = x > 2 && y < 4; r = d > 2 && d < 4; r = x < 4 && x < 5; r = x > 4 && x < 2; r = x > 2 || x < 4; return x == 3; } }""");
        CASES.put("RedundantLengthCheck", """
                typed:class A { void f(String[] a, String[] b) { if »(a.length > 0) { for (String s : a) g(s); } if »(a.length != 0) for (String s : a) g(s); if (a.length > 1) for (String s : a) g(s);
                    if (a.length > 0) for (String s : b) g(s); if (a.length > 0) { for (String s : a) g(s); } else { g(""); } if (a.length > 0) { g(""); for (String s : a) g(s); } } void g(String s) {} }""");
        CASES.put("ExcessiveLambdaUsage", """
                typed:import java.util.*;
                class A { static final String NONE = "none"; void f(Optional<String> o, String s) { g(o.orElseGet(»() -> "")); g(o.orElseGet(»() -> NONE)); g(o.orElseGet(() -> s)); g(o.orElseGet(() -> null));
                    g(Objects.requireNonNull(s, »() -> "s")); g(Objects.requireNonNullElseGet(s, »() -> "s")); g(Objects.requireNonNull(s, () -> "s" + s)); g(o.orElseGet(this::toString)); } void g(String s) {} }""");
        CASES.put("ThrowableSupplierOnlyThrowException", """
                typed:import java.util.*;
                class A { String f(Optional<String> o) { o.orElseThrow(() -> new IllegalStateException()); o.orElseThrow(() -> { System.gc(); throw new IllegalStateException(); });
                    return o.orElseThrow(»() -> { throw new IllegalStateException("a"); }); } }""");
        CASES.put("RedundantUnmodifiable", """
                typed:import java.util.*; import java.util.stream.*;
                class A { void f(List<String> l, Stream<String> s) { List<String> r = »Collections.unmodifiableList(List.of("a")); r = »Collections.unmodifiableList(s.toList()); r = Collections.unmodifiableList(l);
                    r = »Collections.unmodifiableList(List.copyOf(l)); r = Collections.unmodifiableList(new ArrayList<>(l)); Collection<String> c = Collections.unmodifiableCollection(List.of("a"));
                    r = Collections.unmodifiableList(s.collect(Collectors.toList())); r = Collections.unmodifiableList(Arrays.asList("a")); Map<String, String> m = »Collections.unmodifiableMap(Collections.emptyMap()); } }""");
        CASES.put("RedundantComparatorComparing", """
                typed:import java.util.*;
                class A { void f(Comparator<String> c, List<String> l) { c = c.thenComparing(»Comparator.comparing(String::length)); c = c.thenComparing(»Comparator.comparingInt(String::length)); c = c.thenComparing(c);
                    Comparator<Map.Entry<String, Integer>> e = »Comparator.comparing(Map.Entry::getKey); c = Comparator.comparing(String::length); String s = »Collections.max(l, Comparator.reverseOrder());
                    s = Collections.max(l, c); c = c.thenComparing(Comparator.naturalOrder()); } }""");
        CASES.put("RedundantFileCreation", """
                typed:import java.io.*;
                class A { void f(String s, File d) throws IOException { new FileInputStream(»new File("a")).close(); new FileWriter(»new File(s), true).close(); new FileReader(new File(d, s)).close(); new FileReader(d).close();
                    new PrintStream(»new File(s)).close(); new ProcessBuilder().directory(new File(s)); } }""");
        CASES.put("RedundantJavaTimeOperations", """
                typed:import java.time.*;
                class A { boolean f(LocalDate a, LocalDate b, OffsetDateTime o, String s) { boolean r = »a.compareTo(b) > 0; r = »a.compareTo(b) >= 0; r = »a.compareTo(b) == 0; r = o.compareTo(o) > 0;
                    r = s.compareTo("a") > 0; r = a.compareTo(b) > 1; return a.isAfter(b); } }""");
        CASES.put("BigDecimalLegacyMethod", """
                typed:import java.math.*;
                class A { void f(BigDecimal a, int mode) { a.setScale(2, »BigDecimal.ROUND_UP); a.divide(a, »BigDecimal.ROUND_HALF_UP); a.divide(a, 2, »BigDecimal.ROUND_DOWN); a.setScale(2, RoundingMode.UP); a.setScale(2, mode); } }""");
        CASES.put("UseHashCodeMethodInspection", """
                typed:class A { int f(long x, long y, int i) { return »(int) (x ^ (x >>> 32)) + »(int) ((y >>> 32) ^ y) + (int) (x ^ (y >>> 32)) + (int) (x ^ (x >>> 16)) + (int) (x ^ (x >> 32)); } }""");
        CASES.put("Java8MapForEach", """
                typed:import java.util.*;
                class A { void f(Map<String, Integer> m, Set<Map.Entry<String, Integer>> s) { »m.entrySet().forEach(e -> g(e.getKey(), e.getValue())); m.entrySet().forEach(e -> h(e)); s.forEach(e -> g(e.getKey(), 1));
                    m.entrySet().forEach(e -> { e.setValue(1); g(e.getKey(), 1); }); »m.entrySet().forEach(e -> { g(e.getKey(), 1); }); m.entrySet().forEach(e -> g("", 1)); } void g(String s, int i) {} void h(Object o) {} }""");
        CASES.put("ExplicitArrayFilling", """
                typed:class A { int n; void f(int[] a, byte[] b, String[] s, String x) { »for (int i = 0; i < a.length; i++) a[i] = -1; »for (int i = 0; i < b.length; i++) { b[i] = 1; } »for (int i = 0; i < s.length; i++) s[i] = x;
                    for (int i = 0; i < a.length; i++) a[i] = i; for (int i = 1; i < a.length; i++) a[i] = 0; for (int i = 0; i < a.length; i++) a[i] = g(); for (int i = 0; i < b.length; i++) a[i] = 0; for (int i = 0; i < a.length; i++) a[i] = n; } int g() { return n++; } }""");
        CASES.put("MappingBeforeCount", """
                typed:import java.util.*; import java.util.stream.*;
                class A { long f(List<String> l, IntStream n) { return »l.stream().map(String::trim).count() + »n.boxed().count() + l.stream().filter(String::isEmpty).count() + l.stream().map(s -> { g(); return s; }).count()
                    + l.stream().map(String::trim).distinct().count(); } void g() {} }""");
        CASES.put("UsingRandomNextDoubleForRandomInteger", """
                typed:import java.util.*;
                class A { int f(Random r, int n, double d) { return »(int) (r.nextDouble() * n) + »(int) (d * r.nextDouble()) + (int) (r.nextDouble() + n) + r.nextInt(n); } }""");
        CASES.put("StringConcatenationInsideStringBufferAppend", """
                typed:class A { static final String C = "c"; void f(StringBuilder b, StringBuffer c, String s, int i, char[] cs) { b.append(»"a" + s); c.append(»i + 1 + s); b.append("a" + C); b.append(s); b.append(i + 1);
                    b.append("a" + b); b.append("a").append(»s + i).append("b"); b.append("a" + cs); b.append("a" + null + s); } }""");
        CASES.put("NullThrown", """
                class A { void f(int i, RuntimeException e) { if (i > 0) throw »null; throw e; } }""");
        CASES.put("CovariantEquals", """
                class A { public boolean »equals(A a) { return true; } static class B { public boolean equals(B b) { return true; } public boolean equals(Object o) { return true; } }
                  static class C { static boolean equals(C c) { return true; } boolean equals(C c, C d) { return true; } } }""");
        CASES.put("ClassExplicitlyAnnotation", """
                typed:class A implements »Deprecated, Runnable { public void run() {} public Class<? extends java.lang.annotation.Annotation> annotationType() { return null; } public String since() { return ""; } public boolean forRemoval() { return false; } }
                @interface B {} interface C extends »B {} class AnnotationLiteral {} class D extends AnnotationLiteral implements B { public Class<? extends java.lang.annotation.Annotation> annotationType() { return null; } }""");
        CASES.put("EscapedSpace", """
                class A { String a = "a»\\s+", b = "\\\\s+", c = "\\s\\s", d = \"""
                    a\\s
                    b»\\sc
                    \"""; char e = '»\\s', f = ' '; }""");
        CASES.put("NegativeIntConstantInLongContext", """
                typed:class A { long f(long x, int i) { long a = »0xFFFFFFFF; a = »0x80000000; a = 0x7FFFFFFF; a = 0xFFFFFFFFL; int b = 0xFFFFFFFF; b = i & 0xFF000000; g(»0xFFFFFFFF, 0xFFFFFFFF); return x & »0xFFFFFFFF; } void g(long a, int b) {} }""");
        CASES.put("StringTokenizerDelimiter", """
                typed:import java.util.*;
                class A { void f(String s) { new StringTokenizer(s, »"\\n\\n"); StringTokenizer t = new StringTokenizer(s, ", "); t.nextToken(»"--"); t.nextToken("-"); } }""");
        CASES.put("UseOfIndexZeroInJDBCResultSet", """
                typed:import java.sql.*;
                class A { void f(ResultSet r, PreparedStatement p) throws SQLException { r.getString(»0); r.getString(1); r.updateInt(»0, 0); r.setFetchSize(0); p.setInt(»0, 1); p.setInt(1, 0); p.setMaxRows(0); } }""");
        CASES.put("ScheduledThreadPoolExecutorWithZeroCoreThreads", """
                typed:import java.util.concurrent.*;
                class A { void f(ThreadPoolExecutor t) { ScheduledThreadPoolExecutor e = new ScheduledThreadPoolExecutor(»0); e.setCorePoolSize(»0); e.setCorePoolSize(1); t.setCorePoolSize(0); } }""");
        CASES.put("ExternalizableWithoutPublicNoArgConstructor", """
                typed:import java.io.*;
                abstract class A implements Externalizable { public void writeExternal(ObjectOutput o) {} public void readExternal(ObjectInput i) {} }
                class »B extends A { B() {} } class C extends A { public C() {} } class »D extends A { public D(int i) {} } class E extends A { E() {} Object writeReplace() { return ""; } }""");
        CASES.put("SerializableRecordContainsIgnoredMembers", """
                typed:import java.io.*;
                record A(int a) implements Serializable { private static final ObjectStreamField[] »serialPersistentFields = {}; private void »writeObject(ObjectOutputStream o) {} private void »readObject(ObjectInputStream i) {} void readObject(String s) {} }
                record B(int a) { private void writeObject(ObjectOutputStream o) {} } class C implements Serializable { private void writeObject(ObjectOutputStream o) {} }""");
        CASES.put("EndlessStream", """
                typed:import java.util.*; import java.util.stream.*;
                class A { void f(List<String> l) { Stream.iterate(0, i -> i + 1).»toList(); IntStream.generate(() -> 1).map(i -> i).»sum(); Stream.iterate(0, i -> i + 1).limit(3).toList(); Stream.iterate(0, i -> i < 3, i -> i + 1).toList();
                    l.stream().toList(); Stream.iterate(0, i -> i + 1).takeWhile(i -> i < 3).toList(); Stream.iterate(0, i -> i + 1).findFirst(); } }""");
        CASES.put("SuspiciousTernaryOperatorInVarargsCall", """
                typed:class A { void f(boolean b, String[] a) { String.format("%s", »b ? a : "x"); String.format("%s", b ? a : null); String.format("%s", b ? "a" : "x"); String.format("%s", (Object[]) (b ? a : new String[0])); String.format("%s %s", "a", b ? "x" : a); } }""");
        CASES.put("SuspiciousArrayCast", """
                typed:class A<T> { Object f(Number[] n, Object o, Long[] l, java.util.List<String> s) { Object r = (»Long[]) n; r = (Number[]) l; r = (Long[]) o; r = (T[]) new Object[1]; r = (Number[]) n; return (String[]) s.toArray(); } }""");
        CASES.put("StaticInitializerReferencesSubClass", """
                typed:class A { static final A ONE = new »B(); static final A TWO = new C(); static final A THREE = new A(); static A four; static { four = new »B(); } static final Runnable R = () -> new B(); final A own = new B(); private static class C extends A {} }
                class B extends A {} interface I { I X = new J(); } class J implements I {}""");
        CASES.put("StaticMethodReferencedViaSubclass", """
                typed:class A { static void f() {} } class B extends A { static void g() {} void h() { »B.f(); A.f(); B.g(); f(); Runnable r = B::g; } }""");
        CASES.put("StaticFieldReferencedViaSubclass", """
                typed:class A { static int n; } class B extends A { static int m; int h() { Object o = B.class; return »B.n + A.n + B.m + n; } }""");
        CASES.put("InnerClassReferencedViaSubclass", """
                typed:class A { static class N {} class M {} } class B extends A { static class O {} Object h() { return new »B.N().toString() + new A.N() + new B.O(); } }""");
        CASES.put("DefaultAnnotationParam", """
                typed:@interface T { int n() default 0; long l() default 5; String value() default ""; Class<?> c() default Object.class; String[] a() default {}; Thread.State s() default Thread.State.NEW; int must(); }
                class A { @T(»n = 0, must = 0) void a() {} @T(must = 1, »l = 5, »c = Object.class) void b() {} @T(must = 1, »a = {}, »s = Thread.State.NEW, »value = "") void c() {} @T(must = 1, n = 1, a = "", c = A.class) void d() {}
                  @Deprecated»(since = "") void e() {} }""".replace("»(since", "(»since"));
    }

    @Test
    void fixesDoTheSame() {
        String head =
                "import java.io.*;\nimport java.math.*;\nimport java.time.*;\nimport java.util.*;\nimport "
                        + "java.util.stream.*;\n"
                        + "class A { static class P { static int n; } static class Q extends P {} void f(boolean a, "
                        + "boolean b, int x, long l, String s, String[] t, byte[] y, "
                        + "Optional<String> o, Map<String, Integer> m, List<String> i, StringBuilder q, BigDecimal d, "
                        + "LocalDate e, Random r) throws Exception { ";
        String[][] all = {
            {"SimplifiableBooleanExpression", "a = !(a ^ b);", "a = a == b;"},
            {"SimplifiableBooleanExpression", "a = b && !(a ^ x > 1);", "a = b && (a == (x > 1));"},
            {"SimplifiableBooleanExpression", "a = a && b || !a;", "a = !a || b;"},
            {"ExcessiveRangeCheck", "a = x > 2 && x < 4;", "a = x == 3;"},
            {"ExcessiveRangeCheck", "a = x < -1 || -1 < x;", "a = x != -1;"},
            {
                "RedundantLengthCheck", "if (t.length > 0) { for (String z : t) i.add(z); }",
                "for (String z : t) i.add(z);"
            },
            {"ExcessiveLambdaUsage", "s = o.orElseGet(() -> \"\");", "s = o.orElse(\"\");"},
            {
                "ExcessiveLambdaUsage", "s = Objects.requireNonNull(s, () -> \"s\");",
                "s = Objects.requireNonNull(s, \"s\");"
            },
            {
                "ThrowableSupplierOnlyThrowException", "o.orElseThrow(() -> { throw new Error(s); });",
                "o.orElseThrow(() -> new Error(s));"
            },
            {"RedundantUnmodifiable", "i = Collections.unmodifiableList(List.of(s));", "i = List.of(s);"},
            {
                "RedundantComparatorComparing",
                "i.sort(Comparator.<String>naturalOrder().thenComparing(Comparator.comparingInt(String::length)));",
                "i.sort(Comparator.<String>naturalOrder().thenComparingInt(String::length));"
            },
            {
                "RedundantComparatorComparing", "s = Collections.max(i, Comparator.reverseOrder());",
                "s = Collections.min(i);"
            },
            {"RedundantFileCreation", "new FileWriter(new File(s), true).close();", "new FileWriter(s, true).close();"},
            {"RedundantJavaTimeOperations", "a = e.compareTo(e) <= 0;", "a = !e.isAfter(e);"},
            {"BigDecimalLegacyMethod", "d.divide(d, 2, BigDecimal.ROUND_UP);", "d.divide(d, 2, RoundingMode.UP);"},
            {"UseHashCodeMethodInspection", "x = (int) (l ^ (l >>> 32));", "x = Long.hashCode(l);"},
            {
                "Java8MapForEach", "m.entrySet().forEach(z -> i.add(z.getKey() + z.getValue()));",
                "m.forEach((key, value) -> i.add(key + value));"
            },
            {"ExplicitArrayFilling", "for (int z = 0; z < y.length; z++) y[z] = 1;", "Arrays.fill(y, (byte) 1);"},
            {"MappingBeforeCount", "l = i.stream().map(String::trim).count();", "l = i.stream().count();"},
            {"UsingRandomNextDoubleForRandomInteger", "x = (int) (r.nextDouble() * x);", "x = r.nextInt(x);"},
            {
                "StringConcatenationInsideStringBufferAppend", "q.append(\"a\" + (x + 1) + s);",
                "q.append(\"a\").append(x + 1).append(s);"
            },
            {"StaticFieldReferencedViaSubclass", "x = Q.n;", "x = A.P.n;"}
        };
        for (String[] c : all)
            assertEquals(head + c[2] + " } }\n", InspectionsTest.fixed(c[0], true, head + c[1] + " } }\n"), c[1]);
    }

    @Test
    void defaultsAreRemovedWithTheirComma() {
        String types = "@interface T { int n() default 0; int must() default 1; }\n";
        String[][] all = {
            {"@T(n = 0, must = 2) class A {}\n", "@T(must = 2) class A {}\n"},
            {"@T(must = 2, n = 0) class A {}\n", "@T(must = 2) class A {}\n"},
            {"@T(n = 0) class A {}\n", "@T class A {}\n"}
        };
        for (String[] c : all)
            assertEquals(types + c[1], InspectionsTest.fixed("DefaultAnnotationParam", true, types + c[0]));
    }
}
