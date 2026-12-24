package dev.jpm.format.inspections;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.ConditionalExpressionTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;
import dev.jpm.format.nullness.Analysis;
import dev.jpm.format.nullness.Bodies;
import dev.jpm.format.nullness.Clause;
import dev.jpm.format.nullness.Constants;
import dev.jpm.format.nullness.Contracts;
import dev.jpm.format.nullness.Limit;
import dev.jpm.format.nullness.Null;
import dev.jpm.format.nullness.NullAnnotations;
import dev.jpm.format.nullness.Range;
import dev.jpm.format.nullness.Written;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * IntelliJ's inspections about what annotations promise: contracts, nullness, ranges and patterns.
 */
final class Annotations {
    private Annotations() {
    }

    static List<Inspection> all() {
        return List.of(
                new Contract(),
                new NullableProblems(),
                new UnsatisfiedRange(),
                new MagicConstant(),
                new PatternValidation(),
                new PatternNotApplicable(),
                new PatternOverriddenByNonAnnotatedMethod(),
                new Uninitialized()
        );
    }

    static final class Contract extends Inspection {
        Contract() {
            super(
                    "Contract",
                    "correctness",
                    Types.REQUIRED,
                    "An `@Contract` (JetBrains' or Spring's) that cannot be right, or that the method breaks. The "
                            + "first: a"
                            + " syntax error, another number of constraints than the method has parameters, a "
                            + "constraint or"
                            + " result the types do not have (`null` for an `int`, `true` for a `String`), `this` for "
                            + "a static"
                            + " method, or `pure` for one that returns nothing. The second: a `return` that is reached "
                            + "with"
                            + " arguments a clause is about and does not do what it says, such as `return null` under"
                            + " `_ -> !null`. Paths that call a method which may throw because of these arguments are "
                            + "not"
                            + " reported. A method also has to keep the contract of the one it overrides: its body, a"
                            + " `@Nullable` on its result, and an `@Contract` of its own that says otherwise are "
                            + "reported."
                            + " So is a method that is `pure`, or says what it `mutates`, and assigns a field or an "
                            + "array element"
                            + " it may not change; a private field that only keeps a result (`if (hash == 0) hash = "
                            + "…`) may."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitMethod(MethodTree m, Void v) {
                    if (s.element(getCurrentPath()) instanceof ExecutableElement e) {
                        boolean valid = declaration(m, e);
                        Contracts.Inherited over = Contracts.inherited(s.types(), e);
                        if (over != null) overrides(m, e, over);
                        if (valid && m.getBody() != null) {
                            effects(m, e);
                            Set<Tree> reported = new HashSet<>();
                            body(m, Contracts.declared(Contracts.contract(e), e), "", reported);
                            if (over != null) body(m, over.clauses(), " of '" + name(over) + "'", reported);
                        }
                    }
                    return super.visitMethod(m, v);
                }

                private boolean declaration(MethodTree m, ExecutableElement e) {
                    AnnotationMirror contract = Contracts.contract(e);
                    if (contract == null) return true;
                    Tree at = annotation(m);
                    String problem = null;
                    if (e.getReturnType().getKind() == TypeKind.VOID
                            && e.getKind() == ElementKind.METHOD
                            && Boolean.TRUE.equals(NullAnnotations.value(contract, "pure"))) {
                        problem = "A pure method must return something";
                    }
                    if (NullAnnotations.value(contract, "value") instanceof String text) {
                        try {
                            for (Clause c : Clause.parse(text))
                                if (problem == null) problem = problem(c, e);
                        } catch (IllegalArgumentException x) {
                            problem = x.getMessage();
                        }
                    }
                    if (problem != null) s.report(at, "Invalid contract: " + problem);
                    return problem == null;
                }

                private static String name(Contracts.Inherited over) {
                    return over.method().getEnclosingElement().getSimpleName() + "." + over.method().getSimpleName()
                            + "()";
                }

                /**
                 * Reports what {@code e} declares against the contract {@code over} of the method it overrides.
                 */
                private void overrides(MethodTree m, ExecutableElement e, Contracts.Inherited over) {
                    NullAnnotations.Declared own = NullAnnotations.of(e), base = NullAnnotations.of(over.method());
                    if (own.explicit() && own.value() == Null.MAYBE && base.value() == Null.UNKNOWN) {
                        Clause never = Clause.neverNull(over.clauses());
                        if (never != null) {
                            s.report(
                                    m.getReturnType(),
                                    "May return null, but overrides '" + name(over) + "', whose contract is '" + never
                                            + "'"
                            );
                        }
                    }
                    for (Clause c : Contracts.declared(Contracts.contract(e), e)) {
                        Clause broken = c.contradicted(Contracts.declared(Contracts.contract(e), e), over.clauses());
                        if (broken == null) continue;
                        s.report(
                                annotation(m),
                                "The contract clause '" + c + "' contradicts '" + broken
                                        + "' of the overridden '" + name(over) + "'"
                        );
                        return;
                    }
                }

                /**
                 * Reports assignments that {@code pure} or {@code mutates} of {@code e}'s contract rules out.
                 */
                private void effects(MethodTree m, ExecutableElement e) {
                    AnnotationMirror contract = Contracts.contract(e);
                    if (contract == null) {
                        contract = Contracts.overridden(s.types(), e)
                                .stream()
                                .map(Contracts::contract)
                                .filter(Objects::nonNull)
                                .findFirst()
                                .orElse(null);
                    }
                    if (contract == null) return;
                    boolean pure = Boolean.TRUE.equals(NullAnnotations.value(contract, "pure"));
                    String mutates =
                            NullAnnotations.value(contract, "mutates") instanceof String x && !x.isBlank() ? x : null;
                    if (!pure && mutates == null) return;
                    Set<String> allowed = new HashSet<>();
                    if (mutates != null)
                        for (String x : mutates.split(","))
                            allowed.add(x.strip().equals("param") ? "param1" : x.strip());
                    if (e.getKind() == ElementKind.CONSTRUCTOR) allowed.add("this");
                    for (Effects.Change c : Effects.of(s, m, e)) {
                        if (allowed.contains(c.owner())) continue;
                        s.report(
                                c.at(),
                                "The contract says that the method " + (pure ? "is pure" : "only changes " + mutates)
                                        + ", but it changes '" + s.text(c.at()) + "'"
                        );
                    }
                }

                private static Tree annotation(MethodTree m) {
                    return m.getModifiers().getAnnotations().stream()
                            .filter(a -> Scan.simpleName(a.getAnnotationType()).equals("Contract"))
                            .findFirst()
                            .map(a -> (Tree) a)
                            .orElse(m);
                }

                private void body(MethodTree m, List<Clause> clauses, String of, Set<Tree> reported) {
                    for (int k = 0; k < clauses.size(); k++) {
                        Clause c = clauses.get(k);
                        if (c.effect() == Clause.Effect.ANY) continue;
                        Analysis a = new Analysis(s.types(), getCurrentPath(), Analysis.Mode.LENIENT);
                        if (!a.run(c)) return;
                        for (Analysis.Return r : a.returns()) {
                            if (!r.certain() || mayMatch(clauses.subList(0, k), r) || !breaks(c, r)) continue;
                            Tree at = r.tree() == null
                                    ? m.getReturnType() == null ? m : m.getReturnType()
                                    : r.tree().getExpression() == null ? r.tree() : r.tree().getExpression();
                            if (reported.add(at)) s.report(at, "The contract clause '" + c + "'" + of + " is violated");
                        }
                    }
                }
            }.run();
        }

