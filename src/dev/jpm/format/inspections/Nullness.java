package dev.jpm.format.inspections;

import com.sun.source.tree.ArrayAccessTree;
import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.BlockTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.ConditionalExpressionTree;
import com.sun.source.tree.DoWhileLoopTree;
import com.sun.source.tree.EnhancedForLoopTree;
import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.ForLoopTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.IfTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewArrayTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.StatementTree;
import com.sun.source.tree.SwitchExpressionTree;
import com.sun.source.tree.SynchronizedTree;
import com.sun.source.tree.ThrowTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.tree.WhileLoopTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreeScanner;
import dev.jpm.format.nullness.Analysis;
import dev.jpm.format.nullness.Bodies;
import dev.jpm.format.nullness.Null;
import dev.jpm.format.nullness.NullAnnotations;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.VariableElement;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * IntelliJ's data-flow inspections about {@code null}, where the answer is certain: a variable dereferenced where it
 * is known to be {@code null}, {@code null} passed or returned where an annotation forbids it, and a null check whose
 * outcome is known.
 */
final class Nullness {
    private Nullness() {
    }

    static List<Inspection> all() {
        return List.of(new DataFlowIssue(), new ConstantValue(), new OptionalGetWithoutIsPresent());
    }

    /**
     * The variable that {@code e} tests against {@code null} with {@code op} ({@code ==} or {@code !=}), or null.
     */
    static String nullTest(ExpressionTree e, Tree.Kind op) {
        if (!(Scan.strip(e) instanceof BinaryTree b) || b.getKind() != op) return null;
        ExpressionTree other = Scan.isNull(b.getRightOperand())
                ? b.getLeftOperand()
                : Scan.isNull(b.getLeftOperand()) ? b.getRightOperand() : null;
        return other != null && Scan.strip(other) instanceof IdentifierTree id ? id.getName().toString() : null;
    }

    /**
     * The variables that are {@code null} when {@code cond} is {@code value}: {@code x == null} when true,
     * {@code x != null} when false, and either side of {@code &&} when true or of {@code ||} when false.
     */
    static Set<String> nullWhen(ExpressionTree cond, boolean value) {
        Set<String> out = new HashSet<>();
        ExpressionTree c = Scan.strip(cond);
        String x = nullTest(c, value ? Tree.Kind.EQUAL_TO : Tree.Kind.NOT_EQUAL_TO);
        if (x != null) out.add(x);
        if (c instanceof BinaryTree b
                && b.getKind() == (value ? Tree.Kind.CONDITIONAL_AND : Tree.Kind.CONDITIONAL_OR)) {
            out.addAll(nullWhen(b.getLeftOperand(), value));
            out.addAll(nullWhen(b.getRightOperand(), value));
        }
        return out;
    }

    /**
     * True if {@code name} at {@code at} is a local variable or a parameter: with types by its symbol, without by a
     * declaration of the name in the method around it.
     */
    static boolean local(Scan s, TreePath at, IdentifierTree id) {
        if (s.typed()) {
            Element e = s.element(new TreePath(at, id));
            return e != null
                    && switch (e.getKind()) {
                        case LOCAL_VARIABLE, PARAMETER, EXCEPTION_PARAMETER, RESOURCE_VARIABLE, BINDING_VARIABLE ->
                                true;
                        default -> false;
                    };
        }
        for (TreePath p = at; p != null; p = p.getParentPath()) {
            if (p.getLeaf() instanceof MethodTree m) return Migrations.declared(m).contains(id.getName().toString());
            if (p.getLeaf() instanceof ClassTree) return false;
        }
        return false;
    }

