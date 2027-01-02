package dev.jpm.format.inspections;

import dev.jpm.format.api.Finding;
import dev.jpm.format.api.RuleTester;
import dev.jpm.format.rules.Builtins;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * One case per inspection: a source where {@code »} marks the start of each finding, and nothing else is reported.
 * A case starting with {@code typed:} runs with types (resolved against the JDK).
 */
class InspectionsTest {
    private static final Map<String, String> CASES = new LinkedHashMap<>();
    /**
     * Further cases, keyed by the inspection's name, a {@code /} and what the case is about.
     */
    private static final Map<String, String> MORE_CASES = new LinkedHashMap<>();

    static {
        CASES.put("UseCompareMethod", """
                typed:class A { int f(int a, int b) { return »a < b ? -1 : a > b ? 1 : 0; } int g(long a, int b) { return »a == b ? 0 : (b < a ? -1 : 1); }
                  int h(double a, double b) { return a < b ? -1 : a > b ? 1 : 0; } int i(int a, int b) { return a < b ? -1 : a > b ? 2 : 0; }
                  int j(int a, int b) { return a < b ? -1 : b > a ? 1 : 0; } int k(int a, int b) { return a < b ? -1 : a == b ? 1 : 0; } }""");
        CASES.put("TryFinallyCanBeTryWithResources", """
                typed:import java.io.*;
                class A { void f(File x) throws IOException { InputStream in = new FileInputStream(x); »try { in.read(); } finally { in.close(); }
                    InputStream b = new FileInputStream(x); try { b.read(); } finally { b.close(); } System.out.println(b);
                    InputStream c = new FileInputStream(x); try { c.read(); } catch (IOException e) { g(); } finally { c.close(); }
                    InputStream d = new FileInputStream(x); »try { d.read(); } finally { if (d != null) d.close(); }
                    InputStream e = new FileInputStream(x); try { e.read(); } finally { e.close(); g(); } } void g() {} }""");
        CASES.put("Java8MapApi", """
                typed:import java.util.*;
                class A { int f(Map<String, Integer> m, String k, int d) { return (»m.containsKey(k) ? m.get(k) : d) + (»!m.containsKey(k) ? 0 : m.get(k))
                    + (m.containsKey(k) ? m.get("a") : d) + (m.containsKey(k) ? m.get(k) : f(m, k, d)); }
                  void g(Map<String, List<String>> m, String s) { List<String> l = »m.get(s); if (l == null) { l = new ArrayList<>(); m.put(s, l); } l.add(s);
                    List<String> o = m.get(s); if (o == null) { o = new ArrayList<>(); m.put("b", o); } } }""");
        CASES.put("Java8CollectionRemoveIf", """
                typed:import java.util.*;
                class A { void f(List<String> l) { »for (Iterator<String> i = l.iterator(); i.hasNext(); ) { String s = i.next(); if (s.isEmpty()) i.remove(); }
                    Iterator<String> i = l.iterator(); »while (i.hasNext()) { String s = i.next(); if (s.isEmpty()) { i.remove(); } }
                    int n = 0; for (Iterator<String> j = l.iterator(); j.hasNext(); ) { String s = j.next(); if (s.length() > n) { j.remove(); n++; } }
                    n++; for (Iterator<String> j = l.iterator(); j.hasNext(); ) { String s = j.next(); if (s.length() > n) j.remove(); } } }""");
        CASES.put("Java8ListReplaceAll", """
                typed:import java.util.*;
                class A { void f(List<String> l, List<String> m) { »for (int i = 0; i < l.size(); i++) l.set(i, l.get(i).trim() + l.get(i)); for (int i = 0; i < l.size(); i++) l.set(i, l.get(i) + i);
                    for (int i = 0; i < l.size(); i++) l.set(i, m.get(i)); for (int i = 0; i < m.size(); i++) l.set(i, l.get(i).trim()); for (int i = 1; i < l.size(); i++) l.set(i, l.get(i).trim()); } }""");
        CASES.put("SimplifyStreamApiCallChains", """
                typed:import java.util.*; import java.util.stream.*;
                class A { void f(List<String> l, Stream<String> s) { »l.stream().forEach(System.out::println); boolean b = »l.stream().filter(x -> x.isEmpty()).findFirst().isPresent() || »l.stream().filter(String::isEmpty).findAny().isEmpty();
                    b = »!l.stream().anyMatch(String::isEmpty) && »!s.noneMatch(String::isEmpty); long n = »s.collect(Collectors.counting()); Object[] o = »l.stream().toArray();
                    s = »Arrays.asList("a", "b").stream(); s.forEach(System.out::println); l.stream().filter(String::isEmpty).forEach(System.out::println); b = l.stream().findFirst().isPresent(); String[] a = {}; s = Arrays.asList(a).stream(); } }""");
        MORE_CASES.put("SimplifyStreamApiCallChains/List.of", """
                typed:import java.util.*; import java.util.stream.*;
                class A { void f(String x, String[] a, int[] i, List<String> l) { Stream<String> s = »List.of(x, "b").stream(); s = »List.of(x).stream(); s = »List.of(a).stream();
                    Stream<int[]> n = »List.of(i).stream(); var o = »List.<Object>of(x).stream(); long c = »List.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11).stream().filter(y -> y > 2).count();
                    s = List.<String>of().stream(); s = Set.of(x, "b").stream(); s = List.of(x).parallelStream(); s = List.copyOf(l).stream(); } }""");
        CASES.put("SimplifyOptionalCallChains", """
                typed:import java.util.*;
                class A { boolean f(Optional<String> o, List<String> l) { String s = »o.orElseGet(() -> null) + o.orElseGet(() -> ""); return »!o.isPresent() || »!o.isEmpty() || !l.isEmpty() || o.isPresent(); } }""");
        CASES.put("ComparatorCombinators", """
                typed:import java.util.*;
                class A { String n() { return ""; } int i() { return 1; } void f(List<A> l) { l.sort(»(a, b) -> a.n().compareTo(b.n()));
                    l.sort(»(a, b) -> Integer.compare(a.i(), b.i())); l.sort((a, b) -> b.n().compareTo(a.n())); l.sort((a, b) -> a.n().compareTo(b.toString())); } }""");
        CASES.put("Java9CollectionFactory", """
                typed:import java.util.*;
                class A { List<String> f(String s) { g(»Collections.unmodifiableSet(new HashSet<>(Arrays.asList(1, 2)))); g(Collections.unmodifiableSet(new HashSet<>(Arrays.asList(1, 1))));
                    List<String> l = Collections.unmodifiableList(Arrays.asList("a", s)); List<String> m = Collections.unmodifiableList(Arrays.asList("a", null));
                    return »Collections.unmodifiableList(Arrays.asList("a", "a")); } void g(Set<Integer> s) {} }""");
        CASES.put("StringRepeatCanBeUsed", """
                typed:class A { void f(StringBuilder b, int n, String s, int[] a) { »for (int i = 0; i < n; i++) b.append(' '); »for (int i = 1; i <= a.length; i++) { b.append("ab"); }
                    for (int i = 0; i < n; i++) b.append(s); for (int i = 0; i < n; i++) b.append(i); for (int i = 0; i < b.length(); i++) b.append("a");
                    for (int i = 1; i < n; i++) b.append(' '); } }""");
        CASES.put("ReadWriteStringCanBeUsed", """
                typed:import java.nio.charset.*; import java.nio.file.*;
                class A { String f(Path p, String s) throws Exception { »Files.write(p, s.getBytes(StandardCharsets.UTF_8)); Files.write(p, s.getBytes());
                    »Files.write(p, s.getBytes(StandardCharsets.UTF_16), StandardOpenOption.APPEND); return new String(Files.readAllBytes(p)) + »new String(Files.readAllBytes(p), StandardCharsets.UTF_8); } }""");
        CASES.put("DeconstructionCanBeUsed", """
                typed:record P(int x, String y) {}
                class A { void f(Object o) { if (o instanceof »P p) { int x = p.x(); String y = p.y(); g(x + y); } if (o instanceof P q) { int x = q.x(); String y = q.y(); g(q + y + x); }
                    if (o instanceof P r) { int x = r.x(); g("" + x); } if (o instanceof P s) { long x = s.x(); String y = s.y(); g(x + y); } } void g(String s) {} }""");
        CASES.put("ReplaceAllNonRegex", """
                typed:class A { String f(String s) { return »s.replaceAll("a, b", "c") + s.replaceAll("a.", "c") + s.replaceAll("a", "$0"); }
                  A replaceAll(String a, String b) { return replaceAll("a", "b").replaceAll("a", "b"); } }""");
        CASES.put("MismatchedCollectionQueryUpdate", """
                typed:import java.util.*;
                class A { private final List<String> »log = new ArrayList<>(); private final Map<String, String> »names = new HashMap<>();
                  private final Set<String> seen = new HashSet<>();
                  void f(String s) { log.add(s); if (seen.add(s)) System.out.println(names.get(s));
                    List<String> »copy = new ArrayList<>(seen); copy.remove(s); List<String> out = new ArrayList<>(); g(out); }
                  void g(List<String> l) { l.clear(); } }""");
        CASES.put("Java8ListSort", """
                typed:import java.util.*;
                class A { void f(List<String> l) { »Collections.sort(l); »Collections.sort(l, Comparator.reverseOrder()); l.sort(null); } }""");
        CASES.put("SuspiciousToArrayCall", """
                typed:import java.util.*;
                class A { Object f(List<String> l) { return l.toArray(»new Integer[0]); } Object g(Set<Object> l) { return l.toArray(new String[0]); }
                  Object h(ArrayList<String> l) { return »(String[]) l.toArray(); } Object i(List<String> l) { return (Object[]) l.toArray(); }
                  Object j(List<Integer> l) { return l.toArray(new Number[0]); } }""");
        CASES.put("StringBufferReplaceableByString", """
                typed:class A { String f(int a, char[] c) { return »new StringBuilder().append(a).append("b").toString()
                  + new StringBuilder().append(c).append("b").toString() + new StringBuilder(f(a, c)).append("b").toString(); }
                  int g(Object o) { StringBuilder b = new StringBuilder(); b.append(o).append(o); return b.toString().length(); } }""");
        CASES.put("RedundantCast", """
                typed:import java.util.*;
                class A { Object f(String s, int i, Object o) { g(»(String) s); g((Object) s); g((String) null); long l = (long) i * i;
                  Runnable r = (Runnable) () -> {}; List<String> e = (List<String>) Collections.<String>emptyList(); int n = »(int) i + (int) l;
                  return (String) o; } void g(String s) {} void g(Object o) {} }""");
        CASES.put("UnnecessaryReturn", """
                class A { void f(int x) { if (x > 0) { g(); »return; } else { »return; } } int h() { return 1; }
                  void g() { Runnable r = () -> { g(); »return; }; return2(); } void return2() {} }""");
        CASES.put("UnnecessaryContinue", """
                class A { void f(int[] a) { for (int x : a) { if (x > 0) { g(); »continue; } } while (true) { »continue; } } void g() {} }""");
        CASES.put("UnnecessaryBreak", """
                class A { void f(int x) { switch (x) { case 1 -> { g(); »break; } default -> g(); } } void g() {} }""");
        CASES.put("UnusedLabel", """
                class A { void f() { »outer: for (;;) { break; } used: for (;;) { break used; } } }""");
        CASES.put("UnnecessaryLabelOnBreakStatement", """
                class A { void f() { l: for (;;) { »break l; } o: for (;;) { for (;;) { break o; } } } }""");
        CASES.put("UnnecessaryLabelOnContinueStatement", """
                class A { void f() { l: for (int i = 0; i < 3; i++) { »continue l; } } }""");
        CASES.put("EmptyStatementBody", """
                class A { void f(boolean b) { »if (b); »while (b) {} if (b) { /* why */ } »for (;;); } }""");
        CASES.put("EmptyFinallyBlock", """
                class A { void f() { try { g(); } finally »{} } void g() {} }""");
        CASES.put("EmptyTryBlock", """
                class A { void f() { try »{} finally { g(); } } void g() {} }""");
        CASES.put("EmptySynchronizedStatement", """
                class A { void f() { »synchronized (this) {} } }""");
        CASES.put("ReturnFromFinallyBlock", """
                class A { int f() { try { return 1; } finally { »return 2; } } }""");
        CASES.put("ThrowFromFinallyBlock", """
                class A { void f() { try { g(); } finally { »throw new RuntimeException(); } }
                  void h() { try { g(); } finally { try { throw new RuntimeException(); } catch (RuntimeException e) {} } } void g() {} }""");
        CASES.put("ContinueOrBreakFromFinallyBlock", """
                class A { void f() { for (;;) { try { g(); } finally { »break; } } } void h() { try { g(); } finally { for (;;) { break; } } } void g() {} }""");
        CASES.put("FinallyBlockCannotCompleteNormally", """
                class A { int f() { try { return 1; } »finally { return 2; } } }""");
        CASES.put("InfiniteLoopStatement", """
                class A { void f() { »while (true) { g(); } } void h() { while (true) { if (x()) break; } } void g() {} boolean x() { return true; } }""");
        CASES.put("LoopStatementsThatDontLoop", """
                class A { int f(int[] a) { »for (int x : a) { return x; } return 0; } }""");
        CASES.put("ConditionalBreakInInfiniteLoop", """
                class A { void f() { »while (true) { if (x()) break; g(); } } void g() {} boolean x() { return true; } }""");
        CASES.put("ForLoopReplaceableByWhile", """
                class A { void f() { »for (; x(); ) { } for (;;) { break; } } boolean x() { return true; } }""");
        CASES.put("AssignmentUsedAsCondition", """
                class A { void f(boolean a, boolean b) { if (»a = b) {} if (a == b) {} } }""");
        CASES.put("AssignmentToCatchBlockParameter", """
                class A { void f() { try { } catch (RuntimeException e) { »e = null; } } }""");
        CASES.put("CaughtExceptionImmediatelyRethrown", """
                class A { void f() { try { g(); } catch (RuntimeException e) { »throw e; } } void g() {} }""");
        CASES.put("TrivialIf", """
                class A { boolean f(int x) { »if (x > 0) { return true; } else { return false; } }
                  boolean g(int x) { »if (x > 0) return false; return true; } }""");
        CASES.put("IfStatementWithIdenticalBranches", """
                class A { void f(boolean b) { »if (b) { g(); } else { g(); } } void g() {} }""");
        CASES.put("DuplicateCondition", """
                class A { void f(int x, boolean a, boolean b) { if (x == 1) {} else if (x == 2) {} else if (»x == 1) {} if (a && b && »a) {} } }""");
        CASES.put("SwitchStatementWithTooFewBranches", """
                class A { void f(int x) { »switch (x) { case 1: g(); break; default: break; } switch (x) { case 1, 2: g(); } } void g() {} }""");
        CASES.put("DefaultNotLastCaseInSwitch", """
                class A { void f(int x) { switch (x) { »default: break; case 1: break; } } }""");
        CASES.put("TextLabelInSwitchStatement", """
                class A { void f(int x) { switch (x) { case 1: »foo: g(); break; } } void g() {} }""");
        CASES.put("DuplicateBranchesInSwitch", """
                class A { void f(int x) { switch (x) { case 1: g(1); break; case 2: h(); break; »case 3: g(1); break; } } void g(int i) {} void h() {} }""");
        CASES.put("RedundantLabeledSwitchRuleCodeBlock", """
                class A { int f(int x) { switch (x) { case 1 -> »{ g(); } default -> { g(); g(); } }
                  return switch (x) { case 1 -> »{ yield 2; } default -> 3; }; } void g() {} }""");
        CASES.put("SuspiciousIndentAfterControlStatement", """
                class A {
                    void f(boolean b) {
                        if (b)
                            g();
                            »g();
                        if (b) g();
                        g();
                    }
                    void g() {}
                }""");
        CASES.put("UnnecessaryLocalVariable", """
                class A { int f() { »int x = g(); return x; } int g() { int y = 1; y++; return y; } }""");
        CASES.put("CodeBlock2Expr", """
                class A { java.util.function.IntUnaryOperator f = x -> »{ return x + 1; }; Runnable r = () -> »{ g(); }; void g() {} }""");
        CASES.put("TryWithIdenticalCatches", """
                class A { void f() { try { g(); } catch (IllegalStateException e) { h(e); } catch (»IllegalArgumentException e) { h(e); } }
                  void g() {} void h(Exception e) {} }""");
        CASES.put("RedundantExplicitClose", """
                class A { void f() throws Exception { try (java.io.InputStream in = open()) { in.read(); »in.close(); } } java.io.InputStream open() { return null; } }""");
        CASES.put("InfiniteRecursion", """
                class A { int f(int x) { return »f(x); } int g(int x) { if (x == 0) return 0; return g(x - 1); } }""");
        CASES.put("UnnecessarySemicolon", """
                import java.util.List;»;
                class A { int x;»; final int a = 1, b = 2; void f() { »; } enum E { X, Y; void m() {} } enum F { P, Q»; } }»;""");
        CASES.put("CStyleArrayDeclaration", """
                class A { int »a[]; int[] b; void f(String »args[]) {} }""");
        CASES.put("LongLiteralsEndingWithLowercaseL", """
                class A { long a = »10l; long b = 10L; }""");
        CASES.put("OctalLiteral", """
                class A { int a = »010; int b = 0; int c = 0x10; }""");
        CASES.put("ExtendsObject", """
                class A »extends Object {} class B extends A {}""");
        CASES.put("TypeParameterExtendsObject", """
                class A<T »extends Object> { java.util.List<»? extends Object> a; java.util.List<? extends A<T>> b; }""");
        CASES.put("FinalPrivateMethod", """
                class A { private »final void f() {} private void g() {} }""");
        CASES.put("FinalStaticMethod", """
                class A { static »final void f() {} final void g() {} }""");
        CASES.put("FinalMethodInFinalClass", """
                final class A { public »final void f() {} } class B { final void g() {} }""");
        CASES.put("ProtectedMemberInFinalClass", """
                final class A { »protected int x; »protected void f() {} } final class B extends A2 { protected void f() {} } class A2 {}""");
        CASES.put("MethodNameSameAsClassName", """
                class A { void »A() {} A(int x) {} }""");
        CASES.put("NonFinalFieldInEnum", """
                enum E { X, Y; int »count; final int ok = 1; static int »shared; }""");
        CASES.put("SerialVersionUIDNotStaticFinal", """
                class A implements java.io.Serializable { private long »serialVersionUID = 1L; }
                class B implements java.io.Serializable { private static final long serialVersionUID = 1L; }""");
        CASES.put("NonSerializableWithSerialVersionUIDField", """
                class A { private static final long »serialVersionUID = 1L; }""");
        CASES.put("FinalizeNotProtected", """
                class A { »public void finalize() {} }""");
        CASES.put("EmptyInitializer", """
                class A { »static {} { /* why */ } »{} }""");
        CASES.put("ConfusingMainMethod", """
                class A { public static int »main(String[] args) { return 0; } }
                class B { public static void main(String[] args) {} } class C { void main() {} }""");
        CASES.put("CloneableImplementsClone", """
                class »A implements Cloneable {} class B implements Cloneable { public B clone() { return this; } }""");
        CASES.put("EqualsWhichDoesntCheckParameterClass", """
                class A { int x; public boolean »equals(Object o) { return x == ((A) o).x; } }
                class B { int x; public boolean equals(Object o) { return o instanceof B b && x == b.x; } }""");
        CASES.put("ImpureEqualsOrHashCode", """
                typed:import java.util.*;
                class A { int n; static int calls; private int hash; final List<Object> seen = new ArrayList<>(); private int next() { return ++n; }
                  public int hashCode() { »calls++; »seen.add(this); »System.out.println(); return »next(); }
                  public boolean equals(Object o) { if (!(o instanceof A a)) return false; »a.n = n; A b = (A) o; »b.seen.clear(); »((A) o).n++; b = new A(); b.n = 1; return a.n == n; } }
                class B { private int hash; int n; public int hashCode() { int h = hash; if (hash == 0) hash = h = n * 31; return h; } public boolean equals(B o) { n++; return true; } public int hashCode(int k) { return n++; }
                  public boolean equals(Object o) { if (!(o instanceof B b)) return false; if (b.hash == 0) b.hash = 1; List<Object> own = new ArrayList<>(); own.add(o); return b.n == n; } int f() { return n++; } }""");
        CASES.put("IteratorHasNextCallsIteratorNext", """
                abstract class A implements java.util.Iterator<String> { public boolean hasNext() { return »next() != null; } }""");
        CASES.put("ComparatorMethodParameterNotUsed", """
                class A implements java.util.Comparator<String> { public int compare(String a, String »b) { return a.length(); } }""");
        CASES.put("RedundantMethodOverride", """
                typed:class A { public String f(int x) { return ""; } protected String g() { return ""; } }
                class B extends A { @Override public String »f(int x) { return super.f(x); } @Override public String g() { return super.g(); } }""");
        CASES.put("RedundantRecordConstructor", """
                record P(int x, int y) { »P {} } record Q(int x) { Q(int x) { this.x = Math.abs(x); } }""");
        CASES.put("WrongPackageStatement", """
                path:src/a/b/A.java:»package a.c; class A {}""");
        CASES.put("PackageInfoWithoutPackage", """
                path:src/a/package-info.java:»/** Docs. */
                """);
        CASES.put("NewClassNamingConvention", """
                class Good {} class »bad_Name {}""");
        CASES.put("DuplicateThrows", """
                class A { void f() throws java.io.IOException, »java.io.IOException {} }""");
        CASES.put("FieldMayBeFinal", """
                class A { private int »a = 1; private int b = 1; private int »c; private int d;
                  A() { c = 2; d = 3; } void f() { b++; d = 4; } int g() { return a + b + c + d; } }""");
        CASES.put("OptionalUsedAsFieldOrParameterType", """
                import java.util.Optional;
                class A { »Optional<String> name; void f(»Optional<String> o) {} Optional<String> g() { return Optional.empty(); } }""");
        CASES.put("SimplifiableConditionalExpression", """
                class A { boolean f(boolean c, boolean x) { boolean a = »c ? true : false; return »c ? x : false; } }""");
        CASES.put("ConstantConditionalExpression", """
                class A { int f(int a, int b) { return »true ? a : b; } }""");
        CASES.put("ConditionalExpressionWithIdenticalBranches", """
                class A { int f(boolean c, int a) { return »c ? a : a; } }""");
        CASES.put("ManualMinMaxCalculation", """
                class A { int f(int a, int b) { return »a > b ? a : b; } int g(int a, int b) { return a > b ? b + 1 : a; } }""");
        CASES.put("DoubleNegation", """
                class A { boolean f(boolean b, int x, int y) { return »!!b || »!(x != y); } }""");
        CASES.put("UnaryPlus", """
                class A { int f(int x) { return »+x; } }""");
        CASES.put("UnnecessaryUnaryMinus", """
                class A { int f(int x, int y) { int a = »-(-x); x += »-y; return x - -1; } }""");
        CASES.put("PointlessArithmeticExpression", """
                class A { int f(int x) { return »»x * 1 + »x / 1 + x - 0 + x * 2; } double g(int n) { return 1.0 * n; } }""");
        CASES.put("PointlessBitwiseExpression", """
                class A { int f(int x) { return (»x | 0) + (»x & 0) + (»x << 0) + (x & 0xff); } }""");
        CASES.put("ComparisonToNaN", """
                class A { boolean f(double d) { return »d == Double.NaN; } }""");
        CASES.put("DivideByZero", """
                class A { int f(int x) { x %= 1; return »x / 0; } }""");
        CASES.put("ShiftOutOfRange", """
                class A { int f() { return »1 << 33; } long g(long x) { return »x << 64; } }""");
        CASES.put("NumericOverflow", """
                class A { int a = »24 * 60 * 60 * 1000 * 1000; long b = 24L * 60 * 60 * 1000 * 1000; int c = 3 * 4; }""");
        CASES.put("IncompatibleMask", """
                class A { boolean f(int x) { return »(x & 0x10) == 0x20 || (x & 0x30) == 0x20; } }""");
        CASES.put("SillyAssignment", """
                class A { int x; void f(int y) { »y = y; this.x = y; } }""");
        CASES.put("ExpressionComparedToItself", """
                class A { boolean f(int a, int b) { return »a == a || a == b; } }""");
        CASES.put("EqualsWithItself", """
                class A { boolean f(String s, String t) { return »s.equals(s) || s.equals(t) || »java.util.Objects.equals(t, t); } }""");
        CASES.put("ComparatorResultComparison", """
                class A { boolean f(String a, String b) { return »a.compareTo(b) == 1 || a.compareTo(b) > 0; } }""");
        CASES.put("PointlessNullCheck", """
                class A { boolean f(Object o) { return »o != null && o instanceof String; } }""");
        CASES.put("AssertWithSideEffects", """
                class A { void f(int x) { assert »x++ > 0; assert x > 0; } }""");
        CASES.put("MathRandomCastToInt", """
                class A { int f() { return »(int) Math.random() * 10; } int g() { return (int) (Math.random() * 10); } }""");
        CASES.put("NewObjectEquality", """
                class A { boolean f(Object o) { return »o == new Object(); } }""");
        CASES.put("TrivialStringConcatenation", """
                class A { String f(int x) { return »"" + x; } String g(int x) { return "x" + x; } }""");
        CASES.put("CollectionAddedToSelf", """
                class A { void f(java.util.List<Object> l) { »l.add(l); l.add(this); } }""");
        CASES.put("InstantiatingObjectToGetClassObject", """
                class A { Class<?> f() { return »new A().getClass(); } }""");
        CASES.put("ClassGetClass", """
                class A { Class<?> f() { return »A.class.getClass(); } }""");
        CASES.put("RedundantClassCall", """
                class A { boolean f(Object o) { return »String.class.isInstance(o); } String g(Object o) { return »String.class.cast(o); } }""");
        CASES.put("ThrowableNotThrown", """
                class A { void f() { »new IllegalStateException("x"); throw new IllegalStateException("y"); } }""");
        CASES.put("ThrowablePrintStackTrace", """
                class A { void f() { try { } catch (RuntimeException e) { »e.printStackTrace(); } } }""");
        CASES.put("ThrowablePrintedToSystemOut", """
                class A { void f() { try { } catch (RuntimeException e) { System.out.println(»e); System.out.println("x"); } } }""");
        CASES.put("NoExplicitFinalizeCalls", """
                class A { protected void finalize() throws Throwable { super.finalize(); } void f(A a) throws Throwable { »a.finalize(); } }""");
        CASES.put("SystemRunFinalizersOnExit", """
                class A { void f() { »System.runFinalizersOnExit(true); } }""");
        CASES.put("ThreadRun", """
                class A { void f(Runnable r) { »new Thread(r).run(); new Thread(r).start(); } }""");
        CASES.put("BusyWait", """
                class A { void f() throws Exception { while (x()) { »Thread.sleep(10); } Thread.sleep(5); } boolean x() { return true; } }""");
        CASES.put("SynchronizeOnNonFinalField", """
                class A { Object lock = new Object(); final Object ok = new Object(); void f() { synchronized (»lock) {} synchronized (ok) {} } }""");
        CASES.put("SynchronizationOnLocalVariableOrMethodParameter", """
                class A { void f(Object p) { Object l = new Object(); synchronized (»p) {} synchronized (»l) {} } }""");
        CASES.put("SynchronizationOnGetClass", """
                class A { void f() { synchronized (»getClass()) {} synchronized (A.class) {} } }""");
        CASES.put("NonAtomicOperationOnVolatileField", """
                class A { volatile int n; int m; void f() { »n++; m++; } synchronized void g() { n++; } }""");
        CASES.put("OptionalAssignedToNull", """
                import java.util.Optional;
                class A { Optional<String> f() { Optional<String> o = »null; return »null; } }""");
        CASES.put(
                "OptionalOfNullableMisuse",
                """
                        import java.util.Optional;
                        class A { Object f(String s) { Optional.ofNullable(s); Optional.ofNullable("x"); return »Optional.ofNullable(null); } }""".replace(
                        "Optional.ofNullable(\"x\")",
                        "»Optional.ofNullable(\"x\")"
                )
        );
        CASES.put("NumberEquality", """
                typed:class A { boolean f(Integer a, Integer b, int c) { return »a == b || a == c; } }""");
        CASES.put("ArrayEquals", """
                typed:class A { boolean f(int[] a, int[] b) { return »a.equals(b); } }""");
        CASES.put("ArrayHashCode", """
                typed:class A { int f(int[] a) { return »a.hashCode(); } }""");
        CASES.put("ImplicitArrayToString", """
                typed:class A { String f(int[] a) { System.out.println(»a); return "a = " + »a; } }""");
        CASES.put("IntegerDivisionInFloatingPointContext", """
                typed:class A { double f(int a, int b) { double d = »a / b; return d; } int g(int a, int b) { return a / b; } }""");
        CASES.put("IntegerMultiplicationImplicitCastToLong", """
                typed:class A { long f(int days, long w, int o, int b) { long ms = »days * 86400000; return ms + (w >>> (o * b)); } }""");
        CASES.put("MathRoundingWithIntArgument", """
                typed:class A { long f(int a, int b) { return »Math.round(a / b); } }""");
        CASES.put("ComparisonOfShortAndChar", """
                typed:class A { boolean f(short s, char c) { return »s == c; } }""");
        CASES.put("LossyConversionCompoundAssignment", """
                typed:class A { void f(int i, double d) { »i += d; i += 1; } }""");
        CASES.put("AccessStaticViaInstance", """
                typed:class A { static int n; static void g() {} void f(A a) { »a.g(); int x = »a.n; A.g(); } }""");
        CASES.put("BigDecimalMethodWithoutRoundingCalled", """
                typed:import java.math.*;
                class A { BigDecimal f(BigDecimal a, BigDecimal b) { a.divide(b, RoundingMode.HALF_UP); return »a.divide(b); } }""");
        CASES.put("StringEqualsEmptyString", """
                class A { boolean f(String s) { return »s.equals(""); } }""");
        CASES.put("SizeReplaceableByIsEmpty", """
                class A { boolean f(java.util.List<String> l) { return »l.size() == 0 || »l.size() > 0; } }""");
        MORE_CASES.put("SizeReplaceableByIsEmpty/not a collection", """
                import java.util.*;
                class A { Hologram h; Map<String, String> m; boolean f(Hologram hologram, Hologram list) { var x = g(); return hologram.size() == 0 || list.size() > 0 || h.size() == 0
                  || g().size() == 0 || x.size() == 0 || other.size() == 0 || »m.size() == 0 || »this.m.size() > 0; }
                  boolean i(List<Hologram> hologram) { return »hologram.size() == 0; } }""");
        MORE_CASES.put("SizeReplaceableByIsEmpty/not a collection, with types", """
                typed:import java.util.*;
                class A { interface Page { int size(); boolean isEmpty(); } interface Hologram extends Iterable<Page> { int size(); }
                  boolean f(Hologram h, Page p, Missing m, ArrayDeque<Page> q, String s, StringBuilder b, BitSet t) {
                    return h.size() == 0 || p.size() == 0 || m.size() == 0 || t.size() == 0 || »q.size() == 0 || »s.length() == 0 || »b.length() > 0; } }""");
        CASES.put("IndexOfReplaceableByContains", """
                class A { boolean f(String s) { return »s.indexOf("x") != -1 || s.indexOf('y') < 0 || »s.indexOf("z") < 0; } }""");
        MORE_CASES.put("IndexOfReplaceableByContains/a character", """
                typed:class A { boolean f(String s, int c, String t) { return s.chars().noneMatch(x -> s.indexOf(x) >= 0) || s.indexOf(c) >= 0 || »s.indexOf(t) >= 0; } }""");
        CASES.put("ArraysAsListWithZeroOrOneArgument", """
                import java.util.Arrays;
                class A { Object f() { Arrays.asList(1, 2); return »Arrays.asList(); } }""");
        CASES.put("UnnecessaryToStringCall", """
                class A { String f(Object o, StringBuilder sb) { sb.append(»o.toString()); return "o = " + »o.toString(); } }""");
        CASES.put("UnnecessaryCallToStringValueOf", """
                typed:class A { String f(int x, char[] c) { return "x = " + »String.valueOf(x) + String.valueOf(c); } }""");
        CASES.put("StringBufferReplaceableByStringBuilder", """
                class A { String f() { »StringBuffer sb = new StringBuffer(); sb.append(1); return sb.toString(); }
                  StringBuffer g() { StringBuffer b = new StringBuffer(); return b; } }""");
        CASES.put("RedundantStringFormatCall", """
                class A { String f(int x) { String.format("%d", x); return »String.format("plain"); } }""");
        CASES.put("ReplaceAllDot", """
                class A { String[] f(String s) { s.replaceAll(»".", "x"); return s.split("\\\\."); } }""");
        CASES.put("StringConcatenationInLoops", """
                class A { String f(String[] a) { String s = ""; for (String x : a) { »s += x; } return s; } }""");
        CASES.put("UnnecessaryStringEscape", """
                class A { String s = "it»\\'s"; char c = '»\\"'; char d = '\\''; }""");
        CASES.put(
                "UnnecessaryUnicodeEscape",
                """
                        class A { String s = "»\\u0041b"; String q = "\\u0022"; }""".replace("\\u0022", "\\\\u0022")
        );
        CASES.put("TrailingWhitespacesInTextBlock", "class A { String s = \"\"\"\n    one»   \n    two\n    \"\"\"; }");
        CASES.put("CharsetObjectCanBeUsed", """
                class A { byte[] f(String s) throws Exception { return s.getBytes(»"UTF-8"); } }""");
        CASES.put("SystemGetProperty", """
                class A { String f() { return »System.getProperty("line.separator"); } }""");
        CASES.put("MalformedFormatString", """
                typed:class A { void f(int a) { String.format(»"%d %d", a); String.format("%d%%", a); String.format(»"%q", a); } }""");
        CASES.put("ReplaceOnLiteralHasNoEffect", """
                class A { String f() { return »"abc".replace("x", "y") + "abc".replace("a", "b"); } }""");
        CASES.put("UnnecessaryTemporaryOnConversionToString", """
                class A { String f(int x) { return »Integer.valueOf(x).toString(); } }""");
        CASES.put("UnnecessaryTemporaryOnConversionFromString", """
                class A { int f() { return »Integer.valueOf("12").intValue(); } }""");
        CASES.put("BooleanConstructor", """
                class A { Boolean f(String s) { return »new Boolean(s); } }""");
        CASES.put("CachedNumberConstructorCall", """
                class A { Integer f(int x) { return »new Integer(x); } }""");
        CASES.put("UnpredictableBigDecimalConstructorCall", """
                class A { Object f() { new java.math.BigDecimal("0.1"); return »new java.math.BigDecimal(0.1); } }""");
        CASES.put("MismatchedStringCase", """
                class A { boolean f(String s) { return »s.toUpperCase().equals("abc") || s.toUpperCase().equals("ABC"); } }""");
        CASES.put("SuspiciousDateFormat", """
                class A { Object f() { new java.text.SimpleDateFormat("yyyy-MM-dd"); return new java.text.SimpleDateFormat(»"YYYY-MM-dd"); } }""");
        CASES.put("ToArrayCallWithZeroLengthArrayArgument", """
                class A { String[] f(java.util.List<String> l) { return l.toArray(»new String[l.size()]); } }""");
        CASES.put("IOStreamConstructor", """
                class A { Object f(java.io.File f) throws Exception { new java.io.FileOutputStream(java.io.FileDescriptor.out); return »new java.io.FileInputStream(f); } }""");
        CASES.put("MisorderedAssertEqualsArguments", """
                                import static org.junit.jupiter.api.Assertions.assertEquals;
                import static org.junit.jupiter.api.Assertions.assertNull;
                                class A { void f(int x) { »assertEquals(x, 3); assertEquals(3, x); } }""");
        CASES.put("SimplifiableAssertion", """
                import static org.junit.jupiter.api.Assertions.*;
                class A { void f(Object o, boolean b) { »assertTrue(o == null); »assertEquals(true, b); »assertTrue(!b); assertTrue(b); } }""");
        CASES.put("LoggerInitializedWithForeignClass", """
                class A { static final Object LOG = LoggerFactory.getLogger(»B.class); static final Object OK = LoggerFactory.getLogger(A.class); } class B {}""");
        CASES.put("LoggingPlaceholderCountMatchesArgumentCount", """
                class A { Logger log; void f(int a, Exception e) { log.info(»"{} {}", a); log.info("{}", a); log.warn("failed {}", a, e); } }""");
        CASES.put("PatternVariableCanBeUsed", """
                class A { void f(Object o, Object p) { if (o instanceof String) { String »s = (String) o; g(s); }
                  if (p instanceof Integer && p != null) { final Integer »n = (Integer) p; }
                  if (o instanceof String) { o = ""; String t = (String) o; } } void g(String s) {} }""");
        CASES.put("EnhancedSwitchMigration", """
                class A { int f(int x) { »switch (x) { case 1: return 10; case 2: case 3: return 20; default: throw new IllegalArgumentException(); } }
                  void g(int x) { String s; »switch (x) { case 1: s = "a"; break; default: s = "b"; } h(s);
                    switch (x) { case 1: h("a"); default: h("b"); } switch (x) { case 1: s = "a"; break; case 2: s = "b"; break; } } void h(String s) {} }""");
        CASES.put("ForCanBeForeach", """
                class A { int f(int[] xs) { int sum = 0; »for (int i = 0; i < xs.length; i++) { sum += xs[i]; }
                  for (int i = 0; i < xs.length; i++) { xs[i] = i; } for (int i = 0; i < xs.length; i++) { sum += xs[i] * i; } return sum; } }""");
        CASES.put("DataFlowIssue", """
                class A { int f(String s, String t, String u, int[] a) {
                    if (s == null) { System.out.println("none"); return »s.length(); }
                    if (t != null) { return t.length(); } else { t = "x"; return t.length(); }
                  }
                  boolean g(String s, String t) { return s == null && »s.isEmpty() || t != null || »t.isEmpty(); }
                  int h(int[] a, String q) { if (a == null || q == null) { return a == null ? 0 : a[0]; } return q == null ? a[0] : 1; }
                  void k(String s) { if (s == null) { Runnable r = () -> s.length(); if (s != null) s.trim(); s = "x"; s.trim(); } } }""");
        MORE_CASES.put("DataFlowIssue/annotations", """
                typed:@interface NonNull {} @interface Nullable {}
                class A { void f(@NonNull String a, @Nullable String b, String c) {}
                  @NonNull String g() { f(»null, null, null); new A().f(""                , null, null); return »null; }
                  String h() { return null; } }""");
        CASES.put("Contract", """
                typed:package org.jetbrains.annotations;
                @interface Contract { String value(); }
                class A { »@Contract("null -> fail") void f(int n) {} @Contract("_ -> !null") String g(String s) { return »null; } }""");
        CASES.put("NullableProblems", """
                typed:@interface NonNull {} @interface Nullable {}
                class A { »@Nullable int f() { return 1; } @NonNull String g() { return ""; } }""");
        CASES.put("UnsatisfiedRange", """
                typed:package org.jetbrains.annotations;
                @interface Range { long from(); long to(); }
                class A { void f(@Range(from = 0, to = 9) int n) { f(9); f(»10); } }""");
        CASES.put("PatternValidation", """
                typed:package org.intellij.lang.annotations;
                @interface Pattern { String value(); }
                class A { void f(@Pattern("[a-z]+") String s) { f("a"); f(»"1"); } }""");
        CASES.put("PatternNotApplicable", """
                typed:package org.intellij.lang.annotations;
                @interface Pattern { String value(); }
                @Pattern("[a-z]+") @interface Lower {}
                class A { @Pattern("a") String s; »@Pattern("a") int n; void f(»@Lower Object o, @Lower String t) {} »@Lower char g() { return 'a'; } }""");
        CASES.put("PatternOverriddenByNonAnnotatedMethod", """
                typed:package org.intellij.lang.annotations;
                @interface Pattern { String value(); }
                interface I { @Pattern("[a-z]+") String id(); String name(); }
                class A implements I { public »String id() { return "a"; } public String name() { return "1"; } }
                class B implements I { public @Pattern("[a-c]+") String id() { return "a"; } public String name() { return "1"; } }""");
        CASES.put("MagicConstant", """
                typed:import java.util.Calendar; import java.util.GregorianCalendar; import java.util.regex.Pattern;
                class A {
                    static final int FIELD = Calendar.YEAR, OTHER = 99;
                    void f(Calendar c, GregorianCalendar g, int n) {
                        c.get(Calendar.MONTH); c.get(»2); c.get(»99); c.get(n); c.get(FIELD); c.get(»OTHER); c.get(»Calendar.JANUARY);
                        g.add(»2, 1); new GregorianCalendar(2020, n > 1 ? »0 : Calendar.MAY, 1); c.set(2020, Calendar.MAY, 1);
                    }
                    void g(int n) {
                        Pattern.compile("a", 0); Pattern.compile("a", Pattern.DOTALL | »2); Pattern.compile("a", »1024 * 1024);
                        Pattern.compile("a", Pattern.DOTALL | n); Pattern.compile("a", »10);
                    }
                }""");
        MORE_CASES.put("MagicConstant/annotation", """
                typed:package org.intellij.lang.annotations;
                @interface MagicConstant { long[] intValues() default {}; String[] stringValues() default {}; long[] flags() default {};
                    Class<?> valuesFromClass() default void.class; Class<?> flagsFromClass() default void.class; }
                class A {
                    public static final int X = 1, Y = 2; public static final String S = "s";
                    void f(@MagicConstant(intValues = {X, Y}) int n) { f(X); f(»1); f(»3); f(n); f(n + 1); }
                    void g(@MagicConstant(stringValues = "a") String s) { g("a"); g(»"b"); }
                    void h(@MagicConstant(flagsFromClass = A.class) int n) { h(0); h(X | Y); h(»8); h(»1); }
                    @MagicConstant(valuesFromClass = A.class) int i() { return »2; }
                }""");
        CASES.put("EqualsBetweenInconvertibleTypes", """
                typed:import java.util.*;
                class A<T extends Number> {
                    enum E { X } interface I { } final class F { } class O { }
                    boolean f(Long l, int i, long k, String s, E e, Object o, StringBuilder b) {
                        return »l.equals(i) || l.equals(k) || »s.equals(e) || »s.equals(b) || s.equals(o) || »Objects.equals(l, s) || Objects.equals(l, k) || s.equals(null);
                    }
                    boolean g(I i, F f, O x, T t, String s, CharSequence c, int[] a, List<String> l) {
                        return »f.equals(i) || x.equals(i) || »t.equals(s) || c.equals(s) || »s.equals(a) || »l.equals(s) || a.equals(l.toArray()) || equals(s);
                    }
                    boolean h(ArrayList<String> a, LinkedList<Integer> b, HashSet<String> c, Map<String, String> m) {
                        return a.equals(b) || »a.equals(c) || c.equals(m.keySet()) || a.equals(m);
                    }
                    void assertFalse(boolean b) { }
                    void test(Long l, String s) { assertFalse(l.equals(s)); }
                }""");
        CASES.put("SuspiciousMethodCalls", """
                typed:import java.util.*;
                class A {
                    enum E { X }
                    void f(List<Long> l, Set<E> set, Map<String, Integer> m, Collection<?> any, List raw, Object o, List<? extends Number> n) {
                        l.contains(»1); l.contains(1L); l.remove(1); l.remove(»"a"); l.indexOf(o); set.contains(»"X"); set.contains(E.X);
                        m.get(»1); m.get("a"); m.containsKey(»E.X); m.containsValue(»"a"); m.containsValue(1); m.remove(»'c'); m.getOrDefault(»2, 3);
                        any.contains("a"); raw.contains("a"); n.contains(»"a"); n.contains(1); m.get(null); m.get(o); m.keySet().contains(»1);
                    }
                    void g(List<List<String>> l, Properties p, ArrayDeque<String> q) { l.contains(new ArrayList<String>()); l.contains(»""); p.get("a"); p.get(1); q.remove(»1); }
                }""");
        CASES.put("ArrayObjectsEquals", """
                typed:import java.util.Arrays; import java.util.Objects;
                class A { boolean f(int[] a, int[] b, int[][] c, int[][] d, Object o) {
                    return »Objects.equals(a, b) || Objects.equals(a, o) || Arrays.equals(a, b) || »Arrays.equals(c, d) || »Objects.equals(c, d)
                        || Arrays.hashCode(a) == »Arrays.hashCode(c) || Arrays.deepEquals(c, d);
                } }""");
        CASES.put("NewStringBufferWithCharArgument", """
                typed:class A { void f(char c, int n) { new StringBuilder(»'('); new StringBuffer(»c); new StringBuilder(n); new StringBuilder("("); new StringBuilder((int) c); } }""");
        CASES.put("NullArgumentToVariableArgMethod", """
                typed:class A {
                    A(String... s) { }
                    static void f(Object... o) { } static void g(String s, String... o) { } static void c(char... c) { }
                    void h() throws Exception { c(null); f(»null); f((Object) null); f(null, null); f(); g(null); g("", »null); new A(»null); A.class.getMethod("h", null); }
                }""");
        CASES.put("ReflectionForUnavailableAnnotation", """
                typed:import java.lang.annotation.*;
                class A {
                    @interface None { } @Retention(RetentionPolicy.SOURCE) @interface Src { } @Retention(RetentionPolicy.RUNTIME) @interface Run { }
                    boolean f(Class<?> c, java.lang.reflect.Method m) {
                        return c.isAnnotationPresent(»None.class) || m.getAnnotation(»Src.class) != null || c.isAnnotationPresent(Run.class) || c.isAnnotationPresent(Deprecated.class);
                    }
                }""");
        CASES.put("ThreadWithDefaultRunMethod", """
                typed:class A { void f(Runnable r) { new »Thread().start(); new »Thread("a").start(); new Thread(r).start(); new Thread(r, "a").start();
                    new Thread() { @Override public void run() { } }.start(); new »Thread() { }.start(); new B().start(); }
                    static class B extends Thread { @Override public void run() { } } }""");
        CASES.put("OptionalGetWithoutIsPresent", """
                typed:import java.util.Optional;
                class A { String f(Optional<String> o) { return »o.get(); } String g(Optional<String> o) { return o.isPresent() ? o.get() : ""; } }""");
        CASES.put("NotNullFieldNotInitialized", """
                typed:@interface NonNull {}
                class A { »@NonNull String a; @NonNull String b = ""; @NonNull String c; String d; A() { c = ""; } }""");
        CASES.put("ConstantValue", """
                class A { void f(String s, String t, String u) {
                    s.trim(); if (»s != null) {} t.trim(); t = null; if (t == null) {}
                    if (u != null && u.isEmpty()) {} if (u == null) {}
                    String n = new String("a"); if (»n == null) {} String c = "a" + u; boolean b = »c != null;
                    String r = "x"; r = null; if (r == null) {} } }""");
        MORE_CASES.put("ForCanBeForeach/list", """
                typed:import java.util.List;
                class A { void f(List<String> names) { »for (int i = 0; i < names.size(); i++) { System.out.println(names.get(i)); }
                  for (int i = 0; i < names.size(); i++) { names.remove(names.get(i)); } } }""");
        CASES.put("Convert2Diamond", """
                import java.util.*;
                class A { List<String> a = new ArrayList<String>(); ArrayList<String> b = new »ArrayList<String>(); }""");
        MORE_CASES.put("Convert2Diamond/typed", """
                typed:import java.util.*;
                class A { List<String> a = new »ArrayList<String>(); Object o = new ArrayList<String>(); List<String> b = new ArrayList<>(); }""");
        MORE_CASES.put("Convert2Diamond/standalone", """
                typed:import java.util.*;
                class A<T> { void f(List<String> l, Comparator<String> c) {
                  var a = new ArrayList<String>(); final var b = new HashMap<String, List<String>>(); var d = new »ArrayList<Object>();
                  var e = new »ArrayList<String>(l); var g = new EnumMap<Thread.State, String>(Thread.State.class); var h = new »TreeSet<String>(c);
                  int n = new ArrayList<String>().size() + new »ArrayList<String>(l).size(); var i = new Box<Integer>(); var j = new »Box<Number>();
                  var k = new Pair<String, List<String>>(); List<T> m = new »ArrayList<T>(); } }
                class Box<T extends Number> {}
                class Pair<A, B extends List<A>> {}""");
        CASES.put("Convert2Lambda", """
                typed:class A { Runnable r = new »Runnable() { @Override public void run() { System.out.println(); } };
                  Runnable s = new Runnable() { public void run() { this.hashCode(); } }; Object o = new Runnable() { public void run() {} }; }""");
        CASES.put("Convert2MethodRef", """
                typed:import java.util.function.*;
                class A { Function<String, String> a = »s -> s.trim(); Supplier<A> b = »() -> new A(); Consumer<String> c = »x -> g(x);
                  Function<String, Integer> d = x -> x.length() + 1; Supplier<String> e = () -> f().trim(); static void g(String s) {} String f() { return ""; } }""");
        CASES.put("TextBlockMigration", """
                class A { String s = »"a\\n" + "b\\n" + "c\\n"; String t = "a\\n" + "b"; String u = "a\\n" + "b" + "c\\n"; }""");
        CASES.put("ResultOfMethodCallIgnored", """
                typed:class A { void f(String s, java.math.BigDecimal d, java.util.List<String> l) { s.»trim(); d.»add(d); l.stream().»map(x -> x); l.add(s); String t = s.trim(); } }""");
        MORE_CASES.put("UnnecessarySemicolon/needed", """
                class A { void f(int[] a) { for (;;) { if (a.length > 0) ; else break; } while (a[0]++ < 3) ; for (int i : a) ; l: ; } }
                enum B { X /* the first */, Y; int y; }
                enum C { ; static int z; }
                enum D { X("a{b;c") { void g() {} }, Y(() -> { hashCode(); }) { void g() {} }; D(Object o) {} }
                @SuppressWarnings({";"}) class E extends @Deprecated(since = "{;") Object { @SuppressWarnings({";", "a"}) int x; }""");
        MORE_CASES.put("UnnecessarySemicolon/module-info", """
                path:src/module-info.java:import java.util.List;
                import java.util.Map;
                @Deprecated
                module a { exports a; }""");
        MORE_CASES.put("LoggingPlaceholderCountMatchesArgumentCount/multi-catch", """
                typed:package org.slf4j;
                interface Logger { void warn(String m, Object... a); }
                class A { Logger log; void g() throws java.io.IOException {}
                    void f(int a) { try { g(); } catch (java.io.IOException | RuntimeException e) { log.warn("failed {}", a, e); log.warn(»"{}", a, e, a); } } }""");
        MORE_CASES.put("LoggingPlaceholderCountMatchesArgumentCount/a throwable from a call", """
                class A { Logger logger; void f(java.util.List<Failure> failures, String a, String b, Throwable parseFailure) {
                    failures.forEach(failure -> logger.error("Failed to convert {}", failure.item(), failure.cause()));
                    logger.error("Failed to convert {}", a, failures.getFirst().error); logger.error("Failed {}", a, parseFailure);
                    logger.error(»"Failed to convert {}", a, b); logger.error(»"Failed to convert {}", a, b, failures.getFirst().cause()); } }""");
        MORE_CASES.put("LoggingPlaceholderCountMatchesArgumentCount/a throwable from a call, with types", """
                typed:package org.slf4j;
                interface Logger { void error(String m, Object... a); }
                class A { record Failure(String item, Exception cause) {} Logger logger; void f(java.util.List<Failure> failures, Missing missing) {
                    failures.forEach(failure -> logger.error("Failed to convert {}", failure.item(), failure.cause()));
                    failures.forEach(failure -> logger.error(»"Failed to convert {}", failure.cause(), failure.item()));
                    logger.error("Failed to convert {}", failures, missing.cause()); } }""");
        CASES.put("StringConcatenationArgumentToLogCall", """
                class A { Logger log; void f(int a) { log.debug(»"a = " + a); log.debug("a = {}", a); log.error("a = " + a); log.info(»"a %d".formatted(a)); log.debug(»String.format("%d", a)); log.warn("%d".formatted(a)); } }""");
        CASES.put("DanglingJavadoc", """
                class A { /** Documents f. */ void f() { »/** Not documenting anything. */ int x = 1; } }""");
        CASES.put("JavadocDeclaration", """
                class A {
                    /**
                     * Does things.
                     *
                     * @param x the x
                     * »@param y not a parameter
                     * »@return nothing
                     */
                    void f(int x) {}
                }""");
        CASES.put("CommentedOutCode", """
                class A {
                    void f() {
                        »// int x = compute();
                        // use(x);

                        // A plain comment, about why.
                    }
                }""");
        CASES.put("OverwrittenKey", """
                typed:import java.util.*;
                class A {
                    static final String K = "a";
                    enum E { X, Y }
                    void f(Map<String, Integer> m, Set<E> s, int[] a, int i) {
                        m.put("a", 1);
                        m.put("b", 2);
                        m.put(»K, 3);
                        s.add(E.X);
                        s.add(E.Y);
                        s.add(»E.X);
                        a[0] = 1;
                        a[i] = 2;
                        a[»0] = 3;
                        a[0] = a[0] * 2;
                        i++;
                        a[i] = 2;
                    }
                    void g(Map<String, Integer> m, List<String> l) {
                        m.put("a", 1);
                        m.put("a", m.get("a") + 1);
                        m.remove("a");
                        m.put("a", 1);
                        l.add("a");
                        l.add("a");
                    }
                    Object o = Map.of("a", 1, »"a", 2), p = Set.of(1, 2, »1), q = Map.ofEntries(Map.entry(1, 2), Map.entry(»1, 3)), r = List.of(1, 1);
                }""");
        CASES.put("MismatchedStringBuilderQueryUpdate", """
                typed:import java.util.*;
                class A {
                    private final StringBuilder »log = new StringBuilder();
                    private final StringBuilder kept = new StringBuilder();
                    void f(int x) {
                        StringBuilder »a = new StringBuilder();
                        a.append(x).append("b");
                        StringBuilder »b = new StringBuilder(16);
                        System.out.println(b.toString());
                        StringJoiner »c = new StringJoiner(",");
                        c.add("x");
                        StringBuilder d = new StringBuilder("x");
                        System.out.println(d.length());
                        StringBuilder e = new StringBuilder();
                        g(e);
                        String h = new StringBuilder().append(x).toString();
                        StringBuilder i = new StringBuilder();
                        System.out.println(i.append(x).toString());
                        StringBuilder j = new StringBuilder();
                        j.append(x);
                        System.out.println("" + j);
                        log.append(x);
                        kept.append(x);
                    }
                    StringBuilder g(StringBuilder b) { return b == kept ? b : kept; }
                }""");
        CASES.put("MismatchedArrayReadWrite", """
                typed:import java.util.*;
                class A {
                    private final int[] »counts = new int[3];
                    void f(int n, int[] in) {
                        counts[n]++;
                        int[] »a = new int[n];
                        for (int i = 0; i < a.length; i++) a[i] = i;
                        int[] »b = new int[n];
                        System.out.println(b[0]);
                        int[] c = {1, 2};
                        System.out.println(c[0]);
                        int[][] d = new int[n][n];
                        d[0][1] = 2;
                        for (int[] row : d) System.out.println(row[1]);
                        int[][] »e = new int[n][n];
                        e[0][1] = 2;
                        int[] g = new int[n];
                        System.arraycopy(in, 0, g, 0, n);
                        System.out.println(Arrays.toString(g));
                        int[] »h = new int[n];
                        Arrays.fill(h, 1);
                        int[] k = new int[n];
                        k[0] = 1;
                        Arrays.sort(k);
                        int[] zeros = new int[n];
                        System.arraycopy(zeros, 0, in, 0, n);
                        int[] l = new int[1];
                        System.out.println(l[0]++);
                    }
                }""");
        CASES.put("SuspiciousListRemoveInLoop", """
                typed:import java.util.*;
                class A {
                    void f(List<String> l, Map<Integer, String> m) {
                        for (int i = 0; i < l.size(); i++) if (l.get(i).isEmpty()) »l.remove(i);
                        for (int i = 0; i < l.size(); i++) if (l.get(i).isEmpty()) { l.remove(i); break; }
                        for (int i = 0; i < l.size(); i++) if (l.get(i).isEmpty()) { »l.remove(i); continue; }
                        for (int i = 0; i < l.size(); i++) if (l.get(i).isEmpty()) l.remove(i--);
                        for (int i = 0; i < l.size(); i++) if (l.get(i).isEmpty()) { l.remove(i); i--; }
                        for (int i = l.size() - 1; i >= 0; i--) l.remove(i);
                        for (int i = 0; i < 3; i++) { l.remove(i); l.add(i, "x"); }
                        for (int i = 0; i < 3; i++) m.remove(i);
                    }
                    String g(List<String> l) {
                        for (int i = 0; i < l.size(); i++) if (l.get(i).isEmpty()) return l.remove(i);
                        return null;
                    }
                }""");
        CASES.put("SuspiciousSystemArraycopy", """
                typed:import java.util.*;
                class A {
                    <T> void f(String s, int[] a, long[] b, String[] c, Integer[] d, Object[] o, T[] t, Object x) {
                        System.arraycopy(»s, 0, a, 0, 1);
                        System.arraycopy(a, 0, »b, 0, 1);
                        System.arraycopy(c, 0, »d, 0, 1);
                        System.arraycopy(o, 0, c, 0, 1);
                        System.arraycopy(t, 0, o, 0, 1);
                        System.arraycopy(x, 0, o, 0, 1);
                        int[] e = new int[3], g = {1, 2, 3, 4};
                        System.arraycopy(a, 0, e, 1, »3);
                        System.arraycopy(g, 2, a, 0, »3);
                        System.arraycopy(g, 1, e, 0, 3);
                        System.arraycopy(g, 0, g, 1, 2);
                    }
                }""");
        CASES.put("SuspiciousArrayMethodCall", """
                typed:import java.util.*;
                class A {
                    void f(String[] a, Object[] o, Long[] l, Integer[] n, CharSequence[] s) {
                        Arrays.binarySearch(a, »1);
                        Arrays.fill(l, »1);
                        Arrays.fill(l, 0, 1, »1);
                        Arrays.fill(l, 1L);
                        Arrays.fill(o, 1);
                        Arrays.fill(a, null);
                        boolean b = Arrays.equals(l, »n) || Arrays.equals(a, s) || Arrays.equals(o, a);
                    }
                }""");
        CASES.put("SortedCollectionWithNonComparableKeys", """
                typed:import java.util.*;
                class A<T> {
                    record P(int x) {}
                    Set<P> a = »new TreeSet<>(), b = new TreeSet<>(Comparator.comparing(P::x));
                    Map<P, String> c = »new TreeMap<P, String>();
                    Map<String, P> d = new TreeMap<>();
                    Queue<P> e = »new PriorityQueue<>(10);
                    Set<Object> f = new TreeSet<>();
                    Set<T> g = new TreeSet<>();
                    Set<Thread.State> h = new TreeSet<>();
                }""");
        CASES.put("CopyConstructorMissesField", """
                typed:class A {
                    private int x, y;
                    private final int z = 1;
                    private transient int hash;
                    static int count;
                    A(int x) { this.x = x; }
                    »A(A other) { this.x = other.x; }
                }
                class B { int x; Object cache = null; »B(B other) {} }
                class C { int x, y; C(C other) { x = other.x; y = other.y; } }
                class D { int x; D parent; D(D parent) { this.parent = parent; } }
                class E { int x; E(E other) { set(other.x); } void set(int x) { this.x = x; } }
                class F { int x; F(F other) { this(other.x); } F(int x) { this.x = x; } }
                class G { final java.util.List<String> l; G(G g) { this.l = new java.util.ArrayList<>(); this.l.addAll(g.l); } }
                class H extends C { int z; H(C c) { super(c); } H(H h) { super(h); } }
                class I extends C { int z; public »I(I h) { super(h); int k = h.x; } }""");
        CASES.put("SuspiciousIntegerDivAssignment", """
                typed:class A { void f(int x, int a, int b, double d) { x *= »3 / 2; x *= (»a / b); x *= 4 / 2; x *= 3.0 / 2; x /= 3 / 2; x *= a * b / 2; d *= d / 2; } }""");
        CASES.put("SuspiciousNameCombination", """
                typed:class A {
                    int x, y, maxWidth;
                    A(int x, int y) { this.x = x; this.y = »x; }
                    A() { this(0, 0); }
                    void f(int left, int top, int n) {
                        int height = »maxWidth;
                        int width = maxWidth, bottom = top, xy = left, x2 = left;
                        new A(left, top);
                        g(y, n);
                        if (n == 0) h(left, top); else h(top, left);
                        int t = left; left = top; top = t;
                        double a = Math.atan2(y, x);
                    }
                    void h(int x, int y) {}
                    void k(int left, int top, int n) { new A(»top, »left); f(»top, »left, n); }
                    int g(int width, int y) { return y == 0 ? width : g(y, width % y); }
                }""");
        MORE_CASES.put("SuspiciousNameCombination/untyped", """
                class A { void f(int x) { int y = »x; } }""");
        CASES.put("StringEqualsCharSequence", """
                typed:class A { boolean f(String s, CharSequence c, Object o) { return »s.equals(c) || c.equals(s) || s.equals(o) || s.equals("a") || s.contentEquals(c); } }""");
        CASES.put("EqualsOnSuspiciousObject", """
                typed:import java.util.concurrent.atomic.*;
                class A {
                    boolean f(StringBuilder a, StringBuilder b, AtomicInteger i, AtomicInteger j, AtomicReference<String> r, String s) {
                        return »a.equals(b) || !»i.equals(j) || »r.equals(r) || s.equals("") || a.equals(s) || a.toString().equals(s);
                    }
                }""");
        CASES.put("InvalidComparatorMethodReference", """
                typed:import java.util.*;
                class A {
                    void f(List<Integer> l) { l.sort(»Math::min); l.sort(»Integer::max); l.sort(Integer::compare); int a = l.stream().reduce(0, Math::max); }
                }""");
        CASES.put("PrimitiveArrayArgumentToVariableArgMethod", """
                typed:import java.util.*;
                class A {
                    void v(int... a) {}
                    void w(int[]... a) {}
                    void f(int[] a, Integer[] b, java.lang.reflect.Method m) throws Exception {
                        String.format("%s", »a);
                        String.format("%s", (Object) a);
                        String.format("%s %s", 1, a);
                        String.format("%s %s", a, 1);
                        Arrays.asList(»a);
                        Arrays.asList(b);
                        v(a);
                        w(a);
                        m.invoke(this, a);
                    }
                }""");
        CASES.put("SuspiciousReturnByteInputStream", """
                typed:import java.io.*;
                class A extends InputStream {
                    byte[] data; int pos;
                    @Override public int read() {
                        if (pos == 9) return -1;
                        if (pos == 8) return data[pos++] & 0xFF;
                        if (pos == 7) return pos < 3 ? »data[pos++] : -1;
                        return »data[pos++];
                    }
                    byte first() { return data[0]; }
                }
                class B { byte b; int read() { return b; } }""");
        CASES.put("LoopConditionNotUpdatedInsideLoop", """
                typed:class A {
                    boolean stop;
                    void f(boolean b, int n, Object o) {
                        while (»b) { System.out.println(); }
                        while (b) { System.out.println(); break; }
                        while (!stop && b) { System.out.println(); }
                        while (n > 0) { n--; }
                        for (int i = 0; »n < 3; i++) { System.out.println(i); }
                        for (int i = 0; i < n; i++) { System.out.println(i); }
                        do { System.out.println(); } while (»o != null && n == 1);
                        while (o != null) { o = o.toString().isEmpty() ? null : o; }
                    }
                }""");
        CASES.put("OverflowingLoopIndex", """
                typed:class A {
                    void f(int n, int[] a) {
                        for (int i = n; i > 12; »i++) { System.out.println(i); }
                        for (int i = 0; i < a.length; »i--) { System.out.println(i); }
                        for (int i = n; 0 <= i; »i += 2) { System.out.println(i); }
                        for (int i = n; i > 12; i--) { System.out.println(i); }
                        for (int i = n; i > 12; i++) { if (a[i] == 0) break; }
                        for (int i = n; i > 12; i++) { i -= 2; }
                        for (int i = 1; i > n; i++) { n += 2; }
                        for (byte b = 0; b >= 0; b++) { System.out.println(b); }
                        for (int i = 1; i > 0; i <<= 1) { System.out.println(i); }
                    }
                }""");
        CASES.put("UnreachableCatch", """
                typed:import java.io.*;
                import java.util.concurrent.Callable;
                class A {
                    void open() throws FileNotFoundException {}
                    void read() throws IOException {}
                    <X extends Exception> void any(X x) throws X {}
                    void f(Callable<String> c) {
                        try { open(); } catch (FileNotFoundException e) {} catch (»IOException e) {}
                        try { throw new FileNotFoundException(); } catch (FileNotFoundException e) {} catch (»IOException e) {}
                        try { open(); read(); } catch (FileNotFoundException e) {} catch (IOException e) {}
                        try { open(); } catch (FileNotFoundException e) {} catch (Exception e) {}
                        try { any(new FileNotFoundException()); } catch (FileNotFoundException e) {} catch (»IOException e) {}
                        try { c.call(); } catch (FileNotFoundException e) {} catch (IOException e) {} catch (Exception e) {}
                        try (Reader r = new StringReader("")) { open(); } catch (FileNotFoundException e) {} catch (IOException e) {}
                        try { open(); } catch (RuntimeException | FileNotFoundException e) {} catch (Error | »IOException e) {}
                    }
                }""");
        CASES.put("DoubleCheckedLocking", """
                class A {
                    private Object a;
                    private volatile Object b;
                    private boolean ready;
                    Object f() {
                        if (»a == null) synchronized (this) { if (a == null) a = new Object(); }
                        if (b == null) { synchronized (this) { if (b == null) { b = new Object(); } } }
                        if (»!ready) { synchronized (this) { if (!ready) { a = null; this.ready = true; } } }
                        if (a == null) { synchronized (this) { a = new Object(); } }
                        return a;
                    }
                    void g() { Object a = null; if (a == null) { synchronized (this) { if (a == null) a = b; } } }
                }""");
        CASES.put("SynchronizeOnValueBasedClass", """
                typed:class A { void f(Integer i, java.util.Optional<String> o, java.time.LocalDate d, Object x) { synchronized (»i) {} synchronized (»o) {} synchronized (»d) {} synchronized (x) {} synchronized (this) {} } }""");
        CASES.put("AtomicFieldUpdaterIssues", """
                typed:import java.util.concurrent.atomic.*;
                class A {
                    volatile int good; static volatile int shared; int plain; volatile long wide; volatile String text;
                    Object a = AtomicIntegerFieldUpdater.newUpdater(A.class, "good"),
                        b = AtomicIntegerFieldUpdater.newUpdater(A.class, »"missing"),
                        c = AtomicIntegerFieldUpdater.newUpdater(A.class, »"shared"),
                        d = AtomicIntegerFieldUpdater.newUpdater(A.class, »"plain"),
                        e = AtomicIntegerFieldUpdater.newUpdater(A.class, »"wide"),
                        f = AtomicLongFieldUpdater.newUpdater(A.class, "wide"),
                        g = AtomicReferenceFieldUpdater.newUpdater(A.class, String.class, "text"),
                        h = AtomicReferenceFieldUpdater.newUpdater(A.class, Object.class, »"text"),
                        i = AtomicIntegerFieldUpdater.newUpdater(B.class, »"hidden");
                }
                class B { private volatile int hidden; }""");
        CASES.put("IncorrectDateTimeFormat", """
                typed:import java.time.format.*;
                class A {
                    static final String P = "yyyy-TT";
                    Object a = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"), b = DateTimeFormatter.ofPattern(»"[][]]"), c = DateTimeFormatter.ofPattern(»P),
                        d = DateTimeFormatter.ofPattern(»"MMMMMM"), e = new DateTimeFormatterBuilder().appendPattern(»"{").appendPattern("HH");
                }""");
        CASES.put("IncorrectMessageFormat", """
                typed:import java.text.*;
                class A {
                    void f(int n, Object[] all) {
                        MessageFormat.format(»"{wrong}", 1);
                        MessageFormat.format(»"{0", 1);
                        MessageFormat.format(»"Can't open {0}", 1);
                        MessageFormat.format("Can''t open {0}, '{'", 1);
                        MessageFormat.format(»"{0} {1}", 1);
                        MessageFormat.format("{0,number,#.##} {0}", 1, »2);
                        MessageFormat.format("{0,choice,0#none|1<{1} files}", 1, 2);
                        MessageFormat.format("{0} {1}", all);
                        new MessageFormat(»"it's {0}");
                        new MessageFormat("{0} {5}");
                    }
                }""");
        CASES.put("UnsupportedChronoFieldUnitCall", """
                typed:import java.time.*;
                import java.time.temporal.*;
                class A {
                    void f(LocalTime t, LocalDate d, Instant i, ZonedDateTime z) {
                        t.get(»ChronoField.YEAR);
                        t.get(ChronoField.HOUR_OF_DAY);
                        d.plus(1, »ChronoUnit.HOURS);
                        d.plus(1, ChronoUnit.DAYS);
                        d.with(»ChronoField.HOUR_OF_DAY, 1);
                        i.minus(1, »ChronoUnit.MONTHS);
                        d.get(»ChronoField.EPOCH_DAY);
                        d.getLong(ChronoField.EPOCH_DAY);
                        z.until(z, ChronoUnit.CENTURIES);
                    }
                }""");
        CASES.put("JavadocReference", """
                typed:import java.util.List;
                /** A {@link List}, a {@link »Lisst}, {@link #f(int)}, {@link »#g()} and {@link java.util.Map#of()}.
                 * @see »java.util.Nothing
                 * @see <a href="x">x</a>
                 * @see java.util */
                class A {
                    /** {@value »#Y} {@value #X} {@link A}
                     * @throws »IOException never
                     * @throws IllegalStateException always */
                    void f(int x) {}
                    /** Uses {@link #f}. */ static final int X = 1;
                }""");
        MORE_CASES.put("JavadocReference/markdown", """
                typed:/// A [String] and a [»Strin], see [#f(int)] and a [link](https://example.com).
                class A { void f(int x) {} }""");
        CASES.put("StringOperationCanBeSimplified", """
                typed:class A { static final String NONE = new String("none"); String f(String s, int i, StringBuilder b, Object o) {
                  g(s.»toString()); g(s.»substring(0)); g(s.»substring(0, s.length())); g(s.substring(i, »s.length())); g(»new String(s + i)); g(»new String());
                  g(b.»toString().substring(1, 3)); int n = b.»toString().length(); g(o.toString()); g(s.substring(1)); g(b.toString()); g(b.toString().trim());
                  g(new String(new char[]{'a'})); if (s == new String("a")) g(null); return b.toString().toUpperCase(); } void g(String s) {} }""");
        CASES.put("RedundantStreamOptionalCall", """
                typed:import java.util.*; import java.util.function.Function; import java.util.stream.*;
                class A { void f(List<String> l, Set<String> s, SortedSet<String> o, Optional<String> p) {
                  g(l.stream().»map(x -> x).toList()); g(l.stream().»map(Function.identity()).toList()); g(l.stream().»filter(x -> true).toList()); g(p.»map(x -> x));
                  g(l.stream().»sorted().count()); g(l.stream().»sorted(Comparator.reverseOrder()).anyMatch(String::isEmpty)); g(l.stream().»sorted().collect(Collectors.toSet()));
                  g(l.stream().distinct().»distinct().toList()); g(s.stream().»distinct().count()); g(l.stream().»distinct().collect(Collectors.toSet()));
                  g(l.stream().distinct().count()); g(l.stream().sorted().toList()); g(l.stream().map(x -> x + x).toList()); g(l.stream().filter(x -> false).toList());
                  g(l.stream().sorted().sorted(Comparator.comparing(String::length)).toList()); g(o.stream().distinct().toList()); g(l.stream().sorted().findFirst());
                  Stream<Object> w = l.stream().map(x -> x); } void g(Object o) {} }""");
        CASES.put("RedundantCollectionOperation", """
                typed:import java.util.*;
                class A { void f(Collection<String> c, Set<String> s, List<Integer> l, Map<String, Integer> m, String x, int i, Integer v) {
                  g(»c.containsAll(Collections.singletonList(x))); g(»c.containsAll(List.of(x))); g(c.containsAll(List.of(x, x))); g(»m.keySet().contains(x)); g(»m.values().contains(1));
                  g(»m.keySet().size()); g(»m.entrySet().isEmpty()); g(m.keySet().iterator()); if »(c.contains(x)) c.remove(x); if »(!s.contains(x)) { s.add(x); }
                  if »(m.containsKey(x)) m.remove(x); if (l.contains(i)) l.remove(i); if »(l.contains(v)) l.remove(v); if (!c.contains(x)) c.add(x);
                  if (!s.contains(x)) s.add(x); else g(x); if (s.contains(x)) { s.remove(x); g(x); } if (s.contains(x)) { /* why */ s.remove(x); } } void g(Object o) {} }""");
        CASES.put("RedundantArrayCreation", """
                typed:import java.util.*;
                class A { void f(Object o, String[] a, Class<?> c) throws Exception { g(Arrays.asList(»new String[]{"a", "b"})); h("x", »new Object[]{1, o}); h("x", »new Object[0]);
                  h("x", »new Object[]{o}); h("x", new Object[]{a}); h("x", new Object[]{null}); g(»new String[]{}); c.getMethod("m", »new Class<?>[]{String.class}); h("x", new Object[3]);
                  g(Arrays.asList("a")); List<Object> l = Arrays.asList(»new Object[]{"a"}); var v = Arrays.asList(new Object[]{"a"}); i(new Object[]{"a"}); j(new String[]{"a"}); }
                  void g(Object... o) {} void h(String s, Object... o) {} void i(Object[] o) {} void j(String... s) {} void j(String s) {} }""");
        CASES.put("RedundantTypeArguments", """
                typed:import java.util.*;
                class A { List<String> f(boolean b) { List<String> l = Arrays.»<String>asList("a"); g(Collections.<String>emptyList()); h(Collections.<String>emptyList());
                  var v = Collections.<String>emptyList(); this.»<String>h(l); return b ? List.»<String>of() : l; } void g(Object o) {} <T> void h(List<T> l) {} }""");
        MORE_CASES.put("Convert2Diamond/another constructor", """
                typed:import java.util.function.*;
                class A { Two<Integer> a = new Two<Integer>(1.5); Two<Integer> d = new »Two<Integer>(); Box<Object> b = new »Box<Object>(1); Box<Object> c = new »Box<Object>("a", x -> g(x));
                  void g(Object o) {} void g(String s) {}
                  static class Box<T> { Box(T t) {} Box(T t, Consumer<T> c) {} } static class Two<T extends Number> { Two() {} Two(T t) {} Two(Object o) {} } }""");
        MORE_CASES.put("RedundantCast/lambdas", """
                typed:import java.util.function.*;
                class A { String s() { return ""; } void f(Object[] a) { run(() -> (String) s()); run(() -> »(String) "a"); Supplier<String> x = () -> »(String) s(); }
                  void run(Runnable r) {} void run(Supplier<String> s) {} }""");
        MORE_CASES.put("RedundantCast/null", """
                typed:import java.util.*;
                class A { interface World {} interface Player {} String t = »(String) null; A(String s) {} A(World w, int i) {} A(String s, int i) {}
                  boolean has(String w, String p) { return true; } boolean has(World w, String p) { return true; } boolean has(String w, Player p) { return true; }
                  String f(Player p) { has(»(String) null, p); has((String) null, "a"); has((World) null, "a"); has("w", (String) null); has("w", (Player) null); new A(»(String) null); new A((String) null, 1);
                    var v = (String) null; String s; s = »(String) null; one(»(String) null); one(»(String) null).trim(); Arrays.asList((String) null); same((String) null).trim(); String u = same((String) null);
                    many((Object) null); many((Object[]) null); more(»(String) null, "a"); pair(»(String) null, (String) null); number((Integer) null); one(/* why */ »(String) null);
                    ((String) null).trim(); Runnable r = () -> one(»(String) null); return »(String) null; }
                  int g() { int i = (Integer) null; return (Integer) null; } void number(int i) {} String one(String s) { return s; } <T> T same(T t) { return t; }
                  void many(Object... o) {} void more(String s, Object... o) {} void pair(String a, String b) {} void pair(Integer a, Integer b) {} }""");
        MORE_CASES.put("RedundantTypeArguments/inferred otherwise", """
                typed:import java.util.function.*;
                class A { void f() { this.<Object>all("a"); this.»<String>all("a"); this.<Object>each("a", x -> g(x)); this.»<String>each("a", x -> g(x)); this.<Object>one("a"); }
                  <T> void all(T... a) {} <T> void each(T t, Consumer<T> c) {} <T> void one(T t) {} void g(Object o) {} void g(String s) {} }""");
        CASES.put("UnnecessaryBoxing", """
                typed:import java.util.*;
                class A { Object f(int i, char c, boolean b, List<Integer> l, Integer w) { Integer x = »Integer.valueOf(i); Object o = »Boolean.valueOf(b); Object p = Integer.valueOf(c); long n = i;
                  l.add(»Integer.valueOf(i)); l.remove(Integer.valueOf(i)); w = »Integer.valueOf(i + 1); g(Integer.valueOf(i)); if (w == Integer.valueOf(i)) n++; Integer.valueOf(i).hashCode();
                  var v = Integer.valueOf(i); Integer q = b ? Integer.valueOf(i) : w; Integer r = Integer.valueOf("1"); return »Character.valueOf(c); } void g(int i) {} void g(Object o) {} }""");
        CASES.put("UnnecessaryUnboxing", """
                typed:import java.util.*;
                class A { int f(Integer i, Integer j, Boolean b, int[] a, List<Integer> l, Object o) { int x = i.»intValue(); long y = i.»intValue(); int z = i.»intValue() + j.»intValue() * 2;
                  if (b.»booleanValue()) x++; if (!b.»booleanValue()) x++; x = a[i.»intValue()]; x += i.»intValue(); g(i.»intValue()); h(i.intValue()); l.remove(i.intValue());
                  if (i.intValue() == j.intValue()) x++; if (i.»intValue() == 3) x++; o = i.intValue(); var v = i.intValue(); y = i.longValue(); String s = "" + i.intValue(); return i.»intValue(); }
                  void g(int i) {} void h(int i) {} void h(Object o) {} }""");
        CASES.put("RedundantThrows", """
                typed:import java.io.*;
                class A { private void a() throws »IOException {} private void b(Reader r) throws IOException { r.read(); } private void c(Reader r) throws »IOException { try { r.read(); } catch (IOException e) { } }
                  void d() throws IOException {} static void e() throws »Exception { throw new IllegalStateException(); } public static void f() throws IOException {} private void g() throws IllegalStateException {}
                  private void h() throws »IOException, InterruptedException { Thread.sleep(1); } private void i(Closeable c) throws IOException { try (c) {} } private static <X extends Exception> void j() throws X {}
                  private void k() throws Exception { throw new FileNotFoundException(); } private void readObject(ObjectInputStream in) throws IOException {}
                  static class B { final Reader r = new FileReader("x"); B() throws IOException {} B(int i) throws IOException { this(); } B(String s) throws »InterruptedException, IOException {} }
                  static class C extends B { C() throws IOException {} } private static class D { void m() throws IOException {} void n() throws »IOException {} } private static class E extends D { @Override void m() throws IOException { throw new IOException(); } } }""");
        CASES.put("InnerClassMayBeStatic", """
                typed:class A<T> { int x; class »B { int y; int f() { return y; } } private class C { int f() { return x; } } static class D {} class E { T t; } class F { A<T> f() { return A.this; } } private final class »G {}
                  @Deprecated class »H { class I {} } @FunctionalInterface interface J { void f(); } @Named class K {} @interface Named {} Object o = new Object() { class L {} }; class M extends C {} }""");
        CASES.put("FieldCanBeLocal", """
                typed:class A { private int »a; private int b; private boolean »c = false; private int d; private int e; private int f; private volatile int g; private int h; private final int »i; private int k; private int l;
                  A(int x) { i = x; this.f = i; a = 0; } int a() { this.a = 1; a++; return a; } int b(boolean y) { if (y) b = 1; return b; } boolean c() { c = true; return c; } int d() { d = 1; return d; } int d2() { return d; }
                  int e() { e = 1; e2(); return e; } int e2() { e = 2; return e; } int g() { g = 1; return g; } int h() { h = 1; Runnable r = () -> h++; return h; } void k() { k = 1; } int l(A o) { l = 1; return o.l; } }""");
        CASES.put("ArrayEquality", """
                typed:class A { boolean f(int[] a, int[] b, Object o) { return »a == b || »a != b || a == null || a == o || java.util.Arrays.equals(a, b); } int[] x;
                  public boolean equals(Object o) { return x == ((A) o).x; } public int hashCode() { return 1; } }""");
        CASES.put("BigDecimalEquals", """
                typed:import java.math.BigDecimal;
                class A { BigDecimal x; boolean f(BigDecimal a, BigDecimal b, Object o) { return »a.equals(b) || !»a.equals(b) || a.equals(o) || a.compareTo(b) == 0; }
                  public boolean equals(Object o) { return x.equals(((A) o).x); } public int hashCode() { return 1; } }""");
        CASES.put("SubtractionInCompareTo", """
                typed:import java.util.*;
                class A implements Comparable<A> { int id; long time; double d; String s; short h; int[] a; public int compareTo(A o) { if (id > 3) return »id - o.id; if (id > 2) return »(int) (time - o.time); if (id > 1) return »(int) (d - o.d);
                    int c = »id - o.id; if (c != 0) return c; if (id == 0) return h - o.h; if (id == 1) return a.length - o.a.length; if (id == 2) return s.charAt(0) - o.s.charAt(0); return s.length() - o.s.length(); }
                  Comparator<A> x = (p, q) -> »p.id - q.id; Comparator<A> y = (p, q) -> p.s.length() - q.s.length(); int minus(A o) { return id - o.id; } }""");
        CASES.put("WaitNotInLoop", """
                typed:class A { boolean ready; synchronized void f() throws InterruptedException { if (!ready) »wait(); while (!ready) wait(); while (!ready) { synchronized (this) { this.wait(); } } wait(100); }
                  void g(Object lock) throws InterruptedException { synchronized (lock) { »lock.wait(); } } }""");
    }

