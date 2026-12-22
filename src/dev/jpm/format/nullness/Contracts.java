package dev.jpm.format.nullness;

import com.sun.source.tree.AssignmentTree;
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
import com.sun.source.tree.UnaryTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreeScanner;
import com.sun.source.util.Trees;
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
import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The contracts of methods: what {@code @Contract} says about a method or about one it overrides, what is known about
 * the JDK's, and what the body of a method that cannot be overridden shows, when its source is part of the project.
 */
public final class Contracts {
    /**
     * What is known about a method. {@code explicit} if the clauses come from an annotation; {@code pure} if a call does
     * nothing but compute its result.
     */
    public record Known(List<Clause> clauses, boolean explicit, boolean pure) {
        static final Known NOTHING = new Known(List.of(), false, false);

        /**
         * True if the method throws for some arguments, by a clause.
         */
        public boolean fails() {
            return clauses.stream().anyMatch(c -> c.effect() == Clause.Effect.FAIL);
        }
    }

    /**
     * Contracts of the JDK's methods, by class, name and number of parameters.
     */
    private static final Map<String, String> JDK = Map.ofEntries(
            Map.entry("java.util.Objects.requireNonNull/1", "null -> fail; _ -> param1"),
            Map.entry("java.util.Objects.requireNonNull/2", "null, _ -> fail; _, _ -> param1"),
            Map.entry("java.util.Objects.requireNonNullElse/2", "!null, _ -> param1; null, !null -> param2; null, null -> fail"),
            Map.entry("java.util.Objects.requireNonNullElseGet/2", "!null, _ -> param1; null, null -> fail; _, _ -> !null"),
            Map.entry("java.util.Objects.isNull/1", "null -> true; !null -> false"),
            Map.entry("java.util.Objects.nonNull/1", "null -> false; !null -> true"),
            Map.entry("java.util.Objects.equals/2", "null, null -> true; null, !null -> false; !null, null -> false"),
            Map.entry("java.util.Objects.toString/1", "_ -> !null"),
            Map.entry("java.util.Optional.of/1", "null -> fail; _ -> !null"),
            Map.entry("java.util.Optional.ofNullable/1", "_ -> !null"),
            Map.entry("java.util.Optional.empty/0", "-> !null"),
            Map.entry("java.lang.System.exit/1", "_ -> fail"),
            Map.entry("java.lang.Boolean.parseBoolean/1", "null -> false"));

    /**
     * Classes whose methods only compute their result, except those that are called to check an argument
     * ({@link #CHECKING}).
     */
    private static final Set<String> PURE_CLASSES = Set.of(
            "java.lang.String", "java.lang.Math", "java.lang.StrictMath", "java.lang.Character", "java.lang.Boolean",
            "java.lang.Byte", "java.lang.Short", "java.lang.Integer", "java.lang.Long", "java.lang.Float", "java.lang.Double",
            "java.util.Objects", "java.math.BigDecimal", "java.math.BigInteger", "java.time.Duration", "java.time.Period",
            "java.lang.Record", "java.lang.Enum");

    private static final Set<String> READS = Set.of(
            "size", "isEmpty", "contains", "containsKey", "containsValue", "containsAll", "indexOf", "lastIndexOf");

    private static final Set<String> READ_CLASSES = Set.of(
            "java.util.Collection", "java.util.List", "java.util.Set", "java.util.Map", "java.util.ArrayList",
            "java.util.HashMap", "java.util.HashSet", "java.util.LinkedHashMap", "java.util.LinkedHashSet");

    private static final Pattern CHECKING = Pattern.compile(
            "parse\\w*|valueOf|decode|check\\w*|require\\w*|\\w+Exact|random|getChars|getBytes|copyValueOf|between|of\\w*");

    /**
     * Longer bodies are not looked into, and neither are the conditions of more parameters than this.
     */
    private static final int MAX_NODES = 800;
    private static final int MAX_PARAMS = 5;
    private static final int MAX_DEPTH = 6;

    private static final ThreadLocal<WeakReference<Contracts>> LAST = new ThreadLocal<>();

