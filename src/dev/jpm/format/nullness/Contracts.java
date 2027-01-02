package dev.jpm.format.nullness;

import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompoundAssignmentTree;
import com.sun.source.tree.EnhancedForLoopTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.SynchronizedTree;
import com.sun.source.tree.ThrowTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TryTree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreeScanner;
import dev.jpm.format.api.TypeInfo;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * The contracts of methods: what {@code @Contract} says about a method or about one it overrides, what is known about
 * the JDK's, and what the body of a method that cannot be overridden shows, when its source is part of the project.
 */
public final class Contracts {
    /**
     * What is known about a method. {@code explicit} if the clauses come from an annotation; {@code pure} if a call does
     * nothing but compute its result; {@code failures} are the numbers for which its body throws, which no clause can say;
     * {@code ends} if it never returns, but because it ends the program or runs forever, not because it throws. {@code lengths}
     * is what it has to do with the length of something, or null.
     */
    public record Known(
            List<Clause> clauses,
            boolean explicit,
            boolean pure,
            List<Failure> failures,
            boolean ends,
            Library.Lengths lengths
    ) {
        static final Known NOTHING = new Known(List.of(), false, false, List.of(), false, null);

        /**
         * True if the method throws for some arguments, by a clause or a number.
         */
        public boolean fails() {
            if (!failures.isEmpty()) return true;
            for (Clause c : clauses)
                if (c.effect() == Clause.Effect.FAIL) return true;
            return false;
        }
    }

    /**
     * The method throws whatever its other arguments are if the one for the parameter {@code param}, from 0, is in the
     * range {@code when}.
     */
    public record Failure(int param, Range when) {
        /**
         * Why a call of {@code m} with a number in {@code is} fails.
         */
        String why(ExecutableElement m, Range is) {
            VariableElement p = m.getParameters().get(param);
            Range all = Range.of(p.asType());
            String name = p.getSimpleName().toString();
            return "it throws if " + (name.equals("arg" + param) ? "argument " + (param + 1) : "'" + name + "'")
                    + " is " + when.describe(all) + (when.isOne() ? "" : ", and it is " + is.describe(all));
        }
    }

    /**
     * What a body shows: clauses, and whether it {@link Known#ends}.
     */
    private record Shown(List<Clause> clauses, boolean ends) {
        static final Shown NOTHING = new Shown(List.of(), false);
    }

    /**
     * Contracts of the JDK's methods, by class, name and number of parameters.
     */
    private static final Map<String, String> JDK = Map.ofEntries(
            Map.entry("java.util.Objects.requireNonNull/1", "null -> fail; _ -> param1"),
            Map.entry("java.util.Objects.requireNonNull/2", "null, _ -> fail; _, _ -> param1"),
            Map.entry(
                    "java.util.Objects.requireNonNullElse/2",
                    "!null, _ -> param1; null, !null -> param2; null, null -> fail"
            ),
            Map.entry(
                    "java.util.Objects.requireNonNullElseGet/2",
                    "!null, _ -> param1; null, null -> fail; _, _ -> !null"
            ),
            Map.entry("java.util.Objects.isNull/1", "null -> true; !null -> false"),
            Map.entry("java.util.Objects.nonNull/1", "null -> false; !null -> true"),
            Map.entry("java.util.Objects.equals/2", "null, null -> true; null, !null -> false; !null, null -> false"),
            Map.entry("java.util.Objects.toString/1", "_ -> !null"),
            Map.entry("java.util.Optional.of/1", "null -> fail; _ -> !null"),
            Map.entry("java.util.Optional.ofNullable/1", "_ -> !null"),
            Map.entry("java.util.Optional.empty/0", "-> !null"),
            Map.entry("java.lang.System.exit/1", "_ -> fail"),
            Map.entry("java.lang.String.equalsIgnoreCase/1", "null -> false"),
            Map.entry("java.lang.Boolean.parseBoolean/1", "null -> false")
    );

    /**
     * Classes whose methods only compute their result, except those that are called to check an argument
     * ({@link #CHECKING}).
     */
    private static final Set<String> PURE_CLASSES = Set.of(
            "java.lang.String",
            "java.lang.Math",
            "java.lang.StrictMath",
            "java.lang.Character",
            "java.lang.Boolean",
            "java.lang.Byte",
            "java.lang.Short",
            "java.lang.Integer",
            "java.lang.Long",
            "java.lang.Float",
            "java.lang.Double",
            "java.util.Objects",
            "java.math.BigDecimal",
            "java.math.BigInteger",
            "java.time.Duration",
            "java.time.Period",
            "java.lang.Record",
            "java.lang.Enum"
    );

    private static final Set<String> READS = Set.of(
            "size",
            "isEmpty",
            "contains",
            "containsKey",
            "containsValue",
            "containsAll",
            "indexOf",
            "lastIndexOf"
    );

    private static final Set<String> READ_CLASSES = Set.of(
            "java.util.Collection",
            "java.util.List",
            "java.util.Set",
            "java.util.Map",
            "java.util.ArrayList",
            "java.util.HashMap",
            "java.util.HashSet",
            "java.util.LinkedHashMap",
            "java.util.LinkedHashSet"
    );

    private static final Pattern CHECKING = Pattern.compile(
            "parse\\w*|valueOf|decode|check\\w*|require\\w*|\\w+Exact|random|getChars|getBytes|copyValueOf|between|of\\w*"
    );