    @Test
    void everyInspectionHasACase() {
        Set<String> missing = new TreeSet<>();
        for (Inspection i : Inspections.all())
            if (!CASES.containsKey(i.id())
                    && !SafetyInspectionsTest.CASES.containsKey(i.id())
                    && !ShorthandsAndMistakesTest.CASES.containsKey(i.id())
                    && !Builtins.PROJECT.contains(i.id()))
                missing.add(i.id());
        assertTrue(missing.isEmpty(), "no test case for " + missing);
    }

    @Test
    void eachInspectionReportsWhereMarked() {
        List<String> failures = new ArrayList<>();
        Map<String, Inspection> byId = new LinkedHashMap<>();
        for (Inspection i : Inspections.all()) byId.put(i.id(), i);
        Map<String, String> cases = new LinkedHashMap<>(CASES);
        cases.putAll(MORE_CASES);
        cases.putAll(SafetyInspectionsTest.CASES);
        cases.putAll(ShorthandsAndMistakesTest.CASES);
        for (Map.Entry<String, String> c : cases.entrySet()) {
            Inspection i = byId.get(c.getKey().split("/")[0]);
            if (i == null) {
                failures.add(c.getKey() + ": no such inspection");
                continue;
            }
            String marked = c.getValue();
            boolean typed = marked.startsWith("typed:");
            if (typed) marked = marked.substring("typed:".length());
            String path = null;
            if (marked.startsWith("path:")) {
                int colon = marked.indexOf(':', 5);
                path = marked.substring(5, colon);
                marked = marked.substring(colon + 1);
            }
            List<Integer> expected = new ArrayList<>();
            StringBuilder src = new StringBuilder();
            for (int k = 0; k < marked.length(); k++) {
                if (marked.charAt(k) == '»') expected.add(src.length());
                else src.append(marked.charAt(k));
            }
            RuleTester t = tester(i);
            if (typed) t = t.withTypes();
            if (path != null) t = t.path(path);
            List<Integer> got = new ArrayList<>();
            List<String> messages = new ArrayList<>();
            for (Finding f : t.check(src.toString())) {
                if (!f.rule().equals(i.id())) {
                    messages.add(f.brief());
                    continue;
                }
                got.add(f.start());
                messages.add(f.start() + " " + f.message());
            }
            if (!got.equals(expected)) failures.add(c.getKey() + ": expected " + expected + ", got " + messages);
        }
        assertEquals(List.of(), failures);
    }

