package dev.jpm.format.nullness;

import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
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
    record Order(int first, int second, boolean mayBeEqual) {
    }

    /**
     * What a method returns that has to do with a length: that of its receiver, or a list with as many elements as the call has
     * arguments or the first one says.
     */
    enum Returned {
        LENGTH,
        LIST_OF_ARGUMENTS,
        LIST_OF_FIRST,
        OTHER
    }

    /**
     * A parameter that has to be less than a length, or may also be the length itself.
     */
    record Index(int param, boolean mayBeLength) {
    }

    /**
     * What a method has to do with the length, called {@code name}, of its receiver, or of its parameter {@code array} if that is
     * not -1. {@code lasts} if that length never changes.
     */
    record Lengths(Returned returned, List<Index> indexes, int array, String name, boolean lasts) {
    }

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
                            new Contracts.Failure(0, new Range(11, Long.MAX_VALUE))
                    )
            )
    );

    private static final Map<String, Order> ORDERS = Map.of(
            "java.lang.String.substring/2", new Order(0, 1, true),
            "java.util.List.subList/2", new Order(0, 1, true),
            "java.util.Arrays.copyOfRange/3", new Order(1, 2, true),
            "java.lang.Math.clamp/3", new Order(1, 2, true),
            "java.util.concurrent.ThreadLocalRandom.nextInt/2", new Order(0, 1, false)
    );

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
            "java.lang.ClassLoader.getResourceAsStream/1"
    );

    /**
     * Methods that return null when a collection is empty.
     */
    private static final Pattern NULL_IF_EMPTY = Pattern.compile(
            "java\\.util\\.(Queue|Deque|ArrayDeque|LinkedList|PriorityQueue)\\.(poll|peek)(First|Last)?/0"
    );
    private static final Pattern MAP_GET = Pattern.compile("java\\.util\\.\\w*Map\\.get/1");

    /**
     * System properties that every JVM has.
     */
    static final Pattern ALWAYS_SET = Pattern.compile(
            "(java|os|user)\\.\\w+(\\.\\w+)*|(file|path|line)\\.separator|native\\.encoding"
    );

    private static final Set<String> LISTS = Set.of(
            "java.util.List", "java.util.ArrayList", "java.util.LinkedList", "java.util.Vector"
    );
    private static final Set<String> TEXTS = Set.of(
            "java.lang.CharSequence",
            "java.lang.AbstractStringBuilder",
            "java.lang.StringBuilder",
            "java.lang.StringBuffer"
    );

    private static final Set<String> COLLECTIONS = Set.of(
            "java.util.Collection",
            "java.util.List",
            "java.util.Set",
            "java.util.Map",
            "java.util.Queue",
            "java.util.Deque",
            "java.util.ArrayList",
            "java.util.LinkedList",
            "java.util.ArrayDeque",
            "java.util.HashMap",
            "java.util.HashSet",
            "java.util.LinkedHashMap",
            "java.util.LinkedHashSet"
    );
    private static final Pattern ERRORS = Pattern.compile("java\\.(lang|util|io)\\.\\w*(Exception|Error|Throwable)");
    private static final Set<String> ASKS = Set.of(
            "java.lang.String.equals/1",
            "java.lang.String.equalsIgnoreCase/1",
            "java.lang.String.startsWith/1",
            "java.lang.String.endsWith/1",
            "java.lang.String.contains/1",
            "java.lang.String.isEmpty/0",
            "java.lang.String.isBlank/0",
            "java.util.Objects.equals/2"
    );

    private static final Set<String> READING = Set.of("get", "size", "length", "charAt", "isEmpty");
    private static final Set<String> FILLING = Set.of("add", "put", "append", "addFirst", "addLast", "push");

    private Library() {
    }

    /**
     * What {@code m} has to do with lengths, or null.
     */
    static Lengths lengths(ExecutableElement m) {
        String owner = m.getEnclosingElement().toString(), name = m.getSimpleName().toString();
        String call = name + "/" + m.getParameters().size();
        if (LISTS.contains(owner)) {
            boolean number = !m.getParameters().isEmpty()
                    && m.getParameters().getFirst().asType().getKind() == TypeKind.INT;
            if (name.equals("of") && owner.equals("java.util.List"))
                return new Lengths(Returned.LIST_OF_ARGUMENTS, List.of(), -1, "size", true);
            return switch (call) {
                case "size/0" -> new Lengths(Returned.LENGTH, List.of(), -1, "size", false);
                case "get/1", "set/2", "remove/1" -> number ? indexes("size", new Index(0, false)) : null;
                case "add/2" -> number ? indexes("size", new Index(0, true)) : null;
                case "subList/2" -> indexes("size", new Index(0, true), new Index(1, true));
                default -> null;
            };
        }
        if (owner.equals("java.lang.String") || TEXTS.contains(owner)) {
            return switch (call) {
                case "length/0" -> new Lengths(
                        Returned.LENGTH,
                        List.of(),
                        -1,
                        "length",
                        owner.equals("java.lang.String")
                );
                case "charAt/1", "codePointAt/1", "setCharAt/2", "deleteCharAt/1" -> indexes(
                        "length",
                        new Index(0, false)
                );
                case "substring/1" -> indexes("length", new Index(0, true));
                case "substring/2" -> indexes("length", new Index(0, true), new Index(1, true));
                default -> null;
            };
        }
        return switch (owner + "." + call) {
            case "java.util.Arrays.asList/1", "java.util.Collections.singletonList/1" -> new Lengths(
                    Returned.LIST_OF_ARGUMENTS,
                    List.of(),
                    -1,
                    "size",
                    true
            );
            case "java.util.Collections.nCopies/2" -> new Lengths(Returned.LIST_OF_FIRST, List.of(), -1, "size", true);
            case "java.util.Arrays.copyOfRange/3" -> new Lengths(
                    Returned.OTHER,
                    List.of(new Index(1, true)),
                    0,
                    "length",
                    true
            );
            default -> null;
        };
    }

    private static Lengths indexes(String name, Index... all) {
        return new Lengths(Returned.OTHER, List.of(all), -1, name, false);
    }

    /**
     * True if {@code m} only reads the list or string it is called on.
     */
    static boolean reads(ExecutableElement m) {
        String owner = m.getEnclosingElement().toString();
        return (LISTS.contains(owner) || TEXTS.contains(owner)) && READING.contains(m.getSimpleName().toString());
    }

    /**
     * True if {@code m} puts something into the collection or text it is called on, and calls no code it is given.
     */
    static boolean fills(ExecutableElement m) {
        String owner = m.getEnclosingElement().toString();
        return (owner.startsWith("java.util.") || TEXTS.contains(owner))
                && FILLING.contains(m.getSimpleName().toString());
    }

    /**
     * True if {@code m} asks what a string is, so that {@link Words#ask} knows it.
     */
    static boolean asksWords(ExecutableElement m) {
        return ASKS.contains(key(m));
    }

    /**
     * True if {@code m} runs no code of the project but what elements of a collection have for {@code equals} and the like, so that
     * it changes no field.
     */
    static boolean quiet(ExecutableElement m) {
        String owner = m.getEnclosingElement().toString();
        boolean made = m.getKind() == ElementKind.CONSTRUCTOR;
        if (made && (owner.equals("java.lang.Record") || owner.equals("java.lang.Enum"))) return true;
        boolean collection = COLLECTIONS.contains(owner);
        boolean error = made && ERRORS.matcher(owner).matches();
        if (!collection && !error && !TEXTS.contains(owner) && !owner.equals("java.io.PrintStream")) return false;
        for (VariableElement p : m.getParameters()) {
            String type = p.asType().toString();
            if (type.startsWith("java.util.function.") || type.startsWith("java.util.Comparator")) return false;
            if (!collection && (type.equals("java.lang.Object") || type.equals("java.lang.CharSequence"))) return false;
        }
        return true;
    }

    /**
     * True if the iterator of a {@code type}, an {@code Iterable}, is one of the JDK's.
     */
    static boolean isCollection(TypeMirror type) {
        return type instanceof DeclaredType d && COLLECTIONS.contains(d.asElement().toString());
    }

    /**
     * True if {@code m} is {@code isEmpty()} of a string.
     */
    static boolean saysEmpty(ExecutableElement m) {
        return m.getSimpleName().contentEquals("isEmpty")
                && m.getEnclosingElement().toString().equals("java.lang.String");
    }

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
     * True if {@code m} is the collections' {@code of}, {@code copyOf}, {@code entry} or {@code ofEntries}: they throw if an
     * argument is null, also one of those that a parameter such as {@code E...} takes.
     */
    static boolean refusesNull(ExecutableElement m) {
        return switch (m.getSimpleName().toString()) {
            case "of", "copyOf", "entry", "ofEntries" -> switch (m.getEnclosingElement().toString()) {
                case "java.util.List", "java.util.Set", "java.util.Map" -> true;
                default -> false;
            };
            default -> false;
        };
    }

    /**
     * The contract of the collections' {@code of}, {@code copyOf} and {@code entry}, which take no null; else none.
     */
    static List<Clause> withoutNulls(ExecutableElement m) {
        if (!refusesNull(m)) return List.of();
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