    /**
     * Longer bodies are not looked into, and neither are the conditions of more parameters than this.
     */
    private static final int MAX_NODES = 800;
    private static final int MAX_PARAMS = 5;
    private static final int MAX_DEPTH = 6;

    /**
     * A call that leads to more methods than this may change any field.
     */
    private static final int MAX_CALLED = 60;

    /**
     * Parameters that are compared with more numbers than this are not looked into.
     */
    private static final int MAX_NUMBERS = 8;

    /**
     * How deep calls with known numbers are followed within each other.
     */
    private static final int MAX_TRIES = 3;

    private static final ThreadLocal<WeakReference<Contracts>> LAST = new ThreadLocal<>();

    private final TypeInfo ti;
    private final Map<ExecutableElement, Known> known = new HashMap<>();
    private final Map<ExecutableElement, TreePath> bodies = new HashMap<>();
    private final Map<ExecutableElement, Boolean> pure = new HashMap<>();
    private final Map<ExecutableElement, Boolean> returning = new HashMap<>();
    private final Set<ExecutableElement> busy = new HashSet<>();
    private final Map<ExecutableElement, Boolean> together = new HashMap<>();
    private final Map<ExecutableElement, Effects> effects = new HashMap<>();
    private final Map<ExecutableElement, Optional<Set<String>>> writes = new HashMap<>();
    private final Map<Numbers, String> tried = new HashMap<>();
    private final Set<ExecutableElement> trying = new HashSet<>();

    private final ClassFiles classFiles;

    private Contracts(TypeInfo ti) {
        this.ti = ti;
        this.classFiles = new ClassFiles(ti);
    }

    /**
     * The contracts of the methods {@code ti}'s javac knows; the rules and files that share a javac share them.
     */
    public static Contracts of(TypeInfo ti) {
        WeakReference<Contracts> last = LAST.get();
        Contracts c = last == null ? null : last.get();
        if (c == null || c.ti.trees() != ti.trees()) {
            c = new Contracts(ti);
            LAST.set(new WeakReference<>(c));
        }
        return c;
    }

    /**
     * What is known about {@code m}. The methods its body calls are looked into first, so that each is looked into once and
     * none within another. Where calls go round in circles, those in the circle count as unknown to each other.
     */
    public Known of(ExecutableElement m) {
        Known k = known.get(m);
        if (k != null) return k;
        if (busy.contains(m)) return unseen(m);
        if (!isInferred(m)) {
            k = look(m);
            known.put(m, k);
            return k;
        }
        for (List<ExecutableElement> circle : calledFirst(m)) {
            Map<ExecutableElement, Known> found = new HashMap<>();
            busy.addAll(circle);
            for (ExecutableElement e : circle) found.put(e, look(e));
            circle.forEach(busy::remove);
            known.putAll(found);
        }
        return known.get(m);
    }

    private Known unseen(ExecutableElement m) {
        return new Known(jdkOrExplicit(m), false, explicitlyPure(m), List.of(), false, null);
    }

    /**
     * What the body of {@code m} shows, whatever its own {@code @Contract} says; null if it can be overridden or has none.
     */
    public Known shown(ExecutableElement m) {
        of(m);
        if (!isInferred(m)) return null;
        TreePath path = body(m);
        Shown shown = infer(path, m);
        return new Known(shown.clauses(), false, pure(m, new HashSet<>()), failures(path, m), shown.ends(), null);
    }

    /**
     * True if {@code e} is a constant of a library or the JDK whose class file shows that it is never null.
     */
    boolean isNeverNull(Element e) {
        return classFiles.isNeverNull(e);
    }

    /**
     * True if the body of {@code m}, which may be null, shows that it returns whatever its arguments are.
     */
    boolean neverThrows(ExecutableElement m) {
        if (m == null || !isInferred(m)) return false;
        Boolean k = returning.get(m);
        if (k != null) return k;
        returning.put(m, false);
        TreePath path = body(m);
        Known seen = of(m);
        List<Clause.Arg> any = Collections.nCopies(m.getParameters().size(), Clause.Arg.ANY);
        Analysis a = new Analysis(ti, path, Analysis.Mode.INFER);
        boolean out = !seen.fails()
                && !seen.ends()
                && (m.getKind() != ElementKind.CONSTRUCTOR || initializersAreQuiet(path))
                && a.run(new Clause(any, Clause.Effect.FAIL, -1))
                && !a.returns().isEmpty()
                && !a.threw()
                && a.returns().stream().allMatch(Analysis.Return::certain);
        returning.put(m, out);
        return out;
    }

    /**
     * True if the body of {@code m} is looked into.
     */
    private boolean isInferred(ExecutableElement m) {
        return !overridable(m) && body(m) != null;
    }

    /**
     * A method on the way of {@link #calledFirst}: {@code low} is the first one a circle of calls leads back to from here.
     */
    private static final class Visit {
        private final ExecutableElement method;
        private final Iterator<ExecutableElement> calls;
        private final int number;
        private int low;

        private Visit(ExecutableElement method, Iterator<ExecutableElement> calls, int number) {
            this.method = method;
            this.calls = calls;
            this.number = number;
            this.low = number;
        }
    }