    /**
     * A tester of {@code i}, turned on if it is off by default.
     */
    private static RuleTester tester(Inspection i) {
        return RuleTester.of(i)
                .config("{\"linter\": {\"rules\": {\"%s\": {\"%s\": \"warn\"}}}}".formatted(i.category(), i.id()));
    }

    /**
     * The fix of the first finding of {@code id} applied to {@code source}.
     */
    static String fixed(String id, boolean typed, String source) {
        Inspection i = Inspections.all().stream()
                .filter(x -> x.id().equals(id))
                .findFirst()
                .orElseThrow();
        RuleTester t = tester(i);
        if (typed) t = t.withTypes();
        Finding f = t.check(source)
                .stream()
                .filter(x -> x.rule().equals(id))
                .findFirst()
                .orElseThrow();
        return f.fix().apply(source);
    }

    @Test
    void magicNumbersBecomeTheConstant() {
        assertEquals(
                """
                        import java.util.Calendar;
                        class A { int f(Calendar c) { return c.get(Calendar.MONTH); } }
                        """,
                fixed("MagicConstant", true, """
                        import java.util.Calendar;
                        class A { int f(Calendar c) { return c.get(2); } }
                        """)
        );
    }

    @Test
    void fixesThatBreakOtherCodeAreNotOffered() {
        for (String[] c : new String[][]{
            {
                "RedundantThrows",
                "class A { private void f() throws java.io.IOException {} void g() { try { f(); } catch "
                        + "(java.io.IOException e) { } } }"
            },
            {"RedundantThrows", "class A { static void f() throws Exception {} }"},
            {"InnerClassMayBeStatic", "class A { public class B {} }"},
            {"FieldCanBeLocal", "class A { private int x; int f(int x) { this.x = x; return this.x; } }"}
        }) {
            Inspection i = Inspections.all().stream()
                    .filter(x -> x.id().equals(c[0]))
                    .findFirst()
                    .orElseThrow();
            List<Finding> found = RuleTester.of(i)
                    .withTypes()
                    .check(c[1])
                    .stream()
                    .filter(x -> x.rule().equals(c[0]))
                    .toList();
            assertEquals(1, found.size(), c[1]);
            assertNull(found.getFirst().fix(), c[1]);
        }
    }