    /**
     * The first place in {@code t} where {@code name} is dereferenced, or null: a field or method of it, an element of
     * it, a loop over it, {@code synchronized} or {@code throw} on it. Parts that run later or only sometimes are
     * skipped when they mention {@code name} in what decides whether they run: the branches of a test of it, the
     * right of {@code &&} and {@code ||}, loops; and lambdas and classes always. With types, a static member reached
     * through the variable is no dereference.
     */
    static Tree deref(Scan s, Tree t, String name) {
        Tree[] found = {null};
        new TreeScanner<Void, Void>() {
            @Override
            public Void scan(Tree tree, Void v) {
                return found[0] != null ? null : super.scan(tree, v);
            }

            @Override
            public Void visitMemberSelect(MemberSelectTree m, Void v) {
                if (is(m.getExpression()) && !isStatic(m)) found[0] = m;
                return super.visitMemberSelect(m, v);
            }

            @Override
            public Void visitArrayAccess(ArrayAccessTree a, Void v) {
                if (is(a.getExpression())) found[0] = a;
                return super.visitArrayAccess(a, v);
            }

            @Override
            public Void visitEnhancedForLoop(EnhancedForLoopTree f, Void v) {
                if (is(f.getExpression())) found[0] = f.getExpression();
                return scan(f.getExpression(), v);
            }

            @Override
            public Void visitSynchronized(SynchronizedTree st, Void v) {
                if (is(st.getExpression())) found[0] = st.getExpression();
                return scan(st.getExpression(), v);
            }

            @Override
            public Void visitThrow(ThrowTree th, Void v) {
                if (is(th.getExpression())) found[0] = th.getExpression();
                return super.visitThrow(th, v);
            }

            @Override
            public Void visitBinary(BinaryTree b, Void v) {
                if (b.getKind() == Tree.Kind.CONDITIONAL_AND || b.getKind() == Tree.Kind.CONDITIONAL_OR) {
                    scan(b.getLeftOperand(), v);
                    return Migrations.mentions(b.getLeftOperand(), name) ? null : scan(b.getRightOperand(), v);
                }
                return super.visitBinary(b, v);
            }

            @Override
            public Void visitConditionalExpression(ConditionalExpressionTree c, Void v) {
                scan(c.getCondition(), v);
                if (Migrations.mentions(c.getCondition(), name)) return null;
                return super.visitConditionalExpression(c, v);
            }

            @Override
            public Void visitIf(IfTree i, Void v) {
                scan(i.getCondition(), v);
                if (Migrations.mentions(i.getCondition(), name)) return null;
                scan(i.getThenStatement(), v);
                return scan(i.getElseStatement(), v);
            }

            @Override
            public Void visitWhileLoop(WhileLoopTree w, Void v) {
                return scan(w.getCondition(), v);
            }

            @Override
            public Void visitDoWhileLoop(DoWhileLoopTree d, Void v) {
                return null;
            }

            @Override
            public Void visitForLoop(ForLoopTree f, Void v) {
                return scan(f.getInitializer(), v);
            }

            @Override
            public Void visitSwitchExpression(SwitchExpressionTree sw, Void v) {
                return scan(sw.getExpression(), v);
            }

            @Override
            public Void visitLambdaExpression(LambdaExpressionTree l, Void v) {
                return null;
            }

            @Override
            public Void visitClass(ClassTree c, Void v) {
                return null;
            }

            private boolean is(ExpressionTree e) {
                return Scan.strip(e) instanceof IdentifierTree id && id.getName().contentEquals(name);
            }

            private boolean isStatic(MemberSelectTree m) {
                Element e = s.element(m);
                return e != null && e.getModifiers().contains(Modifier.STATIC);
            }
        }.scan(t, null);
        return found[0];
    }

    /**
     * What IntelliJ calls a dereference that fails, in its words.
     */
    static String npe(Scan s, Tree d) {
        String what = switch (d) {
            case MemberSelectTree m when parentIsCall(s, m) -> "Method invocation '" + m.getIdentifier() + "'";
            case MemberSelectTree m -> "Dereference of '" + s.text(m.getExpression()) + "'";
            case ArrayAccessTree a -> "Array access '" + s.text(a) + "'";
            default -> "Dereference of '" + s.text(d) + "'";
        };
        return what + " will produce 'NullPointerException'";
    }