        /**
         * What is wrong with {@code c} on {@code e}, or null.
         */
        private static String problem(Clause c, ExecutableElement e) {
            int params = e.getParameters().size();
            if (c.args().size() != params) {
                return "the method has " + params + (params == 1 ? " parameter" : " parameters")
                        + ", but the clause '" + c + "' has " + c.args().size();
            }
            for (int k = 0; k < params; k++) {
                VariableElement p = e.getParameters().get(k);
                String wrong = wrong(c.args().get(k).name(), p.asType());
                if (wrong != null)
                    return "parameter '" + p.getSimpleName() + "' " + wrong + ", in the clause '" + c + "'";
            }
            TypeMirror type = e.getReturnType();
            boolean nothing = type.getKind() == TypeKind.VOID;
            return switch (c.effect()) {
                case ANY, FAIL -> null;
                case THIS -> nothing
                        || e.getModifiers().contains(Modifier.STATIC)
                        || e.getKind() == ElementKind.CONSTRUCTOR
                        ? "'this' is only for instance methods that return something"
                        : null;
                case PARAM -> c.param() >= params
                        ? "there is no parameter " + (c.param() + 1)
                        : nothing ? "the method returns nothing, so its clauses can only end in 'fail'" : null;
                case NEW -> nothing && e.getKind() == ElementKind.METHOD || type.getKind().isPrimitive()
                        ? "'new' is only for methods that return an object"
                        : null;
                case NULL, NOT_NULL, TRUE, FALSE -> {
                    if (nothing) yield "the method returns nothing, so its clauses can only end in 'fail'";
                    String wrong = wrong(c.effect().name(), type);
                    yield wrong == null ? null : "the result " + wrong + ", in the clause '" + c + "'";
                }
            };
        }