    @Test
    void callsWithTheWrongArgumentAreFixed() {
        for (String[] c : new String[][]{
            {"'\"'", "\"\\\"\""}, {"'\\''", "\"'\""}, {"'\\n'", "\"\\n\""}, {"c", "String.valueOf(c)"}
        }) {
            String in = "class A { Object f(char c) { return new StringBuilder(%s); } }\n";
            assertEquals(in.formatted(c[1]), fixed("NewStringBufferWithCharArgument", true, in.formatted(c[0])));
        }
        String in = "class A { boolean f(int[] a, int[][] b) { return %s; } }\n";
        assertEquals(
                in.formatted("java.util.Arrays.equals(a, a)"),
                fixed("ArrayObjectsEquals", true, in.formatted("java.util.Objects.equals(a, a)"))
        );
        assertEquals(
                in.formatted("java.util.Arrays.deepEquals(b, b)"),
                fixed("ArrayObjectsEquals", true, in.formatted("java.util.Arrays.equals(b, b)"))
        );
    }

    @Test
    void bugsAreFixed() {
        for (String[] c : new String[][]{
            {
                "StringOperationCanBeSimplified",
                "class A { String f(String s, int i) { return new String(s + i); } }",
                "class A { String f(String s, int i) { return s + i; } }"
            },
            {
                "StringOperationCanBeSimplified",
                "class A { int f(String s, int i) { return new String(s + i).length(); } }",
                "class A { int f(String s, int i) { return (s + i).length(); } }"
            },
            {
                "StringOperationCanBeSimplified",
                "class A { String f(String s) { return s.substring(2, s.length()); } }",
                "class A { String f(String s) { return s.substring(2); } }"
            },
            {
                "StringOperationCanBeSimplified",
                "class A { char f(StringBuilder b) { return b.toString().charAt(0); } }",
                "class A { char f(StringBuilder b) { return b.charAt(0); } }"
            },
            {
                "RedundantStreamOptionalCall",
                "import java.util.*; class A { long f(List<String> l) { return l.stream().sorted().count(); } }",
                "import java.util.*; class A { long f(List<String> l) { return l.stream().count(); } }"
            },
            {
                "RedundantCollectionOperation",
                "import java.util.*; class A { void f(Set<String> s, String x) { if (!s.contains(x)) { s.add(x); } } }",
                "import java.util.*; class A { void f(Set<String> s, String x) { s.add(x); } }"
            },
            {
                "RedundantCollectionOperation",
                "import java.util.*; class A { boolean f(Map<String, String> m, String x) { return "
                        + "m.keySet().contains(x); } }",
                "import java.util.*; class A { boolean f(Map<String, String> m, String x) { return m.containsKey(x); } "
                        + "}"
            },
            {
                "RedundantArrayCreation",
                "import java.util.*; class A { List<String> l = Arrays.asList(new String[]{\"a\", \"b\"}); }",
                "import java.util.*; class A { List<String> l = Arrays.asList(\"a\", \"b\"); }"
            },
            {
                "RedundantArrayCreation",
                "class A { String s = String.format(\"a\", new Object[0]); }",
                "class A { String s = String.format(\"a\"); }"
            },
            {
                "RedundantTypeArguments",
                "import java.util.*; class A { List<String> l = Arrays.<String>asList(\"a\"); }",
                "import java.util.*; class A { List<String> l = Arrays.asList(\"a\"); }"
            },
            {
                "UnnecessaryBoxing",
                "class A { Object f(int i) { return Integer.valueOf(i + 1); } }",
                "class A { Object f(int i) { return i + 1; } }"
            },
            {
                "UnnecessaryUnboxing",
                "class A { int f(Integer i) { return i.intValue() + 1; } }",
                "class A { int f(Integer i) { return i + 1; } }"
            },
            {
                "RedundantThrows",
                "class A { private void f() throws Exception {} void g() { f(); } }",
                "class A { private void f() {} void g() { f(); } }"
            },
            {
                "RedundantThrows",
                "import java.io.*; class A { private void f() throws InterruptedException, IOException { throw new "
                        + "IOException(); } }",
                "import java.io.*; class A { private void f() throws IOException { throw new IOException(); } }"
            },
            {
                "InnerClassMayBeStatic",
                "class A { private final class B {} }",
                "class A { private static final class B {} }"
            },
            {
                "FieldCanBeLocal",
                "class A {\n    private int x;\n    int f() { this.x = 1; return x; }\n}",
                "class A {\n    int f() { int x = 1; return x; }\n}"
            },
            {
                "ArrayEquality",
                "class A { boolean f(int[] a, int[] b) { return a != b; } }",
                "class A { boolean f(int[] a, int[] b) { return !java.util.Arrays.equals(a, b); } }"
            },
            {
                "BigDecimalEquals",
                "import java.math.*; class A { boolean f(BigDecimal a, BigDecimal b) { return !a.equals(b); } }",
                "import java.math.*; class A { boolean f(BigDecimal a, BigDecimal b) { return a.compareTo(b) != 0; } }"
            },
            {
                "SubtractionInCompareTo",
                "import java.util.*; class A { long t; Comparator<A> c = (a, b) -> (int) (a.t - b.t); }",
                "import java.util.*; class A { long t; Comparator<A> c = (a, b) -> Long.compare(a.t, b.t); }"
            },
            {
                "SuspiciousIntegerDivAssignment", "class A { void f(int x) { x *= 3 / 2; } }",
                "class A { void f(int x) { x *= (double) 3 / 2; } }"
            },
            {
                "StringEqualsCharSequence", "class A { boolean f(String s, CharSequence c) { return s.equals(c); } }",
                "class A { boolean f(String s, CharSequence c) { return s.contentEquals(c); } }"
            },
            {
                "EqualsOnSuspiciousObject",
                "class A { boolean f(StringBuilder a, StringBuilder b) { return !a.equals(b); } }",
                "class A { boolean f(StringBuilder a, StringBuilder b) { return !a.toString().equals(b.toString()); } }"
            },
            {
                "EqualsOnSuspiciousObject",
                "import java.util.concurrent.atomic.*; class A { boolean f(AtomicLong a, AtomicLong b) { return "
                        + "!a.equals(b); } }",
                "import java.util.concurrent.atomic.*; class A { boolean f(AtomicLong a, AtomicLong b) { return "
                        + "!(a.get() == b.get()); } }"
            },
            {
                "PrimitiveArrayArgumentToVariableArgMethod",
                "class A { String f(int[] a) { return String.format(\"%s\", a); } }",
                "class A { String f(int[] a) { return String.format(\"%s\", (Object) a); } }"
            },
            {
                "SuspiciousReturnByteInputStream",
                "class A extends java.io.InputStream { byte[] b; int p; public int read() { return p > 9 ? -1 : "
                        + "b[p++]; } }",
                "class A extends java.io.InputStream { byte[] b; int p; public int read() { return p > 9 ? -1 : b[p++] "
                        + "& 0xFF; } }"
            },
            {
                "UnreachableCatch",
                "import java.io.*; class A { void f() { try { throw new FileNotFoundException(); } catch "
                        + "(FileNotFoundException e) { } catch (IOException e) { } } }",
                "import java.io.*; class A { void f() { try { throw new FileNotFoundException(); } catch "
                        + "(FileNotFoundException e) { } } }"
            },
            {
                "DoubleCheckedLocking",
                "class A { private Object a; void f() { if (a == null) synchronized (this) { if (a == null) a = this; "
                        + "} } }",
                "class A { private volatile Object a; void f() { if (a == null) synchronized (this) { if (a == null) a "
                        + "= this; } } }"
            }
        })
            assertEquals(c[2], fixed(c[0], true, c[1]));
    }