    private static boolean parentIsCall(Scan s, MemberSelectTree m) {
        int end = s.end(m);
        String src = s.source();
        while (end < src.length() && Character.isWhitespace(src.charAt(end))) end++;
        return end < src.length() && src.charAt(end) == '(';
    }

    /**
     * Why {@code e}, or what it returns, may not be {@code null} by its annotations, or null if it may.
     */
    static String nonNull(Element e) {
        NullAnnotations.Declared d = NullAnnotations.of(e);
        return d.value() == Null.NON_NULL ? d.why() : null;
    }

    static final class DataFlowIssue extends Inspection {
        DataFlowIssue() {
            super(
                    "DataFlowIssue",
                    "correctness",
                    Types.OPTIONAL,
                    "Code that throws `NullPointerException` or breaks a nullness annotation whenever it runs: a local"
                            + " variable or parameter dereferenced where a test has just found it `null` (`if (x =="
                            + " null) { x.f(); }`, `x == null && x.f()`, `x != null || x.f()`), before anything assigns"
                            + " it. With types, also `null` passed to a parameter, or returned from a method, that is"
                            + " annotated as non-null (`@NonNull`, `@NotNull`, `@Nonnull` of any library) or is not"
                            + " `@Nullable` where a default such as JSpecify's `@NullMarked` applies; values are then"
                            + " followed through branches, loops, fields and calls, so that what is `null` on every "
                            + "path is"
                            + " found too, as are calls that always fail by the callee's contract: an `@Contract`, or "
                            + "what"
                            + " the body of a method that cannot be overridden shows: `null -> fail`, or"
                            + " numbers for which it throws (`resolve(0)`, if it starts with `if (i <= 0) throw …`),"
                            + " alone or compared with each other. The same for the JDK: `\"x\".repeat(-1)`, "
                            + "`List.of(null)`,"
                            + " changing `List.of(…)` or the result of `toList()`, `get()` of an `Optional` and "
                            + "`getFirst()` of a"
                            + " collection that is empty here, and reading from what was closed. Also an index that is "
                            + "certainly out of bounds, of an array, a "
                            + "list or a string: `a[a.length]`, `list.get(list.size())`, `List.of(a, b).get(2)`, or "
                            + "`a[i]` in the last round of `for (int i = 0; i <= a.length; i++)` or a `while` loop "
                            + "that "
                            + "counts like that, if nothing in it ends it before. Also suppressed by"
                            + " `ConstantConditions`, its old name."
            );
        }

        @Override
        public Set<String> aliases() {
            return Set.of("ConstantConditions", "NullableProblems");
        }