        private static String wrong(String constraint, TypeMirror type) {
            boolean primitive = type.getKind().isPrimitive();
            return switch (constraint) {
                case "NULL", "NOT_NULL" -> primitive ? "is primitive and never null" : null;
                case "TRUE", "FALSE" -> type.getKind() == TypeKind.BOOLEAN
                        || type.getKind() == TypeKind.TYPEVAR
                        || Set.of("Boolean", "Object").contains(type.toString().replaceAll(".*\\.", ""))
                        ? null
                        : "is not a boolean";
                default -> null;
            };
        }

        /**
         * True if one of {@code clauses}, which come first, may be the one that is about the path to {@code r}.
         */
        private static boolean mayMatch(List<Clause> clauses, Analysis.Return r) {
            for (Clause c : clauses) {
                boolean no = false;
                for (int k = 0; k < c.args().size(); k++) {
                    no |= Boolean.FALSE.equals(Analysis.matches(c.args().get(k), r.arguments().get(k)));
                }
                if (!no) return true;
            }
            return false;
        }

        /**
         * True if what {@code r} returns is certainly not what {@code c} says.
         */
        private static boolean breaks(Clause c, Analysis.Return r) {
            Analysis.Val v = r.value();
            return switch (c.effect()) {
                case ANY -> false;
                case FAIL -> true;
                case NULL -> v.n() == Null.NON_NULL;
                case NOT_NULL -> v.n() == Null.NULL;
                case TRUE -> Boolean.FALSE.equals(v.bool());
                case FALSE -> Boolean.TRUE.equals(v.bool());
                case THIS -> v.n() == Null.NULL || v.origin() != null && !v.origin().equals("this");
                case NEW -> v.n() == Null.NULL || v.origin() != null && !v.origin().equals("new");
                case PARAM -> {
                    Analysis.Val p = r.arguments().get(c.param());
                    if (v.origin() != null) yield !v.origin().equals("param" + (c.param() + 1)) && v.id() != p.id();
                    yield v.n() == Null.NULL && p.n() == Null.NON_NULL || v.n() == Null.NON_NULL && p.n() == Null.NULL;
                }
            };
        }
    }

    static final class NullableProblems extends Inspection {
        NullableProblems() {
            super(
                    "NullableProblems",
                    "correctness",
                    Types.REQUIRED,
                    "Nullness annotations, of any library, that contradict each other or their type: a nullable and a"
                            + " non-null one on the same declaration, one on a primitive type, a method that is "
                            + "`@Nullable` and"
                            + " overrides one that never returns `null`, and a parameter that may not be `null` where "
                            + "the"
                            + " overridden method's is `@Nullable`. Defaults such as `@NullMarked` count. Also a"
                            + " `List<@Nullable T>` that is passed, returned or assigned where a `List<T>` without "
                            + "`null` is"
                            + " asked for, and other types with arguments."
            );
        }

