package dev.jpm.format.nullness;

import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * What is known about an object of the JDK that decides whether some of its methods throw.
 */
public enum Trait {
    /**
     * An {@code Optional} without a value.
     */
    ABSENT,
    /**
     * An {@code Optional} with a value.
     */
    PRESENT,
    /**
     * A collection without elements or an iterator at its end, until any code runs that may change it.
     */
    EMPTY,
    /**
     * A collection whose every method that would change it throws.
     */
    UNMODIFIABLE,
    /**
     * A collection nothing can be added to.
     */
    FIXED_SIZE,
    /**
     * A reader, writer or the like that was closed.
     */
    CLOSED;

    private static final Pattern UTIL = Pattern.compile("java\\.util\\.\\w+");
    private static final Set<String> CHANGES = Set.of(
            "add",
            "addAll",
            "remove",
            "removeIf",
            "removeAll",
            "retainAll",
            "clear",
            "put",
            "putAll",
            "putIfAbsent",
            "compute",
            "computeIfAbsent",
            "computeIfPresent",
            "merge",
            "set",
            "replace",
            "replaceAll",
            "sort",
            "addFirst",
            "addLast",
            "removeFirst",
            "removeLast"
    );
    private static final Set<String> NEEDS_ELEMENT = Set.of(
            "getFirst",
            "getLast",
            "removeFirst",
            "removeLast",
            "next",
            "element",
            "first",
            "last",
            "firstKey",
            "lastKey",
            "pop"
    );
    private static final Set<String> EMPTY_ONES = Set.of("emptyList", "emptySet", "emptyMap");
    private static final Set<String> GETS = Set.of("get", "getAsInt", "getAsLong", "getAsDouble");
    private static final Set<String> CLOSABLE = Set.of(
            "java.io.BufferedReader",
            "java.io.FileReader",
            "java.io.InputStreamReader",
            "java.io.FileInputStream",
            "java.io.FileOutputStream",
            "java.io.BufferedWriter",
            "java.io.FileWriter",
            "java.io.OutputStreamWriter",
            "java.io.RandomAccessFile",
            "java.util.Scanner",
            "java.util.zip.ZipFile",
            "java.util.jar.JarFile"
    );
    private static final Pattern USES = Pattern.compile(
            "read\\w*|write\\w*|append|newLine|ready|skip|seek|next\\w*|hasNext\\w*|getEntry|entries"
    );

    private static String owner(ExecutableElement e) {
        return e.getEnclosingElement().toString();
    }

    private static boolean isOptional(String owner) {
        return owner.startsWith("java.util.Optional");
    }

    /**
     * What a call of {@code e} without arguments that returned {@code outcome} says about its receiver, or null.
     */
    static Trait given(ExecutableElement e, boolean outcome) {
        if (!e.getParameters().isEmpty()) return null;
        String owner = owner(e);
        return switch (e.getSimpleName().toString()) {
            case "isPresent" -> !isOptional(owner) ? null : outcome ? PRESENT : ABSENT;
            case "isEmpty" -> isOptional(owner)
                    ? outcome ? ABSENT : PRESENT
                    : outcome && UTIL.matcher(owner).matches() ? EMPTY : null;
            case "hasNext" -> !outcome && (owner.equals("java.util.Iterator") || owner.equals("java.util.ListIterator"))
                    ? EMPTY
                    : null;
            default -> null;
        };
    }

