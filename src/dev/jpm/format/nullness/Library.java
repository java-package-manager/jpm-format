package dev.jpm.format.nullness;

import javax.lang.model.element.ExecutableElement;
import javax.lang.model.type.TypeKind;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * What is known about the JDK's methods beyond the contracts in {@link Contracts}: the numbers they throw for, and those that
 * may return null. Keys are class, name and number of parameters.
 */
final class Library {
    /**
     * Two parameters of which the first may not be greater than the second, or not equal to it either.
     */
    record Order(int first, int second, boolean mayBeEqual) {}

    /**
     * What the length of an array, a string or a collection may be.
     */
    static final Range LENGTH = new Range(0, Integer.MAX_VALUE);

    private static final Range NEGATIVE = new Range(Long.MIN_VALUE, -1);
    private static final Range NOT_POSITIVE = new Range(Long.MIN_VALUE, 0);

    private static final Map<String, List<Contracts.Failure>> FAILURES = Map.ofEntries(
            first("java.util.ArrayList.<init>/1", NEGATIVE),
            first("java.util.HashMap.<init>/1", NEGATIVE),
            first("java.util.HashSet.<init>/1", NEGATIVE),
            first("java.util.LinkedHashMap.<init>/1", NEGATIVE),
            first("java.util.LinkedHashSet.<init>/1", NEGATIVE),
            first("java.lang.StringBuilder.<init>/1", NEGATIVE),
            first("java.util.PriorityQueue.<init>/1", NOT_POSITIVE),
            first("java.util.List.get/1", NEGATIVE),
            first("java.util.ArrayList.get/1", NEGATIVE),
            first("java.util.LinkedList.get/1", NEGATIVE),
            first("java.lang.String.repeat/1", NEGATIVE),
            first("java.lang.String.charAt/1", NEGATIVE),
            first("java.lang.String.substring/1", NEGATIVE),
            first("java.lang.String.substring/2", NEGATIVE),
            first("java.lang.Thread.sleep/1", NEGATIVE),
            first("java.util.Collections.nCopies/2", NEGATIVE),
            first("java.util.stream.Stream.limit/1", NEGATIVE),
            first("java.util.stream.Stream.skip/1", NEGATIVE),
            first("java.util.Random.nextInt/1", NOT_POSITIVE),
            first("java.util.concurrent.ThreadLocalRandom.nextInt/1", NOT_POSITIVE),
            first("java.util.concurrent.Executors.newFixedThreadPool/1", NOT_POSITIVE),
            first("java.util.concurrent.Executors.newFixedThreadPool/2", NOT_POSITIVE),
            first("java.util.concurrent.Executors.newScheduledThreadPool/1", NEGATIVE),
            first("java.util.concurrent.CountDownLatch.<init>/1", NEGATIVE),
            first("java.util.concurrent.ArrayBlockingQueue.<init>/1", NOT_POSITIVE),
            first("java.util.concurrent.LinkedBlockingQueue.<init>/1", NOT_POSITIVE),
            first("java.nio.ByteBuffer.allocate/1", NEGATIVE),
            Map.entry("java.util.Arrays.copyOf/2", List.of(new Contracts.Failure(1, NEGATIVE))),
            Map.entry(
                    "java.lang.Thread.setPriority/1",
                    List.of(
                            new Contracts.Failure(0, NOT_POSITIVE),
                            new Contracts.Failure(0, new Range(11, Long.MAX_VALUE)))));

    private static final Map<String, Order> ORDERS = Map.of(
            "java.lang.String.substring/2",
            new Order(0, 1, true),
            "java.util.List.subList/2",
            new Order(0, 1, true),
            "java.util.Arrays.copyOfRange/3",
            new Order(1, 2, true),
            "java.lang.Math.clamp/3",
            new Order(1, 2, true),
            "java.util.concurrent.ThreadLocalRandom.nextInt/2",
            new Order(0, 1, false));