    /**
     * {@code start} and the methods its body leads to that nothing is known of yet, each after those it calls, and those that
     * call each other in a circle together (Tarjan's strongly connected components, without recursion).
     */
    private List<List<ExecutableElement>> calledFirst(ExecutableElement start) {
        List<List<ExecutableElement>> out = new ArrayList<>();
        Map<ExecutableElement, Visit> visited = new HashMap<>();
        Deque<ExecutableElement> open = new ArrayDeque<>();
        Set<ExecutableElement> isOpen = new HashSet<>();
        Deque<Visit> way = new ArrayDeque<>();
        ExecutableElement next = start;
        while (true) {
            if (next != null) {
                Visit v = new Visit(next, calls(next).iterator(), visited.size());
                visited.put(next, v);
                open.push(next);
                isOpen.add(next);
                way.push(v);
                next = null;
            }
            Visit at = way.peek();
            if (at == null) return out;
            if (at.calls.hasNext()) {
                ExecutableElement c = at.calls.next();
                Visit seen = visited.get(c);
                if (seen == null) next = c;
                else if (isOpen.contains(c)) at.low = Math.min(at.low, seen.number);
                continue;
            }
            way.pop();
            if (way.peek() != null) way.peek().low = Math.min(way.peek().low, at.low);
            if (at.low != at.number) continue;
            List<ExecutableElement> circle = new ArrayList<>();
            ExecutableElement e;
            do {
                e = open.pop();
                isOpen.remove(e);
                circle.add(e);
            } while (!e.equals(at.method));
            out.add(circle);
        }
    }

    /**
     * The methods the body of {@code m} calls that are still to be looked into.
     */
    private Set<ExecutableElement> calls(ExecutableElement m) {
        TreePath path = body(m);
        Set<ExecutableElement> out = new LinkedHashSet<>();
        new TreeScanner<Void, Void>() {
            private void add(Tree t) {
                if (ti.trees().getElement(TypeInfo.path(path.getCompilationUnit(), t)) instanceof ExecutableElement e
                        && !known.containsKey(e)
                        && !busy.contains(e)
                        && isInferred(e))
                    out.add(e);
            }

            @Override
            public Void visitMethodInvocation(MethodInvocationTree t, Void v) {
                add(t);
                return super.visitMethodInvocation(t, v);
            }

            @Override
            public Void visitNewClass(NewClassTree t, Void v) {
                add(t);
                return super.visitNewClass(t, v);
            }

            @Override
            public Void visitClass(ClassTree t, Void v) {
                return null;
            }
        }.scan(((MethodTree) path.getLeaf()).getBody(), null);
        return out;
    }

    private Known look(ExecutableElement m) {
        List<Clause> clauses = explicit(m);
        boolean explicit = !clauses.isEmpty();
        if (!explicit) clauses = jdk(m);
        boolean ends = Library.key(m).equals("java.lang.System.exit/1");
        TreePath path = overridable(m) ? null : body(m);
        if (clauses.isEmpty() && path != null) {
            Shown shown = infer(path, m);
            clauses = shown.clauses();
            ends = shown.ends();
        }
        List<Failure> failures = path == null
                ? Library.failures(m)
                : clauses.stream().anyMatch(c -> c.unconditional() && c.effect() == Clause.Effect.FAIL)
                        ? List.of()
                        : failures(path, m);
        return new Known(
                clauses,
                explicit,
                explicitlyPure(m) || pure(m, new HashSet<>()),
                failures,
                ends,
                path == null ? Library.lengths(m) : null
        );
    }

    private List<Clause> jdkOrExplicit(ExecutableElement m) {
        List<Clause> clauses = explicit(m);
        return clauses.isEmpty() ? jdk(m) : clauses;
    }

    /**
     * The clauses of the {@code @Contract} of {@code m} or of a method it overrides, those that fit its parameters.
     */
    public static List<Clause> declared(AnnotationMirror contract, ExecutableElement m) {
        if (contract == null || !(NullAnnotations.value(contract, "value") instanceof String text)) return List.of();
        try {
            return Clause.parse(text)
                    .stream()
                    .filter(c -> c.args().size() == m.getParameters().size() && c.param() < m.getParameters().size())
                    .toList();
        } catch (IllegalArgumentException e) {
            return List.of();
        }
    }

    /**
     * The clauses of the {@code @Contract} of {@code m}, or else of the nearest method it overrides that has one.
     */
    public List<Clause> explicit(ExecutableElement m) {
        List<Clause> own = declared(contract(m), m);
        if (!own.isEmpty()) return own;
        Inherited over = inherited(ti, m);
        return over == null ? List.of() : over.clauses();
    }

    /**
     * The clauses of the {@code @Contract} on {@code method}, which another method overrides.
     */
    public record Inherited(ExecutableElement method, List<Clause> clauses) {
    }

    /**
     * The contract of the nearest method that {@code m} overrides and that has one, or null.
     */
    public static Inherited inherited(TypeInfo ti, ExecutableElement m) {
        for (ExecutableElement o : overridden(ti, m)) {
            List<Clause> clauses = declared(contract(o), m);
            if (!clauses.isEmpty()) return new Inherited(o, clauses);
        }
        return null;
    }

    /**
     * True if {@code m} is an {@code equals(Object)} or {@code hashCode()}, which should only compute their result.
     */
    public static boolean isEqualsOrHashCode(ExecutableElement m) {
        if (m.getKind() != ElementKind.METHOD || m.getModifiers().contains(Modifier.STATIC)) return false;
        if (m.getSimpleName().contentEquals("hashCode")) return m.getParameters().isEmpty();
        return m.getSimpleName().contentEquals("equals")
                && m.getParameters().size() == 1
                && m.getParameters().getFirst().asType() instanceof DeclaredType d
                && d.asElement().toString().equals("java.lang.Object");
    }