        @Override
        protected void run(Scan s) {
            new Values(s) {
                @Override
                void value(ExpressionTree e, Element target, TypeMirror type) {
                    if (target.getKind() == ElementKind.LOCAL_VARIABLE
                            && !(getCurrentPath().getLeaf() instanceof VariableTree v && isTyped(v)))
                        return;
                    Written.Mismatch m = Written.mismatch(Written.of(s.types(), e), target);
                    if (m == null) return;
                    s.report(
                            e,
                            "The type argument '" + s.typeUtils().asElement(m.argument()).getSimpleName()
                                    + "' of '" + s.text(e) + "' is @Nullable, but that of " + describe(target)
                                    + " is " + m.why()
                    );
                }

                private boolean isTyped(VariableTree v) {
                    return v.getType() != null
                            && s.start(v.getType()) >= 0
                            && s.end(v.getType()) > s.start(v.getType())
                            && !s.text(v.getType()).equals("var");
                }
            }.run();
            Set<Integer> reported = new HashSet<>();
            new Visitor(s) {
                private void report(Tree at, String message) {
                    if (at != null && s.start(at) >= 0 && s.end(at) > s.start(at) && reported.add(s.start(at)))
                        s.report(at, message);
                }

                @Override
                public Void visitVariable(VariableTree t, Void v) {
                    Element e = s.element(getCurrentPath());
                    if (e != null && t.getType() != null)
                        annotations(e, e.asType(), t.getModifiers().getAnnotations(), t.getType());
                    return super.visitVariable(t, v);
                }

                @Override
                public Void visitMethod(MethodTree m, Void v) {
                    if (s.element(getCurrentPath()) instanceof ExecutableElement e
                            && e.getKind() == ElementKind.METHOD) {
                        annotations(e, e.getReturnType(), m.getModifiers().getAnnotations(), m.getReturnType());
                        for (ExecutableElement o : Contracts.overridden(s.types(), e)) overrides(m, e, o);
                    }
                    return super.visitMethod(m, v);
                }

                private void annotations(
                        Element e,
                        TypeMirror type,
                        List<? extends AnnotationTree> trees,
                        Tree typeTree
                ) {
                    Tree at = typeTree;
                    List<AnnotationMirror> all = new ArrayList<>(e.getAnnotationMirrors());
                    if (type.getKind() != TypeKind.ARRAY) all.addAll(type.getAnnotationMirrors());
                    AnnotationMirror nullable = null, nonNull = null;
                    for (AnnotationMirror a : all) {
                        Null n = NullAnnotations.meaning(a);
                        if (n == Null.MAYBE) nullable = a;
                        if (n == Null.NON_NULL) nonNull = a;
                    }
                    if (nullable == null && nonNull == null) return;
                    for (AnnotationTree t : trees) {
                        String n = Scan.simpleName(t.getAnnotationType());
                        if (nullable != null && n.equals(NullAnnotations.name(nullable))
                                || nonNull != null && n.equals(NullAnnotations.name(nonNull))) {
                            at = t;
                        }
                    }
                    if (type.getKind().isPrimitive()) {
                        report(
                                at,
                                "A primitive type is never null: @"
                                        + NullAnnotations.name(nullable != null ? nullable : nonNull) + " says nothing"
                        );
                    } else if (nullable != null && nonNull != null) {
                        report(
                                at,
                                "Both @" + NullAnnotations.name(nullable) + " and @" + NullAnnotations.name(nonNull)
                        );
                    }
                }

                private void overrides(MethodTree m, ExecutableElement e, ExecutableElement o) {
                    String name = o.getEnclosingElement().getSimpleName() + "." + o.getSimpleName();
                    NullAnnotations.Declared own = NullAnnotations.of(e), over = NullAnnotations.of(o);
                    if (own.explicit() && own.value() == Null.MAYBE && over.value() == Null.NON_NULL) {
                        report(
                                m.getReturnType(),
                                "May return null, but overrides '" + name + "()', whose result is " + over.why()
                        );
                    }
                    for (int k = 0; k < m.getParameters().size(); k++) {
                        NullAnnotations.Declared p = NullAnnotations.of(e.getParameters().get(k));
                        NullAnnotations.Declared q = NullAnnotations.of(o.getParameters().get(k));
                        if (p.value() == Null.NON_NULL && q.explicit() && q.value() == Null.MAYBE) {
                            report(
                                    m.getParameters().get(k),
                                    "Parameter '" + m.getParameters().get(k).getName() + "' is " + p.why()
                                            + ", but in '" + name + "()' it is " + q.why()
                            );
                        }
                    }
                }
            }.run();
        }
    }