    /**
     * What is known about the result of {@code e}, a method or constructor.
     */
    static Set<Trait> ofResult(ExecutableElement e) {
        String owner = owner(e), name = e.getSimpleName().toString();
        boolean none = e.getParameters().isEmpty();
        return switch (owner) {
            case "java.util.List", "java.util.Set", "java.util.Map" -> switch (name) {
                case "of" -> none ? Set.of(UNMODIFIABLE, EMPTY) : Set.of(UNMODIFIABLE);
                case "copyOf", "ofEntries" -> Set.of(UNMODIFIABLE);
                default -> Set.of();
            };
            case "java.util.Collections" -> name.startsWith("unmodifiable")
                    ? Set.of(UNMODIFIABLE)
                    : EMPTY_ONES.contains(name)
                            ? Set.of(FIXED_SIZE, EMPTY)
                            : name.startsWith("singleton") ? Set.of(FIXED_SIZE) : Set.of();
            case "java.util.Arrays" -> name.equals("asList") ? Set.of(FIXED_SIZE) : Set.of();
            case "java.util.stream.Stream" -> name.equals("toList") ? Set.of(UNMODIFIABLE) : Set.of();
            case "java.util.Optional", "java.util.OptionalInt", "java.util.OptionalLong", "java.util.OptionalDouble" ->
                    name.equals("of") ? Set.of(PRESENT) : name.equals("empty") ? Set.of(ABSENT) : Set.of();
            case "java.util.ArrayList", "java.util.LinkedList", "java.util.ArrayDeque", "java.util.HashSet",
                    "java.util.LinkedHashSet", "java.util.TreeSet", "java.util.PriorityQueue", "java.util.TreeMap" ->
                    name.equals("<init>")
                            && e.getParameters().stream().allMatch(p -> p.asType().getKind().isPrimitive())
                            ? Set.of(EMPTY)
                            : Set.of();
            default -> Set.of();
        };
    }

    /**
     * Why a call of {@code e} on something with {@code traits} throws, or null if it is not known to.
     */
    static String failure(ExecutableElement e, Set<Trait> traits) {
        if (traits.isEmpty()) return null;
        String owner = owner(e), name = e.getSimpleName().toString();
        int params = e.getParameters().size();
        if (traits.contains(ABSENT) && takesValue(e)) return "the Optional is empty";
        if (traits.contains(CLOSED) && USES.matcher(name).matches()) return "it was closed before";
        if (!UTIL.matcher(owner).matches() || isOptional(owner)) return null;
        if (traits.contains(EMPTY)) {
            boolean isIterator = owner.endsWith("Iterator");
            boolean needs = params == 0
                    && (NEEDS_ELEMENT.contains(name)
                            || name.equals("remove") && !isIterator
                            || name.equals("peek") && owner.equals("java.util.Stack"))
                    || params == 1 && name.equals("get") && owner.endsWith("List");
            if (needs) return isIterator ? "the iterator has no more elements" : "the collection is empty";
        }
        if (traits.contains(UNMODIFIABLE) && CHANGES.contains(name)) return "the collection is unmodifiable";
        return traits.contains(FIXED_SIZE) && (name.equals("add") || name.equals("put"))
                ? "nothing can be added to the collection"
                : null;
    }

    /**
     * True if {@link #failure} may give a reason for {@code e}.
     */
    static boolean matters(ExecutableElement e) {
        return failure(e, Set.of(ABSENT, CLOSED)) != null
                || failure(e, Set.of(EMPTY)) != null
                || failure(e, Set.of(UNMODIFIABLE)) != null;
    }

    /**
     * True if {@code e} is a method of an {@code Optional} that throws if there is no value.
     */
    private static boolean takesValue(ExecutableElement e) {
        return gets(e)
                || isOptional(owner(e))
                        && e.getParameters().isEmpty()
                        && e.getSimpleName().contentEquals("orElseThrow");
    }

    /**
     * True if {@code e} is {@code Optional.get()} or the like, whose name does not say that it may throw.
     */
    static boolean gets(ExecutableElement e) {
        return isOptional(owner(e)) && GETS.contains(e.getSimpleName().toString()) && e.getParameters().isEmpty();
    }

    /**
     * True if {@code type} is a class of the JDK that cannot be used once it is closed.
     */
    static boolean closable(TypeMirror type) {
        if (!(type instanceof DeclaredType d)) return false;
        Element e = d.asElement();
        return CLOSABLE.contains(e.toString());
    }
}