    @Test
    void newerJavaIsUsedByTheFixes() {
        for (String[] c : new String[][]{
            {
                "UseCompareMethod", "class A { int f(int a, long b) { return a < b ? 1 : a > b ? -1 : 0; } }",
                "class A { int f(int a, long b) { return Long.compare(b, a); } }"
            },
            {
                "TryFinallyCanBeTryWithResources",
                "class A { void f(java.io.Reader x) throws Exception { java.io.Reader r = x; try { r.read(); } finally "
                        + "{ r.close(); } } }",
                "class A { void f(java.io.Reader x) throws Exception { try (java.io.Reader r = x) { r.read(); } } }"
            },
            {
                "Java8MapApi",
                "class A { int f(java.util.Map<String, Integer> m) { return m.containsKey(\"a\") ? m.get(\"a\") : 1; } "
                        + "}",
                "class A { int f(java.util.Map<String, Integer> m) { return m.getOrDefault(\"a\", 1); } }"
            },
            {
                "Java8MapApi",
                "import java.util.*; class A { void f(Map<String, List<A>> m) { List<A> l = m.get(\"a\"); if (l == "
                        + "null) { l = new ArrayList<>(); m.put(\"a\", l); } l.clear(); } }",
                "import java.util.*; class A { void f(Map<String, List<A>> m) { List<A> l = m.computeIfAbsent(\"a\", k "
                        + "-> new ArrayList<>()); l.clear(); } }"
            },
            {
                "Java8CollectionRemoveIf",
                "import java.util.*; class A { void f(List<A> l) { for (Iterator<A> i = l.iterator(); i.hasNext();) { "
                        + "A a = i.next(); if (a == this) i.remove(); } } }",
                "import java.util.*; class A { void f(List<A> l) { l.removeIf(a -> a == this); } }"
            },
            {
                "Java8ListReplaceAll",
                "class A { void f(java.util.List<String> x) { for (int i = 0; i < x.size(); i++) { x.set(i, "
                        + "x.get(i).trim() + 1); } } }",
                "class A { void f(java.util.List<String> x) { x.replaceAll(e -> e.trim() + 1); } }"
            },
            {
                "SimplifyStreamApiCallChains",
                "class A { boolean f(java.util.List<String> l) { return l.stream().filter(x -> "
                        + "x.isEmpty()).findFirst().isPresent(); } }",
                "class A { boolean f(java.util.List<String> l) { return l.stream().anyMatch(x -> x.isEmpty()); } }"
            },
            {
                "SimplifyStreamApiCallChains",
                "import java.util.*; import java.util.stream.*; class A { long n = List.of(1, 2).stream().count(); }",
                "import java.util.*; import java.util.stream.*; class A { long n = Stream.of(1, 2).count(); }"
            },
            {
                "SimplifyStreamApiCallChains",
                "import java.util.*; import java.util.stream.*; class A { Stream<?> s = List.<Object>of(1).stream(); }",
                "import java.util.*; import java.util.stream.*; class A { Stream<?> s = Stream.<Object>of(1); }"
            },
            {
                "SimplifyOptionalCallChains",
                "class A { boolean f(java.util.Optional<String> o) { return !(o.isPresent()); } }",
                "class A { boolean f(java.util.Optional<String> o) { return o.isEmpty(); } }"
            },
            {
                "ComparatorCombinators",
                "class A { long i() { return 1; } java.util.Comparator<A> c = (a, b) -> Long.compare(a.i(), b.i()); }",
                "class A { long i() { return 1; } java.util.Comparator<A> c = "
                        + "java.util.Comparator.comparingLong(A::i); }"
            },
            {
                "Java9CollectionFactory",
                "import java.util.*; class A { List<Integer> l = Collections.unmodifiableList(Arrays.asList(1, 2)); }",
                "import java.util.*; class A { List<Integer> l = List.of(1, 2); }"
            },
            {
                "StringRepeatCanBeUsed",
                "class A { void f(StringBuilder b, int n) { for (int i = 0; i < n; i++) b.append('\"'); } }",
                "class A { void f(StringBuilder b, int n) { b.append(\"\\\"\".repeat(Math.max(0, n))); } }"
            },
            {
                "ReadWriteStringCanBeUsed",
                "import java.nio.charset.*; import java.nio.file.*; class A { void f(Path p, String s) throws "
                        + "Exception { Files.write(p, (s + 1).getBytes(StandardCharsets.US_ASCII)); } }",
                "import java.nio.charset.*; import java.nio.file.*; class A { void f(Path p, String s) throws "
                        + "Exception { Files.writeString(p, (s + 1), StandardCharsets.US_ASCII); } }"
            },
            {
                "DeconstructionCanBeUsed",
                "class A { record P(int x, int y) {} int f(Object o) { if (o instanceof P p) { int b = p.y(); int a = "
                        + "p.x(); return a + b; } return 0; } }",
                "class A { record P(int x, int y) {} int f(Object o) { if (o instanceof P(int a, int b)) { return a + "
                        + "b; } return 0; } }"
            }
        })
            assertEquals(c[2].replaceAll(" +", " "), fixed(c[0], true, c[1]).replaceAll(" +", " "));
    }