    /**
     * True if the {@code @Contract} of {@code m}, or else of the nearest method it overrides that has one, says it is pure.
     */
    public boolean explicitlyPure(ExecutableElement m) {
        AnnotationMirror own = contract(m);
        if (own != null) return Boolean.TRUE.equals(NullAnnotations.value(own, "pure"));
        for (ExecutableElement o : overridden(ti, m)) {
            AnnotationMirror c = contract(o);
            if (c != null) return Boolean.TRUE.equals(NullAnnotations.value(c, "pure"));
        }
        return false;
    }

    /**
     * The {@code @Contract} on {@code m} itself, JetBrains' or Spring's, or null.
     */
    public static AnnotationMirror contract(Element m) {
        for (AnnotationMirror a : m.getAnnotationMirrors()) {
            if (!NullAnnotations.name(a).equals("Contract")) continue;
            String q = NullAnnotations.qualified(a);
            if (q.equals("org.jetbrains.annotations.Contract") || q.equals("org.springframework.lang.Contract"))
                return a;
        }
        return null;
    }

    /**
     * The methods {@code m} overrides, the nearest first.
     */
    public static List<ExecutableElement> overridden(TypeInfo ti, ExecutableElement m) {
        if (m.getKind() != ElementKind.METHOD
                || m.getModifiers().contains(Modifier.STATIC)
                || m.getModifiers().contains(Modifier.PRIVATE)
                || !(m.getEnclosingElement() instanceof TypeElement owner))
            return List.of();
        List<ExecutableElement> out = new ArrayList<>();
        Set<TypeElement> done = new LinkedHashSet<>();
        Deque<TypeElement> todo = new ArrayDeque<>(supertypes(owner));
        while (!todo.isEmpty()) {
            TypeElement t = todo.poll();
            if (!done.add(t)) continue;
            for (ExecutableElement o : ElementFilter.methodsIn(t.getEnclosedElements())) {
                if (o.getSimpleName().equals(m.getSimpleName())
                        && o.getParameters().size() == m.getParameters().size()
                        && ti.elements().overrides(m, o, owner))
                    out.add(o);
            }
            todo.addAll(supertypes(t));
        }
        return out;
    }

    /**
     * True if {@code type} also inherits a method like {@code m} that never returns null: javac picks one of them.
     */
    boolean neverNullElsewhere(DeclaredType type, ExecutableElement m) {
        Set<TypeElement> done = new HashSet<>();
        Deque<TypeElement> todo = new ArrayDeque<>();
        if (type.asElement() instanceof TypeElement t) todo.add(t);
        while (!todo.isEmpty()) {
            TypeElement t = todo.poll();
            if (!done.add(t)) continue;
            for (ExecutableElement o : ElementFilter.methodsIn(t.getEnclosedElements())) {
                if (!o.equals(m)
                        && o.getSimpleName().equals(m.getSimpleName())
                        && ti.types().isSubsignature((ExecutableType) o.asType(), (ExecutableType) m.asType())
                        && NullAnnotations.of(o).value() == Null.NON_NULL)
                    return true;
            }
            todo.addAll(supertypes(t));
        }
        return false;
    }

    private static List<TypeElement> supertypes(TypeElement c) {
        List<TypeElement> out = new ArrayList<>();
        if (c.getSuperclass() instanceof DeclaredType d && d.asElement() instanceof TypeElement e) out.add(e);
        for (TypeMirror i : c.getInterfaces())
            if (i instanceof DeclaredType d && d.asElement() instanceof TypeElement e) out.add(e);
        return out;
    }

    private static List<Clause> jdk(ExecutableElement m) {
        String c = JDK.get(Library.key(m));
        if (c != null) return Clause.parse(c);
        if (m.getSimpleName().contentEquals("equals")
                && m.getParameters().size() == 1
                && m.getReturnType().getKind() == TypeKind.BOOLEAN
                && m.getParameters().getFirst().asType().toString().endsWith("Object"))
            return Clause.parse("null -> false");
        List<Clause> collections = Library.withoutNulls(m);
        if (!collections.isEmpty()) return collections;
        if (m.getEnclosingElement().toString().equals("java.lang.String")
                && !m.getReturnType().getKind().isPrimitive()
                && m.getKind() == ElementKind.METHOD) {
            return List.of(new Clause(
                    Collections.nCopies(m.getParameters().size(), Clause.Arg.ANY),
                    Clause.Effect.NOT_NULL,
                    -1
            ));
        }
        return List.of();
    }

    /**
     * True if a call of {@code m} may run another method that overrides it.
     */
    public static boolean overridable(ExecutableElement m) {
        Set<Modifier> mods = m.getModifiers();
        return m.getKind() != ElementKind.CONSTRUCTOR
                && !mods.contains(Modifier.STATIC)
                && !mods.contains(Modifier.PRIVATE)
                && !mods.contains(Modifier.FINAL)
                && !m.getEnclosingElement().getModifiers().contains(Modifier.FINAL);
    }

    private TreePath body(ExecutableElement m) {
        if (!bodies.containsKey(m)) bodies.put(m, findBody(m));
        return bodies.get(m);
    }

    private TreePath findBody(ExecutableElement m) {
        TreePath path = ti.trees().getPath(m);
        if (path == null || !(path.getLeaf() instanceof MethodTree t) || t.getBody() == null) return null;
        int[] nodes = {0};
        new TreeScanner<Void, Void>() {
            @Override
            public Void scan(Tree tree, Void v) {
                return tree == null || ++nodes[0] > MAX_NODES ? null : super.scan(tree, v);
            }
        }.scan(t.getBody(), null);
        return nodes[0] > MAX_NODES ? null : ti.attributed(m);
    }