    private final TypeInfo ti;
    private final Map<ExecutableElement, Known> known = new HashMap<>();
    /**
     * What came out for methods whose calls go round in circles or too deep, as far as it was followed: asked for
     * directly, and while another method is looked into. They are kept apart so that the order of questions does not
     * change the answers.
     */
    private final Map<ExecutableElement, Known> entries = new HashMap<>();
    private final Map<ExecutableElement, Known> partial = new HashMap<>();
    private int cuts;
    private final Map<ExecutableElement, Boolean> pure = new HashMap<>();
    private final Set<ExecutableElement> running = new HashSet<>();

    private Contracts(TypeInfo ti) {
        this.ti = ti;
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
     * What is known about {@code m}.
     */
    public Known of(ExecutableElement m) {
        Known k = known.get(m);
        if (k == null) k = running.isEmpty() ? entries.get(m) : partial.get(m);
        if (k != null) return k;
        if (running.contains(m) || running.size() >= MAX_DEPTH) {
            cuts++;
            return new Known(jdkOrExplicit(m), false, explicitlyPure(m));
        }
        int before = cuts;
        running.add(m);
        try {
            List<Clause> clauses = explicit(m);
            boolean explicit = !clauses.isEmpty();
            if (!explicit) clauses = jdk(m);
            if (clauses.isEmpty() && !overridable(m)) clauses = infer(m);
            k = new Known(clauses, explicit, explicitlyPure(m) || pure(m, new HashSet<>()));
        } finally {
            running.remove(m);
        }
        if (cuts == before) known.put(m, k);
        else if (running.isEmpty()) entries.put(m, k);
        else partial.put(m, k);
        if (running.isEmpty()) partial.clear();
        return k;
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
            return Clause.parse(text).stream()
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
        for (ExecutableElement o : overridden(ti, m)) {
            List<Clause> clauses = declared(contract(o), m);
            if (!clauses.isEmpty()) return clauses;
        }
        return List.of();
    }

    private boolean explicitlyPure(ExecutableElement m) {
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
                || !(m.getEnclosingElement() instanceof TypeElement owner)) return List.of();
        List<ExecutableElement> out = new ArrayList<>();
        Set<TypeElement> done = new LinkedHashSet<>();
        Deque<TypeElement> todo = new ArrayDeque<>(supertypes(owner));
        while (!todo.isEmpty()) {
            TypeElement t = todo.poll();
            if (!done.add(t)) continue;
            for (ExecutableElement o : ElementFilter.methodsIn(t.getEnclosedElements())) {
                if (o.getSimpleName().equals(m.getSimpleName())
                        && o.getParameters().size() == m.getParameters().size()
                        && ti.elements().overrides(m, o, owner)) out.add(o);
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
                if (!o.equals(m) && o.getSimpleName().equals(m.getSimpleName())
                        && ti.types().isSubsignature((ExecutableType) o.asType(), (ExecutableType) m.asType())
                        && NullAnnotations.of(o).value() == Null.NON_NULL) return true;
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

    private static String key(ExecutableElement m) {
        return m.getEnclosingElement() + "." + m.getSimpleName() + "/" + m.getParameters().size();
    }

    private static List<Clause> jdk(ExecutableElement m) {
        String c = JDK.get(key(m));
        if (c != null) return Clause.parse(c);
        if (m.getEnclosingElement().toString().equals("java.lang.String") && !m.getReturnType().getKind().isPrimitive()
                && m.getKind() == ElementKind.METHOD) {
            return List.of(new Clause(Collections.nCopies(m.getParameters().size(), Clause.Arg.ANY), Clause.Effect.NOT_NULL, -1));
        }
        return List.of();
    }

    /**
     * True if a call of {@code m} may run another method that overrides it.
     */
    private static boolean overridable(ExecutableElement m) {
        Set<Modifier> mods = m.getModifiers();
        return m.getKind() != ElementKind.CONSTRUCTOR
                && !mods.contains(Modifier.STATIC)
                && !mods.contains(Modifier.PRIVATE)
                && !mods.contains(Modifier.FINAL)
                && !m.getEnclosingElement().getModifiers().contains(Modifier.FINAL);
    }

    private TreePath body(ExecutableElement m) {
        Trees trees = ti.trees();
        TreePath path = trees.getPath(m);
        if (path == null || !(path.getLeaf() instanceof MethodTree t) || t.getBody() == null) return null;
        int[] nodes = {0};
        new TreeScanner<Void, Void>() {
            @Override
            public Void scan(Tree tree, Void v) {
                return tree == null || ++nodes[0] > MAX_NODES ? null : super.scan(tree, v);
            }
        }.scan(t.getBody(), null);
        return nodes[0] > MAX_NODES ? null : path;
    }

    /**
     * The contract that the body of {@code m} shows: what it does for any arguments, and what it does when one of them
     * is {@code null}, not {@code null}, true or false. Only what holds on every path counts.
     */
    private List<Clause> infer(ExecutableElement m) {
        TreePath path = body(m);
        if (path == null) return List.of();
        int n = m.getParameters().size();
        List<Clause.Arg> any = Collections.nCopies(n, Clause.Arg.ANY);
        Clause always = infer(path, m, any);
        if (always != null && always.effect() == Clause.Effect.FAIL) return List.of(always);
        List<Clause> out = new ArrayList<>();
        for (int k = 0; k < Math.min(n, MAX_PARAMS); k++) {
            VariableElement p = m.getParameters().get(k);
            List<Clause.Arg> when = p.asType().getKind() == TypeKind.BOOLEAN ? List.of(Clause.Arg.TRUE, Clause.Arg.FALSE)
                    : p.asType().getKind().isPrimitive() ? List.of() : List.of(Clause.Arg.NULL, Clause.Arg.NOT_NULL);
            for (Clause.Arg a : when) {
                List<Clause.Arg> args = new ArrayList<>(any);
                args.set(k, a);
                Clause c = infer(path, m, args);
                if (c != null && (always == null || c.effect() != always.effect())) out.add(c);
            }
        }
        if (always != null) out.add(always);
        return out;
    }

    private Clause infer(TreePath path, ExecutableElement m, List<Clause.Arg> args) {
        Analysis a = new Analysis(ti, path, Analysis.Mode.INFER);
        if (!a.run(new Clause(args, Clause.Effect.ANY, -1))) return null;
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
        return nulls.equals(Set.of(Null.NON_NULL)) ? new Clause(args, Clause.Effect.NOT_NULL, -1) : null;
    }

    /**
     * True if the body of {@code m}, or what is known about the JDK, shows that a call only computes its result: it
     * assigns nothing but its own variables, throws nothing itself and calls only such methods.
     */
    private boolean pure(ExecutableElement m, Set<ExecutableElement> above) {
        String owner = m.getEnclosingElement().toString(), name = m.getSimpleName().toString();
        if (PURE_CLASSES.contains(owner)) return m.getKind() == ElementKind.METHOD && !CHECKING.matcher(name).matches();
        if (READ_CLASSES.contains(owner)) return READS.contains(name);
        if (owner.equals("java.lang.Object")) return m.getKind() == ElementKind.CONSTRUCTOR || name.equals("getClass");
        Boolean k = pure.get(m);
        if (k != null) return k;
        if (overridable(m) || above.size() >= MAX_DEPTH || !above.add(m)) return false;
        TreePath path = body(m);
        boolean out = path != null && computes(path, m.getKind() == ElementKind.CONSTRUCTOR, above);
        above.remove(m);
        if (out || above.isEmpty()) pure.put(m, out);
        return out;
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
                    case PREFIX_INCREMENT, PREFIX_DECREMENT, POSTFIX_INCREMENT, POSTFIX_DECREMENT ->
                            assigned(t.getExpression());
                    default -> {
                    }
                }
                return super.visitUnary(t, v);
            }

            private void assigned(ExpressionTree target) {
                ExpressionTree t = target;
                while (t instanceof ParenthesizedTree p) t = p.getExpression();
                Element e = element(t);
                boolean own = e != null && (t instanceof IdentifierTree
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
                || t instanceof VariableTree v && (v.getInitializer() == null
                        || v.getInitializer() instanceof LiteralTree
                        || v.getModifiers().getFlags().contains(Modifier.STATIC)));
    }
}