    private static final Set<String> NULLABLE = Set.of(
            "java.lang.System.getProperty/1",
            "java.lang.System.getenv/1",
            "java.lang.System.console/0",
            "java.io.File.list/0",
            "java.io.File.list/1",
            "java.io.File.listFiles/0",
            "java.io.File.listFiles/1",
            "java.io.File.getParent/0",
            "java.io.File.getParentFile/0",
            "java.io.BufferedReader.readLine/0",
            "java.lang.Class.getResource/1",
            "java.lang.Class.getResourceAsStream/1",
            "java.lang.ClassLoader.getResource/1",
            "java.lang.ClassLoader.getResourceAsStream/1");

    /**
     * Methods that return null when a collection is empty.
     */
    private static final Pattern NULL_IF_EMPTY = Pattern.compile(
            "java\\.util\\.(Queue|Deque|ArrayDeque|LinkedList|PriorityQueue)\\.(poll|peek)(First|Last)?/0");
    private static final Pattern MAP_GET = Pattern.compile("java\\.util\\.\\w*Map\\.get/1");

    /**
     * System properties that every JVM has.
     */
    static final Pattern ALWAYS_SET =
            Pattern.compile("(java|os|user)\\.\\w+(\\.\\w+)*|(file|path|line)\\.separator|native\\.encoding");

    private Library() {}

    private static Map.Entry<String, List<Contracts.Failure>> first(String method, Range when) {
        return Map.entry(method, List.of(new Contracts.Failure(0, when)));
    }

    static String key(ExecutableElement m) {
        return m.getEnclosingElement() + "." + m.getSimpleName() + "/" + m.getParameters().size();
    }

    /**
     * The numbers for which {@code m} throws, those within what its parameter's type allows.
     */
    static List<Contracts.Failure> failures(ExecutableElement m) {
        List<Contracts.Failure> out = new ArrayList<>();
        for (Contracts.Failure f : FAILURES.getOrDefault(key(m), List.of())) {
            var type = m.getParameters().get(f.param()).asType();
            Range all = type.getKind().isPrimitive() ? Range.of(type) : null;
            if (all != null && all.and(f.when()) != null) out.add(new Contracts.Failure(f.param(), all.and(f.when())));
        }
        return out;
    }

    /**
     * The numbers {@code m} may return if it returns a length or an index; else null.
     */
    static Range result(ExecutableElement m) {
        String name = m.getSimpleName().toString();
        if (!name.equals("size") && !name.equals("length") && !name.equals("indexOf") && !name.equals("lastIndexOf"))
            return null;
        String owner = m.getEnclosingElement().toString();
        if (!owner.startsWith("java.util.") && !owner.startsWith("java.lang.")
                || m.getReturnType().getKind() != TypeKind.INT)
            return null;
        return name.endsWith("ndexOf") ? new Range(-1, Integer.MAX_VALUE) : m.getParameters().isEmpty() ? LENGTH : null;
    }

    static Order order(ExecutableElement m) {
        return ORDERS.get(key(m));
    }

    static boolean mayReturnNull(ExecutableElement m) {
        return NULLABLE.contains(key(m));
    }

    static boolean returnsNullIfEmpty(ExecutableElement m) {
        return m.getSimpleName().toString().startsWith("p") && NULL_IF_EMPTY.matcher(key(m)).matches();
    }

    static boolean looksUp(ExecutableElement m) {
        return m.getSimpleName().contentEquals("get") && MAP_GET.matcher(key(m)).matches();
    }

    /**
     * The contract of the collections' {@code of}, {@code copyOf} and {@code entry}, which take no null; else none.
     */
    static List<Clause> withoutNulls(ExecutableElement m) {
        String owner = m.getEnclosingElement().toString(), name = m.getSimpleName().toString();
        if (!owner.equals("java.util.List") && !owner.equals("java.util.Set") && !owner.equals("java.util.Map")
                || !name.equals("of") && !name.equals("copyOf") && !name.equals("entry") && !name.equals("ofEntries"))
            return List.of();
        int n = m.getParameters().size();
        List<Clause.Arg> any = Collections.nCopies(n, Clause.Arg.ANY);
        List<Clause> out = new ArrayList<>();
        for (int k = 0; k < n; k++) {
            List<Clause.Arg> args = new ArrayList<>(any);
            args.set(k, Clause.Arg.NULL);
            out.add(new Clause(args, Clause.Effect.FAIL, -1));
        }
        out.add(new Clause(any, Clause.Effect.NOT_NULL, -1));
        return out;
    }
}
