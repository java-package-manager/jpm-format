package dev.jpm.format.inspections;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.ConditionalExpressionTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;
import dev.jpm.format.nullness.Analysis;
import dev.jpm.format.nullness.Clause;
import dev.jpm.format.nullness.Contracts;
import dev.jpm.format.nullness.Null;
import dev.jpm.format.nullness.NullAnnotations;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.VariableElement;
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
        return List.of(new Contract(), new NullableProblems(), new UnsatisfiedRange(), new PatternValidation());
    }

    static final class Contract extends Inspection {
        Contract() {
            super("Contract", "correctness", Types.REQUIRED,
                    "An `@Contract` (JetBrains' or Spring's) that cannot be right, or that the method breaks. The first: a"
                            + " syntax error, another number of constraints than the method has parameters, a constraint or"
                            + " result the types do not have (`null` for an `int`, `true` for a `String`), `this` for a static"
                            + " method, or `pure` for one that returns nothing. The second: a `return` that is reached with"
                            + " arguments a clause is about and does not do what it says, such as `return null` under"
                            + " `_ -> !null`, also in a method that overrides the one with the contract. Paths that call a"
                            + " method which may throw because of these arguments are not reported.");
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitMethod(MethodTree m, Void v) {
                    if (s.element(getCurrentPath()) instanceof ExecutableElement e) {
                        boolean valid = declaration(m, e);
                        if (valid && m.getBody() != null) body(m, e);
                    }
                    return super.visitMethod(m, v);
                }

                private boolean declaration(MethodTree m, ExecutableElement e) {
                    AnnotationMirror contract = Contracts.contract(e);
                    if (contract == null) return true;
                    Tree at = m.getModifiers().getAnnotations().stream()
                            .filter(a -> Scan.simpleName(a.getAnnotationType()).equals("Contract")).findFirst().map(a -> (Tree) a).orElse(m);
                    String problem = null;
                    if (e.getReturnType().getKind() == TypeKind.VOID && e.getKind() == ElementKind.METHOD
                            && Boolean.TRUE.equals(NullAnnotations.value(contract, "pure"))) {
                        problem = "A pure method must return something";
                    }
                    if (NullAnnotations.value(contract, "value") instanceof String text) {
                        try {
                            for (Clause c : Clause.parse(text)) if (problem == null) problem = problem(c, e);
                        } catch (IllegalArgumentException x) {
                            problem = x.getMessage();
                        }
                    }
                    if (problem != null) s.report(at, "Invalid contract: " + problem);
                    return problem == null;
                }

                private void body(MethodTree m, ExecutableElement e) {
                    List<Clause> clauses = Contracts.of(s.types()).explicit(e);
                    Set<Tree> reported = new HashSet<>();
                    for (int k = 0; k < clauses.size(); k++) {
                        Clause c = clauses.get(k);
                        if (c.effect() == Clause.Effect.ANY) continue;
                        Analysis a = new Analysis(s.types(), getCurrentPath(), Analysis.Mode.LENIENT);
                        if (!a.run(c)) return;
                        for (Analysis.Return r : a.returns()) {
                            if (!r.certain() || mayMatch(clauses.subList(0, k), r) || !breaks(c, r)) continue;
                            Tree at = r.tree() == null ? m.getReturnType() == null ? m : m.getReturnType()
                                    : r.tree().getExpression() == null ? r.tree() : r.tree().getExpression();
                            if (reported.add(at)) s.report(at, "The contract clause '" + c + "' is violated");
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
                return "the method has " + params + (params == 1 ? " parameter" : " parameters") + ", but the clause '" + c + "' has "
                        + c.args().size();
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
                case THIS ->
                        nothing || e.getModifiers().contains(Modifier.STATIC) || e.getKind() == ElementKind.CONSTRUCTOR
                                ? "'this' is only for instance methods that return something" : null;
                case PARAM -> c.param() >= params ? "there is no parameter " + (c.param() + 1)
                        : nothing ? "the method returns nothing, so its clauses can only end in 'fail'" : null;
                case NEW -> nothing && e.getKind() == ElementKind.METHOD || type.getKind().isPrimitive()
                        ? "'new' is only for methods that return an object" : null;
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
                case "TRUE", "FALSE" -> type.getKind() == TypeKind.BOOLEAN || type.getKind() == TypeKind.TYPEVAR
                        || Set.of("Boolean", "Object").contains(type.toString().replaceAll(".*\\.", "")) ? null : "is not a boolean";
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
            super("NullableProblems", "correctness", Types.REQUIRED,
                    "Nullness annotations, of any library, that contradict each other or their type: a nullable and a"
                            + " non-null one on the same declaration, one on a primitive type, a method that is `@Nullable` and"
                            + " overrides one that never returns `null`, and a parameter that may not be `null` where the"
                            + " overridden method's is `@Nullable`. Defaults such as `@NullMarked` count.");
        }

        @Override
        protected void run(Scan s) {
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
                    if (s.element(getCurrentPath()) instanceof ExecutableElement e && e.getKind() == ElementKind.METHOD) {
                        annotations(e, e.getReturnType(), m.getModifiers().getAnnotations(), m.getReturnType());
                        for (ExecutableElement o : Contracts.overridden(s.types(), e)) overrides(m, e, o);
                    }
                    return super.visitMethod(m, v);
                }

                private void annotations(Element e, TypeMirror type, List<? extends AnnotationTree> trees, Tree typeTree) {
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
                        if (nullable != null && n.equals(NullAnnotations.name(nullable)) || nonNull != null && n.equals(NullAnnotations.name(nonNull))) {
                            at = t;
                        }
                    }
                    if (type.getKind().isPrimitive()) {
                        report(at, "A primitive type is never null: @" + NullAnnotations.name(nullable != null ? nullable : nonNull) + " says nothing");
                    } else if (nullable != null && nonNull != null) {
                        report(at, "Both @" + NullAnnotations.name(nullable) + " and @" + NullAnnotations.name(nonNull));
                    }
                }

                private void overrides(MethodTree m, ExecutableElement e, ExecutableElement o) {
                    String name = o.getEnclosingElement().getSimpleName() + "." + o.getSimpleName();
                    NullAnnotations.Declared own = NullAnnotations.of(e), over = NullAnnotations.of(o);
                    if (own.explicit() && own.value() == Null.MAYBE && over.value() == Null.NON_NULL) {
                        report(m.getReturnType(), "May return null, but overrides '" + name + "()', whose result is " + over.why());
                    }
                    for (int k = 0; k < m.getParameters().size(); k++) {
                        NullAnnotations.Declared p = NullAnnotations.of(e.getParameters().get(k));
                        NullAnnotations.Declared q = NullAnnotations.of(o.getParameters().get(k));
                        if (p.value() == Null.NON_NULL && q.explicit() && q.value() == Null.MAYBE) {
                            report(m.getParameters().get(k), "Parameter '" + m.getParameters().get(k).getName() + "' is " + p.why() + ", but in '"
                                    + name + "()' it is " + q.why());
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
    private abstract static class Values extends Inspection.Visitor {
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
            Element e = parent() instanceof AnnotationTree ? null : s.element(new TreePath(getCurrentPath(), Scan.strip(a.getVariable())));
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

        /**
         * The value of a constant expression, a {@link Long} for integers and characters or a {@link String}; else null.
         */
        Object constant(ExpressionTree expression) {
            ExpressionTree e = Scan.strip(expression);
            return switch (e) {
                case LiteralTree l -> plain(l.getValue());
                case IdentifierTree i ->
                        s.element(new TreePath(getCurrentPath(), i)) instanceof VariableElement x ? plain(x.getConstantValue()) : null;
                case MemberSelectTree m ->
                        s.element(new TreePath(getCurrentPath(), m)) instanceof VariableElement x ? plain(x.getConstantValue()) : null;
                case UnaryTree u when constant(u.getExpression()) instanceof Long n -> switch (u.getKind()) {
                    case UNARY_MINUS -> wrapped(u, -n);
                    case UNARY_PLUS -> n;
                    case BITWISE_COMPLEMENT -> ~n;
                    default -> null;
                };
                case BinaryTree b -> {
                    Object x = constant(b.getLeftOperand()), y = x == null ? null : constant(b.getRightOperand());
                    if (y == null) yield null;
                    if (x instanceof Long n && y instanceof Long k) {
                        yield switch (b.getKind()) {
                            case PLUS -> wrapped(b, n + k);
                            case MINUS -> wrapped(b, n - k);
                            case MULTIPLY -> wrapped(b, n * k);
                            default -> null;
                        };
                    }
                    yield b.getKind() == Tree.Kind.PLUS && x instanceof String && y instanceof String ? x + (String) y : null;
                }
                default -> null;
            };
        }

        private Object wrapped(ExpressionTree e, long value) {
            TypeMirror t = s.typeUtils() == null ? null : s.types().trees().getTypeMirror(new TreePath(getCurrentPath(), e));
            return t != null && t.getKind() == TypeKind.LONG ? value : (Object) (long) (int) value;
        }

        private static Object plain(Object value) {
            return switch (value) {
                case Character c -> (long) c;
                case Integer n -> n.longValue();
                case Long n -> n;
                case Short n -> n.longValue();
                case Byte n -> n.longValue();
                case String t -> t;
                case null, default -> null;
            };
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
            super("UnsatisfiedRange", "correctness", Types.REQUIRED,
                    "A constant outside the range that JetBrains' `@Range` (or AndroidX's `@IntRange`) allows: passed to a"
                            + " parameter, returned from a method, or assigned to a field or variable.");
        }

        @Override
        protected void run(Scan s) {
            new Values(s) {
                @Override
                void value(ExpressionTree e, Element target, TypeMirror type) {
                    for (AnnotationMirror a : annotations(target, type)) {
                        String q = NullAnnotations.qualified(a);
                        if (!q.equals("org.jetbrains.annotations.Range") && !q.equals("androidx.annotation.IntRange"))
                            continue;
                        if (!(constant(e) instanceof Long n)) return;
                        long from = NullAnnotations.value(a, "from") instanceof Long x ? x : Long.MIN_VALUE;
                        long to = NullAnnotations.value(a, "to") instanceof Long x ? x : Long.MAX_VALUE;
                        if (n >= from && n <= to) continue;
                        s.report(e, "The value " + n + " is outside the range of " + describe(target) + ", "
                                + (from == Long.MIN_VALUE ? "at most " + to : to == Long.MAX_VALUE ? "at least " + from : from + " to " + to));
                        return;
                    }
                }
            }.run();
        }
    }

    static final class PatternValidation extends Inspection {
        PatternValidation() {
            super("PatternValidation", "correctness", Types.REQUIRED,
                    "A constant string that does not match the regular expression that JetBrains' `@Pattern` asks for, on the"
                            + " parameter, method, field or variable it goes to or on an annotation of it (`@Identifier`, or one of"
                            + " the project's own), or that is no regular expression where `@RegExp` asks for one.");
        }

        @Override
        protected void run(Scan s) {
            new Values(s) {
                @Override
                void value(ExpressionTree e, Element target, TypeMirror type) {
                    List<AnnotationMirror> all = annotations(target, type);
                    if (all.isEmpty() || !(constant(e) instanceof String text)) return;
                    for (AnnotationMirror a : all) {
                        if (NullAnnotations.qualified(a).equals("org.intellij.lang.annotations.RegExp")) {
                            String prefix = Objects.requireNonNullElse(NullAnnotations.value(a, "prefix"), "").toString();
                            String suffix = Objects.requireNonNullElse(NullAnnotations.value(a, "suffix"), "").toString();
                            if (compiled(prefix + text + suffix) == null) {
                                s.report(e, "Not a regular expression, which " + describe(target) + " has to be");
                                return;
                            }
                        }
                        String regex = pattern(a, 0);
                        Pattern p = regex == null ? null : compiled(regex);
                        if (p != null && !p.matcher(text).matches()) {
                            s.report(e, "\"" + text + "\" does not match the pattern of " + describe(target) + ": " + regex);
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
        private static String pattern(AnnotationMirror a, int depth) {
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
}