    @Test
    void migrationFixesRewriteTheCode() {
        assertEquals(
                """
                        class A {
                            void f(Object o) {
                                if (o instanceof String s) {
                                    g(s);
                                }
                            }
                            void g(String s) {}
                        }
                        """,
                fixed("PatternVariableCanBeUsed", false, """
                        class A {
                            void f(Object o) {
                                if (o instanceof String) {
                                    String s = (String) o;
                                    g(s);
                                }
                            }
                            void g(String s) {}
                        }
                        """)
        );
        assertEquals(
                """
                        class A {
                            int f(int x) {
                                return switch (x) {
                                    case 1 -> 10;
                                    case 2, 3 -> 20;
                                    default -> throw new IllegalArgumentException();
                                };
                            }
                        }
                        """,
                fixed("EnhancedSwitchMigration", false, """
                        class A {
                            int f(int x) {
                                switch (x) {
                                    case 1:
                                        return 10;
                                    case 2:
                                    case 3:
                                        return 20;
                                    default:
                                        throw new IllegalArgumentException();
                                }
                            }
                        }
                        """)
        );
        assertEquals(
                """
                        class A {
                            void f(String s, int x) {
                                s = switch (x) {
                                    case 1 -> "a";
                                    default -> "b";
                                };
                            }
                        }
                        """,
                fixed("EnhancedSwitchMigration", false, """
                        class A {
                            void f(String s, int x) {
                                switch (x) {
                                    case 1:
                                        s = "a";
                                        break;
                                    default:
                                        s = "b";
                                }
                            }
                        }
                        """)
        );
        assertEquals(
                """
                        class A { String f(String s) { return s.replace("a", "b"); } }
                        """,
                fixed("ReplaceAllNonRegex", true, """
                        class A { String f(String s) { return s.replaceAll("a", "b"); } }
                        """)
        );
        assertEquals(
                """
                        class A { void f(java.util.List<String> l) { l.sort(null); } }
                        """,
                fixed("Java8ListSort", true, """
                        class A { void f(java.util.List<String> l) { java.util.Collections.sort(l); } }
                        """)
        );
        assertEquals(
                """
                        class A { int f(int a, char b, boolean c) { return ("" + (a + 1) + b + (c ? 1 : 2)).length(); } }
                        """,
                fixed("StringBufferReplaceableByString", true, """
                        class A { int f(int a, char b, boolean c) { return new StringBuilder(16).append(a + 1).append(b).append(c ? 1 : 2).toString().length(); } }
                        """)
        );
        assertEquals(
                """
                        class A { int f(String s) { return s.length(); } }
                        """,
                fixed("RedundantCast", true, """
                        class A { int f(String s) { return ((String) s).length(); } }
                        """)
        );
        assertEquals(
                """
                        class A { int f(int[] xs) { int sum = 0; for (int x : xs) { sum += x; } return sum; } }
                        """,
                fixed("ForCanBeForeach", false, """
                        class A { int f(int[] xs) { int sum = 0; for (int i = 0; i < xs.length; i++) { sum += xs[i]; } return sum; } }
                        """)
        );
        assertEquals(
                """
                        import java.util.List;
                        class A { void f(List<String> names) { for (String name : names) { System.out.println(name); } } }
                        """,
                fixed("ForCanBeForeach", true, """
                        import java.util.List;
                        class A { void f(List<String> names) { for (int i = 0; i < names.size(); i++) { System.out.println(names.get(i)); } } }
                        """)
        );
        assertEquals(
                """
                        import java.util.*;
                        class A { List<String> a = new ArrayList<>(); }
                        """,
                fixed("Convert2Diamond", true, """
                        import java.util.*;
                        class A { List<String> a = new ArrayList<String>(); }
                        """)
        );
        assertEquals(
                """
                        import java.util.Comparator;
                        class A { Comparator<String> c = (a, b) -> a.length() - b.length(); Runnable r = () -> { f(); f(); }; void f() {} }
                        """,
                fixed("Convert2Lambda", true, """
                        import java.util.Comparator;
                        class A { Comparator<String> c = new Comparator<String>() { public int compare(String a, String b) { return a.length() - b.length(); } }; Runnable r = () -> { f(); f(); }; void f() {} }
                        """)
        );
        assertEquals(
                """
                        import java.util.function.Function;
                        class A { Function<String, String> f = String::trim; }
                        """,
                fixed("Convert2MethodRef", true, """
                        import java.util.function.Function;
                        class A { Function<String, String> f = s -> s.trim(); }
                        """)
        );
        assertEquals(
                """
                        class A {
                            String s = \"""
                                    a
                                      b\\s
                                    "q"
                                    \""";
                        }
                        """,
                fixed("TextBlockMigration", false, """
                        class A {
                            String s = "a\\n" + "  b \\n" + "\\"q\\"\\n";
                        }
                        """)
        );
    }
}