    /**
     * The contract that the body of {@code m} shows: what it does for any arguments, and what it does when one of them
     * is {@code null}, not {@code null}, true or false. Only what holds on every path counts.
     */
    private Shown infer(TreePath path, ExecutableElement m) {
        int n = m.getParameters().size();
        List<Clause.Arg> any = Collections.nCopies(n, Clause.Arg.ANY);
        Analysis whole = new Analysis(ti, path, Analysis.Mode.INFER);
        if (!whole.run(new Clause(any, Clause.Effect.ANY, -1))) return Shown.NOTHING;
        Clause always = clause(whole, m, any);
        if (always != null && always.effect() == Clause.Effect.FAIL) return new Shown(List.of(always), !whole.threw());
        List<Clause> out = new ArrayList<>();
        for (int k = 0; k < Math.min(n, MAX_PARAMS); k++) {
            VariableElement p = m.getParameters().get(k);
            List<Clause.Arg> when = p.asType().getKind() == TypeKind.BOOLEAN
                    ? List.of(Clause.Arg.TRUE, Clause.Arg.FALSE)
                    : p.asType().getKind().isPrimitive() ? List.of() : List.of(Clause.Arg.NULL, Clause.Arg.NOT_NULL);
            boolean silent = m.getReturnType().getKind() == TypeKind.VOID
                    || m.getReturnType().getKind().isPrimitive() && m.getReturnType().getKind() != TypeKind.BOOLEAN;
            if (!mentioned(path, p)) continue;
            for (Clause.Arg a : when) {
                if (silent && a == Clause.Arg.NOT_NULL) continue;
                List<Clause.Arg> args = new ArrayList<>(any);
                args.set(k, a);
                Clause c = infer(path, m, args);
                if (c != null && (always == null || c.effect() != always.effect())) out.add(c);
            }
        }
        if (always != null) out.add(always);
        return new Shown(out, false);
    }