    /**
     * Calls {@link #value} for every expression whose value goes to something that can be annotated: a parameter, a
     * variable, a field or the result of a method.
     */
    abstract static class Values extends Inspection.Visitor {
        Values(Scan s) {
            super(s);
        }

        abstract void value(ExpressionTree e, Element target, TypeMirror type);

        private void each(ExpressionTree value, Element target, TypeMirror type) {
            ExpressionTree e = value == null ? null : Scan.strip(value);
            if (e instanceof ConditionalExpressionTree c) {
                each(c.getTrueExpression(), target, type);
                each(c.getFalseExpression(), target, type);
            } else if (e != null && target != null && type != null) {
                value(e, target, type);
            }
        }

        private void arguments(Element called, List<? extends ExpressionTree> args) {
            if (!(called instanceof ExecutableElement e)) return;
            for (int k = 0; k < args.size() && k < e.getParameters().size() - (e.isVarArgs() ? 1 : 0); k++) {
                VariableElement p = e.getParameters().get(k);
                each(args.get(k), p, p.asType());
            }
        }

        @Override
        public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
            arguments(s.element(getCurrentPath()), m.getArguments());
            return super.visitMethodInvocation(m, v);
        }

        @Override
        public Void visitNewClass(NewClassTree n, Void v) {
            arguments(s.element(getCurrentPath()), n.getArguments());
            return super.visitNewClass(n, v);
        }

        @Override
        public Void visitVariable(VariableTree x, Void v) {
            Element e = s.element(getCurrentPath());
            if (e != null) each(x.getInitializer(), e, e.asType());
            return super.visitVariable(x, v);
        }

        @Override
        public Void visitAssignment(AssignmentTree a, Void v) {
            Element e = parent() instanceof AnnotationTree
                    ? null
                    : s.element(new TreePath(getCurrentPath(), Scan.strip(a.getVariable())));
            if (e != null && e.getKind().isVariable()) each(a.getExpression(), e, e.asType());
            return super.visitAssignment(a, v);
        }

        @Override
        public Void visitReturn(ReturnTree r, Void v) {
            for (TreePath p = getCurrentPath(); p != null; p = p.getParentPath()) {
                if (p.getLeaf() instanceof LambdaExpressionTree || p.getLeaf() instanceof ClassTree) break;
                if (p.getLeaf() instanceof MethodTree) {
                    if (s.element(p) instanceof ExecutableElement e) each(r.getExpression(), e, e.getReturnType());
                    break;
                }
            }
            return super.visitReturn(r, v);
        }

        static List<AnnotationMirror> annotations(Element target, TypeMirror type) {
            List<AnnotationMirror> out = new ArrayList<>(target.getAnnotationMirrors());
            out.addAll(type.getAnnotationMirrors());
            return out;
        }