        @Override
        protected void run(Scan s) {
            Set<List<Integer>> reported = new HashSet<>();
            new Visitor(s) {
                private void report(Tree t, String message) {
                    if (reported.add(List.of(s.start(t), s.end(t)))) s.report(t, message);
                }

                @Override
                public Void visitIf(IfTree i, Void v) {
                    branch(i.getThenStatement(), nullWhen(i.getCondition(), true));
                    branch(i.getElseStatement(), nullWhen(i.getCondition(), false));
                    return super.visitIf(i, v);
                }

                @Override
                public Void visitBinary(BinaryTree b, Void v) {
                    if (b.getKind() == Tree.Kind.CONDITIONAL_AND || b.getKind() == Tree.Kind.CONDITIONAL_OR) {
                        for (String x : nullWhen(b.getLeftOperand(), b.getKind() == Tree.Kind.CONDITIONAL_AND)) {
                            if (!Migrations.assigns(b.getRightOperand(), x)) found(deref(s, b.getRightOperand(), x), x);
                        }
                    }
                    return super.visitBinary(b, v);
                }

                @Override
                public Void visitConditionalExpression(ConditionalExpressionTree c, Void v) {
                    for (String x : nullWhen(c.getCondition(), true))
                        if (!Migrations.assigns(c.getTrueExpression(), x)) found(deref(s, c.getTrueExpression(), x), x);
                    for (String x : nullWhen(c.getCondition(), false))
                        if (!Migrations.assigns(c.getFalseExpression(), x))
                            found(deref(s, c.getFalseExpression(), x), x);
                    return super.visitConditionalExpression(c, v);
                }

                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (s.element(m) instanceof ExecutableElement e) arguments(e, m.getArguments());
                    return super.visitMethodInvocation(m, v);
                }

                @Override
                public Void visitNewClass(NewClassTree n, Void v) {
                    if (s.element(n) instanceof ExecutableElement e) arguments(e, n.getArguments());
                    return super.visitNewClass(n, v);
                }

                @Override
                public Void visitReturn(ReturnTree r, Void v) {
                    if (r.getExpression() != null && Scan.isNull(r.getExpression())) {
                        TreePath p = getCurrentPath();
                        while (p != null
                                && !(p.getLeaf() instanceof MethodTree)
                                && !(p.getLeaf() instanceof LambdaExpressionTree))
                            p = p.getParentPath();
                        if (p != null
                                && p.getLeaf() instanceof MethodTree
                                && s.element(p) instanceof ExecutableElement e) {
                            String why = nonNull(e);
                            if (why != null)
                                report(r.getExpression(), "'null' is returned by a method whose return type is " + why);
                        }
                    }
                    return super.visitReturn(r, v);
                }

                private void arguments(ExecutableElement e, List<? extends ExpressionTree> args) {
                    List<? extends VariableElement> params = e.getParameters();
                    for (int k = 0; k < args.size() && k < params.size(); k++) {
                        if (e.isVarArgs() && k == params.size() - 1) break;
                        if (!Scan.isNull(args.get(k))) continue;
                        VariableElement p = params.get(k);
                        String why = nonNull(p);
                        if (why != null) {
                            String refusing = NullAnnotations.refusing(p);
                            report(
                                    args.get(k),
                                    refusing != null
                                            ? "Passing 'null' to '" + refusing + "', which throws for it"
                                            : "Passing 'null' argument to parameter '" + p.getSimpleName() + "' " + why
                            );
                        }
                    }
                }

                private void branch(StatementTree st, Set<String> nulls) {
                    if (st == null) return;
                    for (String x : nulls) {
                        IdentifierTree any = identifier(getCurrentPath().getLeaf(), x);
                        if (any == null || !local(s, getCurrentPath(), any)) continue;
                        for (StatementTree t : Scan.statements(st)) {
                            Tree d = Migrations.assigns(t, x) || t instanceof ClassTree ? null : deref(s, t, x);
                            if (d != null) {
                                report(d, npe(s, d));
                                break;
                            }
                            if (Migrations.assigns(t, x)) break;
                        }
                    }
                }

                private void found(Tree d, String x) {
                    if (d == null) return;
                    IdentifierTree id = identifier(getCurrentPath().getLeaf(), x);
                    if (id != null && local(s, getCurrentPath(), id)) report(d, npe(s, d));
                }
            }.run();
            if (s.typed()) followed(s, reported);
        }

        private static boolean silent(Analysis.Kind k) {
            return k == Analysis.Kind.TEST || k == Analysis.Kind.OPTIONAL || k == Analysis.Kind.NUMBER;
        }

