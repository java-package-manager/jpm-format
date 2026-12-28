package dev.jpm.format.inspections;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The inspections of threads, memory and speed: cases as in {@link InspectionsTest}, and what the fixes write.
 */
class SafetyInspectionsTest {
    static final Map<String, String> CASES = new LinkedHashMap<>();

    static {
        CASES.put("SynchronizedOnLiteralObject", """
                typed:class A { private static final String LOCK = "lock"; private final Object own = new Object(); private final String name; A(String n) { name = n; }
                  void f() { synchronized (»LOCK) { g(); } synchronized (»"x") { g(); } synchronized (own) { g(); } synchronized (name) { g(); } } void g() {} }""");
        CASES.put("SafeLock", """
                typed:import java.util.concurrent.locks.*;
                class A { final Lock lock = new ReentrantLock(); final ReadWriteLock rw = new ReentrantReadWriteLock(); int n;
                  void bad() { »lock.lock(); g(); lock.unlock(); } void both() { »rw.readLock().lock(); g(); rw.readLock().unlock(); }
                  void good() { lock.lock(); try { g(); } finally { lock.unlock(); } } void inside() { try { lock.lock(); g(); } finally { lock.unlock(); } }
                  void simple() { lock.lock(); n++; lock.unlock(); } void enter() { lock.lock(); g(); } void caught() { lock.lock(); try { g(); } catch (RuntimeException e) { lock.unlock(); throw e; } lock.unlock(); }
                  void other() { lock.lock(); g(); rw.readLock().unlock(); } void g() {} }""");
        CASES.put("AwaitNotInLoop", """
                typed:import java.util.concurrent.*; import java.util.concurrent.locks.*;
                class A { void f(Condition c, CountDownLatch l, boolean b) throws Exception { if (b) »c.await(); while (b) c.await(); c.await(1, TimeUnit.SECONDS); l.await(); } }""");
        CASES.put("WaitCalledOnCondition", """
                typed:import java.util.concurrent.locks.*;
                class A { void f(Condition c, Object o) throws Exception { synchronized (o) { while (true) { »c.wait(); o.wait(); c.await(); } } } }""");
        CASES.put("NotifyCalledOnCondition", """
                typed:import java.util.concurrent.locks.*;
                class A { void f(Condition c, Object o) { synchronized (o) { »c.notify(); »c.notifyAll(); c.signal(); o.notifyAll(); } } }""");
        CASES.put("WaitNotifyNotInSynchronizedContext", """
                typed:class A { public void f() throws Exception { while (true) »wait(); } public synchronized void g() throws Exception { while (true) wait(); }
                  public void h(Object o) throws Exception { synchronized (o) { while (true) o.wait(5); } } private void held() throws Exception { while (true) wait(); } }""");
        CASES.put("WaitNotifyNotInSynchronizedContext/notify", """
                typed:class A { public void f(Object o) { »o.notifyAll(); } public synchronized void g() { notify(); } void held() { notify(); }
                  static class B { public void notify(String s) {} public void h() { notify("a"); } } }""");
        CASES.put("SleepWhileHoldingLock", """
                class A { synchronized void f() throws Exception { »Thread.sleep(1); } void g() throws Exception { synchronized (this) { »Thread.sleep(1); } Thread.sleep(1);
                    synchronized (this) { new Thread(() -> { try { Thread.sleep(1); } catch (InterruptedException e) { return; } }); } } }""");
        CASES.put("FieldAccessedSynchronizedAndUnsynchronized", """
                typed:class A { private int a; private int b; private volatile int c; private int d; A() { a = 1; } synchronized void set(int x) { a = x; b = x; c = x; }
                  int a() { return »a; } synchronized int b() { return b; } private int held() { return b; } int c() { return c; } int d() { return d; } synchronized int e() { return d; } }""");
        CASES.put("AccessToNonThreadSafeStaticFieldFromInstance", """
                typed:import java.text.*; import java.time.format.*; import java.util.*;
                class A { static final SimpleDateFormat DAY = new SimpleDateFormat("yyyy"); static final DateFormat LOCKED = new SimpleDateFormat("yyyy"); static final DateTimeFormatter GOOD = DateTimeFormatter.ISO_DATE;
                  final DateFormat own = new SimpleDateFormat("yyyy"); static { DAY.setLenient(false); }
                  String f(Date d) { return »DAY.format(d) + DAY.format(d) + own.format(d); } synchronized String g(Date d) { return LOCKED.format(d); }
                  String h(Date d) { return ((DateFormat) LOCKED.clone()).format(d); } }""");
        CASES.put("CheckThenActOnConcurrentMap", """
                typed:import java.util.*; import java.util.concurrent.*;
                class A { final ConcurrentMap<String, Integer> m = new ConcurrentHashMap<>(); final Map<String, Integer> as = new ConcurrentHashMap<>(); final Map<String, Integer> plain = new HashMap<>();
                  void f(String k) { if (»!m.containsKey(k)) { m.put(k, 1); } if (»m.get(k) == null) m.put(k, 1); if (»as.containsKey(k)) return; as.put(k, 2); }
                  void g(String k) { Integer v = »m.get(k); if (v == null) { v = 1; m.put(k, v); } »m.put(k, m.getOrDefault(k, 0) + 1); »as.put(k, as.get(k) + 1); }
                  void h(String k, String o) { if (!m.containsKey(k)) m.put(o, 1); if (!plain.containsKey(k)) plain.put(k, 1); m.put(k, m.get(o)); m.putIfAbsent(k, 1);
                    ConcurrentMap<String, Integer> own = new ConcurrentHashMap<>(); if (!own.containsKey(k)) own.put(k, 1); }
                  synchronized void held(String k) { if (!m.containsKey(k)) m.put(k, 1); } }""");
        CASES.put("NonAtomicUpdateOfAtomic", """
                typed:import java.util.concurrent.atomic.*;
                class A { final AtomicInteger n = new AtomicInteger(); final AtomicBoolean done = new AtomicBoolean();
                  void f(int x) { »n.set(n.get() + 1); n.incrementAndGet(); n.set(x); if (!»done.get()) { done.set(true); f(x); } if (!done.get()) { f(x); done.set(true); }
                    AtomicInteger own = new AtomicInteger(); own.set(own.get() + 1); synchronized (this) { n.set(n.get() + 1); } } }""");
        CASES.put("IterationOverSynchronizedCollection", """
                typed:import java.util.*;
                class A { final List<String> l = Collections.synchronizedList(new ArrayList<>()); final Map<String, String> m = Collections.synchronizedMap(new HashMap<>()); final List<String> p = new ArrayList<>();
                  void f() { for (String s : »l) g(s); for (String s : »m.keySet()) g(s); »l.stream().count(); for (String s : p) g(s); for (String s : new ArrayList<>(l)) g(s); l.forEach(this::g);
                    synchronized (l) { for (String s : l) g(s); } } void g(String s) {} }""");
        CASES.put("UnsafeParallelStreamUpdate", """
                typed:import java.util.*; import java.util.concurrent.*; import java.util.stream.*;
                class A { void f(List<String> in) { List<String> out = new ArrayList<>(); in.parallelStream().forEach(»out::add); in.stream().parallel().map(String::trim).forEach(s -> { »out.add(s); }); in.stream().forEach(out::add);
                    Queue<String> safe = new ConcurrentLinkedQueue<>(); in.parallelStream().forEach(safe::add); in.parallelStream().forEach(s -> { List<String> own = new ArrayList<>(); own.add(s); });
                    in.parallelStream().forEach(s -> { synchronized (out) { out.add(s); } }); List<String> locked = Collections.synchronizedList(new ArrayList<>()); in.parallelStream().forEach(locked::add); } }""");
        CASES.put("SharedThreadLocalRandom", """
                typed:import java.util.*; import java.util.concurrent.*;
                class A { static final Random R = »ThreadLocalRandom.current(); Random own = new Random(); Random late; void f() { late = »ThreadLocalRandom.current(); Random r = ThreadLocalRandom.current(); r.nextInt(); } }""");
        CASES.put("VolatileArrayField", """
                typed:class A { volatile int[] v = {1}; int[] p = {1}; void f() { »v[0] = 1; »v[0]++; »v[0] += 2; p[0] = 1; v = new int[2]; int x = v[0]; synchronized (this) { v[0] = 1; } } }""");
        CASES.put("WhileLoopSpinsOnField", """
                typed:class A { boolean done; volatile boolean ok; int n; void f() { while (»!done); while (»n == 0) { Thread.onSpinWait(); } do { Thread.yield(); } while (»this.n != 3);
                    while (!ok); while (!done) { f(); } boolean b = false; while (b); } synchronized void g() { while (!done); } }""");
        CASES.put("MapModifiedInCompute", """
                typed:import java.util.*; import java.util.concurrent.*;
                class A { final Map<Integer, Integer> cache = new HashMap<>(); final ConcurrentHashMap<String, Integer> m = new ConcurrentHashMap<>(); final Map<String, Integer> tree = new ConcurrentSkipListMap<>();
                  int fib(int n) { return n < 2 ? n : cache.computeIfAbsent(n, k -> »fib(k - 1) + »fib(k - 2)); } void f(String s) { m.computeIfAbsent(s, k -> { »m.put("b", 1); return 1; });
                    m.computeIfAbsent(s, k -> m.size()); tree.computeIfAbsent(s, k -> tree.put("b", 1)); m.merge(s, 1, (a, b) -> cache.put(a, b)); m.compute(s, (k, v) -> v == null ? 1 : v + 1); } }""");
        CASES.put("SwallowedInterruptedException", """
                class A { void f() { try { Thread.sleep(1); } catch (»InterruptedException e) { e.printStackTrace(); } try { Thread.sleep(1); } catch (»InterruptedException | RuntimeException e) { log.warn("x", e); }
                    try { Thread.sleep(1); } catch (InterruptedException e) { throw new RuntimeException(e); } try { Thread.sleep(1); } catch (InterruptedException e) { } try { Thread.sleep(1); } catch (InterruptedException ignored) { f(); }
                    try { Thread.sleep(1); } catch (InterruptedException e) { return; } }
                  void g() { try { Thread.sleep(1); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }
                  void h() { try { Thread.sleep(1); } catch (InterruptedException e) { fail(e); } } void i(Process p) { try { p.waitFor(); } catch (InterruptedException e) { p.destroy(); } } }""");
        CASES.put("ThreadLocalNotStaticFinal", """
                typed:class A { static final ThreadLocal<String> GOOD = new ThreadLocal<>(); final ThreadLocal<String> »own = new ThreadLocal<>(); static ThreadLocal<String> »open; void f() { ThreadLocal<String> t = GOOD; } }""");
        CASES.put("ClosedResourceReturned", """
                typed:import java.io.*; import java.lang.foreign.*; import java.nio.file.*; import java.util.*; import java.util.stream.*;
                class A { MemorySegment kept; Stream<String> a(Path p) throws IOException { try (Stream<String> s = Files.lines(p)) { return »s.filter(String::isEmpty).map(String::trim); } }
                  List<String> b(Path p) throws IOException { try (Stream<String> s = Files.lines(p)) { return s.toList(); } } InputStream c(File f) throws IOException { try (InputStream in = new FileInputStream(f)) { return in; } }
                  InputStream d(File f) throws IOException { try (FileInputStream in = new FileInputStream(f)) { return »in; } } MemorySegment e() { try (Arena a = Arena.ofConfined()) { MemorySegment m = a.allocate(8); kept = »m; return »m.asSlice(4); } }
                  Stream<String> g(Path p) throws IOException { try (BufferedReader r = Files.newBufferedReader(p)) { return »r.lines(); } } Stream<String> h(Path p) throws IOException { try (Stream<String> s = Files.lines(p)) { return s.toList().stream(); } }
                  long i() { try (Arena a = Arena.ofConfined()) { MemorySegment m = a.allocate(8); return m.byteSize(); } } ByteArrayOutputStream j() throws IOException { try (ByteArrayOutputStream o = new ByteArrayOutputStream()) { return o; } } }""");
        CASES.put("GlobalArenaAllocationInLoop", """
                typed:import java.lang.foreign.*;
                class A { static final MemorySegment ONE = Arena.global().allocate(8); void f(int n) { for (int i = 0; i < n; i++) { »Arena.global().allocate(8); Arena.ofAuto().allocate(8); } Arena.global().allocate(8); } }""");
        CASES.put("ThreadLocalSetWithoutRemove", """
                typed:class A { private static final ThreadLocal<String> A = new ThreadLocal<>(); private static final ThreadLocal<String> B = new ThreadLocal<>(); static final ThreadLocal<String> C = new ThreadLocal<>();
                  void f() { »A.set("a"); A.get(); B.set("b"); B.remove(); C.set("c"); } }""");
        CASES.put("DynamicRegexReplaceableByCompiledPattern", """
                typed:import java.util.*; import java.util.regex.*;
                class A { static final String WORD = "\\\\w+"; void f(List<String> l, String t, String[] parts) { for (String s : l) { »s.matches("a.*"); »s.replaceAll(WORD, "b"); s.split(","); s.split("\\\\."); »s.split(", *"); s.matches(t); »Pattern.compile("a+"); }
                    for (String s : t.split(", *")) t.trim(); l.stream().filter(s -> »s.matches("a+")).toList(); Optional.of(t).map(s -> s.split(" +")); t.matches("a+");
                    for (String s : l) { if (s.isEmpty()) throw new IllegalStateException(s.replaceAll("a+", "")); } for (String s : l) { if (s.isEmpty()) { t = s.replaceAll("a+", ""); break; } } } }""");
        CASES.put("KeySetIterationMayUseEntrySet", """
                typed:import java.util.*;
                class A { void f(Map<String, Integer> m, Map<String, Integer> o) { for (String k : »m.keySet()) g(k, m.get(k)); for (String k : m.keySet()) g(k, 1); for (String k : m.keySet()) g(k, o.get(k));
                    for (String k : m.keySet()) m.put(k, m.get(k) + 1); for (String k : m.keySet()) if (k.isEmpty()) g(k, m.get(k)); for (String k : m.keySet()) { if (k.isEmpty()) continue; g(k, m.get(k)); }
                    boolean b = false; for (String k : m.keySet()) b |= k.isEmpty() && m.get(k) == 1; for (String k : »m.keySet()) if (m.get(k) > 1) g(k, 1); } void g(String s, int i) {} }""");
        CASES.put("UrlHashCode/collections", """
                typed:import java.net.*; import java.util.*;
                class A { Set<URL> s = »new HashSet<>(); Map<URL, String> m = »new HashMap<>(); Map<String, URL> v = new HashMap<>(); Set<URI> u = new HashSet<>(); List<URL> l = new ArrayList<>(); }""");
        CASES.put("UrlHashCode", """
                typed:import java.net.*;
                class A { boolean f(URL a, URL b, URI c) { return »a.equals(b) || »a.hashCode() == 1 || c.equals(c) || a.sameFile(b); } }""");
        CASES.put("ObjectCreatedPerCall", """
                typed:import java.security.*; import java.util.*; import java.net.http.*;
                class A { static final Random R = new Random(); static final int SEED = new Random().nextInt(); int f(int n) { for (int i = 0; i < n; i++) { Random r = »new Random(); r.nextInt(); } Random once = new Random();
                    return »new Random().nextInt() + (»new SecureRandom()).nextInt() + new Random(1).nextInt() + R.nextInt(); } public static void main(String[] a) { new Random().nextInt(); }
                  void h(HttpRequest q) throws Exception { »HttpClient.newHttpClient().send(q, HttpResponse.BodyHandlers.ofString()); HttpClient c = HttpClient.newHttpClient(); } }""");
        CASES.put("UnbufferedIo", """
                typed:import java.io.*; import java.nio.file.*;
                class A { void f(File x, Path p, byte[] all) throws IOException { try (InputStream in = new FileInputStream(x); InputStream b = new BufferedInputStream(new FileInputStream(x)); OutputStream out = Files.newOutputStream(p)) {
                    int c; while ((c = »in.read()) != -1) { »out.write(c); out.write(all); } while (b.read() != -1) { } in.read(); } } }""");
        CASES.put("EnumValuesInLoop", """
                typed:class A { enum C { X, Y } void f() { for (int i = 0; i < »C.values().length; i++) { C c = »C.values()[i]; } for (C c : C.values()) { } C first = C.values()[0]; int n = C.values().length; } }""");
        CASES.put("QuadraticListAccess", """
                typed:import java.util.*;
                class A { void f(int n) { List<String> l = new LinkedList<>(); List<String> a = new ArrayList<>(); LinkedList<String> d = new LinkedList<>(); for (int i = 0; i < n; i++) { »l.get(i); a.get(i); a.remove(0); a.add(0, "x"); d.removeFirst(); l.get(0);
                      List<String> own = new ArrayList<>(); own.add(0, "x"); } l.get(n); a.remove(0); while (!a.isEmpty()) »a.removeFirst(); while (a.size() > 1) { »a.remove(0); } while (!d.isEmpty()) d.remove(0); while (n > 0) a.remove(0); } }""");
        CASES.put("EagerDefaultWithSideEffect", """
                typed:import java.util.*;
                class A { int made; final int n = 1; String make() { made++; return "a"; } String pure() { return "b" + n; } String f(Optional<String> o, Map<String, String> m) {
                    return o.orElse(»make()) + o.orElseGet(this::make) + o.orElse(pure()) + m.getOrDefault("k", »make()) + Objects.requireNonNullElse(m.get("a"), »make()) + o.orElse("c"); } }""");
        CASES.put("BlockingCallInEventHandler", """
                typed:package org.bukkit.event; import java.util.concurrent.*;
                @interface EventHandler {} class Join {} class AsyncChat {} class A { @EventHandler void f(Join e) throws Exception { »Thread.sleep(1); Thread.startVirtualThread(() -> future().join()); »future().join(); future().getNow(1); }
                  @EventHandler void g(AsyncChat e) throws Exception { Thread.sleep(1); } void h(Join e) throws Exception { Thread.sleep(1); } CompletableFuture<Integer> future() { return null; } }""");
        CASES.put("SlowAbstractSetRemoveAll", """
                typed:import java.util.*;
                class A { void f(Set<String> s, List<String> l, Set<String> o) { »s.removeAll(l); s.removeAll(o); l.removeAll(l); s.removeAll(List.of("a")); boolean b = »s.removeAll(l); } }""");
        CASES.put("UseBulkOperation", """
                typed:import java.util.*;
                class A { void f(List<String> from, List<String> to, String[] a, List<Integer> n, List<Integer> m) { »for (String s : from) to.add(s); »for (String s : from) { to.add(s); } »from.forEach(to::add); for (String s : from) { to.add(s.trim()); }
                    for (String s : a) to.add(s); for (int i : n) m.add(i); for (String s : from) { to.add(s); from.size(); } } }""");
        CASES.put("ManualArrayToCollectionCopy", """
                typed:import java.util.*;
                class A { void f(String[] a, int[] n, List<String> to, List<Integer> l) { »for (String s : a) to.add(s); for (int i : n) l.add(i); for (String s : to) to.add(s); for (String s : a) to.add(s + 1); } }""");
        CASES.put("ManualArrayCopy", """
                typed:class A { void f(int[] a, int[] b, long[] l, int n) { »for (int i = 0; i < a.length; i++) b[i] = a[i]; for (int i = 0; i < a.length; i++) l[i] = a[i]; for (int i = 0; i < a.length; i++) b[i] = a[i] + 1;
                    for (int i = 1; i < a.length; i++) b[i] = a[i]; for (int i = 0; i < n; i++) b[i] = a[i]; for (int i = 0; i < a.length; i += 2) b[i] = a[i]; } }""");
        CASES.put("ReplaceInefficientStreamCount", """
                typed:import java.util.*; import java.util.stream.*;
                class A { void f(List<String> l, Stream<String> s) { long n = »l.stream().count(); boolean b = »l.stream().filter(String::isEmpty).count() > 0 || »l.stream().filter(String::isEmpty).count() == 0 || l.stream().filter(String::isEmpty).count() > 1;
                    int k = »s.toList().size() + »l.stream().filter(String::isEmpty).collect(Collectors.toList()).size() + l.size(); n = l.stream().distinct().count(); } }""");
        CASES.put("WrapperTypeMayBePrimitive", """
                typed:import java.util.*;
                class A { long f(List<Long> l) { »Long sum = 0L; for (long x : l) sum += x; Integer given = 1; g(given); Integer none = null; Long from = l.get(0); Integer i = 1; i = null; Integer m = 2; m.toString();
                    »Boolean seen = false; if (seen) seen = true; long p = 0; Long a = 1L; Long b = 1L; boolean q = a == b; return sum + p; } void g(Object o) {} }""");
        CASES.put("MapReplaceableByEnumMap", """
                typed:import java.util.*;
                class A { enum C { X } Map<C, String> m = »new HashMap<>(); Map<String, C> n = new HashMap<>(); Map<C, String> e = new EnumMap<>(C.class); }""");
        CASES.put("SetReplaceableByEnumSet", """
                typed:import java.util.*;
                class A { enum C { X } Set<C> m = »new HashSet<>(); Set<String> n = new HashSet<>(); Set<C> e = EnumSet.noneOf(C.class); }""");
    }

    @Test
    void fixesDoTheSameAtOnce() {
        String head = "import java.util.*;\nclass A { void f(List<String> l, Set<String> s, String[] a, String[] b) { ";
        String[][] all = {
            {"SlowAbstractSetRemoveAll", "s.removeAll(l);", "l.forEach(s::remove);"},
            {"UseBulkOperation", "for (String x : l) { s.add(x); }", "s.addAll(l);"},
            {"UseBulkOperation", "l.forEach(s::add);", "s.addAll(l);"},
            {"ManualArrayToCollectionCopy", "for (String x : a) l.add(x);", "Collections.addAll(l, a);"},
            {
                "ManualArrayCopy", "for (int i = 0; i < a.length; i++) b[i] = a[i];",
                "System.arraycopy(a, 0, b, 0, a.length);"
            },
            {"ReplaceInefficientStreamCount", "if (l.stream().count() > 2) return;", "if (l.size() > 2) return;"},
            {"WrapperTypeMayBePrimitive", "Integer n = 0; n++;", "int n = 0; n++;"}
        };
        for (String[] c : all)
            assertEquals(head + c[2] + " } }\n", InspectionsTest.fixed(c[0], true, head + c[1] + " } }\n"), c[0]);
    }
}
