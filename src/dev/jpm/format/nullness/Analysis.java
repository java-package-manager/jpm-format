package dev.jpm.format.nullness;

import com.sun.source.tree.AnnotatedTypeTree;
import com.sun.source.tree.ArrayAccessTree;
import com.sun.source.tree.ArrayTypeTree;
import com.sun.source.tree.AssertTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.BindingPatternTree;
import com.sun.source.tree.BlockTree;
import com.sun.source.tree.BreakTree;
import com.sun.source.tree.CaseLabelTree;
import com.sun.source.tree.CaseTree;
import com.sun.source.tree.CatchTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompoundAssignmentTree;
import com.sun.source.tree.ConditionalExpressionTree;
import com.sun.source.tree.ConstantCaseLabelTree;
import com.sun.source.tree.ContinueTree;
import com.sun.source.tree.DeconstructionPatternTree;
import com.sun.source.tree.DefaultCaseLabelTree;
import com.sun.source.tree.DoWhileLoopTree;
import com.sun.source.tree.EnhancedForLoopTree;
import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.ForLoopTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.IfTree;
import com.sun.source.tree.InstanceOfTree;
import com.sun.source.tree.LabeledStatementTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewArrayTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ParameterizedTypeTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.PatternCaseLabelTree;
import com.sun.source.tree.PatternTree;
import com.sun.source.tree.PrimitiveTypeTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.StatementTree;
import com.sun.source.tree.SwitchExpressionTree;
import com.sun.source.tree.SwitchTree;
import com.sun.source.tree.SynchronizedTree;
import com.sun.source.tree.ThrowTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TryTree;
import com.sun.source.tree.TypeCastTree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.tree.WhileLoopTree;
import com.sun.source.tree.YieldTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.TreeScanner;
import dev.jpm.format.api.TypeInfo;
import dev.jpm.format.nullness.NullAnnotations.Declared;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Follows the values of a method's variables and fields through its body, path by path: which may be {@code null},
 * which booleans are known, and which are a parameter or {@code this}. A path ends where a value that is {@code null}
 * is dereferenced or a call fails by its contract ({@link Contracts}). A loop is followed until another round finds nothing
 * new, and a {@code catch} starts with what its {@code try} may have assigned until something was thrown. What it cannot
 * follow is {@link Null#UNKNOWN}, such as fields after a call. The rules read {@link #events()} and {@link #returns()}.
 */
public final class Analysis {
    /**
     * What the answers are for.
     */
    public enum Mode {
        /**
         * To infer a contract: only what holds on every path, trusting annotations on what is called.
         */
        INFER,
        /**
         * To report what is certain: as {@link #INFER}, and nullness annotations are not trusted, since checks of
         * them are deliberate.
         */
        CERTAIN,
        /**
         * To report what may be wrong: annotations are trusted, a condition that is written twice has the same outcome
         * both times, and assertions of test and validation libraries hold.
         */
        LENIENT
    }

    /**
     * A value: whether it is null, for booleans which it is, and {@code param1}, {@code this} or {@code new} if it is known to
     * be that. {@code traits} are what else is known about an object. {@code range} is what an integer may be, or null if nothing but its type limits it. {@code size} is what is known about the length of an object, {@code end} how a number compares with one, {@code words} what a string may be; these only
     * if {@link Mode#CERTAIN}. Variables with the same
     * value share its {@code id}, so that what is found out about one holds for all.
     */
    public record Val(
            int id,
            Null n,
            Boolean bool,
            String origin,
            String why,
            Range range,
            Set<Trait> traits,
            Size size,
            End end,
            Words words
    ) {
        private Val(int id, Null n, Boolean bool, String origin, String why) {
            this(id, n, bool, origin, why, null, Set.of(), null, null, null);
        }

        private Val with(Null other) {
            return new Val(id, other, bool, origin, why, range, traits, size, end, words);
        }

        private Val with(Range other) {
            return new Val(id, n, bool, origin, why, other, traits, size, end, words);
        }

        private Val with(Set<Trait> other) {
            return new Val(id, n, bool, origin, why, range, other, size, end, words);
        }

        private Val with(Size other) {
            return new Val(id, n, bool, origin, why, range, traits, other, end, words);
        }

        private Val with(End other) {
            return new Val(id, n, bool, origin, why, range, traits, size, other, words);
        }

        private Val with(Words other) {
            return new Val(id, n, bool, origin, why, range, traits, size, end, other);
        }

        private boolean isKnown() {
            return n != Null.UNKNOWN
                    || bool != null
                    || origin != null
                    || range != null
                    || !traits.isEmpty()
                    || size != null
                    || end != null
                    || words != null;
        }

        /**
         * True if this may be anything that {@code o} may be. If {@code hints}, that nothing is known of this does not cover
         * that {@code o} may be null.
         */
        private boolean covers(Val o, boolean hints) {
            return (n == o.n || n == Null.UNKNOWN && !(hints && (o.n == Null.NULL || o.n == Null.MAYBE)))
                    && (bool == null || bool.equals(o.bool))
                    && (origin == null || origin.equals(o.origin))
                    && (range == null || o.range != null && o.range.within(range))
                    && o.traits.containsAll(traits)
                    && (words == null || o.words != null && words.covers(o.words));
        }

        private Val and(Trait t) {
            if (t == null || traits.contains(t)) return this;
            Set<Trait> all = new HashSet<>(traits);
            all.add(t);
            return with(Set.copyOf(all));
        }
    }

    /**
     * What is known about the length of an array, a string or a list: it is in {@code range}, and it is the number with the id
     * {@code as}, unless that is 0. {@code rows} is the same for the arrays in an array, or null. It holds while the state's
     * {@link State#time} is {@code time}, or for good if that is 0.
     */
    public record Size(Range range, int as, Size rows, int time) {
    }

    /**
     * How a number compares with the length of the object with the id {@code of}: one of {@link #EQUAL}, {@link #GREATER} and
     * both, or {@link #PAST}. It holds as long as a {@link Size} does.
     */
    public record End(int of, int how, int time) {
    }

    /**
     * A place in the code where it matters whether a value is null.
     */
    public enum Kind {
        /**
         * {@code operand} is dereferenced by {@code tree}.
         */
        DEREFERENCE,
        /**
         * {@code operand} is unboxed.
         */
        UNBOXING,
        /**
         * {@code operand} is passed to the parameter {@code target}.
         */
        ARGUMENT,
        /**
         * {@code operand} is returned by the method {@code target}.
         */
        RETURN,
        /**
         * {@code operand} is assigned to the variable or field {@code target}.
         */
        ASSIGNMENT,
        /**
         * {@code tree} is a condition, a comparison or a variable; the values are the outcomes.
         */
        TEST,
        /**
         * {@code tree} calls {@code target}, and the values are true where a clause with a condition says it fails, or a
         * number or the state of the receiver makes it fail; {@code why} is about that.
         */
        CALL,
        /**
         * {@code tree} takes the value of the {@code Optional} {@code operand}; the values are true where nothing checked that
         * there is one.
         */
        OPTIONAL,
        /**
         * {@code operand}, a number, goes to {@code target}, a parameter, variable or the method that returns it, which has a
         * {@link Limit}; the values have the range it may be in.
         */
        NUMBER,
        /**
         * {@code operand} is the index of the array access {@code tree}; the values are true where it is out of bounds, and
         * {@code why} says why.
         */
        INDEX,
        /**
         * {@code tree}, an array access or a call of {@code target}, fails as {@link #INDEX} says in the last round of a
         * loop, whenever the loop gets that far.
         */
        LAST_ROUND
    }

    /**
     * Something the analysis passed, with the values on every path that reaches it.
     */
    public record Event(Kind kind, Tree tree, ExpressionTree operand, Element target, List<Val> values) {
        /**
         * True if the value is null on every path.
         */
        public boolean alwaysNull() {
            return values.stream().allMatch(v -> v.n() == Null.NULL);
        }

        /**
         * True if the outcome is {@code value} on every path.
         */
        public boolean always(boolean value) {
            return values.stream().allMatch(v -> v.bool() != null && v.bool() == value);
        }
    }

    /**
     * A way out of the method that is not an exception: the {@code return}, or null at the end of the body, the value, and what
     * is known there about the arguments, from their values at the start. {@code certain} is false if a method was called
     * that may have thrown because of the arguments the clause is about, so that this may never be reached.
     */
    public record Return(ReturnTree tree, Val value, List<Val> arguments, boolean certain) {
    }

    /**
     * Thrown when the code is too large, or has names that do not resolve.
     */
    private static final class GiveUp extends RuntimeException {
        GiveUp() {
            super(null, null, false, false);
        }
    }

    /**
     * How many paths are followed at once and how many expressions and statements in all; less to infer a contract, which
     * is done for every method that is called.
     */
    private static final int MAX_STATES = 24;
    private static final int MAX_STATES_INFER = 8;
    private static final int MAX_STEPS = 60_000;

    /**
     * The {@link Val#why} of what {@code Map.get} returns, which few check: rules decide whether to report it.
     */
    public static final String MISSING_KEY = "'get' returns null if the map does not have the key";

    /**
     * The same for {@code peek} and {@code poll} of a queue.
     */
    public static final String NO_ELEMENT = "it is null if the queue is empty";
    private static final int MAX_STEPS_INFER = 6_000;

    /**
     * How often the body of a loop is followed before the variables it assigns count as unknown.
     */
    private static final int MAX_ROUNDS = 6;

    /**
     * How two numbers may compare, as bits.
     */
    private static final int LESS = 1, EQUAL = 2, GREATER = 4;

    /**
     * An {@link End} that is a length and something added to it: greater, or negative if that is more than an {@code int} can be.
     */
    private static final int PAST = 8;
    private static final Pattern ASSERTS_NON_NULL = Pattern.compile(
            "assertNotNull|assertNonNull|checkNotNull|requireNonNull|requireNotNull|notNull|verifyNotNull"
    );

    /**
     * What {@link #known} notes: {@code a} is not less than, equal to or greater than {@code b}.
     */
    private static final Pattern COMPARED = Pattern.compile("[124] .+ \\? .+");
    private static final Pattern ASSERTS_NULL = Pattern.compile("assertNull");
    private static final Pattern ASSERTS_TRUE = Pattern.compile(
            "assertTrue|checkArgument|checkState|isTrue|verify|validState"
    );
    private static final Pattern ASSERTS_FALSE = Pattern.compile("assertFalse");

    /**
     * What is known at one point of one path. {@code vars} has the values by the variables' keys ({@link #key}),
     * {@code facts} the outcomes of conditions by their text. {@code joined} if it was made from states with different values, so
     * that it does not know any more which of them go together. {@code time} is the time since when no code ran that may have
     * changed the length of a list, or 0 if nothing is known that depends on it.
     */
    private record State(Map<String, Val> vars, Map<String, Boolean> facts, boolean tainted, boolean joined, int time) {
        State put(String key, Val v) {
            if (v.equals(vars.get(key))) return this;
            Map<String, Val> m = new HashMap<>(vars);
            m.put(key, v);
            return new State(m, facts, tainted, joined, time);
        }

        State fact(String text, boolean value) {
            if (Boolean.valueOf(value).equals(facts.get(text))) return this;
            Map<String, Boolean> m = new HashMap<>(facts);
            m.put(text, value);
            return new State(vars, m, tainted, joined, time);
        }

        State taint() {
            return tainted ? this : new State(vars, facts, true, joined, time);
        }

        State at(int other) {
            return time == other ? this : new State(vars, facts, tainted, joined, other);
        }

        /**
         * What is known about the length of {@code v} now, or null.
         */
        Size size(Val v) {
            if (v.traits().contains(Trait.EMPTY)) return NONE;
            return v.size() == null || v.size().time() != 0 && v.size().time() != time ? null : v.size();
        }

        /**
         * How {@code v} compares with a length now, or null if that is not known.
         */
        End end(Val v) {
            return v.end() == null || v.end().time() != 0 && v.end().time() != time ? null : v.end();
        }

        /**
         * True if {@code o} says all that is known here, or more, so that whatever may happen from there may happen from here;
         * {@code hints} as in {@link Val#covers}.
         */
        boolean covers(State o, boolean hints) {
            if (o.tainted && !tainted || joined && !o.joined && hints) return false;
            for (Map.Entry<String, Boolean> f : facts.entrySet())
                if (!f.getValue().equals(o.facts.get(f.getKey()))) return false;
            Map<Integer, Integer> ids = new HashMap<>();
            for (Map.Entry<String, Val> e : vars.entrySet()) {
                Val here = e.getValue(), there = o.vars.get(e.getKey());
                if (there == null) {
                    if (here.isKnown()) return false;
                    continue;
                }
                if (!here.covers(there, hints)) return false;
                Integer same = ids.putIfAbsent(here.id, there.id);
                if (same != null && same != there.id) return false;
                if ((here.size != null || here.end != null) && !measures(here, o, there, ids)) return false;
            }
            return true;
        }

        /**
         * True if what is known about lengths of {@code here} is known in {@code o} of {@code there}; {@code ids} are the ids there
         * by those here.
         */
        private boolean measures(Val here, State o, Val there, Map<Integer, Integer> ids) {
            Size size = here.size == null ? null : size(here);
            if (size != null) {
                Size other = o.size(there);
                if (other == null
                        || !other.range().within(size.range())
                        || size.rows() != null && !size.rows().equals(other.rows()))
                    return false;
                if (size.as() != 0 && !isSame(size.as(), other.as(), ids)) return false;
            }
            End end = here.end == null ? null : end(here);
            if (end == null) return true;
            End other = o.end(there);
            return other != null && (other.how() & ~end.how()) == 0 && isSame(end.of(), other.of(), ids);
        }

        private static boolean isSame(int here, int there, Map<Integer, Integer> ids) {
            Integer same = ids.putIfAbsent(here, there);
            return same == null || same == there;
        }

        /**
         * {@code v} as it is known here.
         */
        Val now(Val v) {
            for (Val x : vars.values())
                if (x.id() == v.id()) return x;
            return v;
        }

        /**
         * Everything that has {@code v}'s value has {@code to} instead.
         */
        State replace(Val v, Val to) {
            if (v.equals(to)) return this;
            boolean any = false;
            for (Val x : vars.values()) any |= x.id() == v.id();
            if (!any) return this;
            Map<String, Val> m = new HashMap<>(vars);
            m.replaceAll((k, x) -> x.id() == v.id() ? to : x);
            return new State(m, facts, tainted, joined, time);
        }
    }

    private record Out(State s, Val v) {
    }

    private record Args(State s, List<Val> values) {
    }

    /**
     * The states in which a condition is true, and those in which it is false.
     */
    private record Split(List<State> yes, List<State> no) {
        Split swap() {
            return new Split(no, yes);
        }
    }

    /**
     * A statement that jumps go to.
     */
    private record Frame(Tree tree, List<State> breaks, List<State> continues, List<Out> yields) {
        Frame(Tree tree) {
            this(tree, new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        }
    }

    /**
     * The length of what is empty.
     */
    private static final Size NONE = sized(0);

    /**
     * The value of an {@link Kind#INDEX} that may be right.
     */
    private static final Val INSIDE = new Val(0, Null.NON_NULL, null, null, null);

    private final TypeInfo ti;
    private final Contracts contracts;
    private final TreePath path;
    private final TreePath unit;
    private final Mode mode;
    private final int maxStates;
    private final int maxSteps;
    private final ExecutableElement method;
    private final Set<String> constrained = new HashSet<>();
    private final Set<String> finals = new HashSet<>();
    private final Map<Tree, Map<Kind, Event>> events = new LinkedHashMap<>();
    private final List<Return> returns = new ArrayList<>();
    private List<Event> all;
    private Deque<Frame> frames = new ArrayDeque<>();
    private Deque<Set<String>> finallys = new ArrayDeque<>();
    private Deque<List<State>> tries = new ArrayDeque<>();
    private final Map<StatementTree, List<Event>> lastRounds = new LinkedHashMap<>();
    private final Bounds bounds;
    private List<Event> failing;
    private Set<Tree> keeping;
    private int failingLambdas;
    private final Map<Tree, String> labels = new HashMap<>();
    private List<Contracts.Failure> numbers = List.of();
    private boolean threw;
    private boolean mustFail;
    private int lambdas;
    private int silent;
    private int ids;
    private int steps;

    /**
     * @param path a method, an initializer block, or a field with an initializer
     */
    public Analysis(TypeInfo ti, TreePath path, Mode mode) {
        this.ti = ti;
        this.contracts = Contracts.of(ti);
        this.path = path;
        this.unit = new TreePath(path.getCompilationUnit());
        this.mode = mode;
        this.maxStates = mode == Mode.INFER ? MAX_STATES_INFER : MAX_STATES;
        this.maxSteps = mode == Mode.INFER ? MAX_STEPS_INFER : MAX_STEPS;
        this.bounds = mode == Mode.CERTAIN ? new Bounds(ti, contracts) : null;
        this.method = path.getLeaf() instanceof MethodTree && ti.trees().getElement(path) instanceof ExecutableElement e
                ? e
                : null;
    }

    /**
     * Follows the code; false if it is too large or does not resolve, and then there is nothing to read.
     */
    public boolean run() {
        return run((Clause) null);
    }

    /**
     * As {@link #run()}, for calls with the arguments {@code when} is about, or any if it is null.
     */
    public boolean run(Clause when) {
        mustFail = when != null && when.effect() == Clause.Effect.FAIL;
        try {
            State s = new State(Map.of(), Map.of(), false, false, 0);
            switch (path.getLeaf()) {
                case MethodTree m when m.getBody() != null && method != null -> {
                    for (int k = 0; k < m.getParameters().size(); k++) {
                        VariableTree p = m.getParameters().get(k);
                        Val v = parameter(
                                method.getParameters().get(k),
                                k + 1,
                                when == null ? Clause.Arg.ANY : when.args().get(k)
                        );
                        if (when != null && when.args().get(k) != Clause.Arg.ANY)
                            constrained.add(p.getName().toString());
                        s = s.put(p.getName().toString(), v).put("#" + k, v);
                    }
                    for (State end : exec(m.getBody(), List.of(s))) leave(null, new Out(end, unknown()));
                }
                case BlockTree b -> exec(b, List.of(s));
                case VariableTree v when v.getInitializer() != null -> {
                    Element field = element(v);
                    for (Out o : eval(v.getInitializer(), s)) assigned(v, v.getInitializer(), field, o);
                }
                default -> {
                    return false;
                }
            }
            return true;
        } catch (GiveUp e) {
            events.clear();
            lastRounds.clear();
            returns.clear();
            return false;
        }
    }

    /**
     * As {@link #run()}, for calls whose arguments for the parameters in {@code only} are in their ranges.
     */
    boolean run(List<Contracts.Failure> only) {
        numbers = only;
        return run();
    }

    /**
     * True if something on the way throws an exception, not only ends the program or never ends.
     */
    boolean threw() {
        return threw;
    }

    /**
     * What happened, in the order of the code's evaluation.
     */
    public List<Event> events() {
        if (all == null) {
            all = new ArrayList<>();
            events.values().forEach(m -> all.addAll(m.values()));
            lastRounds.values().forEach(all::addAll);
        }
        return all;
    }

    public List<Return> returns() {
        return returns;
    }

    private Val parameter(VariableElement p, int index, Clause.Arg arg) {
        Null n = switch (arg) {
            case NULL -> Null.NULL;
            case NOT_NULL -> Null.NON_NULL;
            default -> Null.UNKNOWN;
        };
        String why = null;
        if (arg == Clause.Arg.ANY && mode == Mode.LENIENT) {
            Declared d = NullAnnotations.of(p);
            n = d.value();
            why = why(p, d);
        }
        if (p.asType().getKind().isPrimitive()) n = Null.NON_NULL;
        return new Val(
                ++ids,
                n,
                arg == Clause.Arg.TRUE ? Boolean.TRUE : arg == Clause.Arg.FALSE ? Boolean.FALSE : null,
                "param" + index,
                why,
                numbers.stream()
                        .filter(f -> f.param() == index - 1)
                        .findFirst()
                        .map(Contracts.Failure::when)
                        .orElse(null),
                Set.of(),
                null,
                null,
                null
        );
    }

    private Val val(Null n) {
        return new Val(++ids, n, null, null, null);
    }

    private Val val(boolean b) {
        return new Val(++ids, Null.NON_NULL, b, null, null);
    }

    private Val nonNull(String origin) {
        return new Val(++ids, Null.NON_NULL, null, origin, null);
    }

    /**
     * The number {@code constant} is, or any value of a primitive type if it is null; or a string.
     */
    private Val number(Object constant) {
        Val v = val(Null.NON_NULL);
        if (constant instanceof Long n) return v.with(Range.of(n));
        return mode == Mode.CERTAIN && constant instanceof String t ? v.with(sized(t.length())).with(Words.of(t)) : v;
    }

    /**
     * The length {@code n}, for good.
     */
    private static Size sized(long n) {
        return new Size(Range.of(n), 0, null, 0);
    }

    /**
     * What {@code e}, with the value {@code v}, may be if it is an integer; else null.
     */
    private Range range(ExpressionTree e, Val v) {
        Range all = Range.of(type(e));
        return all == null || v.range() == null ? all : v.range().and(all);
    }

    private Val unknown() {
        return val(Null.UNKNOWN);
    }

    private Val val(Element e, Declared d) {
        return new Val(++ids, d.value(), null, null, why(e, d));
    }

    private static String why(Element e, Declared d) {
        return d.value() != Null.MAYBE ? null : "'" + e.getSimpleName() + "' is " + d.why();
    }

    private Element element(Tree t) {
        return ti.trees().getElement(new TreePath(unit, t));
    }

    private TypeMirror type(Tree t) {
        return ti.trees().getTypeMirror(new TreePath(unit, t));
    }

    private boolean isPrimitive(Tree t) {
        TypeMirror m = type(t);
        return m != null && m.getKind().isPrimitive();
    }

    private boolean isReference(Tree t) {
        TypeMirror m = type(t);
        return m != null && m.getKind() == TypeKind.DECLARED;
    }

    private boolean isBoxed(Tree t) {
        TypeMirror m = type(t);
        if (!(m instanceof DeclaredType d) || !(d.asElement() instanceof TypeElement e)) return false;
        return switch (e.getQualifiedName().toString()) {
            case "java.lang.Boolean", "java.lang.Byte", "java.lang.Short", "java.lang.Character", "java.lang.Integer",
                    "java.lang.Long", "java.lang.Float", "java.lang.Double" -> true;
            default -> false;
        };
    }

    private static ExpressionTree strip(ExpressionTree e) {
        while (e instanceof ParenthesizedTree p) e = p.getExpression();
        return e;
    }

    private static boolean isNull(ExpressionTree e) {
        return strip(e).getKind() == Tree.Kind.NULL_LITERAL;
    }

    private void event(Kind kind, Tree tree, ExpressionTree operand, Element target, Val v) {
        if (silent > 0) return;
        events.computeIfAbsent(tree, t -> new LinkedHashMap<>())
                .computeIfAbsent(kind, k -> new Event(kind, tree, operand, target, new ArrayList<>()))
                .values()
                .add(v);
    }

    /**
     * The name under which a state has the value of {@code e}, or null if it is nothing whose value lasts: a local variable's
     * name, a field after what it is read from ({@code this.a}), and if {@link Mode#LENIENT} also an element of an array and a
     * call with simple arguments.
     */
    private String key(ExpressionTree expression) {
        ExpressionTree e = strip(expression);
        return switch (e) {
            case IdentifierTree i -> {
                Element x = element(i);
                if (x == null) throw new GiveUp();
                String name = i.getName().toString();
                if (name.equals("this") || name.equals("super")) yield "this";
                yield switch (x.getKind()) {
                    case LOCAL_VARIABLE, PARAMETER, EXCEPTION_PARAMETER, RESOURCE_VARIABLE, BINDING_VARIABLE -> name;
                    case FIELD, ENUM_CONSTANT -> field("this", x);
                    default -> null;
                };
            }
            case MemberSelectTree m -> {
                Element x = element(m);
                if (x == null
                        || !x.getKind().isField()
                        || m.getIdentifier().contentEquals("length") && x.getEnclosingElement() == null) {
                    yield null;
                }
                String base = x.getModifiers().contains(Modifier.STATIC) ? "" : key(m.getExpression());
                yield base == null ? null : field(base, x);
            }
            case ArrayAccessTree a when mode == Mode.LENIENT && simple(a.getIndex()) -> {
                String base = key(a.getExpression());
                yield base == null ? null : base + "[" + a.getIndex() + "]";
            }
            case MethodInvocationTree m when mode == Mode.LENIENT
                    && m.getArguments().stream().allMatch(this::simple) -> {
                String base = m.getMethodSelect() instanceof MemberSelectTree s
                        ? isValue(s.getExpression()) ? key(s.getExpression()) : s.getExpression().toString()
                        : "this";
                yield base == null
                        ? null
                        : base + "." + name(m) + m.getArguments().stream().map(Object::toString).toList() + "()";
            }
            default -> null;
        };
    }

    private String field(String base, Element x) {
        if (x.getModifiers().contains(Modifier.VOLATILE)) return null;
        boolean isStatic = x.getModifiers().contains(Modifier.STATIC);
        String key = (isStatic ? x.getEnclosingElement().toString() : base) + "." + x.getSimpleName();
        boolean lasts = isStatic || base.equals("this") || !base.contains(".") || finals.contains(base);
        if (x.getModifiers().contains(Modifier.FINAL)
                && lasts
                && !(method != null && method.getKind() == ElementKind.CONSTRUCTOR)) {
            finals.add(key);
        }
        return key;
    }

    private boolean simple(ExpressionTree e) {
        return strip(e) instanceof LiteralTree || strip(e) instanceof IdentifierTree;
    }

    private static boolean local(String key) {
        return key.indexOf('.') < 0 && key.indexOf('[') < 0;
    }

    /**
     * True if {@code e} is a value, not the name of a type or package, or {@code super}.
     */
    private boolean isValue(ExpressionTree e) {
        ExpressionTree x = strip(e);
        if (x instanceof PrimitiveTypeTree
                || x instanceof ParameterizedTypeTree
                || x instanceof ArrayTypeTree
                || x instanceof AnnotatedTypeTree) {
            return false;
        }
        if (!(x instanceof IdentifierTree) && !(x instanceof MemberSelectTree)) return true;
        if (x instanceof IdentifierTree i && i.getName().contentEquals("super")) return false;
        if (x instanceof MemberSelectTree m && m.getIdentifier().contentEquals("super")) return false;
        Element el = element(x);
        if (el == null) throw new GiveUp();
        ElementKind k = el.getKind();
        return !k.isClass()
                && !k.isInterface()
                && k != ElementKind.PACKAGE
                && k != ElementKind.TYPE_PARAMETER
                && k != ElementKind.MODULE;
    }

    private static boolean mentions(String text, Collection<String> names) {
        for (String n : names)
            if (mentions(text, n)) return true;
        return false;
    }

    /**
     * True if {@code text} has the word {@code name}, which is empty for an unnamed variable.
     */
    private static boolean mentions(String text, String name) {
        if (name.isEmpty()) return false;
        int at = text.indexOf(name);
        while (at >= 0) {
            int end = at + name.length();
            boolean before = at == 0 || !Character.isJavaIdentifierPart(text.charAt(at - 1));
            if (before && (end == text.length() || !Character.isJavaIdentifierPart(text.charAt(end)))) return true;
            at = text.indexOf(name, at + 1);
        }
        return false;
    }

    /**
     * {@code s} after {@code names} changed: nothing that mentions them is known any more.
     */
    private State forget(State s, Collection<String> names) {
        if (names.isEmpty()) return s;
        Map<String, Val> vars = s.vars();
        for (String key : s.vars().keySet()) {
            if (local(key) ? !names.contains(key) : !mentions(key, names)) continue;
            if (vars == s.vars()) vars = new HashMap<>(vars);
            vars.put(key, unknown());
        }
        Map<String, Boolean> facts = s.facts();
        for (String f : s.facts().keySet()) {
            if (!mentions(f, names)) continue;
            if (facts == s.facts()) facts = new HashMap<>(facts);
            facts.remove(f);
        }
        return vars == s.vars() && facts == s.facts() ? s : new State(vars, facts, s.tainted(), s.joined(), s.time());
    }

    /**
     * {@code s} after code ran that may have changed any field.
     */
    private State forgetFields(State s) {
        boolean any = false;
        for (String k : s.vars().keySet()) any |= !local(k) && !finals.contains(k);
        if (!any) return s;
        Map<String, Val> vars = new HashMap<>(s.vars());
        for (Map.Entry<String, Val> v : vars.entrySet())
            if (!local(v.getKey()) && !finals.contains(v.getKey())) v.setValue(unknown());
        return new State(vars, s.facts(), s.tainted(), s.joined(), s.time());
    }

    /**
     * {@code s} after code ran that may have changed the fields called {@code names}, or any if that is null.
     */
    private State forgetFields(State s, Set<String> names) {
        if (names == null) return forgetFields(s);
        Map<String, Val> vars = s.vars();
        for (String key : s.vars().keySet()) {
            boolean result = key.indexOf('(') >= 0 || key.indexOf('[') >= 0;
            if (local(key) || finals.contains(key) || !result && !mentions(key, names)) continue;
            if (vars == s.vars()) vars = new HashMap<>(vars);
            vars.put(key, unknown());
        }
        return vars == s.vars() ? s : new State(vars, s.facts(), s.tainted(), s.joined(), s.time());
    }

    /**
     * {@code s} where any part of {@code trees} may have run, any number of times.
     */
    private State havoc(State s, Tree... trees) {
        Set<String> names = new HashSet<>();
        for (Tree t : trees) names.addAll(assignedIn(t));
        return later(forget(s, names));
    }

    /**
     * {@code s} after other code ran, which assigned none of the local variables.
     */
    private State later(State s) {
        State out = refill(forgetFields(s));
        if (out.facts().keySet().stream().noneMatch(f -> f.indexOf('(') >= 0)) return out;
        Map<String, Boolean> facts = new HashMap<>(out.facts());
        facts.keySet().removeIf(f -> f.indexOf('(') >= 0);
        return new State(out.vars(), facts, out.tainted(), out.joined(), out.time());
    }

    /**
     * One round of a loop: from the states at its start to those in which it starts again.
     */
    private interface Round {
        List<State> from(List<State> start);
    }

    /**
     * Follows a loop of {@code parts} from {@code states} until another round starts with nothing new: each time {@code round}
     * is given the states at the start that it was not given yet. It adds those in which the loop ends to {@code out}.
     */
    private void loop(List<State> states, Round round, List<State> out, Tree... parts) {
        Set<String> own = new HashSet<>(), again = new HashSet<>();
        Set<String> assigned = new HashSet<>();
        for (Tree t : parts) {
            own.addAll(declaredIn(t));
            assigned.addAll(assignedIn(t));
        }
        Set<String> counters = countedIn(parts);
        NavigableSet<Long> limits = counters.isEmpty() ? Collections.emptyNavigableSet() : limitsIn(parts);
        List<State> seen = new ArrayList<>(), next = new ArrayList<>();
        for (State s : states) next.add(later(forget(s, own)));
        for (int k = 0; !next.isEmpty(); k++) {
            if (k == MAX_ROUNDS || steps > maxSteps / 2) {
                List<State> any = limit(states.stream().map(s -> havoc(s, parts)).toList());
                any.forEach(this::mayThrow);
                round.from(any);
                break;
            }
            next = limit(next);
            seen.addAll(next);
            List<State> found = new ArrayList<>();
            for (State end : round.from(next)) {
                end.vars().forEach((name, v) -> {
                    if (v.n() == Null.NULL) again.add(name);
                });
                State s = later(forget(mode == Mode.LENIENT ? guessed(end, assigned, assigned) : end, own));
                if (covered(s, seen) || covered(s, found)) continue;
                Map<String, Integer> known = signature(s);
                for (State before : seen) {
                    if (!signature(before).equals(known)) continue;
                    s = widened(before, s, counters, k < MAX_ROUNDS / 2 ? limits : Collections.emptyNavigableSet());
                    break;
                }
                if (!covered(s, seen) && !covered(s, found)) found.add(s);
            }
            next = found;
        }
        if (mode == Mode.LENIENT) out.replaceAll(s -> guessed(s, assigned, again));
        List<State> different = new ArrayList<>();
        for (State s : out.reversed())
            if (!covered(s, different)) different.add(s);
        out.clear();
        out.addAll(different.reversed());
    }

    /**
     * {@code s}, after a round of a loop that assigns {@code assigned} or after the loop, without what only the loop's own
     * variables hint at: they are null at the end of a loop such as {@code for (p = path; p != null; …)}, but {@code path} need not
     * be. Those that are not in {@code again}, the ones that are null after some round, can only be null if there is no round at
     * all, which most code rules out before.
     */
    private State guessed(State s, Set<String> assigned, Set<String> again) {
        State out = s;
        for (String name : assigned) {
            Val v = out.vars().get(name);
            if (v == null || v.n() != Null.NULL) continue;
            Map<String, Val> vars = new HashMap<>(out.vars());
            Val other = unknown();
            vars.replaceAll((k, x) -> x.id() != v.id() || assigned.contains(k) && again.contains(k) ? x : other);
            out = new State(vars, out.facts(), out.tainted(), out.joined(), out.time());
        }
        return out;
    }

    private boolean covered(State s, List<State> by) {
        for (State o : by)
            if (o.covers(s, mode == Mode.LENIENT)) return true;
        return false;
    }

    /**
     * What {@code before} and {@code after}, a round later, have in common: of the {@code counters}, one that grew may grow on
     * to the next of {@code limits}, and one that shrank may shrink on.
     */
    private State widened(State before, State after, Set<String> counters, NavigableSet<Long> limits) {
        State both = join(List.of(before, after));
        both.vars().replaceAll((k, v) -> {
            Val old = before.vars().get(k);
            if (v.range() == null || old == null || old.range() == null || !counters.contains(k)) return v;
            Long from = v.range().from(), to = v.range().to();
            if (from < old.range().from()) from = limits.floor(from);
            if (to > old.range().to()) to = limits.ceiling(to);
            return v.with(new Range(from == null ? Long.MIN_VALUE : from, to == null ? Long.MAX_VALUE : to));
        });
        return both;
    }

    /**
     * Notes that what is run from {@code s} on may throw, for the {@code try} around it.
     */
    private void mayThrow(State s) {
        for (List<State> t : tries) {
            if (covered(s, t)) continue;
            t.add(s);
            if (t.size() <= maxStates) continue;
            List<State> fewer = limit(t);
            t.clear();
            t.addAll(fewer);
        }
    }

    /**
     * {@code s} after code ran that may have put something into any collection, or taken the next element of an iterator.
     */
    private static State refill(State s) {
        boolean any = false;
        for (Val v : s.vars().values()) any |= !v.traits().isEmpty() && v.traits().contains(Trait.EMPTY);
        if (!any) return s.at(0);
        Map<String, Val> vars = new HashMap<>(s.vars());
        vars.replaceAll((k, v) -> !v.traits().contains(Trait.EMPTY)
                ? v
                : v.with(v.traits().stream().filter(t -> t != Trait.EMPTY).collect(Collectors.toUnmodifiableSet())));
        return new State(vars, s.facts(), s.tainted(), s.joined(), 0);
    }

    /**
     * {@code s} after the condition {@code e} was {@code outcome}, with what that says about the object it asks, such as
     * {@code found.isPresent()} about {@code found}.
     */
    private State asked(ExpressionTree e, boolean outcome, State s) {
        ExpressionTree x = strip(e);
        if (x instanceof UnaryTree u && u.getKind() == Tree.Kind.LOGICAL_COMPLEMENT)
            return asked(u.getExpression(), !outcome, s);
        if (!(x instanceof MethodInvocationTree m)
                || !(m.getMethodSelect() instanceof MemberSelectTree on)
                || !(element(m) instanceof ExecutableElement method))
            return s;
        if (mode == Mode.CERTAIN && Library.asksWords(method)) s = read(m, method, outcome, s);
        Trait t = Trait.given(method, outcome);
        boolean none = outcome && mode == Mode.CERTAIN && Library.saysEmpty(method);
        String key = t == null && !none || !isValue(on.getExpression()) ? null : key(on.getExpression());
        Val v = key == null ? null : s.vars().get(key);
        return v == null ? s : s.replace(v, none ? v.with(NONE) : v.and(t));
    }

    /**
     * The two strings that {@code m}, a call of {@code method}, is about: its receiver and argument, or its arguments; the second is
     * null if there is none.
     */
    private static List<ExpressionTree> asked(MethodInvocationTree m, ExecutableElement method) {
        if (isStatic(method)) return new ArrayList<>(m.getArguments());
        List<ExpressionTree> out = new ArrayList<>();
        out.add(((MemberSelectTree) m.getMethodSelect()).getExpression());
        out.add(m.getArguments().isEmpty() ? null : m.getArguments().getFirst());
        return out;
    }

    /**
     * What is known in {@code s} about the string {@code e} that was read there, or null.
     */
    private Val string(ExpressionTree e, State s) {
        if (e == null) return null;
        if (Constants.of(ti, e) instanceof String t) return number(t);
        String key = isValue(e) ? key(e) : null;
        return key == null ? null : s.vars().get(key);
    }

    /**
     * What {@code m}, a call of {@code method} that asks what a string is, returns in {@code s}, or null if that is not known.
     */
    private Boolean said(MethodInvocationTree m, ExecutableElement method, State s) {
        List<ExpressionTree> both = asked(m, method);
        Val a = string(both.getFirst(), s), b = string(both.get(1), s);
        if (a == null || a.n() == Null.NULL || b != null && b.n() == Null.NULL) return null;
        Boolean out = Words.ask(method.getSimpleName().toString(), a.words(), b == null ? null : b.words());
        boolean mayBeNull = b != null && b.n() != Null.NON_NULL || isStatic(method) && a.n() != Null.NON_NULL;
        boolean bothMayBeNull = isStatic(method) && a.n() != Null.NON_NULL && (b == null || b.n() != Null.NON_NULL);
        return bothMayBeNull || Boolean.TRUE.equals(out) && mayBeNull ? null : out;
    }

    /**
     * {@code s} after {@code m}, a call of {@code method} that asks what a string is, returned {@code outcome}.
     */
    private State read(MethodInvocationTree m, ExecutableElement method, boolean outcome, State s) {
        String name = method.getSimpleName().toString();
        List<ExpressionTree> both = asked(m, method);
        State out = s;
        if (name.equals("isEmpty")) return read(both.getFirst(), "equals", "", outcome, out);
        if (name.equals("isBlank")) return read(both.getFirst(), name, "", outcome, out);
        if (Constants.of(ti, both.get(1)) instanceof String t) out = read(both.getFirst(), name, t, outcome, out);
        if (name.equals("equals") && Constants.of(ti, both.getFirst()) instanceof String t)
            out = read(both.get(1), name, t, outcome, out);
        return out;
    }

    private State read(ExpressionTree e, String name, String argument, boolean outcome, State s) {
        String key = Constants.of(ti, e) != null || !isValue(e) ? null : key(e);
        Val v = key == null || !isString(e) ? null : s.vars().get(key);
        if (v == null) return s;
        Val now = v.with(Words.where(v.words(), name, argument, outcome));
        return s.replace(v, outcome ? now.with(Null.NON_NULL) : now);
    }

    private boolean isString(ExpressionTree e) {
        return type(e) instanceof DeclaredType d && d.asElement().toString().equals("java.lang.String");
    }

    /**
     * The simple names of the variables and fields {@code t} assigns.
     */
    static Set<String> assignedIn(Tree t) {
        Set<String> out = new HashSet<>();
        new TreeScanner<Void, Void>() {
            private void add(ExpressionTree e) {
                switch (strip(e)) {
                    case IdentifierTree i -> out.add(i.getName().toString());
                    case MemberSelectTree m -> out.add(m.getIdentifier().toString());
                    default -> {
                    }
                }
            }

            @Override
            public Void visitAssignment(AssignmentTree a, Void v) {
                add(a.getVariable());
                return super.visitAssignment(a, v);
            }

            @Override
            public Void visitCompoundAssignment(CompoundAssignmentTree a, Void v) {
                add(a.getVariable());
                return super.visitCompoundAssignment(a, v);
            }

            @Override
            public Void visitUnary(UnaryTree u, Void v) {
                if (increments(u)) add(u.getExpression());
                return super.visitUnary(u, v);
            }

            @Override
            public Void visitVariable(VariableTree x, Void v) {
                out.add(x.getName().toString());
                return super.visitVariable(x, v);
            }

            @Override
            public Void visitClass(ClassTree c, Void v) {
                return null;
            }
        }.scan(t, null);
        return out;
    }

    /**
     * The constants that {@code trees} compare something with, and the numbers next to them.
     */
    private NavigableSet<Long> limitsIn(Tree... trees) {
        NavigableSet<Long> out = new TreeSet<>();
        TreeScanner<Void, Void> scanner = new TreeScanner<>() {
            private void add(ExpressionTree e) {
                if (!(Constants.of(ti, e) instanceof Long n) || n == Long.MIN_VALUE || n == Long.MAX_VALUE) return;
                out.addAll(List.of(n - 1, n, n + 1));
            }

            @Override
            public Void visitBinary(BinaryTree b, Void v) {
                switch (b.getKind()) {
                    case LESS_THAN, LESS_THAN_EQUAL, GREATER_THAN, GREATER_THAN_EQUAL, EQUAL_TO, NOT_EQUAL_TO -> {
                        add(b.getLeftOperand());
                        add(b.getRightOperand());
                    }
                    default -> {
                    }
                }
                return super.visitBinary(b, v);
            }
        };
        for (Tree t : trees) scanner.scan(t, null);
        return out;
    }

    /**
     * The names of the variables that {@code trees} change by calculating with their own value.
     */
    private static Set<String> countedIn(Tree... trees) {
        Set<String> out = new HashSet<>();
        TreeScanner<Void, Void> scanner = new TreeScanner<>() {
            @Override
            public Void visitAssignment(AssignmentTree a, Void v) {
                String name = a.getVariable().toString();
                if (mentions(a.getExpression().toString(), name)) out.add(name);
                return super.visitAssignment(a, v);
            }

            @Override
            public Void visitCompoundAssignment(CompoundAssignmentTree a, Void v) {
                out.add(a.getVariable().toString());
                return super.visitCompoundAssignment(a, v);
            }

            @Override
            public Void visitUnary(UnaryTree u, Void v) {
                if (increments(u)) out.add(u.getExpression().toString());
                return super.visitUnary(u, v);
            }
        };
        for (Tree t : trees) scanner.scan(t, null);
        return out;
    }

    /**
     * The names of the variables {@code t} declares.
     */
    private static Set<String> declaredIn(Tree t) {
        Set<String> out = new HashSet<>();
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitVariable(VariableTree x, Void v) {
                out.add(x.getName().toString());
                return super.visitVariable(x, v);
            }

            @Override
            public Void visitClass(ClassTree c, Void v) {
                return null;
            }
        }.scan(t, null);
        return out;
    }

    private static boolean increments(UnaryTree u) {
        return switch (u.getKind()) {
            case PREFIX_INCREMENT, PREFIX_DECREMENT, POSTFIX_INCREMENT, POSTFIX_DECREMENT -> true;
            default -> false;
        };
    }

    /**
     * {@code s} where {@code v} is in {@code range}, or null if it cannot be.
     */
    private static State refine(State s, Val v, Range range) {
        if (s == null || range == null) return null;
        Val now = s.now(v);
        Range r = now.range() == null ? range : now.range().and(range);
        return r == null ? null : s.replace(now, now.with(r));
    }

    private static State refine(State s, Val v, Null n) {
        Val now = s.now(v);
        return now.n() == n ? s : s.replace(now, now.with(n));
    }

    /**
     * At most {@link #maxStates} states: beyond that, those that agree on every value become one, and if that is not
     * enough, all do, knowing only what all of them know.
     */
    private List<State> limit(List<State> states) {
        if (states.size() <= maxStates) return states;
        Map<Map<String, Integer>, List<State>> groups = new LinkedHashMap<>();
        for (State s : states) groups.computeIfAbsent(signature(s), k -> new ArrayList<>()).add(s);
        List<State> out = new ArrayList<>();
        for (List<State> g : groups.values()) out.add(join(g));
        if (out.size() <= maxStates) return out;
        State all = join(out);
        return new ArrayList<>(List.of(new State(all.vars(), all.facts(), all.tainted(), true, all.time())));
    }

    /**
     * What is known about the values in {@code s} other than numbers.
     */
    private static Map<String, Integer> signature(State s) {
        Map<String, Integer> out = new HashMap<>();
        s.vars().forEach((k, v) -> {
            int bool = v.bool() == null ? 0 : v.bool() ? 1 : 2;
            if (v.n() != Null.UNKNOWN || bool != 0) out.put(k, v.n().ordinal() * 3 + bool);
        });
        return out;
    }

    private State join(List<State> states) {
        if (states.size() == 1) return states.getFirst();
        Set<String> keys = new HashSet<>();
        for (State s : states) keys.addAll(s.vars().keySet());
        Map<List<Integer>, Integer> same = new HashMap<>();
        Map<String, Val> vars = new HashMap<>();
        for (String k : keys) {
            List<Val> vs = new ArrayList<>();
            List<Integer> each = new ArrayList<>();
            for (State s : states) {
                Val v = s.vars().get(k);
                if (v == null) break;
                vs.add(v);
                each.add(v.id());
            }
            if (vs.size() < states.size()) {
                if (!local(k) || k.startsWith("#")) {
                    vars.put(k, unknown());
                }
                continue;
            }
            boolean one = mode == Mode.CERTAIN && Collections.frequency(each, each.getFirst()) == each.size();
            vars.put(k, joined(one ? each.getFirst() : same.computeIfAbsent(each, x -> ++ids), vs));
        }
        Map<String, Boolean> facts = new HashMap<>(states.getFirst().facts());
        for (State s : states) facts.entrySet().removeIf(f -> !f.getValue().equals(s.facts().get(f.getKey())));
        int time = states.getFirst().time();
        for (State s : states)
            if (s.time() != time) time = 0;
        return new State(
                vars,
                facts,
                states.stream().anyMatch(State::tainted),
                states.stream().anyMatch(State::joined),
                time
        );
    }

    /**
     * The value {@code id} of which only what all of {@code vs} have in common is known.
     */
    private static Val joined(int id, List<Val> vs) {
        Val first = vs.getFirst();
        Null n = first.n();
        Boolean bool = first.bool();
        String origin = first.origin();
        Range range = first.range();
        Set<Trait> traits = first.traits();
        Size size = first.size();
        End end = first.end();
        Words words = first.words();
        for (Val v : vs.subList(1, vs.size())) {
            if (v.n() != n) n = Null.UNKNOWN;
            if (!Objects.equals(v.bool(), bool)) bool = null;
            if (!Objects.equals(v.origin(), origin)) origin = null;
            range = range == null || v.range() == null ? null : range.or(v.range());
            if (!traits.equals(v.traits()))
                traits = traits.stream().filter(v.traits()::contains).collect(Collectors.toUnmodifiableSet());
            size = joined(size, v.size());
            end = end == null || v.end() == null || end.of() != v.end().of() || end.time() != v.end().time()
                    ? null
                    : new End(end.of(), end.how() | v.end().how(), end.time());
            words = Words.or(words, v.words());
        }
        return new Val(id, n, bool, origin, first.why(), range, traits, size, end, words);
    }

    private static Size joined(Size a, Size b) {
        if (a == null || a.equals(b)) return a;
        return b == null || a.time() != b.time()
                ? null
                : new Size(
                        a.range().or(b.range()),
                        a.as() == b.as() ? a.as() : 0,
                        Objects.equals(a.rows(), b.rows()) ? a.rows() : null,
                        a.time()
                );
    }

    private List<Out> limitOuts(List<Out> outs) {
        if (outs.size() <= maxStates) return outs;
        List<State> states = new ArrayList<>();
        for (Out o : outs) states.add(o.s().put("#value", o.v()));
        List<Out> out = new ArrayList<>();
        for (State s : limit(states)) {
            Map<String, Val> vars = new HashMap<>(s.vars());
            Val v = vars.remove("#value");
            out.add(new Out(new State(vars, s.facts(), s.tainted(), s.joined(), s.time()), v == null ? unknown() : v));
        }
        return out;
    }

    private void step() {
        if (++steps > maxSteps) throw new GiveUp();
    }

    /**
     * {@code v} in {@code s} as it is reported: that it is null on a path to here is no hint if the path may not exist.
     */
    private Val sure(State s, Val v) {
        return mode == Mode.LENIENT && s.joined() && v.n() == Null.NULL ? v.with(Null.UNKNOWN) : v;
    }

    /**
     * {@code s} where {@code operand}, with the value {@code v}, was dereferenced; null if that always throws.
     */
    private State use(Kind kind, Tree tree, ExpressionTree operand, State s, Val v) {
        Val now = s.now(v);
        event(kind, tree, operand, null, sure(s, now));
        if (now.n() == Null.NULL) thrown();
        return now.n() == Null.NULL ? null : refine(s, now, Null.NON_NULL);
    }

    private void thrown() {
        threw |= lambdas == 0;
    }

    /**
     * {@code o} where the value of {@code e} is used as a primitive.
     */
    private List<Out> unboxed(ExpressionTree e, List<Out> outs) {
        if (!isBoxed(e)) return outs;
        List<Out> out = new ArrayList<>();
        for (Out o : outs) {
            State s = use(Kind.UNBOXING, e, e, o.s(), o.v());
            if (s != null) out.add(new Out(s, s.now(o.v())));
        }
        return out;
    }

    private List<Out> evalUnboxed(ExpressionTree e, State s) {
        return unboxed(e, eval(e, s));
    }

    private List<Out> eval(ExpressionTree e, State s) {
        step();
        return limitOuts(evaluate(e, s));
    }

    private static List<Out> one(State s, Val v) {
        return List.of(new Out(s, v));
    }

    private List<Out> evaluate(ExpressionTree e, State s) {
        return switch (e) {
            case ParenthesizedTree p -> eval(p.getExpression(), s);
            case LiteralTree l -> one(
                    s,
                    l.getKind() == Tree.Kind.NULL_LITERAL
                            ? val(Null.NULL)
                            : l.getValue() instanceof Boolean b ? val(b) : number(Constants.plain(l.getValue()))
            );
            case IdentifierTree i -> {
                if (i.getName().contentEquals("this")) yield one(s, nonNull("this"));
                yield isValue(i) ? read(i, s) : one(s, val(Null.NON_NULL));
            }
            case MemberSelectTree m -> select(m, s);
            case ArrayAccessTree a -> element(a, s);
            case MethodInvocationTree m -> call(m, s);
            case NewClassTree n -> create(n, s);
            case NewArrayTree n -> {
                if (mode == Mode.CERTAIN && !n.getDimensions().isEmpty()) yield allocated(n, s);
                List<State> states = List.of(s);
                for (ExpressionTree d : n.getDimensions()) states = after(states, x -> evalUnboxed(d, x));
                if (n.getInitializers() != null)
                    for (ExpressionTree x : n.getInitializers()) states = after(states, y -> eval(x, y));
                Size size = mode == Mode.CERTAIN && n.getInitializers() != null
                        ? sized(n.getInitializers().size())
                        : null;
                yield states.stream().map(x -> new Out(x, nonNull("new").with(size))).toList();
            }
            case LambdaExpressionTree l -> {
                lambda(l, s);
                yield one(s, val(Null.NON_NULL));
            }
            case MemberReferenceTree r -> {
                List<Out> out = new ArrayList<>();
                if (!isValue(r.getQualifierExpression())) yield one(s, val(Null.NON_NULL));
                for (Out o : eval(r.getQualifierExpression(), s)) {
                    State x = use(Kind.DEREFERENCE, r, r.getQualifierExpression(), o.s(), o.v());
                    if (x != null) out.add(new Out(x, val(Null.NON_NULL)));
                }
                yield out;
            }
            case ConditionalExpressionTree c -> {
                Split split = cond(c.getCondition(), s);
                List<Out> out = new ArrayList<>();
                boolean primitive = isPrimitive(c);
                for (State x : split.yes())
                    out.addAll(primitive ? evalUnboxed(c.getTrueExpression(), x) : eval(c.getTrueExpression(), x));
                for (State x : split.no())
                    out.addAll(primitive ? evalUnboxed(c.getFalseExpression(), x) : eval(c.getFalseExpression(), x));
                yield out;
            }
            case InstanceOfTree i -> outcomes(i, s);
            case UnaryTree u -> {
                if (u.getKind() == Tree.Kind.LOGICAL_COMPLEMENT) yield outcomes(u, s);
                List<Out> out = new ArrayList<>();
                for (Out o : evalUnboxed(u.getExpression(), s)) {
                    if (!increments(u)) {
                        out.add(new Out(o.s(), number(Constants.of(ti, u))));
                        continue;
                    }
                    boolean up = u.getKind() == Tree.Kind.PREFIX_INCREMENT
                            || u.getKind() == Tree.Kind.POSTFIX_INCREMENT;
                    boolean first = u.getKind() == Tree.Kind.PREFIX_INCREMENT
                            || u.getKind() == Tree.Kind.PREFIX_DECREMENT;
                    Range is = range(u.getExpression(), o.v()), all = Range.of(type(u.getExpression()));
                    Range then = is == null ? null : is.with(up ? Tree.Kind.PLUS : Tree.Kind.MINUS, Range.of(1));
                    Val v = then == null || !then.within(all) ? val(Null.NON_NULL) : val(Null.NON_NULL).with(then);
                    State next = assign(u.getExpression(), o.s(), v);
                    next = moved(o.s(), next, u.getExpression(), is, up ? Range.of(1) : Range.of(-1));
                    out.add(new Out(next, first ? v : o.v()));
                }
                yield out;
            }
            case BinaryTree b -> binary(b, s);
            case AssignmentTree a -> {
                List<Out> out = new ArrayList<>();
                for (State x : target(a.getVariable(), s)) {
                    for (Out o : eval(a.getExpression(), x))
                        out.addAll(assigned(a, a.getExpression(), element(a.getVariable()), o));
                }
                yield out.stream()
                        .map(o -> new Out(stepped(a, o.s(), assign(a.getVariable(), o.s(), o.v())), o.v()))
                        .toList();
            }
            case CompoundAssignmentTree a -> {
                List<Out> out = new ArrayList<>();
                boolean number = isPrimitive(a) || isBoxed(a);
                for (Out o : number ? evalUnboxed(a.getVariable(), s) : eval(a.getVariable(), s)) {
                    for (Out x : number ? evalUnboxed(a.getExpression(), o.s()) : eval(a.getExpression(), o.s())) {
                        Val v = number
                                ? calculated(
                                        a.getKind(),
                                        a,
                                        a.getVariable(),
                                        x.s().now(o.v()),
                                        a.getExpression(),
                                        x.v()
                                )
                                : val(Null.NON_NULL);
                        State then = assign(a.getVariable(), x.s(), v);
                        if (number
                                && a.getKind() != Tree.Kind.PLUS_ASSIGNMENT
                                && a.getKind() != Tree.Kind.MINUS_ASSIGNMENT) {
                            out.add(new Out(then, v));
                            continue;
                        }
                        Range by = number ? range(a.getExpression(), x.v()) : null;
                        if (by != null && a.getKind() == Tree.Kind.MINUS_ASSIGNMENT)
                            by = Range.of(0).with(Tree.Kind.MINUS, by);
                        Range is = by == null ? null : range(a.getVariable(), x.s().now(o.v()));
                        out.add(new Out(moved(x.s(), then, a.getVariable(), is, by), v));
                    }
                }
                yield out;
            }
            case TypeCastTree c -> isPrimitive(c)
                    ? evalUnboxed(c.getExpression(), s).stream().map(o -> cast(c, o)).toList()
                    : eval(c.getExpression(), s);
            case SwitchExpressionTree w -> {
                Frame f = new Frame(w);
                frames.push(f);
                cases(w.getExpression(), w.getCases(), true, f, List.of(s));
                frames.pop();
                yield f.yields();
            }
            default -> one(s, unknown());
        };
    }

    /**
     * {@code o} after the cast {@code c} to a primitive type: another value if it may change the number.
     */
    private Out cast(TypeCastTree c, Out o) {
        if (type(c).getKind() == TypeKind.BOOLEAN) return o;
        Range to = Range.of(type(c)), from = range(c.getExpression(), o.v());
        return to != null && from != null && from.within(to) ? o : new Out(o.s(), val(Null.NON_NULL));
    }

    private interface Step {
        List<Out> from(State s);
    }

    private List<State> after(List<State> states, Step step) {
        List<State> out = new ArrayList<>();
        for (State s : states)
            for (Out o : step.from(s)) out.add(o.s());
        return limit(out);
    }

    /**
     * Evaluates what the assignment target {@code t} is part of, not its value.
     */
    private List<State> target(ExpressionTree t, State s) {
        return switch (strip(t)) {
            case MemberSelectTree m when isValue(m.getExpression()) && !isStatic(element(m)) -> {
                List<State> out = new ArrayList<>();
                for (Out o : eval(m.getExpression(), s)) {
                    State x = use(Kind.DEREFERENCE, m, m.getExpression(), o.s(), o.v());
                    if (x != null) out.add(x);
                }
                yield out;
            }
            case ArrayAccessTree a -> arrays(a, s).stream().map(Out::s).toList();
            default -> List.of(s);
        };
    }

    /**
     * The states in which the element {@code a} is there, each with the array.
     */
    private List<Out> arrays(ArrayAccessTree a, State s) {
        List<Out> out = new ArrayList<>();
        for (Out o : eval(a.getExpression(), s)) {
            for (Out i : evalUnboxed(a.getIndex(), o.s())) {
                State x = use(Kind.DEREFERENCE, a, a.getExpression(), i.s(), o.v());
                if (x == null) continue;
                Val array = x.now(o.v());
                if (mode == Mode.CERTAIN) {
                    String why = outside(x, x.now(i.v()), array, a.getExpression(), "length", false);
                    event(Kind.INDEX, a, a.getIndex(), null, why == null ? INSIDE : failure(why));
                    if (why != null) {
                        failing(a, a.getIndex(), null, why);
                        continue;
                    }
                }
                out.add(new Out(x, array));
            }
        }
        return out;
    }

    /**
     * Why {@code index} is certainly none of {@code of}, which {@code tree} is and which has a {@code length} or {@code size}; null
     * if it may be one. If {@code mayBeEnd}, it may also be the length itself.
     */
    private static String outside(State s, Val index, Val of, ExpressionTree tree, String what, boolean mayBeEnd) {
        Range at = index.range();
        if (at != null && at.to() < 0) return at.isOne() ? "the index is " + at.to() : "the index is less than 0";
        Size size = s.size(of);
        if (size != null && at != null && (mayBeEnd ? at.from() > size.range().to() : at.from() >= size.range().to())) {
            return "the index is " + (at.isOne() ? "" : "at least ") + at.from() + ", and the " + what
                    + (size.range().isOne() ? " is " : " is at most ") + size.range().to();
        }
        End end = s.end(index);
        boolean known = end != null && end.of() == of.id();
        if (known && end.how() == GREATER) return "the index is greater than the " + what + " of '" + tree + "'";
        if (mayBeEnd) return null;
        if (size != null && size.as() == index.id() || known && end.how() == EQUAL)
            return "the index is the " + what + " of '" + tree + "'";
        return known ? "the index is not less than the " + what + " of '" + tree + "'" : null;
    }

    private Val failure(String why) {
        return new Val(++ids, Null.NON_NULL, true, null, why);
    }

    /**
     * Notes that {@code tree} fails in the round of a loop that is tried.
     */
    private void failing(Tree tree, ExpressionTree index, Element target, String why) {
        if (failing != null && lambdas == failingLambdas)
            failing.add(new Event(Kind.LAST_ROUND, tree, index, target, List.of(failure(why))));
    }

    /**
     * The arrays that {@code n}, which has dimensions, makes, with their lengths.
     */
    private List<Out> allocated(NewArrayTree n, State s) {
        List<Out> out = new ArrayList<>();
        ExpressionTree first = n.getDimensions().getFirst();
        for (Out o : evalUnboxed(first, s)) {
            List<Out> rows = n.getDimensions().size() == 1 ? List.of(o) : evalUnboxed(n.getDimensions().get(1), o.s());
            for (Out r : rows) {
                List<State> states = List.of(r.s());
                for (int k = 2; k < n.getDimensions().size(); k++) {
                    ExpressionTree more = n.getDimensions().get(k);
                    states = after(states, x -> evalUnboxed(more, x));
                }
                for (State x : states) {
                    boolean forGood = r == o || keepsRows(n);
                    State in = forGood ? x : timed(x);
                    Size inner = r == o ? null : new Size(length(r.v()), 0, null, forGood ? 0 : in.time());
                    out.add(new Out(in, nonNull("new").with(new Size(length(o.v()), o.v().id(), inner, 0))));
                }
            }
        }
        return limitOuts(out);
    }

    /**
     * True if the arrays in {@code n} are never replaced: it is the value of a local variable that is only used to get to them.
     */
    private boolean keepsRows(NewArrayTree n) {
        if (keeping == null) {
            keeping = Collections.newSetFromMap(new IdentityHashMap<>());
            Map<Element, Tree> made = new HashMap<>();
            Set<Element> replaced = new HashSet<>();
            new TreePathScanner<Void, Void>() {
                @Override
                public Void visitVariable(VariableTree x, Void v) {
                    if (x.getInitializer() instanceof NewArrayTree a
                            && ti.trees().getElement(getCurrentPath()) instanceof Element e
                            && e.getKind() == ElementKind.LOCAL_VARIABLE)
                        made.put(e, a);
                    return super.visitVariable(x, v);
                }

                @Override
                public Void visitIdentifier(IdentifierTree i, Void v) {
                    Element e = ti.trees().getElement(getCurrentPath());
                    TreePath use = getCurrentPath().getParentPath();
                    boolean reads = switch (use.getLeaf()) {
                        case ArrayAccessTree a -> a.getExpression() == i
                                && !(use.getParentPath().getLeaf() instanceof AssignmentTree t && t.getVariable() == a)
                                && !(use.getParentPath().getLeaf() instanceof ParenthesizedTree);
                        case MemberSelectTree m -> m.getIdentifier().contentEquals("length");
                        case EnhancedForLoopTree l -> l.getExpression() == i;
                        default -> false;
                    };
                    if (e != null && !reads) replaced.add(e);
                    return super.visitIdentifier(i, v);
                }
            }.scan(path, null);
            made.forEach((e, a) -> {
                if (!replaced.contains(e)) keeping.add(a);
            });
        }
        return keeping.contains(n);
    }

    private static Range length(Val v) {
        Range r = v.range() == null ? null : v.range().and(Library.LENGTH);
        return r == null ? Library.LENGTH : r;
    }

    private State timed(State s) {
        return s.time() != 0 ? s : s.at(++ids);
    }

    private static boolean isStatic(Element e) {
        return e != null && e.getModifiers().contains(Modifier.STATIC);
    }

    /**
     * {@code s} after {@code target} got the value {@code v}.
     */
    private State assign(ExpressionTree target, State s, Val v) {
        ExpressionTree t = strip(target);
        String key = key(t);
        State out = switch (t) {
            case IdentifierTree i -> forget(s, List.of(i.getName().toString()));
            case MemberSelectTree m -> forget(s, List.of(m.getIdentifier().toString()));
            case ArrayAccessTree a -> {
                State x = s;
                for (String k : s.vars().keySet())
                    if (k.indexOf('[') >= 0) x = x.put(k, unknown());
                yield x.time() != 0 && type(a) instanceof ArrayType ? x.at(0) : x;
            }
            default -> s;
        };
        State after = key == null || key.equals("this") ? out : out.put(key, v);
        if (key != null && local(key)) mayThrow(after);
        return after;
    }

    /**
     * {@code after}, which is {@code before} after {@code a}, with what is known about the variable if {@code a} adds a constant to
     * it: {@code i = i + 1}.
     */
    private State stepped(AssignmentTree a, State before, State after) {
        if (!(strip(a.getExpression()) instanceof BinaryTree b)
                || b.getKind() != Tree.Kind.PLUS && b.getKind() != Tree.Kind.MINUS
                || !(strip(a.getVariable()) instanceof IdentifierTree i)
                || !strip(b.getLeftOperand()).toString().equals(i.getName().toString())
                || !(Constants.of(ti, b.getRightOperand()) instanceof Long n)
                || !(before.vars().get(i.getName().toString()) instanceof Val v))
            return after;
        return moved(before, after, i, range(i, v), Range.of(0).with(b.getKind(), Range.of(n)));
    }

    /**
     * {@code after}, which is {@code before} once a number in {@code by} was added to {@code target}, which was in {@code is}: what
     * was known about how it compares with other numbers says something about how it does now, unless it may have overflowed.
     */
    private State moved(State before, State after, ExpressionTree target, Range is, Range by) {
        if (is == null || by == null || !(strip(target) instanceof IdentifierTree i)) return after;
        String name = i.getName().toString();
        Range now = is.with(Tree.Kind.PLUS, by), all = Range.of(type(i));
        if (all == null || now == null || !now.within(all) || !name.equals(key(i))) return after;
        Set<String> about = new HashSet<>();
        for (Map.Entry<String, Boolean> f : before.facts().entrySet())
            if (!f.getValue() && COMPARED.matcher(f.getKey()).matches()) about.add(f.getKey().substring(2));
        State out = after;
        for (String pair : about) {
            int at = pair.indexOf(" ? ");
            String x = pair.substring(0, at), y = pair.substring(at + 3);
            boolean left = x.equals(name);
            if (y.contains(" ? ") || left == y.equals(name) || mentions(left ? y : x, name)) continue;
            Range d = left ? by : Range.of(0).with(Tree.Kind.MINUS, by);
            if (d == null) continue;
            int possible = 0;
            for (int k : List.of(LESS, EQUAL, GREATER)) {
                if (before.facts().containsKey(k + " " + pair)) continue;
                long least = k == LESS ? Long.MIN_VALUE : k == EQUAL ? d.from() : 1 + Math.min(d.from(), 0);
                long most = k == GREATER ? Long.MAX_VALUE : k == EQUAL ? d.to() : Math.max(d.to(), 0) - 1;
                if (least < 0) possible |= LESS;
                if (least <= 0 && most >= 0) possible |= EQUAL;
                if (most > 0) possible |= GREATER;
            }
            out = known(out, pair, possible);
        }
        return out;
    }

    /**
     * Notes that {@code o}'s value goes to the variable {@code target}, and gives the value it has from then on.
     */
    private List<Out> assigned(Tree at, ExpressionTree value, Element target, Out o) {
        if (target == null || !target.getKind().isVariable()) return List.of(o);
        if (target.asType().getKind().isPrimitive()) {
            List<Out> out = unboxed(value, List.of(o));
            for (Out x : out) number(value, target, x.s().now(x.v()));
            return out;
        }
        number(value, target, o.s().now(o.v()));
        Val now = o.s().now(o.v());
        event(Kind.ASSIGNMENT, at, value, target, sure(o.s(), now));
        return List.of(taken(NullAnnotations.of(target), new Out(o.s(), now)));
    }

    /**
     * Notes that the number {@code v} goes to {@code target}, if that has a limit.
     */
    private void number(ExpressionTree value, Element target, Val v) {
        if (silent > 0 || mode != Mode.CERTAIN || Limit.of(target) == null) return;
        event(Kind.NUMBER, value, value, target, v.with(range(value, v)));
    }

    /**
     * {@code o} after its value went where {@code to} does not allow null, so that a mistake is reported once.
     */
    private Out taken(Declared to, Out o) {
        if (mode != Mode.LENIENT || to.value() != Null.NON_NULL || o.v().n() == Null.NON_NULL) return o;
        return new Out(refine(o.s(), o.v(), Null.NON_NULL), o.v().with(Null.NON_NULL));
    }

    private List<Out> read(ExpressionTree e, State s) {
        String key = key(e);
        Element x = element(e);
        Val v = key == null ? null : s.vars().get(key);
        if (v != null) return one(s, v);
        v = x == null || !x.getKind().isField() ? unknown() : declared(x);
        if (x != null && x.asType().getKind().isPrimitive()) {
            v = number(x instanceof VariableElement c ? Constants.plain(c.getConstantValue()) : null);
            if (x.getSimpleName().contentEquals("length")
                    && strip(e) instanceof MemberSelectTree m
                    && type(m.getExpression()) instanceof ArrayType)
                v = v.with(Library.LENGTH);
        } else if (mode == Mode.CERTAIN
                && x instanceof VariableElement c
                && Constants.plain(c.getConstantValue()) instanceof String t) {
            v = v.with(sized(t.length())).with(Words.of(t));
        }
        return one(key == null ? s : s.put(key, v), v);
    }

    /**
     * The value a field, or a method's result, has by its annotations.
     */
    private Val declared(Element e) {
        if (mode == Mode.CERTAIN) return unknown();
        if (e.getKind() == ElementKind.ENUM_CONSTANT) return val(Null.NON_NULL);
        Declared d = NullAnnotations.of(e);
        if (d.value() == Null.UNKNOWN && !d.explicit() && contracts.isNeverNull(e)) return val(Null.NON_NULL);
        return val(e, d);
    }

    private List<Out> select(MemberSelectTree m, State s) {
        Element x = element(m);
        if (m.getIdentifier().contentEquals("this")) return one(s, val(Null.NON_NULL));
        if (m.getIdentifier().contentEquals("class") || !isValue(m)) return one(s, val(Null.NON_NULL));
        if (isStatic(x) || !isValue(m.getExpression())) return read(m, s);
        List<Out> out = new ArrayList<>();
        for (Out o : eval(m.getExpression(), s)) {
            State after = use(Kind.DEREFERENCE, m, m.getExpression(), o.s(), o.v());
            if (after == null) continue;
            boolean isLength = mode == Mode.CERTAIN
                    && m.getIdentifier().contentEquals("length")
                    && type(m.getExpression()) instanceof ArrayType;
            for (Out length : read(m, after)) out.add(isLength ? lengthOf(o.v(), length) : length);
        }
        return out;
    }

    /**
     * {@code o} where its value is known to be the length of {@code array}.
     */
    private static Out lengthOf(Val array, Out o) {
        End end = new End(array.id(), EQUAL, 0);
        if (end.equals(o.v().end())) return o;
        Val v = o.v().with(end);
        return new Out(o.s().replace(o.v(), v), v);
    }

    private List<Out> element(ArrayAccessTree a, State s) {
        List<Out> out = new ArrayList<>();
        String key = key(a);
        Element array = element(strip(a.getExpression()));
        for (Out o : arrays(a, s)) {
            State x = o.s();
            Val v = key == null ? null : x.vars().get(key);
            if (v == null) {
                v = isPrimitive(a)
                        ? val(Null.NON_NULL)
                        : array == null || mode == Mode.CERTAIN ? unknown() : elementOf(array);
                if (key != null) x = x.put(key, v);
            }
            Size size = o.v().size() == null ? null : o.v().size().rows();
            out.add(new Out(x, size == null ? v : v.with(size)));
        }
        return out;
    }

    private Val elementOf(Element array) {
        Declared d = NullAnnotations.ofElements(array);
        return new Val(
                ++ids,
                d.value(),
                null,
                null,
                d.value() == Null.MAYBE ? "the elements of '" + array.getSimpleName() + "' are " + d.why() : null
        );
    }

    private List<Out> outcomes(ExpressionTree e, State s) {
        Split split = cond(e, s);
        List<Out> out = new ArrayList<>();
        for (State x : split.yes()) out.add(new Out(x, val(true)));
        for (State x : split.no()) out.add(new Out(x, val(false)));
        return out;
    }

    private List<Out> binary(BinaryTree b, State s) {
        switch (b.getKind()) {
            case CONDITIONAL_AND, CONDITIONAL_OR -> {
                return outcomes(b, s);
            }
            case EQUAL_TO, NOT_EQUAL_TO -> {
                if (isNull(b.getLeftOperand()) || isNull(b.getRightOperand())) return outcomes(b, s);
            }
            default -> {
            }
        }
        switch (b.getKind()) {
            case LESS_THAN, LESS_THAN_EQUAL, GREATER_THAN, GREATER_THAN_EQUAL, EQUAL_TO, NOT_EQUAL_TO -> {
                if (mode != Mode.INFER
                        && (isPrimitive(b.getLeftOperand()) || isPrimitive(b.getRightOperand()))
                        && Range.of(type(b.getLeftOperand())) != null
                        && Range.of(type(b.getRightOperand())) != null)
                    return outcomes(b, s);
            }
            default -> {
            }
        }
        boolean number = Range.of(type(b)) != null && isPrimitive(b);
        Object constant = number ? Constants.of(ti, b) : null;
        return operands(b, s, number && constant == null ? b : null)
                .stream()
                .map(o -> constant == null ? o : new Out(o.s(), number(constant)))
                .toList();
    }

    /**
     * {@code l op r} for the integers {@code l} and {@code r}, which are {@code left} and {@code right}, in the type of
     * {@code result}: any of it if it may overflow.
     */
    private Val calculated(Tree.Kind op, Tree result, ExpressionTree left, Val l, ExpressionTree right, Val r) {
        Range x = range(left, l), y = range(right, r), all = Range.of(type(result));
        Range out = x == null || y == null || all == null ? null : x.with(op, y);
        Val v = val(Null.NON_NULL);
        if (l.end() != null || r.end() != null) {
            boolean adds = op == Tree.Kind.PLUS && type(result).getKind() == TypeKind.INT;
            End end = !adds
                    ? null
                    : l.end() != null && l.end().how() == EQUAL && y != null && y.from() >= 0
                            ? l.end()
                            : r.end() != null && r.end().how() == EQUAL && x != null && x.from() >= 0 ? r.end() : null;
            if (end != null) v = v.with(new End(end.of(), PAST, end.time()));
        }
        return out == null || !out.within(all) || out.equals(all) ? v : v.with(out);
    }

    /**
     * The states after both sides of {@code b} were evaluated, unboxed where the operator does that, and the value if
     * {@code result} is not null.
     */
    private List<Out> operands(BinaryTree b, State s, Tree result) {
        boolean equality = b.getKind() == Tree.Kind.EQUAL_TO || b.getKind() == Tree.Kind.NOT_EQUAL_TO;
        boolean unbox = equality
                ? isPrimitive(b.getLeftOperand()) || isPrimitive(b.getRightOperand())
                : !isReference(b);
        List<Out> out = new ArrayList<>();
        for (Out l : unbox ? evalUnboxed(b.getLeftOperand(), s) : eval(b.getLeftOperand(), s)) {
            for (Out r : unbox ? evalUnboxed(b.getRightOperand(), l.s()) : eval(b.getRightOperand(), l.s())) {
                out.add(new Out(
                        r.s(),
                        result == null
                                ? val(Null.NON_NULL)
                                : calculated(
                                        b.getKind(),
                                        result,
                                        b.getLeftOperand(),
                                        r.s().now(l.v()),
                                        b.getRightOperand(),
                                        r.v()
                                )
                ));
            }
        }
        return limitOuts(out);
    }

    private Split cond(ExpressionTree e, List<State> states) {
        List<State> yes = new ArrayList<>(), no = new ArrayList<>();
        for (State s : states) {
            Split x = cond(e, s);
            yes.addAll(x.yes());
            no.addAll(x.no());
        }
        return new Split(limit(yes), limit(no));
    }

    private Split cond(ExpressionTree expression, State s) {
        step();
        ExpressionTree e = strip(expression);
        List<State> yes = new ArrayList<>(), no = new ArrayList<>();
        switch (e) {
            case UnaryTree u when u.getKind() == Tree.Kind.LOGICAL_COMPLEMENT -> {
                return cond(u.getExpression(), s).swap();
            }
            case BinaryTree b when b.getKind() == Tree.Kind.CONDITIONAL_AND -> {
                Split l = cond(b.getLeftOperand(), s), r = cond(b.getRightOperand(), l.yes());
                no.addAll(l.no());
                no.addAll(r.no());
                return new Split(r.yes(), limit(no));
            }
            case BinaryTree b when b.getKind() == Tree.Kind.CONDITIONAL_OR -> {
                Split l = cond(b.getLeftOperand(), s), r = cond(b.getRightOperand(), l.no());
                yes.addAll(l.yes());
                yes.addAll(r.yes());
                return new Split(limit(yes), r.no());
            }
            case BinaryTree b
                    when (b.getKind() == Tree.Kind.EQUAL_TO || b.getKind() == Tree.Kind.NOT_EQUAL_TO)
                            && (isNull(b.getLeftOperand()) || isNull(b.getRightOperand())) -> {
                ExpressionTree x = isNull(b.getRightOperand()) ? b.getLeftOperand() : b.getRightOperand();
                boolean eq = b.getKind() == Tree.Kind.EQUAL_TO;
                for (Out o : eval(x, s)) {
                    Val v = o.s().now(o.v());
                    event(
                            Kind.TEST,
                            b,
                            x,
                            null,
                            new Val(
                                    0,
                                    Null.NON_NULL,
                                    v.n() == Null.NULL
                                            ? Boolean.valueOf(eq)
                                            : v.n() == Null.NON_NULL ? Boolean.valueOf(!eq) : null,
                                    null,
                                    null
                            )
                    );
                    if (v.n() != Null.NON_NULL) yes.add(refine(o.s(), v, Null.NULL));
                    if (v.n() != Null.NULL) no.add(refine(o.s(), v, Null.NON_NULL));
                }
                return eq ? new Split(yes, no) : new Split(no, yes);
            }
            case BinaryTree b when b.getKind() == Tree.Kind.EQUAL_TO || b.getKind() == Tree.Kind.NOT_EQUAL_TO -> {
                boolean unbox = isPrimitive(b.getLeftOperand()) || isPrimitive(b.getRightOperand());
                List<State> same = new ArrayList<>(), different = new ArrayList<>();
                for (Out l : unbox ? evalUnboxed(b.getLeftOperand(), s) : eval(b.getLeftOperand(), s)) {
                    for (Out r : unbox ? evalUnboxed(b.getRightOperand(), l.s()) : eval(b.getRightOperand(), l.s())) {
                        if (unbox) compare(b, r.s(), r.s().now(l.v()), r.s().now(r.v()), yes, no);
                        else identical(b, r.s(), r.s().now(l.v()), r.s().now(r.v()), same, different);
                    }
                }
                boolean eq = b.getKind() == Tree.Kind.EQUAL_TO;
                yes.addAll(eq ? same : different);
                no.addAll(eq ? different : same);
            }
            case BinaryTree b
                    when Range.of(type(b.getLeftOperand())) != null && Range.of(type(b.getRightOperand())) != null -> {
                for (Out l : evalUnboxed(b.getLeftOperand(), s))
                    for (Out r : evalUnboxed(b.getRightOperand(), l.s()))
                        compare(b, r.s(), r.s().now(l.v()), r.s().now(r.v()), yes, no);
            }
            case BinaryTree b -> {
                for (Out x : operands(b, s, null)) opaque(b, x.s(), yes, no);
            }
            case InstanceOfTree i -> {
                for (Out o : eval(i.getExpression(), s)) {
                    Val v = o.s().now(o.v());
                    if (v.n() == Null.NULL) {
                        no.add(o.s());
                        continue;
                    }
                    List<State> is = new ArrayList<>();
                    opaque(i, o.s(), is, no);
                    for (State x : is)
                        yes.add(bind(i.getPattern(), refine(x, v, Null.NON_NULL), v.with(Null.NON_NULL)));
                }
            }
            case ConditionalExpressionTree c -> {
                Split q = cond(c.getCondition(), s),
                        a = cond(c.getTrueExpression(), q.yes()),
                        b = cond(c.getFalseExpression(), q.no());
                yes.addAll(a.yes());
                yes.addAll(b.yes());
                no.addAll(a.no());
                no.addAll(b.no());
            }
            default -> {
                for (Out o : evalUnboxed(e, s)) {
                    Val v = o.s().now(o.v());
                    if (e instanceof IdentifierTree i
                            && element(i) instanceof VariableElement x
                            && local(x.getSimpleName().toString())
                            && !x.getKind().isField()
                            && x.getConstantValue() == null) {
                        event(Kind.TEST, e, null, null, new Val(0, Null.NON_NULL, v.bool(), null, null));
                    }
                    if (mode == Mode.CERTAIN
                            && e instanceof MethodInvocationTree m
                            && element(m) instanceof ExecutableElement asks
                            && Library.asksWords(asks)
                            && (isStatic(asks) || m.getMethodSelect() instanceof MemberSelectTree)) {
                        Boolean said = v.bool() != null ? v.bool() : said(m, asks, o.s());
                        boolean constant = asked(m, asks).stream().allMatch(
                                x -> x == null || Constants.of(ti, x) != null
                        );
                        if (!constant) event(Kind.TEST, e, null, null, new Val(0, Null.NON_NULL, said, null, null));
                        if (said != null) {
                            (said ? yes : no).add(asked(e, said, o.s()));
                            continue;
                        }
                    }
                    if (v.bool() != null) {
                        (v.bool() ? yes : no).add(o.s());
                        continue;
                    }
                    List<State> t = new ArrayList<>(), f = new ArrayList<>();
                    opaque(e, o.s(), t, f);
                    for (State x : t)
                        yes.add(
                                asked(e, true, x.replace(v, new Val(v.id(), Null.NON_NULL, true, v.origin(), v.why())))
                        );
                    for (State x : f)
                        no.add(asked(
                                e,
                                false,
                                x.replace(v, new Val(v.id(), Null.NON_NULL, false, v.origin(), v.why()))
                        ));
                }
            }
        }
        return new Split(limit(yes), limit(no));
    }

    /**
     * Splits {@code s} by a condition that says nothing about null: the same condition later has the same outcome.
     */
    private void opaque(ExpressionTree e, State s, List<State> yes, List<State> no) {
        if (mode != Mode.LENIENT && !localsOnly(e)) {
            yes.add(s);
            no.add(s);
            return;
        }
        String text = e.toString();
        Boolean known = s.facts().get(text);
        if (known == null || known) yes.add(s.fact(text, true));
        if (known == null || !known) no.add(s.fact(text, false));
    }

    /**
     * Splits {@code s} by the comparison {@code b} of two primitives, {@code l} and {@code r}: if they are integers, what
     * they may be decides whether it can be true and false, and is limited by the outcome.
     */
    private void compare(BinaryTree b, State s, Val l, Val r, List<State> yes, List<State> no) {
        Range x = range(b.getLeftOperand(), l), y = range(b.getRightOperand(), r);
        if (x == null || y == null) {
            opaque(b, s, yes, no);
            return;
        }
        List<State> is = new ArrayList<>(), not = new ArrayList<>();
        ordered(b, s, l, r, is, not);
        for (State i : is)
            if (limited(b.getKind(), i, l, x, r, y) instanceof State k) yes.add(measured(b.getKind(), k, l, r));
        Tree.Kind opposite = switch (b.getKind()) {
            case LESS_THAN -> Tree.Kind.GREATER_THAN_EQUAL;
            case LESS_THAN_EQUAL -> Tree.Kind.GREATER_THAN;
            case GREATER_THAN -> Tree.Kind.LESS_THAN_EQUAL;
            case GREATER_THAN_EQUAL -> Tree.Kind.LESS_THAN;
            case EQUAL_TO -> Tree.Kind.NOT_EQUAL_TO;
            case NOT_EQUAL_TO -> Tree.Kind.EQUAL_TO;
            default -> b.getKind();
        };
        for (State n : not)
            if (limited(opposite, n, l, x, r, y) instanceof State k) no.add(measured(opposite, k, l, r));
        if (Constants.of(ti, b.getLeftOperand()) != null && Constants.of(ti, b.getRightOperand()) != null) return;
        boolean can = !is.isEmpty() && limited(b.getKind(), s, l, x, r, y) != null;
        boolean cannot = !not.isEmpty() && limited(opposite, s, l, x, r, y) != null;
        if (!can && !cannot) return;
        event(
                Kind.TEST,
                b,
                null,
                null,
                new Val(0, Null.NON_NULL, can && cannot ? null : Boolean.valueOf(can), null, null)
        );
    }

    /**
     * {@code s}, where {@code l op r} holds, with what that says about the length that one of them is. A path that a length rules
     * out is followed all the same, knowing nothing about it, so that conditions are no more constant than without lengths.
     */
    private static State measured(Tree.Kind op, State s, Val l, Val r) {
        if (l.end() == null && r.end() == null) return s;
        State out = s;
        End end = s.end(r);
        if (end != null && end.how() == EQUAL) out = measured(op, out, out.now(l), end);
        end = s.end(l);
        if (end == null || end.how() != EQUAL) return out;
        Tree.Kind turned = switch (op) {
            case LESS_THAN -> Tree.Kind.GREATER_THAN;
            case LESS_THAN_EQUAL -> Tree.Kind.GREATER_THAN_EQUAL;
            case GREATER_THAN -> Tree.Kind.LESS_THAN;
            case GREATER_THAN_EQUAL -> Tree.Kind.LESS_THAN_EQUAL;
            default -> op;
        };
        return measured(turned, out, out.now(r), end);
    }

    /**
     * {@code s}, where {@code n op length} holds for the length that {@code end} is about.
     */
    private static State measured(Tree.Kind op, State s, Val n, End end) {
        int holds = switch (op) {
            case LESS_THAN -> LESS;
            case LESS_THAN_EQUAL -> LESS | EQUAL;
            case GREATER_THAN -> GREATER;
            case GREATER_THAN_EQUAL -> GREATER | EQUAL;
            case EQUAL_TO -> EQUAL;
            default -> LESS | GREATER;
        };
        End own = s.end(n);
        State out = s;
        if (own == null || own.of() == end.of() && (own.how() & PAST) == 0) {
            int how = holds & (own == null ? LESS | EQUAL | GREATER : own.how());
            End now = how == 0 || (how & LESS) != 0 ? null : new End(end.of(), how, end.time());
            if (!Objects.equals(now, own)) out = out.replace(n, n.with(now));
        }
        Val object = null;
        for (Val v : out.vars().values())
            if (v.id() == end.of()) object = v;
        Range by = n.range();
        if (object == null || by == null) return out;
        Size size = out.size(object);
        Range is = size == null ? Library.LENGTH : size.range();
        Range left = switch (op) {
            case LESS_THAN -> is.above(by);
            case LESS_THAN_EQUAL -> is.and(new Range(by.from(), Long.MAX_VALUE));
            case GREATER_THAN -> is.below(by);
            case GREATER_THAN_EQUAL -> is.and(new Range(Long.MIN_VALUE, by.to()));
            case EQUAL_TO -> is.and(by);
            default -> by.isOne() ? is.without(by) : is;
        };
        if (left == null) return out.replace(object, object.with((Size) null));
        if (left.to() >= is.to()) return out;
        return out.replace(
                object,
                object.with(
                        size == null
                                ? new Size(left, 0, null, end.time())
                                : new Size(left, size.as(), size.rows(), size.time())
                )
        );
    }

    /**
     * Splits {@code s} by the comparison {@code b} of two integers as {@link #opaque} does, but by which of them is greater, so
     * that {@code a < b} also says something about {@code b >= a} and {@code a == b}.
     */
    private void ordered(BinaryTree b, State s, Val l, Val r, List<State> yes, List<State> no) {
        String x = strip(b.getLeftOperand()).toString(), y = strip(b.getRightOperand()).toString();
        boolean swap = x.compareTo(y) > 0;
        int holds = switch (b.getKind()) {
            case LESS_THAN -> swap ? GREATER : LESS;
            case LESS_THAN_EQUAL -> EQUAL | (swap ? GREATER : LESS);
            case GREATER_THAN -> swap ? LESS : GREATER;
            case GREATER_THAN_EQUAL -> EQUAL | (swap ? LESS : GREATER);
            case EQUAL_TO -> EQUAL;
            default -> LESS | GREATER;
        };
        boolean lasts = mode == Mode.LENIENT || localsOnly(b);
        String about = swap ? y + " ? " + x : x + " ? " + y;
        int possible = l.id() == r.id() ? EQUAL : LESS | EQUAL | GREATER;
        if (lasts)
            for (int k : List.of(LESS, EQUAL, GREATER))
                if (s.facts().containsKey(k + " " + about)) possible &= ~k;
        if ((possible & holds) != 0) yes.add(lasts ? known(s, about, possible & holds) : s);
        if ((possible & ~holds) != 0) no.add(lasts ? known(s, about, possible & ~holds) : s);
    }

    /**
     * {@code s} where only {@code possible} of {@link #LESS}, {@link #EQUAL} and {@link #GREATER} are left for the two numbers
     * {@code about} names.
     */
    private static State known(State s, String about, int possible) {
        State out = s;
        for (int k : List.of(LESS, EQUAL, GREATER))
            if ((possible & k) == 0) out = out.fact(k + " " + about, false);
        return out;
    }

    /**
     * {@code s} where {@code l op r} holds for {@code l} in {@code x} and {@code r} in {@code y}, or null if it cannot.
     */
    private static State limited(Tree.Kind op, State s, Val l, Range x, Val r, Range y) {
        return switch (op) {
            case GREATER_THAN -> limited(Tree.Kind.LESS_THAN, s, r, y, l, x);
            case GREATER_THAN_EQUAL -> limited(Tree.Kind.LESS_THAN_EQUAL, s, r, y, l, x);
            case LESS_THAN -> refine(refine(s, l, x.below(y)), r, y.above(x));
            case LESS_THAN_EQUAL -> refine(
                    refine(s, l, x.and(new Range(Long.MIN_VALUE, y.to()))),
                    r,
                    y.and(new Range(x.from(), Long.MAX_VALUE))
            );
            case EQUAL_TO -> refine(refine(s, l, x.and(y)), r, x.and(y));
            case NOT_EQUAL_TO -> refine(refine(s, l, y.isOne() ? x.without(y) : x), r, x.isOne() ? y.without(x) : y);
            default -> s;
        };
    }

    /**
     * Splits {@code s} by whether two references are the same: if one is {@code null} or not, the other is then too. If
     * {@link Mode#LENIENT}, comparing with a variable that is null on some path is no hint that the other may be null.
     */
    private void identical(BinaryTree b, State s, Val l, Val r, List<State> same, List<State> different) {
        boolean leftNull = l.n() == Null.NULL, rightNull = r.n() == Null.NULL;
        if (leftNull && rightNull || l.id() == r.id()) {
            same.add(s);
            return;
        }
        if (leftNull && r.n() == Null.NON_NULL || rightNull && l.n() == Null.NON_NULL) {
            different.add(s);
            return;
        }
        List<State> yes = new ArrayList<>(), no = new ArrayList<>();
        opaque(b, s, yes, no);
        boolean eq = b.getKind() == Tree.Kind.EQUAL_TO;
        for (State x : eq ? yes : no) {
            boolean known = l.n() == Null.NULL || l.n() == Null.NON_NULL;
            boolean other = r.n() == Null.NULL || r.n() == Null.NON_NULL;
            boolean guess = mode == Mode.LENIENT
                    && (leftNull && r.n() == Null.UNKNOWN || rightNull && l.n() == Null.UNKNOWN);
            same.add(guess ? x : known ? refine(x, r, l.n()) : other ? refine(x, l, r.n()) : x);
        }
        for (State x : eq ? no : yes) {
            different.add(leftNull ? refine(x, r, Null.NON_NULL) : rightNull ? refine(x, l, Null.NON_NULL) : x);
        }
    }

    private boolean localsOnly(ExpressionTree e) {
        boolean[] ok = {true};
        new TreeScanner<Void, Void>() {
            @Override
            public Void scan(Tree t, Void v) {
                if (t == null || !ok[0]) return null;
                switch (t) {
                    case IdentifierTree i -> {
                        String k = key(i);
                        ok[0] = k != null && local(k);
                    }
                    case LiteralTree l -> {
                    }
                    case ParenthesizedTree p -> super.scan(p, v);
                    case BinaryTree b -> super.scan(b, v);
                    default -> ok[0] = false;
                }
                return null;
            }
        }.scan(e, null);
        return ok[0];
    }

    /**
     * {@code s} with the variables of {@code pattern}; {@code v} is what it matched, or null for a part of it.
     */
    private State bind(PatternTree pattern, State s, Val v) {
        return switch (pattern) {
            case BindingPatternTree b -> {
                String name = b.getVariable().getName().toString();
                yield forget(s, List.of(name)).put(name, v == null ? unknown() : v);
            }
            case DeconstructionPatternTree d -> {
                State out = s;
                for (PatternTree n : d.getNestedPatterns()) out = bind(n, out, null);
                yield out;
            }
            case null, default -> s;
        };
    }

    private void lambda(LambdaExpressionTree l, State s) {
        Deque<Frame> outerFrames = frames;
        Deque<Set<String>> outerFinallys = finallys;
        Deque<List<State>> outerTries = tries;
        frames = new ArrayDeque<>();
        finallys = new ArrayDeque<>();
        tries = new ArrayDeque<>();
        lambdas++;
        Set<String> names = new HashSet<>();
        for (VariableTree p : l.getParameters()) names.add(p.getName().toString());
        State in = havoc(forget(s, names));
        for (VariableTree p : l.getParameters()) {
            Element e = element(p);
            in = in.put(
                    p.getName().toString(),
                    e == null || mode == Mode.CERTAIN ? unknown() : val(e, NullAnnotations.of(e))
            );
        }
        if (l.getBody() instanceof ExpressionTree e) eval(e, in);
        else exec((StatementTree) l.getBody(), List.of(in));
        lambdas--;
        frames = outerFrames;
        finallys = outerFinallys;
        tries = outerTries;
    }

    private static String name(MethodInvocationTree m) {
        return switch (m.getMethodSelect()) {
            case MemberSelectTree s -> s.getIdentifier().toString();
            case IdentifierTree i -> i.getName().toString();
            default -> "";
        };
    }

    private List<Out> call(MethodInvocationTree m, State s) {
        ExecutableElement e = element(m) instanceof ExecutableElement x ? x : null;
        ExpressionTree receiver = m.getMethodSelect() instanceof MemberSelectTree select
                && isValue(select.getExpression())
                ? select.getExpression()
                : null;
        List<Out> out = new ArrayList<>();
        for (Out r : receiver == null ? one(s, nonNull("this")) : eval(receiver, s)) {
            for (Args a : arguments(e, m.getArguments(), r.s())) {
                State x = a.s();
                if (receiver != null && !isStatic(e))
                    x = use(Kind.DEREFERENCE, m.getMethodSelect(), receiver, x, r.v());
                if (x != null) out.addAll(invoke(m, m.getArguments(), e, x, x.now(r.v()), a.values(), receiver));
            }
        }
        return out;
    }

    private List<Out> create(NewClassTree n, State s) {
        ExecutableElement e = element(n) instanceof ExecutableElement x ? x : null;
        List<Out> out = new ArrayList<>();
        for (Out r : n.getEnclosingExpression() == null ? one(s, unknown()) : eval(n.getEnclosingExpression(), s)) {
            for (Args a : arguments(n.getClassBody() == null ? e : null, n.getArguments(), r.s())) {
                for (Out o : invoke(
                        n,
                        n.getArguments(),
                        n.getClassBody() == null ? e : null,
                        a.s(),
                        unknown(),
                        a.values(),
                        null
                )) {
                    Val made = nonNull("new");
                    out.add(
                            new Out(o.s(), e == null || n.getClassBody() != null ? made : made.with(Trait.ofResult(e)))
                    );
                }
            }
        }
        return out;
    }

    /**
     * The values of {@code args}, and the states in which they are passed to {@code e}, which may be null.
     */
    private List<Args> arguments(ExecutableElement e, List<? extends ExpressionTree> args, State s) {
        List<Args> all = List.of(new Args(s, List.of()));
        for (int k = 0; k < args.size(); k++) {
            ExpressionTree arg = args.get(k);
            VariableElement p = e == null
                    || k >= e.getParameters().size()
                    || e.isVarArgs() && k == e.getParameters().size() - 1
                    ? null
                    : e.getParameters().get(k);
            boolean primitive = p != null && p.asType().getKind().isPrimitive();
            List<Args> next = new ArrayList<>();
            for (Args a : all) {
                for (Out o : primitive ? evalUnboxed(arg, a.s()) : eval(arg, a.s())) {
                    List<Val> values = new ArrayList<>(a.values());
                    values.add(o.v());
                    next.add(new Args(o.s(), values));
                }
            }
            all = next.size() <= maxStates ? next : merged(next);
        }
        List<Args> out = new ArrayList<>();
        for (Args a : all) {
            State x = a.s();
            List<Val> values = new ArrayList<>();
            for (int k = 0; k < a.values().size(); k++) {
                Val v = x.now(a.values().get(k));
                if (e != null && e.isVarArgs() && k >= e.getParameters().size() - 1) {
                    if (Library.refusesNull(e)) {
                        VariableElement p = e.getParameters().getLast();
                        event(Kind.ARGUMENT, args.get(k), args.get(k), p, sure(x, v));
                        Out t = taken(NullAnnotations.of(p), new Out(x, v));
                        x = t.s();
                        v = t.v();
                    }
                } else if (e != null && k < e.getParameters().size()) {
                    VariableElement p = e.getParameters().get(k);
                    if (!p.asType().getKind().isPrimitive()) {
                        event(Kind.ARGUMENT, args.get(k), args.get(k), p, sure(x, v));
                        Out t = taken(NullAnnotations.of(p), new Out(x, v));
                        x = t.s();
                        v = t.v();
                    }
                    number(args.get(k), p, v);
                }
                values.add(v);
            }
            out.add(new Args(x, values));
        }
        return out;
    }

    private List<Args> merged(List<Args> all) {
        List<State> states = new ArrayList<>();
        for (Args a : all) {
            State s = a.s();
            for (int k = 0; k < a.values().size(); k++) s = s.put("#arg" + k, a.values().get(k));
            states.add(s);
        }
        int n = all.getFirst().values().size();
        List<Args> out = new ArrayList<>();
        for (State s : limit(states)) {
            Map<String, Val> vars = new HashMap<>(s.vars());
            List<Val> values = new ArrayList<>();
            for (int k = 0; k < n; k++) {
                Val v = vars.remove("#arg" + k);
                values.add(v == null ? unknown() : v);
            }
            out.add(new Args(new State(vars, s.facts(), s.tainted(), s.joined(), s.time()), values));
        }
        return out;
    }

    /**
     * What a call does after its arguments were evaluated: it fails, or returns what its contract or annotations say.
     */
    private List<Out> invoke(
            ExpressionTree call,
            List<? extends ExpressionTree> argTrees,
            ExecutableElement e,
            State s,
            Val receiver,
            List<Val> args,
            ExpressionTree receiverTree
    ) {
        Contracts.Known known = e == null ? Contracts.Known.NOTHING : contracts.of(e);
        String key = call instanceof MethodInvocationTree ? key(call) : null;
        Val before = key == null ? null : s.vars().get(key);
        boolean checked = !constrained.isEmpty() && argTrees.stream().anyMatch(this::mayBeChecked);
        if (!known.pure() && (checked || mustFail && !contracts.neverThrows(e))) s = s.taint();
        if (mode == Mode.LENIENT && e != null && known.clauses().isEmpty()) {
            s = asserted(e, s, args, argTrees, receiverTree);
            if (s == null) return List.of();
        }
        Val on = receiverTree == null || isStatic(e) ? null : s.now(receiver);
        if (mode == Mode.LENIENT && on != null && e != null && Trait.gets(e) && !isLambdaParameter(receiverTree)) {
            event(Kind.OPTIONAL, call, receiverTree, e, isChecked(receiverTree, on, s) ? unknown() : val(true));
            s = s.replace(on, on.and(Trait.PRESENT));
        }
        List<Out> out = new ArrayList<>();
        boolean[] fails = {false};
        Val failure = null;
        for (Contracts.Failure f : known.failures()) {
            Val v = s.now(args.get(f.param()));
            Range is = range(argTrees.get(f.param()), v);
            if (is == null) continue;
            if (is.within(f.when())) {
                failure = new Val(++ids, Null.NON_NULL, true, null, f.why(e, is));
                break;
            }
            s = refine(s, v, is.without(f.when()));
        }
        if (failure == null && e != null) {
            String why = on == null ? null : Trait.failure(e, on.traits());
            if (why == null) why = contracts.together(e, ranges(e, argTrees, args, s));
            if (why == null && mode == Mode.CERTAIN && known.lengths() != null) {
                why = outside(known.lengths(), s, on, args, argTrees, receiverTree);
                if (why != null) failing(call, null, e, why);
            }
            if (why != null) failure = failure(why);
        }
        boolean spread = e != null
                && e.isVarArgs()
                && args.size() == e.getParameters().size()
                && isArrayOrNull(argTrees.getLast());
        if (failure == null) contract(known.clauses(), e, s, receiver, args, out, receiverTree, fails, spread);
        if (out.isEmpty() && !known.ends()) thrown();
        if (e != null
                && (known.fails()
                        || on != null && Trait.matters(e)
                        || contracts.isTogether(e)
                        || mode == Mode.CERTAIN && known.lengths() != null && !known.lengths().indexes().isEmpty())) {
            event(Kind.CALL, call, null, e, failure != null ? failure : fails[0] ? val(true) : unknown());
        }
        List<Out> after = new ArrayList<>();
        for (Out o : out) {
            State x = known.pure() ? o.s() : refill(forgetFields(o.s(), e == null ? null : contracts.writes(e)));
            Val v = o.v();
            if (e != null) {
                Set<Trait> traits = Trait.ofResult(e);
                if (!traits.isEmpty()) v = v.with(Null.NON_NULL).with(traits);
                if (mode == Mode.CERTAIN && known.lengths() != null) {
                    if (known.lengths().returned() == Library.Returned.LENGTH && on != null) {
                        if (!known.lengths().lasts()) x = timed(x);
                        v = v.with(new End(on.id(), EQUAL, known.lengths().lasts() ? 0 : x.time()));
                    }
                    if (known.lengths().returned() == Library.Returned.LIST_OF_ARGUMENTS && !spread)
                        v = v.with(sized(args.size()));
                    if (known.lengths().returned() == Library.Returned.LIST_OF_FIRST)
                        v = v.with(new Size(length(args.getFirst()), args.getFirst().id(), null, 0));
                }
                if (before == null && v.n() == Null.UNKNOWN) v = fromLibrary(e, v, argTrees, x, receiverTree);
                if (on != null
                        && e.getSimpleName().contentEquals("close")
                        && args.isEmpty()
                        && Trait.closable(type(receiverTree)))
                    x = x.replace(on, x.now(on).and(Trait.CLOSED));
            }
            if (key != null) {
                if (before != null && v.n() != Null.NON_NULL && v.bool() == null) v = before;
                x = x.put(key, v);
            }
            after.add(new Out(x, v));
        }
        return after;
    }

    /**
     * Why a call with the indexes {@code lengths} names is certain to fail because of one of them, or null.
     */
    private static String outside(
            Library.Lengths lengths,
            State s,
            Val on,
            List<Val> args,
            List<? extends ExpressionTree> argTrees,
            ExpressionTree receiver
    ) {
        for (Library.Index i : lengths.indexes()) {
            Val of = lengths.array() < 0 ? on : s.now(args.get(lengths.array()));
            if (of == null) return null;
            ExpressionTree tree = lengths.array() < 0 ? receiver : argTrees.get(lengths.array());
            String why = outside(s, s.now(args.get(i.param())), of, tree, lengths.name(), i.mayBeLength());
            if (why != null) return why;
        }
        return null;
    }

    /**
     * {@code v}, what the JDK's method {@code e} returned, or one that may be null if {@code e} may return that and no
     * condition on the way here rules it out.
     */
    private Val fromLibrary(
            ExecutableElement e,
            Val v,
            List<? extends ExpressionTree> args,
            State s,
            ExpressionTree receiver
    ) {
        if (mode != Mode.LENIENT) return v;
        boolean lookup = Library.looksUp(e);
        boolean end = Library.returnsNullIfEmpty(e);
        if (!lookup && !end && !Library.mayReturnNull(e)) return v;
        if (lookup && Boolean.TRUE.equals(s.facts().get(receiver + ".containsKey(" + args.getFirst() + ")"))) return v;
        if (end && Boolean.FALSE.equals(s.facts().get(receiver + ".isEmpty()"))) return v;
        if (e.getSimpleName().contentEquals("getProperty")
                && Constants.of(ti, args.getFirst()) instanceof String name
                && Library.ALWAYS_SET.matcher(name).matches())
            return v;
        return new Val(
                v.id(),
                Null.MAYBE,
                null,
                null,
                lookup ? MISSING_KEY : end ? NO_ELEMENT : "'" + e.getSimpleName() + "' may return null"
        );
    }

    private boolean isArrayOrNull(ExpressionTree e) {
        TypeMirror t = type(e);
        return isNull(e) || t != null && t.getKind() == TypeKind.ARRAY;
    }

    private boolean isLambdaParameter(ExpressionTree e) {
        return strip(e) instanceof IdentifierTree i
                && element(i) instanceof VariableElement x
                && x.getKind() == ElementKind.PARAMETER
                && (method == null || !method.getParameters().contains(x));
    }

    /**
     * True if something on the way here checked that the {@code Optional} {@code e} has a value.
     */
    private boolean isChecked(ExpressionTree e, Val v, State s) {
        return v.traits().contains(Trait.PRESENT)
                || v.traits().contains(Trait.ABSENT)
                || Boolean.TRUE.equals(s.facts().get(e + ".isPresent()"))
                || Boolean.FALSE.equals(s.facts().get(e + ".isEmpty()"));
    }

    /**
     * The numbers {@code args} are, with null for those that are not known or no integers.
     */
    private List<Range> ranges(ExecutableElement e, List<? extends ExpressionTree> argTrees, List<Val> args, State s) {
        List<Range> out = new ArrayList<>();
        if (args.size() != e.getParameters().size()) return out;
        for (int k = 0; k < args.size(); k++) {
            boolean number = e.getParameters().get(k).asType().getKind().isPrimitive();
            out.add(number ? range(argTrees.get(k), s.now(args.get(k))) : null);
        }
        return out;
    }

    /**
     * True if a method that gets {@code arg} may throw because of a parameter that the contract being checked is about.
     */
    private boolean mayBeChecked(ExpressionTree arg) {
        boolean[] found = {false};
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitIdentifier(IdentifierTree i, Void v) {
                Element x = element(i);
                if (x == null) return null;
                found[0] |= constrained.contains(i.getName().toString())
                        || x.getKind() == ElementKind.LOCAL_VARIABLE
                        || x.getKind() == ElementKind.BINDING_VARIABLE;
                return null;
            }
        }.scan(arg, null);
        return found[0];
    }

    /**
     * Adds what a call does by {@code clauses} to {@code out}, one path for each clause that may apply. If
     * {@link Mode#LENIENT}, an argument of which nothing is known is no reason to take a result for nullable.
     * {@code fails} is set if the call fails by a clause and no clause before it may have applied and returned.
     */
    private void contract(
            List<Clause> clauses,
            ExecutableElement e,
            State s,
            Val receiver,
            List<Val> args,
            List<Out> out,
            ExpressionTree receiverTree,
            boolean[] fails,
            boolean spread
    ) {
        State x = s;
        List<Val> known = new ArrayList<>(args);
        boolean guessed = false;
        for (Clause c : clauses) {
            if (c.args().size() != args.size() || e.isVarArgs() && !spread && c.args().getLast() != Clause.Arg.ANY)
                continue;
            List<Integer> open = new ArrayList<>();
            boolean no = false;
            for (int i = 0; i < args.size() && !no; i++) {
                Boolean match = matches(c.args().get(i), x.now(known.get(i)));
                if (match == null) open.add(i);
                else no = !match;
            }
            if (no) continue;
            if (open.isEmpty()) {
                if (c.effect() == Clause.Effect.FAIL) {
                    fails[0] |= !c.unconditional() && out.isEmpty();
                    return;
                }
                out.add(new Out(x, result(c, e, x, receiver, known, receiverTree, null)));
                return;
            }
            Val undecided = x.now(known.get(open.getFirst()));
            if (c.effect() != Clause.Effect.FAIL) {
                State in = x;
                List<Val> then = known;
                if (open.size() == 1 && c.args().get(open.getFirst()) != Clause.Arg.NULL) {
                    in = given(x, undecided, c.args().get(open.getFirst()));
                    then = new ArrayList<>(known);
                    then.set(open.getFirst(), given(undecided, c.args().get(open.getFirst())));
                }
                out.add(new Out(in, result(c, e, in, receiver, then, receiverTree, undecided)));
            }
            boolean unsure = mode == Mode.LENIENT && undecided.n() == Null.UNKNOWN;
            guessed |= unsure && c.effect() != Clause.Effect.FAIL;
            Clause.Arg otherwise = c.args().get(open.getFirst()).opposite();
            if (open.size() == 1 && !(unsure && otherwise == Clause.Arg.NULL)) {
                x = given(x, undecided, otherwise);
                known.set(open.getFirst(), given(undecided, otherwise));
            }
        }
        Val v = returned(e, receiverTree);
        out.add(new Out(x, guessed && v.n() == Null.MAYBE ? unknown() : v));
    }

    private static State given(State s, Val v, Clause.Arg a) {
        Val now = s.now(v);
        return s.replace(now, given(now, a));
    }

    /**
     * {@code v} if it is what {@code a} says. A state only knows the values that something in it has, so a call's result that
     * is passed on at once has to be narrowed itself.
     */
    private static Val given(Val v, Clause.Arg a) {
        return switch (a) {
            case ANY -> v;
            case NULL -> v.n() == Null.NULL ? v : v.with(Null.NULL);
            case NOT_NULL -> v.n() == Null.NON_NULL ? v : v.with(Null.NON_NULL);
            case TRUE, FALSE -> new Val(v.id(), v.n(), a == Clause.Arg.TRUE, v.origin(), v.why());
        };
    }

    /**
     * Whether an argument is what a clause says, or null if that is not known.
     */
    public static Boolean matches(Clause.Arg a, Val v) {
        return switch (a) {
            case ANY -> true;
            case NULL -> v.n() == Null.NULL ? Boolean.TRUE : v.n() == Null.NON_NULL ? Boolean.FALSE : null;
            case NOT_NULL -> v.n() == Null.NON_NULL ? Boolean.TRUE : v.n() == Null.NULL ? Boolean.FALSE : null;
            case TRUE -> v.bool();
            case FALSE -> v.bool() == null ? null : Boolean.valueOf(!v.bool());
        };
    }

    /**
     * What {@code c} says a call returns. {@code undecided} is the argument that is not known to be what the clause is about,
     * or null: a result that is null only if the argument is may be null only if the argument may.
     */
    private Val result(
            Clause c,
            ExecutableElement e,
            State s,
            Val receiver,
            List<Val> args,
            ExpressionTree receiverTree,
            Val undecided
    ) {
        return switch (c.effect()) {
            case NULL -> undecided == null
                    ? val(Null.NULL)
                    : new Val(
                            ++ids,
                            undecided.n() == Null.MAYBE ? Null.MAYBE : Null.UNKNOWN,
                            null,
                            null,
                            undecided.why()
                    );
            case NOT_NULL -> val(Null.NON_NULL);
            case NEW -> nonNull("new");
            case TRUE -> val(true);
            case FALSE -> val(false);
            case THIS -> receiver;
            case PARAM -> s.now(args.get(c.param()));
            case ANY, FAIL -> returned(e, receiverTree);
        };
    }

    /**
     * What a call of {@code e} returns by its annotations, those on the type arguments of its receiver included.
     */
    private Val returned(ExecutableElement e, ExpressionTree receiver) {
        if (e == null || e.getReturnType() == null) return unknown();
        if (e.getReturnType().getKind().isPrimitive()) return val(Null.NON_NULL).with(Library.result(e));
        if (mode == Mode.CERTAIN) return unknown();
        Declared d = NullAnnotations.of(e);
        if (d.value() == Null.MAYBE
                && receiver != null
                && type(receiver) instanceof DeclaredType on
                && contracts.neverNullElsewhere(on, e))
            return unknown();
        if (d.value() == Null.UNKNOWN
                && !d.explicit()
                && e.getReturnType().getKind() == TypeKind.TYPEVAR
                && receiver != null) {
            Declared arg = NullAnnotations.ofType(Written.result(ti, receiver, e));
            if (arg.value() == Null.MAYBE) {
                return new Val(
                        ++ids,
                        Null.MAYBE,
                        null,
                        null,
                        "the type argument of '" + receiver + "' is " + arg.why()
                );
            }
        }
        return val(e, d);
    }

    /**
     * {@code s} after an assertion of a test or validation library, known by its name: what it asserts holds. Null if it is one that always fails.
     */
    private State asserted(
            ExecutableElement e,
            State s,
            List<Val> args,
            List<? extends ExpressionTree> argTrees,
            ExpressionTree receiver
    ) {
        String name = e.getSimpleName().toString();
        if (isStatic(e)) {
            if (name.equals("fail")
                    && e.getEnclosingElement().toString().matches(".*(junit|testng|assertj|truth|kotlin).*"))
                return null;
            State out = s;
            for (int k = 0; k < args.size(); k++) {
                Val v = out.now(args.get(k));
                if (ASSERTS_NON_NULL.matcher(name).matches()) {
                    if (v.n() == Null.NULL && !(args.size() > 1)) return null;
                    if (v.n() != Null.NULL) out = refine(out, v, Null.NON_NULL);
                } else if (ASSERTS_NULL.matcher(name).matches()) {
                    if (v.n() == Null.NON_NULL && args.size() == 1) return null;
                } else if (e.getParameters().size() > k
                        && e.getParameters().get(k).asType().getKind() == TypeKind.BOOLEAN) {
                    boolean yes = ASSERTS_TRUE.matcher(name).matches(), no = ASSERTS_FALSE.matcher(name).matches();
                    if (yes || no) {
                        if (v.bool() != null && v.bool() != yes) return null;
                        out = asked(argTrees.get(k), yes, given(out, v, yes ? Clause.Arg.TRUE : Clause.Arg.FALSE));
                        out = out.fact(strip(argTrees.get(k)).toString(), yes);
                    }
                }
            }
            return out;
        }
        if (!Set.of("isNotNull", "isNotEmpty", "isInstanceOf", "isPresent").contains(name)) return s;
        ExpressionTree r = receiver;
        while (r instanceof MethodInvocationTree m) {
            if (name(m).equals("assertThat") && m.getArguments().size() == 1) {
                String key = key(m.getArguments().getFirst());
                Val v = key == null ? null : s.vars().get(key);
                if (v == null || v.n() == Null.NULL) return v == null ? s : null;
                State out = refine(s, v, Null.NON_NULL);
                return name.equals("isNotNull") || name.equals("isInstanceOf")
                        ? out
                        : out.replace(v, out.now(v).and(Trait.PRESENT));
            }
            r = m.getMethodSelect() instanceof MemberSelectTree x ? x.getExpression() : null;
        }
        return s;
    }

    private void leave(ReturnTree tree, Out o) {
        List<Val> args = new ArrayList<>();
        for (int k = 0; o.s().vars().get("#" + k) instanceof Val v; k++) args.add(v);
        returns.add(new Return(tree, o.s().now(o.v()), args, !o.s().tainted()));
    }

    private List<State> exec(List<? extends StatementTree> statements, List<State> states) {
        for (StatementTree t : statements) states = exec(t, states);
        return states;
    }

    private State jump(State s) {
        for (Set<String> names : finallys) s = forgetFields(forget(s, names));
        return s;
    }

    /**
     * The states after {@code t} if it completes normally from {@code states}.
     */
    private List<State> exec(StatementTree t, List<State> states) {
        if (t == null || states.isEmpty()) return states;
        step();
        return limit(run(t, limit(states)));
    }

    private List<State> run(StatementTree t, List<State> states) {
        switch (t) {
            case BlockTree b -> {
                return exec(b.getStatements(), states);
            }
            case ExpressionStatementTree e -> {
                return after(states, s -> eval(e.getExpression(), s));
            }
            case VariableTree v -> {
                return declare(v, states);
            }
            case IfTree i -> {
                Split split = cond(i.getCondition(), states);
                List<State> out = new ArrayList<>(exec(i.getThenStatement(), split.yes()));
                out.addAll(exec(i.getElseStatement(), split.no()));
                return out;
            }
            case ReturnTree r -> {
                for (State s : states) {
                    if (r.getExpression() == null) {
                        if (lambdas == 0) leave(r, new Out(s, unknown()));
                        continue;
                    }
                    boolean primitive = lambdas == 0
                            && method != null
                            && method.getReturnType().getKind().isPrimitive();
                    for (Out o : primitive ? evalUnboxed(r.getExpression(), s) : eval(r.getExpression(), s)) {
                        if (lambdas > 0) continue;
                        if (!primitive && method != null)
                            event(Kind.RETURN, r, r.getExpression(), method, sure(o.s(), o.s().now(o.v())));
                        if (method != null) number(r.getExpression(), method, o.s().now(o.v()));
                        leave(r, o);
                    }
                }
                return List.of();
            }
            case ThrowTree x -> {
                for (State s : states)
                    for (Out o : eval(x.getExpression(), s)) {
                        use(Kind.DEREFERENCE, x, x.getExpression(), o.s(), o.v());
                        thrown();
                    }
                return List.of();
            }
            case AssertTree a -> {
                List<State> out = new ArrayList<>();
                silent++;
                for (State s : states) {
                    List<State> holds = cond(a.getCondition(), s).yes();
                    if (mode == Mode.LENIENT) out.addAll(holds);
                    else out.add(s);
                }
                silent--;
                return out;
            }
            case LabeledStatementTree l -> {
                labels.put(l.getStatement(), l.getLabel().toString());
                if (isLoop(l.getStatement()) || l.getStatement() instanceof SwitchTree)
                    return exec(l.getStatement(), states);
                Frame f = new Frame(l.getStatement());
                frames.push(f);
                List<State> out = new ArrayList<>(exec(l.getStatement(), states));
                frames.pop();
                out.addAll(f.breaks());
                return out;
            }
            case BreakTree b -> {
                Frame f = frame(b.getLabel() == null ? null : b.getLabel().toString(), true);
                for (State s : states) f.breaks().add(jump(s));
                return List.of();
            }
            case ContinueTree c -> {
                Frame f = frame(c.getLabel() == null ? null : c.getLabel().toString(), false);
                for (State s : states) f.continues().add(jump(s));
                return List.of();
            }
            case YieldTree y -> {
                Frame f = frames.stream()
                        .filter(x -> x.tree() instanceof SwitchExpressionTree)
                        .findFirst()
                        .orElseThrow(GiveUp::new);
                for (State s : states)
                    for (Out o : eval(y.getValue(), s)) f.yields().add(new Out(jump(o.s()), o.v()));
                return List.of();
            }
            case WhileLoopTree w -> {
                Frame f = new Frame(w);
                frames.push(f);
                List<State> out = new ArrayList<>();
                if (mode == Mode.CERTAIN) lastRound(w, w.getStatement(), states, w.getCondition(), w.getStatement());
                loop(states, in -> {
                    Split split = cond(w.getCondition(), in);
                    out.addAll(split.no());
                    return again(f, exec(w.getStatement(), split.yes()));
                }, out, w.getCondition(), w.getStatement());
                frames.pop();
                out.addAll(f.breaks());
                return out;
            }
            case DoWhileLoopTree d -> {
                Frame f = new Frame(d);
                frames.push(f);
                List<State> out = new ArrayList<>();
                if (mode == Mode.CERTAIN) lastRound(d, d.getStatement(), states, d.getCondition(), d.getStatement());
                loop(states, in -> {
                    Split split = cond(d.getCondition(), limit(again(f, exec(d.getStatement(), in))));
                    out.addAll(split.no());
                    return split.yes();
                }, out, d.getCondition(), d.getStatement());
                frames.pop();
                out.addAll(f.breaks());
                return out;
            }
            case ForLoopTree l -> {
                List<Tree> parts = new ArrayList<>(l.getUpdate());
                parts.add(l.getStatement());
                if (l.getCondition() != null) parts.add(l.getCondition());
                Frame f = new Frame(l);
                frames.push(f);
                List<State> out = new ArrayList<>();
                List<State> first = exec(l.getInitializer(), states);
                Tree[] all = parts.toArray(Tree[]::new);
                if (mode == Mode.CERTAIN) lastRound(l, l.getStatement(), first, all);
                loop(first, in -> {
                    Split split = l.getCondition() == null ? new Split(in, List.of()) : cond(l.getCondition(), in);
                    out.addAll(split.no());
                    return exec(l.getUpdate(), limit(again(f, exec(l.getStatement(), split.yes()))));
                }, out, all);
                frames.pop();
                out.addAll(f.breaks());
                return out;
            }
            case EnhancedForLoopTree l -> {
                return forEach(l, states);
            }
            case SwitchTree w -> {
                Frame f = new Frame(w);
                frames.push(f);
                List<State> out = new ArrayList<>(cases(w.getExpression(), w.getCases(), false, f, states));
                frames.pop();
                out.addAll(f.breaks());
                return out;
            }
            case SynchronizedTree y -> {
                List<State> in = new ArrayList<>();
                for (State s : states) {
                    for (Out o : eval(y.getExpression(), s)) {
                        State x = use(Kind.DEREFERENCE, y, y.getExpression(), o.s(), o.v());
                        if (x != null) in.add(havoc(x));
                    }
                }
                return exec(y.getBlock(), in);
            }
            case TryTree y -> {
                return attempt(y, states);
            }
            default -> {
                return states;
            }
        }
    }

    /**
     * Tries the last round of {@code l}, a loop that counts up to a number without a way out before: it starts with the greatest
     * number that the condition allows. If no path leads through the round because of indexes, these are out of bounds
     * whenever the loop gets that far.
     */
    private void lastRound(StatementTree l, StatementTree body, List<State> first, Tree... parts) {
        if (silent > 0 || first.isEmpty() || lastRounds.get(l) instanceof List<Event> found && found.isEmpty()) return;
        Bounds.Count count = bounds.count(l);
        if (count == null) return;
        Deque<Frame> outerFrames = frames;
        Deque<List<State>> outerTries = tries;
        Deque<Set<String>> outerFinallys = finallys;
        finallys = new ArrayDeque<>(finallys);
        int before = steps, depth = lambdas;
        List<Event> all = new ArrayList<>();
        tries = new ArrayDeque<>();
        silent++;
        try {
            boolean runs = false, ends = true;
            for (State s : first) {
                List<State> in = lastStarts(count, s, parts);
                if (in != null && in.isEmpty()) continue;
                runs = true;
                List<Event> here = new ArrayList<>();
                ends = ends && in != null && fails(l, body, in, here);
                all.addAll(here);
            }
            if (!runs) return;
            if (!ends) all.clear();
        } catch (GiveUp e) {
            all.clear();
        } finally {
            silent--;
            failing = null;
            frames = outerFrames;
            tries = outerTries;
            finallys = outerFinallys;
            steps = before;
            lambdas = depth;
        }
        List<Event> old = lastRounds.get(l);
        if (old != null) all.removeIf(e -> old.stream().noneMatch(o -> o.tree() == e.tree()));
        lastRounds.put(l, all);
    }

    /**
     * The states in which the last round of a loop starts if the loop does from {@code start}: none if it has no round, null if
     * its number is not known or may change.
     */
    private List<State> lastStarts(Bounds.Count count, State start, Tree... parts) {
        for (String other : count.others()) {
            Val v = start.vars().get(other);
            if (v == null || !"new".equals(v.origin())) return null;
        }
        Val from = start.vars().get(count.name());
        if (from == null) return null;
        List<State> in = new ArrayList<>();
        for (Out o : eval(count.to(), havoc(start, parts))) {
            Range to = o.v().range();
            boolean one = to != null && to.isOne();
            if (!one && !count.included()) return null;
            Val last = count.included() ? o.v() : number(to.from() - 1);
            if (one && from.range() != null && from.range().from() > last.range().from()) continue;
            in.add(o.s().put(count.name(), last));
        }
        return in;
    }

    /**
     * True if no path leads from {@code in} through {@code body}, that of the loop {@code l}; adds the indexes it ends at to {@code found}.
     */
    private boolean fails(StatementTree l, StatementTree body, List<State> in, List<Event> found) {
        Frame f = new Frame(l);
        frames = new ArrayDeque<>(List.of(f));
        tries = new ArrayDeque<>();
        failing = found;
        failingLambdas = lambdas;
        List<State> end = again(f, exec(body, in));
        return end.isEmpty() && f.breaks().isEmpty() && !found.isEmpty();
    }

    /**
     * The states after the body of the loop {@code f}: {@code end}, and those of each {@code continue}.
     */
    private static List<State> again(Frame f, List<State> end) {
        List<State> out = new ArrayList<>(end);
        out.addAll(f.continues());
        f.continues().clear();
        return out;
    }

    private static boolean isLoop(Tree t) {
        return t instanceof WhileLoopTree
                || t instanceof DoWhileLoopTree
                || t instanceof ForLoopTree
                || t instanceof EnhancedForLoopTree;
    }

    private Frame frame(String label, boolean isBreak) {
        for (Frame f : frames) {
            if (label != null
                    ? label.equals(labels.get(f.tree()))
                    : isLoop(f.tree()) || isBreak && f.tree() instanceof SwitchTree)
                return f;
        }
        throw new GiveUp();
    }

    private List<State> declare(VariableTree v, List<State> states) {
        String name = v.getName().toString();
        Element e = element(v);
        List<State> out = new ArrayList<>();
        for (State s : states) {
            if (v.getInitializer() == null) {
                out.add(forget(s, List.of(name)).put(name, unknown()));
                continue;
            }
            for (Out o : eval(v.getInitializer(), s)) {
                for (Out x : assigned(v, v.getInitializer(), e, o)) {
                    Val value = x.v();
                    Declared d = e == null ? null : NullAnnotations.of(e);
                    if (mode == Mode.LENIENT
                            && d != null
                            && d.value() == Null.MAYBE
                            && x.s().now(value).n() == Null.UNKNOWN)
                        value = val(e, d);
                    out.add(forget(x.s(), List.of(name)).put(name, value));
                }
            }
        }
        return out;
    }

    private List<State> forEach(EnhancedForLoopTree l, List<State> states) {
        List<State> in = new ArrayList<>();
        for (State s : states) {
            for (Out o : eval(l.getExpression(), s)) {
                State x = use(Kind.DEREFERENCE, l.getExpression(), l.getExpression(), o.s(), o.v());
                if (x != null) in.add(x);
            }
        }
        String name = l.getVariable().getName().toString();
        Frame f = new Frame(l);
        frames.push(f);
        List<State> out = new ArrayList<>();
        loop(limit(in), start -> {
            out.addAll(start);
            return again(f, exec(l.getStatement(), start.stream().map(s -> s.put(name, iterated(l))).toList()));
        }, out, l.getVariable(), l.getStatement());
        frames.pop();
        out.addAll(f.breaks());
        return out;
    }

    /**
     * The value a for-each loop gives its variable.
     */
    private Val iterated(EnhancedForLoopTree l) {
        Element variable = element(l.getVariable());
        if (variable == null || mode == Mode.CERTAIN) return unknown();
        if (variable.asType().getKind().isPrimitive()) return val(Null.NON_NULL);
        Declared own = NullAnnotations.of(variable);
        if (own.explicit()) return val(variable, own);
        ExpressionTree from = strip(l.getExpression());
        if ((from instanceof IdentifierTree || from instanceof MemberSelectTree)
                && type(from) != null
                && type(from).getKind() == TypeKind.ARRAY) {
            return elementOf(element(from));
        }
        TypeElement iterable = ti.elements().getTypeElement("java.lang.Iterable");
        TypeMirror type = Written.of(ti, from);
        if (iterable == null || type == null || type.getKind() != TypeKind.DECLARED) return unknown();
        for (ExecutableElement e : ElementFilter.methodsIn(iterable.getEnclosedElements())) {
            if (!e.getSimpleName().contentEquals("iterator")) continue;
            if (Written.result(ti, from, e) instanceof DeclaredType d && !d.getTypeArguments().isEmpty()) {
                Declared arg = NullAnnotations.ofType(d.getTypeArguments().getFirst());
                if (arg.value() == Null.MAYBE)
                    return new Val(
                            ++ids,
                            Null.MAYBE,
                            null,
                            null,
                            "the type argument of '" + from + "' is " + arg.why()
                    );
            }
        }
        return unknown();
    }

    private List<State> cases(
            ExpressionTree selector,
            List<? extends CaseTree> cases,
            boolean expression,
            Frame f,
            List<State> states
    ) {
        boolean takesNull = false, complete = expression, isDefault = false;
        for (CaseTree c : cases) {
            for (CaseLabelTree l : c.getLabels()) {
                takesNull |= l instanceof ConstantCaseLabelTree k && isNull(k.getConstantExpression());
                isDefault |= l instanceof DefaultCaseLabelTree;
                complete |= l instanceof PatternCaseLabelTree || l instanceof DefaultCaseLabelTree;
            }
        }
        List<Out> in = new ArrayList<>();
        for (State s : states) {
            for (Out o : eval(selector, s)) {
                State x = takesNull || isPrimitive(selector)
                        ? o.s()
                        : use(Kind.DEREFERENCE, strip(selector), strip(selector), o.s(), o.v());
                if (x != null) in.add(new Out(x, x.now(o.v())));
            }
        }
        in = limitOuts(in);
        Set<String> words = new HashSet<>();
        for (CaseTree c : cases) words.addAll(words(c));
        List<State> through = new ArrayList<>(), out = new ArrayList<>();
        for (CaseTree c : cases) {
            List<State> entry = new ArrayList<>();
            for (Out o : in) entry.addAll(matched(c, o, words));
            if (c.getCaseKind() == CaseTree.CaseKind.STATEMENT) {
                entry.addAll(through);
                through = exec(c.getStatements(), limit(entry));
            } else if (c.getBody() instanceof ExpressionTree e) {
                for (State s : limit(entry))
                    for (Out o : eval(e, s)) f.yields().add(o);
            } else {
                out.addAll(exec((StatementTree) c.getBody(), limit(entry)));
            }
        }
        out.addAll(through);
        if (!complete && !isDefault)
            for (Out o : in)
                if (among(o.s(), o.s().now(o.v()), words, true) instanceof State s) out.add(s);
        return out;
    }

    /**
     * The strings the labels of {@code c} name.
     */
    private Set<String> words(CaseTree c) {
        Set<String> out = new HashSet<>();
        for (CaseLabelTree l : c.getLabels())
            if (l instanceof ConstantCaseLabelTree k
                    && Constants.of(ti, k.getConstantExpression()) instanceof String t)
                out.add(t);
        return out;
    }

    /**
     * {@code s} where the string {@code v} is one of {@code words}, or none of them if {@code others}; null if it cannot be.
     */
    private State among(State s, Val v, Set<String> words, boolean others) {
        if (words.isEmpty() || mode != Mode.CERTAIN) return s;
        Words left = Words.and(v.words(), new Words(Set.copyOf(words), others));
        return !left.others() && left.all().isEmpty() ? null : s.replace(v, v.with(left));
    }

    private List<State> matched(CaseTree c, Out o, Set<String> words) {
        boolean onlyNull = !c.getLabels().isEmpty(), withNull = false;
        State s = o.s();
        for (CaseLabelTree l : c.getLabels()) {
            boolean isNull = l instanceof ConstantCaseLabelTree k && isNull(k.getConstantExpression());
            onlyNull &= isNull;
            withNull |= isNull;
        }
        Val v = s.now(o.v());
        if (onlyNull) {
            if (v.n() == Null.NON_NULL) return List.of();
            s = refine(s, v, Null.NULL);
        } else if (!withNull) {
            if (v.n() == Null.NULL) return List.of();
            s = refine(s, v, Null.NON_NULL);
        }
        Set<String> own = words(c);
        boolean rest = c.getLabels().isEmpty()
                || c.getLabels().stream().anyMatch(DefaultCaseLabelTree.class::isInstance);
        if (!withNull && (rest || own.size() == c.getLabels().size())) {
            s = among(s, s.now(v), rest ? words : own, rest);
            if (s == null) return List.of();
        }
        for (CaseLabelTree l : c.getLabels())
            if (l instanceof PatternCaseLabelTree p) s = bind(p.getPattern(), s, s.now(v));
        return c.getGuard() == null ? List.of(s) : cond(c.getGuard(), s).yes();
    }

    private State closed(TryTree t, State s) {
        State out = refill(s);
        for (Tree r : t.getResources()) {
            String key = r instanceof ExpressionTree e && Trait.closable(type(e)) ? key(e) : null;
            Val v = key == null ? null : out.vars().get(key);
            if (v != null) out = out.replace(v, v.and(Trait.CLOSED));
        }
        return out;
    }

    private List<State> attempt(TryTree t, List<State> states) {
        if (t.getFinallyBlock() != null) {
            boolean[] leaves = {false};
            new TreeScanner<Void, Void>() {
                @Override
                public Void visitReturn(ReturnTree r, Void v) {
                    leaves[0] = true;
                    return null;
                }

                @Override
                public Void visitLambdaExpression(LambdaExpressionTree l, Void v) {
                    return null;
                }

                @Override
                public Void visitClass(ClassTree c, Void v) {
                    return null;
                }
            }.scan(t.getFinallyBlock(), null);
            if (leaves[0]) throw new GiveUp();
            finallys.push(assignedIn(t.getFinallyBlock()));
        }
        List<State> thrown = new ArrayList<>();
        tries.push(thrown);
        states.forEach(this::mayThrow);
        List<State> in = states;
        for (Tree r : t.getResources()) {
            in = r instanceof VariableTree v ? limit(declare(v, in)) : after(in, s -> eval((ExpressionTree) r, s));
        }
        List<State> out = new ArrayList<>(exec(t.getBlock(), in));
        if (!t.getResources().isEmpty()) out.replaceAll(s -> closed(t, forgetFields(s)));
        List<State> caught = limit(thrown.stream().map(this::later).toList());
        for (CatchTree c : t.getCatches()) {
            String name = c.getParameter().getName().toString();
            out.addAll(exec(
                    c.getBlock(),
                    caught.stream()
                            .map(s -> forget(s, List.of(name)).put(name, val(Null.NON_NULL)))
                            .toList()
            ));
        }
        tries.pop();
        if (t.getFinallyBlock() == null) return out;
        finallys.pop();
        exec(t.getFinallyBlock(), limit(thrown.stream().map(this::later).toList()));
        return exec(t.getFinallyBlock(), limit(out));
    }
}