        /**
         * Reports what {@link Analysis} finds to be {@code null} on every path.
         */
        private static void followed(Scan s, Set<List<Integer>> reported) {
            for (Analysis a : Bodies.of(s.types(), Analysis.Mode.CERTAIN)) {
                for (Analysis.Event e : a.events()) {
                    boolean outcome = switch (e.kind()) {
                        case CALL, INDEX, LAST_ROUND -> true;
                        default -> false;
                    };
                    if (outcome ? !e.always(true) : silent(e.kind()) || !e.alwaysNull()) continue;
                    Tree at = outcome || e.kind() == Analysis.Kind.DEREFERENCE ? e.tree() : e.operand();
                    String message = switch (e.kind()) {
                        case DEREFERENCE -> npe(s, e.tree());
                        case UNBOXING -> "Unboxing of '" + s.text(at) + "' will produce 'NullPointerException'";
                        case ARGUMENT -> nonNull(e.target()) == null
                                ? null
                                : NullAnnotations.refusing(e.target()) != null
                                        ? "Passing a value that is always null to '"
                                                + NullAnnotations.refusing(e.target()) + "', which throws for it"
                                        : "Passing a value that is always null to parameter '"
                                                + e.target().getSimpleName() + "' " + nonNull(e.target());
                        case RETURN -> nonNull(e.target()) == null
                                ? null
                                : "Always null, but returned by a method whose return type is " + nonNull(e.target());
                        case ASSIGNMENT -> nonNull(e.target()) == null
                                ? null
                                : "Always null, but assigned to '" + e.target().getSimpleName()
                                        + "', which is " + nonNull(e.target());
                        case CALL -> fails(s, e, reported);
                        case INDEX -> "Array index is out of bounds: " + reason(e);
                        case LAST_ROUND -> (e.target() == null
                                ? "Array index is out of bounds"
                                : "The call to '" + e.target().getSimpleName() + "' fails")
                                + " in the last round of the loop: " + e.values().getFirst().why();
                        case TEST, OPTIONAL, NUMBER -> null;
                    };
                    if (message == null || Bodies.expectedToThrow(s.root(), at)) continue;
                    if (reported.add(List.of(s.start(at), s.end(at)))) s.report(at, message);
                }
            }
        }

        /**
         * Why an index is out of bounds, or why it is on the first of the paths if it is for different reasons.
         */
        private static String reason(Analysis.Event e) {
            String why = e.values().getFirst().why();
            return e.values().stream().allMatch(v -> why.equals(v.why())) ? why : "on one path, " + why;
        }