    private static boolean mentioned(TreePath path, VariableElement p) {
        boolean[] found = {false};
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitIdentifier(IdentifierTree i, Void v) {
                found[0] |= i.getName().equals(p.getSimpleName());
                return null;
            }
        }.scan(((MethodTree) path.getLeaf()).getBody(), null);
        return found[0];
    }

    /**
     * The numbers for which the body of {@code m} always throws. What it does can only change at the numbers a parameter is
     * compared with, there or in a method it is passed on to, so each of them and each gap between them is tried.
     */
    private List<Failure> failures(TreePath path, ExecutableElement m) {
        List<Failure> out = new ArrayList<>();
        for (int k = 0; k < Math.min(m.getParameters().size(), MAX_PARAMS); k++) {
            VariableElement p = m.getParameters().get(k);
            Range all = p.asType().getKind().isPrimitive() ? Range.of(p.asType()) : null;
            if (all == null) continue;
            NavigableSet<Long> numbers = comparedWith(path, p);
            numbers.removeIf(n -> n < all.from() || n > all.to());
            if (numbers.isEmpty() || numbers.size() > MAX_NUMBERS) continue;
            Range failing = null;
            for (Range r : parts(all, numbers)) {
                Analysis a = new Analysis(ti, path, Analysis.Mode.INFER);
                boolean fails = a.run(List.of(new Failure(k, r))) && a.returns().isEmpty() && a.threw();
                if (failing != null && !fails) out.add(new Failure(k, failing));
                failing = !fails ? null : failing == null ? r : failing.or(r);
            }
            if (failing != null) out.add(new Failure(k, failing));
        }
        return out;
    }

    /**
     * The numbers for which the body of {@code m} always throws, also if {@code m} can be overridden.
     */
    public List<Failure> failuresOfBody(ExecutableElement m) {
        TreePath path = body(m);
        return path == null ? List.of() : failures(path, m);
    }

    private record Numbers(ExecutableElement method, List<Range> args) {
    }

    /**
     * True if whether {@code m} throws may depend on how two of its numbers compare.
     */
    boolean isTogether(ExecutableElement m) {
        if (m.getParameters().size() < 2 || m.getParameters().stream().filter(Contracts::isNumber).count() < 2)
            return false;
        return Library.order(m) != null || together.computeIfAbsent(m, x -> isInferred(x) && comparesParameters(x));
    }

    private static boolean isNumber(VariableElement p) {
        return p.asType().getKind().isPrimitive() && Range.of(p.asType()) != null;
    }

    private boolean comparesParameters(ExecutableElement m) {
        Set<String> names = new HashSet<>();
        for (VariableElement p : m.getParameters())
            if (isNumber(p)) names.add(p.getSimpleName().toString());
        boolean[] found = {false};
        new TreeScanner<Void, Void>() {
            private boolean is(ExpressionTree e) {
                ExpressionTree x = e;
                while (x instanceof ParenthesizedTree t) x = t.getExpression();
                return x instanceof IdentifierTree i && names.contains(i.getName().toString());
            }

            @Override
            public Void visitBinary(BinaryTree b, Void v) {
                found[0] |= is(b.getLeftOperand()) && is(b.getRightOperand());
                return super.visitBinary(b, v);
            }
        }.scan(((MethodTree) body(m).getLeaf()).getBody(), null);
        return found[0];
    }

    /**
     * Why {@code m} throws for {@code args} taken together, though it may not for each of them; null if it is not known to.
     * What is no known number is null.
     */
    String together(ExecutableElement m, List<Range> args) {
        if (args.stream().filter(r -> r != null && r.isOne()).count() < 2 || !isTogether(m)) return null;
        Library.Order order = Library.order(m);
        if (order != null) {
            Range x = args.get(order.first()), y = args.get(order.second());
            if (x == null || y == null || x.from() < y.to() || x.from() == y.to() && order.mayBeEqual()) return null;
            return "'" + x.from() + "' is " + (x.from() == y.to() ? "not less than" : "greater than") + " '" + y.to()
                    + "'";
        }
        Numbers key = new Numbers(m, args.stream().map(r -> r != null && r.isOne() ? r : null).toList());
        String k = tried.get(key);
        if (k != null) return k.isEmpty() ? null : k;
        if (trying.size() >= MAX_TRIES || !trying.add(m)) return null;
        List<Failure> only = new ArrayList<>();
        List<String> why = new ArrayList<>();
        for (int i = 0; i < args.size(); i++) {
            if (key.args().get(i) == null) continue;
            only.add(new Failure(i, args.get(i)));
            why.add("'" + m.getParameters().get(i).getSimpleName()
                    + "' " + args.get(i).describe(Range.of(m.getParameters().get(i).asType())));
        }
        try {
            Analysis a = new Analysis(ti, body(m), Analysis.Mode.INFER);
            boolean fails = a.run(only) && a.returns().isEmpty() && a.threw();
            k = fails ? "it throws for " + String.join(" and ", why) : "";
        } finally {
            trying.remove(m);
        }
        tried.put(key, k);
        return k.isEmpty() ? null : k;
    }

    /**
     * {@code all}, split into {@code numbers} and what is between them.
     */
    private static List<Range> parts(Range all, NavigableSet<Long> numbers) {
        List<Range> out = new ArrayList<>();
        long from = all.from();
        for (long n : numbers) {
            if (n > from) out.add(new Range(from, n - 1));
            out.add(Range.of(n));
            if (n == all.to()) return out;
            from = n + 1;
        }
        out.add(new Range(from, all.to()));
        return out;
    }

    private NavigableSet<Long> comparedWith(TreePath path, VariableElement p) {
        TreePath unit = new TreePath(path.getCompilationUnit());
        TypeInfo here = new TypeInfo(path.getCompilationUnit(), ti.trees(), ti.types(), ti.elements());
        NavigableSet<Long> out = new TreeSet<>();
        new TreeScanner<Void, Void>() {
            private boolean is(ExpressionTree e) {
                ExpressionTree x = e;
                while (x instanceof ParenthesizedTree t) x = t.getExpression();
                return x instanceof IdentifierTree i
                        && i.getName().equals(p.getSimpleName())
                        && p.equals(ti.trees().getElement(new TreePath(unit, i)));
            }

            private void add(ExpressionTree e) {
                if (Constants.of(here, e) instanceof Long n) out.add(n);
            }

            private void passed(Tree call, List<? extends ExpressionTree> args) {
                for (int k = 0; k < args.size(); k++) {
                    if (!is(args.get(k))
                            || !(ti.trees().getElement(new TreePath(unit, call)) instanceof ExecutableElement e))
                        continue;
                    for (Failure f : of(e).failures()) {
                        if (f.param() != k) continue;
                        out.add(f.when().from());
                        out.add(f.when().to());
                    }
                }
            }

            @Override
            public Void visitBinary(BinaryTree b, Void v) {
                switch (b.getKind()) {
                    case LESS_THAN, LESS_THAN_EQUAL, GREATER_THAN, GREATER_THAN_EQUAL, EQUAL_TO, NOT_EQUAL_TO -> {
                        if (is(b.getLeftOperand())) add(b.getRightOperand());
                        else if (is(b.getRightOperand())) add(b.getLeftOperand());
                    }
                    default -> {
                    }
                }
                return super.visitBinary(b, v);
            }

            @Override
            public Void visitMethodInvocation(MethodInvocationTree t, Void v) {
                passed(t, t.getArguments());
                return super.visitMethodInvocation(t, v);
            }

            @Override
            public Void visitNewClass(NewClassTree t, Void v) {
                passed(t, t.getArguments());
                return super.visitNewClass(t, v);
            }
        }.scan(((MethodTree) path.getLeaf()).getBody(), null);
        return out;
    }

    private Clause infer(TreePath path, ExecutableElement m, List<Clause.Arg> args) {
        Analysis a = new Analysis(ti, path, Analysis.Mode.INFER);
        return a.run(new Clause(args, Clause.Effect.ANY, -1)) ? clause(a, m, args) : null;
    }

    /**
     * What {@code a}, which was run for {@code args}, shows the body to do for them, or null.
     */
    private static Clause clause(Analysis a, ExecutableElement m, List<Clause.Arg> args) {
        if (a.returns().isEmpty()) return new Clause(args, Clause.Effect.FAIL, -1);
        if (m.getReturnType().getKind() == TypeKind.VOID || m.getKind() == ElementKind.CONSTRUCTOR) return null;
        Set<String> origins = new HashSet<>();
        Set<Null> nulls = new HashSet<>();
        Set<Boolean> bools = new HashSet<>();
        for (Analysis.Return r : a.returns()) {
            origins.add(r.value().origin());
            nulls.add(r.value().n());
            bools.add(r.value().bool());
        }
        boolean isBoolean = m.getReturnType().getKind() == TypeKind.BOOLEAN;
        if (isBoolean) {
            if (bools.size() > 1 || bools.contains(null)) return null;
            return new Clause(args, bools.contains(true) ? Clause.Effect.TRUE : Clause.Effect.FALSE, -1);
        }
        if (m.getReturnType().getKind().isPrimitive()) return null;
        if (nulls.equals(Set.of(Null.NULL))) return new Clause(args, Clause.Effect.NULL, -1);
        String origin = origins.size() == 1 ? origins.iterator().next() : null;
        if (origin != null && origin.startsWith("param")) {
            return new Clause(args, Clause.Effect.PARAM, Integer.parseInt(origin.substring(5)) - 1);
        }
        if ("this".equals(origin)) return new Clause(args, Clause.Effect.THIS, -1);
        if ("new".equals(origin)) return new Clause(args, Clause.Effect.NEW, -1);
        return nulls.equals(Set.of(Null.NON_NULL)) ? new Clause(args, Clause.Effect.NOT_NULL, -1) : null;
    }

    /**
     * What a body does itself: the names of the fields it assigns, and the methods it calls; {@code fields} is null if it does
     * something that may change any field.
     */
    private record Effects(Set<String> fields, Set<ExecutableElement> calls) {
        static final Effects NONE = new Effects(Set.of(), Set.of());
        static final Effects ANY = new Effects(null, Set.of());
    }

    /**
     * The names of the fields a call of {@code m} may assign, itself or in what it calls; null if that may be any.
     */
    Set<String> writes(ExecutableElement m) {
        Optional<Set<String>> found = writes.get(m);
        if (found != null) return found.orElse(null);
        Set<String> out = new HashSet<>();
        Set<ExecutableElement> seen = new HashSet<>(Set.of(m));
        Deque<ExecutableElement> todo = new ArrayDeque<>(seen);
        while (out != null && !todo.isEmpty()) {
            Effects e = effects(todo.poll());
            if (e.fields() == null || seen.size() > MAX_CALLED) {
                out = null;
                continue;
            }
            out.addAll(e.fields());
            for (ExecutableElement c : e.calls())
                if (seen.add(c)) todo.add(c);
        }
        writes.put(m, Optional.ofNullable(out));
        return out;
    }

    private Effects effects(ExecutableElement m) {
        Effects e = effects.get(m);
        if (e == null) {
            e = findEffects(m);
            effects.put(m, e);
        }
        return e;
    }

    private Effects findEffects(ExecutableElement m) {
        if (Library.quiet(m) || explicitlyPure(m) || pure(m, new HashSet<>())) return Effects.NONE;
        TreePath path = overridable(m) || m.getModifiers().contains(Modifier.SYNCHRONIZED) ? null : body(m);
        if (path == null || m.getKind() == ElementKind.CONSTRUCTOR && !initializersAreQuiet(path)) return Effects.ANY;
        TreePath unit = new TreePath(path.getCompilationUnit());
        Set<String> fields = new HashSet<>();
        Set<ExecutableElement> calls = new HashSet<>();
        boolean[] any = {false};
        new TreeScanner<Void, Void>() {
            @Override
            public Void scan(Tree t, Void v) {
                if (t == null || any[0] || t instanceof ClassTree) return null;
                switch (t) {
                    case AssignmentTree a -> assigned(a.getVariable());
                    case CompoundAssignmentTree a -> assigned(a.getVariable());
                    case UnaryTree u -> assigned(u.getExpression());
                    case MethodInvocationTree c -> called(c);
                    case NewClassTree c when c.getClassBody() == null -> called(c);
                    case NewClassTree c -> any[0] = true;
                    case SynchronizedTree c -> any[0] = true;
                    case TryTree c -> any[0] = !c.getResources().isEmpty();
                    case EnhancedForLoopTree l -> {
                        TypeMirror type = ti.trees().getTypeMirror(new TreePath(unit, l.getExpression()));
                        any[0] = type == null || type.getKind() != TypeKind.ARRAY && !Library.isCollection(type);
                    }
                    default -> {
                    }
                }
                return super.scan(t, v);
            }

            private void called(Tree t) {
                if (ti.trees().getElement(new TreePath(unit, t)) instanceof ExecutableElement e) calls.add(e);
                else any[0] = true;
            }

            private void assigned(ExpressionTree target) {
                ExpressionTree t = target;
                while (t instanceof ParenthesizedTree p) t = p.getExpression();
                Element e = ti.trees().getElement(new TreePath(unit, t));
                if (e != null && e.getKind().isField()) fields.add(e.getSimpleName().toString());
            }
        }.scan(((MethodTree) path.getLeaf()).getBody(), null);
        return any[0] ? Effects.ANY : new Effects(fields, calls);
    }

    /**
     * True if the body of {@code m}, or what is known about the JDK, shows that a call only computes its result: it
     * assigns nothing but its own variables, throws nothing itself and calls only such methods.
     */
    private boolean pure(ExecutableElement m, Set<ExecutableElement> above) {
        String owner = m.getEnclosingElement().toString(), name = m.getSimpleName().toString();
        if (PURE_CLASSES.contains(owner)) return m.getKind() == ElementKind.METHOD && !CHECKING.matcher(name).matches();
        if (READ_CLASSES.contains(owner)) return READS.contains(name);
        if (owner.equals("java.lang.Record")) return m.getKind() == ElementKind.CONSTRUCTOR;
        if (owner.equals("java.lang.Object")) return m.getKind() == ElementKind.CONSTRUCTOR || name.equals("getClass");
        if (onlySetsComponents(m)) return true;
        Boolean k = pure.get(m);
        if (k != null) return k;
        if (overridable(m) || m.getModifiers().contains(Modifier.SYNCHRONIZED)) return false;
        if (above.size() >= MAX_DEPTH || !above.add(m)) return false;
        TreePath path = body(m);
        boolean out = path != null && computes(path, m.getKind() == ElementKind.CONSTRUCTOR, above);
        above.remove(m);
        if (out || above.isEmpty()) pure.put(m, out);
        return out;
    }

    /**
     * True if {@code m} is the constructor that the compiler makes for a record.
     */
    private boolean onlySetsComponents(ExecutableElement m) {
        return m.getKind() == ElementKind.CONSTRUCTOR
                && m.getEnclosingElement().getKind() == ElementKind.RECORD
                && ti.elements().getOrigin(m) == Elements.Origin.MANDATED;
    }

    private boolean computes(TreePath path, boolean constructor, Set<ExecutableElement> above) {
        TreePath unit = new TreePath(path.getCompilationUnit());
        boolean[] ok = {true};
        new TreeScanner<Void, Void>() {
            private Element element(Tree t) {
                return ti.trees().getElement(new TreePath(unit, t));
            }

            private void no() {
                ok[0] = false;
            }

            @Override
            public Void scan(Tree t, Void v) {
                return ok[0] ? super.scan(t, v) : null;
            }

            @Override
            public Void visitThrow(ThrowTree t, Void v) {
                no();
                return null;
            }

            @Override
            public Void visitSynchronized(SynchronizedTree t, Void v) {
                no();
                return null;
            }

            @Override
            public Void visitTry(TryTree t, Void v) {
                if (!t.getResources().isEmpty()) no();
                return super.visitTry(t, v);
            }

            @Override
            public Void visitMemberReference(MemberReferenceTree t, Void v) {
                no();
                return null;
            }

            @Override
            public Void visitEnhancedForLoop(EnhancedForLoopTree t, Void v) {
                TypeMirror type = ti.trees().getTypeMirror(new TreePath(unit, t.getExpression()));
                if (type == null || type.getKind() != TypeKind.ARRAY) no();
                return super.visitEnhancedForLoop(t, v);
            }

            @Override
            public Void visitIdentifier(IdentifierTree t, Void v) {
                read(element(t));
                return null;
            }

            @Override
            public Void visitMemberSelect(MemberSelectTree t, Void v) {
                read(element(t));
                return super.visitMemberSelect(t, v);
            }

            private void read(Element e) {
                if (e == null || e.getModifiers().contains(Modifier.VOLATILE)) no();
            }

            @Override
            public Void visitAssignment(AssignmentTree t, Void v) {
                assigned(t.getVariable());
                return super.visitAssignment(t, v);
            }

            @Override
            public Void visitCompoundAssignment(CompoundAssignmentTree t, Void v) {
                assigned(t.getVariable());
                return super.visitCompoundAssignment(t, v);
            }

            @Override
            public Void visitUnary(UnaryTree t, Void v) {
                switch (t.getKind()) {
                    case PREFIX_INCREMENT, PREFIX_DECREMENT, POSTFIX_INCREMENT, POSTFIX_DECREMENT -> assigned(
                            t.getExpression()
                    );
                    default -> {
                    }
                }
                return super.visitUnary(t, v);
            }

            private void assigned(ExpressionTree target) {
                ExpressionTree t = target;
                while (t instanceof ParenthesizedTree p) t = p.getExpression();
                Element e = element(t);
                boolean own = e != null
                        && (t instanceof IdentifierTree
                                || t instanceof MemberSelectTree s && s.getExpression().toString().equals("this"));
                if (!own || e.getKind().isField() && (!constructor || e.getModifiers().contains(Modifier.STATIC))) no();
            }

            @Override
            public Void visitMethodInvocation(MethodInvocationTree t, Void v) {
                if (!(element(t) instanceof ExecutableElement e) || !quiet(e)) no();
                return super.visitMethodInvocation(t, v);
            }

            @Override
            public Void visitNewClass(NewClassTree t, Void v) {
                if (t.getClassBody() != null || !(element(t) instanceof ExecutableElement e) || !quiet(e)) no();
                return super.visitNewClass(t, v);
            }

            private boolean quiet(ExecutableElement e) {
                AnnotationMirror c = contract(e);
                if (c != null && declared(c, e).stream().anyMatch(x -> x.effect() == Clause.Effect.FAIL)) return false;
                return c != null && Boolean.TRUE.equals(NullAnnotations.value(c, "pure")) || pure(e, above);
            }
        }.scan(((MethodTree) path.getLeaf()).getBody(), null);
        return ok[0] && (!constructor || initializersAreQuiet(path));
    }

    /**
     * True if the class of the constructor at {@code path} has no initializers that run with it.
     */
    private static boolean initializersAreQuiet(TreePath path) {
        return path.getParentPath().getLeaf() instanceof ClassTree c
                && c.getMembers().stream().allMatch(t -> t instanceof MethodTree
                        || t instanceof ClassTree
                        || t instanceof VariableTree v
                                && (v.getInitializer() == null
                                        || v.getInitializer() instanceof LiteralTree
                                        || v.getModifiers().getFlags().contains(Modifier.STATIC)));
    }
}