        static String describe(Element target) {
            return switch (target.getKind()) {
                case METHOD -> "the result of '" + target.getSimpleName() + "'";
                case PARAMETER -> "parameter '" + target.getSimpleName() + "'";
                default -> "'" + target.getSimpleName() + "'";
            };
        }
    }

    static final class UnsatisfiedRange extends Inspection {
        UnsatisfiedRange() {
            super(
                    "UnsatisfiedRange",
                    "correctness",
                    Types.REQUIRED,
                    "A number outside the range that JetBrains' `@Range`, AndroidX's `@IntRange` or an annotation such "
                            + "as `@Positive` and"
                            + " `@NonNegative` allows: passed to a parameter, returned from a method, or assigned to a "
                            + "field or"
                            + " variable. It is a constant, or limited by the conditions on the way there (`if (n < 0) "
                            + "setSize(n)`)."
                            + " Also a parameter whose annotation allows a number for which the method always throws. "
                            + "Annotations"
                            + " of Bean Validation, which are checked at run time, do not count."
            );
        }

        @Override
        protected void run(Scan s) {
            List<int[]> reported = new ArrayList<>();
            new Values(s) {
                @Override
                void value(ExpressionTree e, Element target, TypeMirror type) {
                    Limit limit = Limit.of(target);
                    if (limit == null || !(Constants.of(s.types(), e) instanceof Long n)) return;
                    if (n >= limit.range().from() && n <= limit.range().to()) return;
                    reported.add(new int[]{s.start(e), s.end(e)});
                    s.report(
                            e,
                            "The value " + n + " is outside the range of " + describe(target) + ", " + limit.describe()
                    );
                }

                @Override
                public Void visitMethod(MethodTree m, Void v) {
                    if (m.getBody() != null && s.element(getCurrentPath()) instanceof ExecutableElement e)
                        contradictions(m, e);
                    return super.visitMethod(m, v);
                }

                private void contradictions(MethodTree m, ExecutableElement e) {
                    if (e.getParameters().stream().noneMatch(p -> Limit.of(p) != null)) return;
                    for (Contracts.Failure f : Contracts.of(s.types()).failuresOfBody(e)) {
                        VariableElement p = e.getParameters().get(f.param());
                        Limit limit = Limit.of(p);
                        Range all = Range.of(p.asType()), both = limit == null ? null : limit.range().and(f.when());
                        if (both == null) continue;
                        s.report(
                                m.getParameters().get(f.param()),
                                limit.annotation() + " allows '" + p.getSimpleName() + "' to be " + both.describe(all)
                                        + ", but the method throws if it is " + f.when().describe(all)
                        );
                    }
                }
            }.run();
            for (Analysis a : Bodies.of(s.types(), Analysis.Mode.CERTAIN)) {
                for (Analysis.Event e : a.events()) {
                    if (e.kind() != Analysis.Kind.NUMBER) continue;
                    int start = s.start(e.operand()), end = s.end(e.operand());
                    Limit limit = Limit.of(e.target());
                    if (e.values().stream().anyMatch(v -> v.range() == null || v.range().and(limit.range()) != null)
                            || reported.stream().anyMatch(x -> x[0] >= start && x[1] <= end))
                        continue;
                    Range is = e.values().stream().map(Analysis.Val::range).reduce(Range::or).orElseThrow();
                    s.report(
                            e.operand(),
                            "'" + s.text(e.operand()) + "' is "
                                    + is.describe(Range.of(
                                            e.target() instanceof ExecutableElement m
                                                    ? m.getReturnType()
                                                    : e.target().asType()
                                    )) + ", outside the range of " + Values.describe(e.target())
                                    + ", " + limit.describe()
                    );
                }
            }
        }
    }

    static final class PatternValidation extends Inspection {
        PatternValidation() {
            super(
                    "PatternValidation",
                    "correctness",
                    Types.REQUIRED,
                    "A constant string that does not match the regular expression that JetBrains' `@Pattern` asks for, "
                            + "on the"
                            + " parameter, method, field or variable it goes to or on an annotation of it "
                            + "(`@Identifier`, or one of"
                            + " the project's own), or that is no regular expression where `@RegExp` asks for one."
            );
        }

        @Override
        protected void run(Scan s) {
            new Values(s) {
                @Override
                void value(ExpressionTree e, Element target, TypeMirror type) {
                    List<AnnotationMirror> all = annotations(target, type);
                    if (all.isEmpty() || !(Constants.of(s.types(), e) instanceof String text)) return;
                    for (AnnotationMirror a : all) {
                        if (NullAnnotations.qualified(a).equals("org.intellij.lang.annotations.RegExp")) {
                            String prefix =
                                    Objects.requireNonNullElse(NullAnnotations.value(a, "prefix"), "").toString();
                            String suffix =
                                    Objects.requireNonNullElse(NullAnnotations.value(a, "suffix"), "").toString();
                            if (compiled(prefix + text + suffix) == null) {
                                s.report(e, "Not a regular expression, which " + describe(target) + " has to be");
                                return;
                            }
                        }
                        String regex = pattern(a, 0);
                        Pattern p = regex == null ? null : compiled(regex);
                        if (p != null && !p.matcher(text).matches()) {
                            s.report(
                                    e,
                                    "\"" + text + "\" does not match the pattern of " + describe(target) + ": " + regex
                            );
                            return;
                        }
                    }
                }
            }.run();
        }

        private static Pattern compiled(String regex) {
            try {
                return Pattern.compile(regex);
            } catch (PatternSyntaxException e) {
                return null;
            }
        }

        /**
         * The regular expression {@code a} asks for: that of a {@code @Pattern}, or of one on {@code a}'s own type; else null.
         */
        static String pattern(AnnotationMirror a, int depth) {
            String q = NullAnnotations.qualified(a);
            if (q.equals("org.intellij.lang.annotations.Pattern"))
                return NullAnnotations.value(a, "value") instanceof String x ? x : null;
            if (depth > 2 || q.startsWith("java.")) return null;
            for (AnnotationMirror m : a.getAnnotationType().asElement().getAnnotationMirrors()) {
                String regex = pattern(m, depth + 1);
                if (regex != null) return regex;
            }
            return null;
        }
    }

    private static boolean isString(TypeMirror type) {
        return type instanceof DeclaredType d && d.asElement().toString().equals("java.lang.String");
    }

    static final class PatternNotApplicable extends Inspection {
        PatternNotApplicable() {
            super(
                    "PatternNotApplicable",
                    "correctness",
                    Types.REQUIRED,
                    "JetBrains' `@Pattern`, or an annotation that has one, on something that is no `String`: nothing "
                            + "checks it there."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                private void check(List<? extends AnnotationTree> trees, TypeMirror type) {
                    if (type == null || type.getKind() == TypeKind.ERROR || isString(type)) return;
                    Element e = trees.isEmpty() ? null : s.element(getCurrentPath());
                    if (e == null) return;
                    for (AnnotationMirror a : e.getAnnotationMirrors()) {
                        if (PatternValidation.pattern(a, 0) == null) continue;
                        for (AnnotationTree t : trees) {
                            if (Scan.simpleName(t.getAnnotationType()).equals(NullAnnotations.name(a)))
                                s.report(t, "@" + NullAnnotations.name(a) + " is only for a String");
                        }
                    }
                }

                @Override
                public Void visitVariable(VariableTree x, Void v) {
                    Element e = s.element(getCurrentPath());
                    if (e != null) check(x.getModifiers().getAnnotations(), e.asType());
                    return super.visitVariable(x, v);
                }

                @Override
                public Void visitMethod(MethodTree m, Void v) {
                    if (s.element(getCurrentPath()) instanceof ExecutableElement e
                            && e.getKind() == ElementKind.METHOD)
                        check(m.getModifiers().getAnnotations(), e.getReturnType());
                    return super.visitMethod(m, v);
                }
            }.run();
        }
    }

    static final class PatternOverriddenByNonAnnotatedMethod extends Inspection {
        PatternOverriddenByNonAnnotatedMethod() {
            super(
                    "PatternOverriddenByNonAnnotatedMethod",
                    "correctness",
                    Types.REQUIRED,
                    "A method without JetBrains' `@Pattern` that overrides one with it: what it returns is not checked "
                            + "against the"
                            + " pattern, neither here nor when it runs."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                private static String pattern(ExecutableElement m) {
                    return m.getAnnotationMirrors().stream()
                            .map(a -> PatternValidation.pattern(a, 0))
                            .filter(Objects::nonNull)
                            .findFirst()
                            .orElse(null);
                }

                @Override
                public Void visitMethod(MethodTree m, Void v) {
                    if (s.element(getCurrentPath()) instanceof ExecutableElement e
                            && isString(e.getReturnType())
                            && pattern(e) == null) {
                        for (ExecutableElement o : Contracts.overridden(s.types(), e)) {
                            String regex = pattern(o);
                            if (regex == null) continue;
                            s.report(
                                    m.getReturnType(),
                                    "Overrides '" + o.getEnclosingElement().getSimpleName() + "." + o.getSimpleName()
                                            + "()', whose result has the pattern " + regex
                                            + ", but is not annotated with it"
                            );
                            break;
                        }
                    }
                    return super.visitMethod(m, v);
                }
            }.run();
        }
    }
}