        /**
         * What to say about a call that always fails by its contract because of its arguments; null if it does not, or if
         * the argument was reported or is written as {@code true} or {@code false}, as in {@code assertTrue(false)}.
         */
        private static String fails(Scan s, Analysis.Event e, Set<List<Integer>> reported) {
            String why = e.values().getFirst().why();
            List<? extends ExpressionTree> args = e.tree() instanceof MethodInvocationTree m
                    ? m.getArguments()
                    : ((NewClassTree) e.tree()).getArguments();
            for (ExpressionTree a : args)
                if (why == null && Scan.bool(a) != null || reported.contains(List.of(s.start(a), s.end(a))))
                    return null;
            Element owner = e.target().getEnclosingElement();
            String name = e.target().getKind() == ElementKind.CONSTRUCTOR
                    ? "new " + owner.getSimpleName()
                    : e.target().getSimpleName().toString();
            return "The call to '" + name
                    + "' always fails" + (why == null ? ", according to its method contract" : ": " + why);
        }
    }

    /**
     * The first identifier {@code name} in {@code t}, or null.
     */
    static IdentifierTree identifier(Tree t, String name) {
        IdentifierTree[] found = {null};
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitIdentifier(IdentifierTree i, Void v) {
                if (found[0] == null && i.getName().contentEquals(name)) found[0] = i;
                return null;
            }
        }.scan(t, null);
        return found[0];
    }

    static final class OptionalGetWithoutIsPresent extends Inspection {
        OptionalGetWithoutIsPresent() {
            super(
                    "OptionalGetWithoutIsPresent",
                    "correctness",
                    Types.REQUIRED,
                    "`get()` of an `Optional` (or `getAsInt()` and the like) that no `isPresent()` or `isEmpty()` on "
                            + "the way there"
                            + " checked, so it may throw. `orElseThrow()` says so and is not reported, nor is `get()` "
                            + "on the"
                            + " parameter of a lambda, as in `filter(o -> o.isPresent()).map(o -> o.get())`."
            );
        }

        @Override
        protected void run(Scan s) {
            for (Analysis a : Bodies.of(s.types(), Analysis.Mode.LENIENT)) {
                for (Analysis.Event e : a.events()) {
                    if (e.kind() != Analysis.Kind.OPTIONAL || e.values().stream().allMatch(v -> v.bool() == null))
                        continue;
                    if (Bodies.expectedToThrow(s.root(), e.tree())) continue;
                    s.report(
                            e.tree(),
                            "'" + e.target().getSimpleName() + "()' without a check that the Optional has a value"
                    );
                }
            }
        }
    }

    static final class ConstantValue extends Inspection {
        ConstantValue() {
            super(
                    "ConstantValue",
                    "suspicious",
                    Types.OPTIONAL,
                    "A condition whose outcome is known. A null check of a local variable or parameter: the variable "
                            + "was"
                            + " dereferenced by an earlier statement of the same block, which would have thrown had it"
                            + " been `null`, and nothing assigned it since (`x.f(); if (x != null)`); or it is never"
                            + " assigned after an initializer that cannot be `null` (`new`, a string or array literal,"
                            + " a string concatenation). With types, values are followed through branches, loops, "
                            + "fields"
                            + " and calls, by the contracts of the methods called; nullness annotations alone are not "
                            + "taken as"
                            + " proof, since a check may be there for callers that ignore them. Then also comparisons "
                            + "of integers"
                            + " (`n > 5` after `if (n < 3)`, `b > a` after `if (a < b)`, `list.size() < 0`,"
                            + " `i > n` after `if (i < n) i++;`),"
                            + " questions about strings (`s.equals(\"a\")` where it was asked before or `s` is a "
                            + "constant),"
                            + " and boolean variables, but"
                            + " not those of two constants, which may be settings. Reported only. Also suppressed"
                            + " by `ConstantConditions`."
            );
        }

        @Override
        public Set<String> aliases() {
            return Set.of("ConstantConditions");
        }

        @Override
        protected void run(Scan s) {
            Set<List<Integer>> reported = new HashSet<>();
            new Visitor(s) {
                @Override
                public Void visitBlock(BlockTree b, Void v) {
                    afterDereference(b.getStatements());
                    neverNull(b.getStatements());
                    return super.visitBlock(b, v);
                }

                private void afterDereference(List<? extends StatementTree> stmts) {
                    Set<String> known = new HashSet<>();
                    for (StatementTree t : stmts) {
                        if (t instanceof IfTree i) {
                            for (Tree.Kind op : List.of(Tree.Kind.EQUAL_TO, Tree.Kind.NOT_EQUAL_TO)) {
                                ExpressionTree c = first(i.getCondition());
                                String x = nullTest(c, op);
                                if (x != null && known.contains(x)) always(c, op == Tree.Kind.NOT_EQUAL_TO);
                            }
                        }
                        known.removeIf(x -> Migrations.assigns(t, x));
                        ExpressionTree e = t instanceof ExpressionStatementTree es
                                ? es.getExpression()
                                : t instanceof VariableTree var ? var.getInitializer() : null;
                        if (e == null) continue;
                        for (String x : names(e)) {
                            IdentifierTree id = identifier(e, x);
                            if (deref(s, e, x) != null
                                    && !Migrations.assigns(e, x)
                                    && local(s, new TreePath(getCurrentPath(), t), id))
                                known.add(x);
                        }
                    }
                }

                private void neverNull(List<? extends StatementTree> stmts) {
                    TreePath method = getCurrentPath();
                    while (method != null && !(method.getLeaf() instanceof MethodTree)) method = method.getParentPath();
                    if (method == null) return;
                    for (int k = 0; k < stmts.size(); k++) {
                        if (!(stmts.get(k) instanceof VariableTree var) || !nonNullValue(var.getInitializer()))
                            continue;
                        String x = var.getName().toString();
                        if (Migrations.assigns(method.getLeaf(), x) || count(method.getLeaf(), x) > 1) continue;
                        for (StatementTree t : stmts.subList(k + 1, stmts.size())) {
                            new TreeScanner<Void, Void>() {
                                @Override
                                public Void visitBinary(BinaryTree b, Void v) {
                                    if (x.equals(nullTest(b, Tree.Kind.EQUAL_TO))) always(b, false);
                                    else if (x.equals(nullTest(b, Tree.Kind.NOT_EQUAL_TO))) always(b, true);
                                    return super.visitBinary(b, v);
                                }

                                @Override
                                public Void visitClass(ClassTree c, Void v) {
                                    return Migrations.declared(c).contains(x) ? null : super.visitClass(c, v);
                                }
                            }.scan(t, null);
                        }
                    }
                }

                private void always(ExpressionTree c, boolean value) {
                    if (reported.add(List.of(s.start(c), s.end(c)))) report(s, c, value);
                }
            }.run();
            if (!s.typed()) return;
            for (Analysis a : Bodies.of(s.types(), Analysis.Mode.CERTAIN)) {
                for (Analysis.Event e : a.events()) {
                    if (e.kind() != Analysis.Kind.TEST || !e.always(true) && !e.always(false)) continue;
                    if (reported.add(List.of(s.start(e.tree()), s.end(e.tree())))) report(s, e.tree(), e.always(true));
                }
            }
        }

        private static void report(Scan s, Tree c, boolean value) {
            s.report(c, "Condition '" + s.text(c) + "' is always '" + value + "'");
        }

        /**
         * The operand of {@code c} that runs first: {@code c} itself, or the left of {@code &&} and {@code ||}.
         */
        private static ExpressionTree first(ExpressionTree c) {
            ExpressionTree e = Scan.strip(c);
            while (e instanceof BinaryTree b
                    && (b.getKind() == Tree.Kind.CONDITIONAL_AND || b.getKind() == Tree.Kind.CONDITIONAL_OR))
                e = Scan.strip(b.getLeftOperand());
            return e;
        }

        private static boolean nonNullValue(ExpressionTree init) {
            ExpressionTree e = init == null ? null : Scan.strip(init);
            return e instanceof NewClassTree
                    || e instanceof NewArrayTree
                    || e instanceof LiteralTree l && l.getKind() == Tree.Kind.STRING_LITERAL
                    || e instanceof BinaryTree b
                            && b.getKind() == Tree.Kind.PLUS
                            && (string(b.getLeftOperand()) || string(b.getRightOperand()));
        }

        private static boolean string(ExpressionTree e) {
            ExpressionTree x = Scan.strip(e);
            return x instanceof LiteralTree l && l.getKind() == Tree.Kind.STRING_LITERAL
                    || x instanceof BinaryTree b
                            && b.getKind() == Tree.Kind.PLUS
                            && (string(b.getLeftOperand()) || string(b.getRightOperand()));
        }

        /**
         * How many variables named {@code x} {@code t} declares.
         */
        private static int count(Tree t, String x) {
            int[] n = {0};
            new TreeScanner<Void, Void>() {
                @Override
                public Void visitVariable(VariableTree v, Void p) {
                    if (v.getName().contentEquals(x)) n[0]++;
                    return super.visitVariable(v, p);
                }
            }.scan(t, null);
            return n[0];
        }

        private static Set<String> names(Tree t) {
            Set<String> out = new HashSet<>();
            new TreeScanner<Void, Void>() {
                @Override
                public Void visitIdentifier(IdentifierTree i, Void v) {
                    out.add(i.getName().toString());
                    return null;
                }
            }.scan(t, null);
            return out;
        }
    }
}
