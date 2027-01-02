package dev.jpm.format.inspections;

import com.sun.source.tree.ArrayAccessTree;
import com.sun.source.tree.ArrayTypeTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.BlockTree;
import com.sun.source.tree.BreakTree;
import com.sun.source.tree.CaseLabelTree;
import com.sun.source.tree.CaseTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompoundAssignmentTree;
import com.sun.source.tree.ConstantCaseLabelTree;
import com.sun.source.tree.DefaultCaseLabelTree;
import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.ForLoopTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.IfTree;
import com.sun.source.tree.InstanceOfTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewArrayTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ParameterizedTypeTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.StatementTree;
import com.sun.source.tree.SwitchTree;
import com.sun.source.tree.ThrowTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TypeCastTree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.tree.WildcardTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.TreeScanner;
import dev.jpm.format.Project;
import dev.jpm.format.api.Fix;
import dev.jpm.format.api.TypeInfo;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.TypeParameterElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.IntersectionType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import javax.lang.model.type.WildcardType;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * IntelliJ's inspections that move code to newer Java: pattern variables, {@code switch} expressions, the
 * enhanced {@code for}, the diamond, lambdas, method references and text blocks.
 */
final class Migrations {
    /**
     * How many more checks javac does for one inspection in a file when checking all its changes together fails.
     */
    static final int SINGLE_CHECKS = 16;

    private Migrations() {
    }

    private static final Pattern OBJECT_BOUND = Pattern.compile(
            "\\? extends (?:@[\\w.]+ )*java\\.lang\\.(?:@[\\w.]+ )*Object(?=[,>])"
    );

    static List<Inspection> all() {
        return List.of(
                new PatternVariableCanBeUsed(),
                new EnhancedSwitchMigration(),
                new ForCanBeForeach(),
                new Convert2Diamond(),
                new Convert2Lambda(),
                new Convert2MethodRef(),
                new TextBlockMigration()
        );
    }

    /**
     * One change to check with javac: {@code node} becomes {@code replacement}, which must have the type
     * {@code type} (its {@code toString()}).
     */
    record Change(Tree node, String replacement, String type, Tree report, String message, String description) {
    }

    /**
     * The changes javac confirms: the file with them has no errors, each replacement has the type it should, and a
     * call it is an argument of calls the same method. They are checked together, and when that fails, in halves, down to
     * single ones (at most {@value #SINGLE_CHECKS} checks); a change inside another is checked apart from it.
     */
    static List<Change> confirmed(Scan s, List<Change> changes) {
        return confirmed(s, changes, false);
    }

    /**
     * As {@link #confirmed(Scan, List)}; with {@code sameCall}, each node is a call, and its replacement calls the same
     * method or constructor with the same types for its parameters: they decide the type of an array of variable arguments, and what a
     * lambda that is passed calls.
     */
    static List<Change> confirmed(Scan s, List<Change> changes, boolean sameCall) {
        List<Change> left = new ArrayList<>(changes);
        left.sort(Comparator.comparingInt((Change c) -> s.start(c.node())).thenComparingInt(c -> -s.end(c.node())));
        List<Change> out = new ArrayList<>();
        int[] checks = {SINGLE_CHECKS + 1};
        while (!left.isEmpty() && checks[0] > 0) {
            List<Change> apart = new ArrayList<>(), inside = new ArrayList<>();
            int end = -1;
            for (Change c : left) {
                if (s.start(c.node()) < end) {
                    inside.add(c);
                    continue;
                }
                apart.add(c);
                end = s.end(c.node());
            }
            confirm(s, apart, sameCall, checks, out);
            left = inside;
        }
        out.sort(Comparator.comparingInt(c -> s.start(c.node())));
        return out;
    }

    /**
     * Adds those of {@code changes} that javac confirms to {@code out}, in at most {@code checks[0]} checks.
     */
    private static void confirm(Scan s, List<Change> changes, boolean sameCall, int[] checks, List<Change> out) {
        if (changes.isEmpty() || checks[0]-- <= 0) return;
        if (sameMeaning(s, changes, sameCall)) {
            out.addAll(changes);
        } else if (changes.size() > 1) {
            int half = changes.size() / 2;
            confirm(s, changes.subList(0, half), sameCall, checks, out);
            confirm(s, changes.subList(half, changes.size()), sameCall, checks, out);
        }
    }

    private static boolean sameMeaning(Scan s, List<Change> changes, boolean sameCall) {
        List<Fix.Edit> edits = new ArrayList<>();
        for (Change c : changes) edits.add(new Fix.Edit(s.start(c.node()), s.end(c.node()), c.replacement()));
        Project.Checked checked = s.check(Fix.apply(s.source(), edits));
        if (checked == null || checked.errors()) return false;
        TypeInfo after = checked.types();
        int delta = 0;
        for (Change c : changes) {
            int start = s.start(c.node()) + delta;
            delta += c.replacement().length() - (s.end(c.node()) - s.start(c.node()));
            TreePath p = find(after, start, start + c.replacement().length());
            if (p == null) return false;
            TypeMirror t = after.typeOf(p.getLeaf());
            if (t == null || !unbounded(t.toString()).equals(unbounded(c.type()))) return false;
            TreePath before = TreePath.getPath(s.root(), c.node());
            if (before == null || sameCall && !sameCall(s, before, after, p)) return false;
            Tree call = before.getParentPath().getLeaf();
            if ((call instanceof MethodInvocationTree || call instanceof NewClassTree)
                    && !same(s.element(before.getParentPath()), after.trees().getElement(p.getParentPath())))
                return false;
        }
        return true;
    }

    /**
     * The type {@code type} with {@code ? extends Object}, which javac infers for {@code ?}, written as that: they are the same.
     */
    private static String unbounded(String type) {
        return OBJECT_BOUND.matcher(type).replaceAll("?");
    }

    private static boolean sameCall(Scan s, TreePath before, TypeInfo after, TreePath p) {
        if (before.getLeaf() instanceof NewClassTree)
            return s.element(before) instanceof ExecutableElement was
                    && after.trees().getElement(p) instanceof ExecutableElement is
                    && was.getTypeParameters().isEmpty()
                    && parameterTypes(was).equals(parameterTypes(is));
        if (!same(s.element(before), after.trees().getElement(p))) return false;
        if (!(before.getLeaf() instanceof MethodInvocationTree was)
                || !(p.getLeaf() instanceof MethodInvocationTree is))
            return true;
        TypeMirror a = s.type(was.getMethodSelect()), b = after.typeOf(is.getMethodSelect());
        return a != null && b != null && unbounded(a.toString()).equals(unbounded(b.toString()));
    }

    /**
     * The declared types of {@code x}'s parameters. javac gives a constructor that is called with the diamond the type
     * parameters of its class, so its {@code toString()} is another.
     */
    private static List<String> parameterTypes(ExecutableElement x) {
        return x.getParameters().stream().map(p -> p.asType().toString()).toList();
    }

    private static boolean same(Element was, Element is) {
        return was != null && is != null && was.toString().equals(is.toString());
    }

    /**
     * The outermost expression of {@code ti} that spans exactly {@code [start, end)}.
     */
    private static TreePath find(TypeInfo ti, int start, int end) {
        TreePath[] found = {null};
        new TreePathScanner<Void, Void>() {
            @Override
            public Void scan(Tree t, Void v) {
                if (t == null || found[0] != null) return null;
                long s = ti.trees().getSourcePositions().getStartPosition(ti.tree(), t);
                long e = ti.trees().getSourcePositions().getEndPosition(ti.tree(), t);
                if (s == start && e == end && t instanceof ExpressionTree) {
                    found[0] = new TreePath(getCurrentPath(), t);
                    return null;
                }
                if (s >= 0 && e >= 0 && (e < start || s > end)) return null;
                return super.scan(t, v);
            }
        }.scan(ti.tree(), null);
        return found[0];
    }

    static void report(Scan s, Change c) {
        s.report(c.report(), c.message(), s.replace(c.description(), c.node(), c.replacement()));
    }

    /**
     * The indentation of the line {@code offset} is on.
     */
    static String indent(String src, int offset) {
        int ls = src.lastIndexOf('\n', offset - 1) + 1;
        int k = ls;
        while (k < src.length() && (src.charAt(k) == ' ' || src.charAt(k) == '\t')) k++;
        return src.substring(ls, k);
    }

    /**
     * Deletes {@code [start, end)}, with its line when nothing else is on it.
     */
    static Fix.Edit deleteLine(String src, int start, int end) {
        int ls = src.lastIndexOf('\n', start - 1) + 1;
        int le = end;
        while (le < src.length() && (src.charAt(le) == ' ' || src.charAt(le) == '\t')) le++;
        if (src.substring(ls, start).isBlank() && (le == src.length() || src.charAt(le) == '\n')) {
            return new Fix.Edit(ls, Math.min(src.length(), le + 1), "");
        }
        return new Fix.Edit(start, end, "");
    }

    /**
     * Where a variable's name is written, after its type.
     */
    static int nameAt(Scan s, VariableTree v) {
        String name = v.getName().toString();
        int from = v.getType() != null && s.end(v.getType()) > s.start(v) ? s.end(v.getType()) : s.start(v);
        int to = Math.max(s.end(v), from);
        int i = from;
        String src = s.source();
        while ((i = src.indexOf(name, i)) >= 0 && i < to) {
            boolean before = i == 0 || !Character.isJavaIdentifierPart(src.charAt(i - 1));
            boolean after = i + name.length() >= src.length()
                    || !Character.isJavaIdentifierPart(src.charAt(i + name.length()));
            if (before && after) return i;
            i += name.length();
        }
        return s.start(v);
    }

    /**
     * True if {@code name} is assigned, compound-assigned, incremented or decremented in {@code t}.
     */
    static boolean assigns(Tree t, String name) {
        boolean[] found = {false};
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitAssignment(AssignmentTree a, Void v) {
                check(a.getVariable());
                return super.visitAssignment(a, v);
            }

            @Override
            public Void visitCompoundAssignment(CompoundAssignmentTree a, Void v) {
                check(a.getVariable());
                return super.visitCompoundAssignment(a, v);
            }

            @Override
            public Void visitUnary(UnaryTree u, Void v) {
                switch (u.getKind()) {
                    case PREFIX_INCREMENT, PREFIX_DECREMENT, POSTFIX_INCREMENT, POSTFIX_DECREMENT -> check(
                            u.getExpression()
                    );
                    default -> {
                    }
                }
                return super.visitUnary(u, v);
            }

            private void check(ExpressionTree e) {
                if (Scan.strip(e) instanceof IdentifierTree i && i.getName().contentEquals(name)) found[0] = true;
            }
        }.scan(t, null);
        return found[0];
    }

    /**
     * True if the identifier {@code name} appears in {@code t}.
     */
    static boolean mentions(Tree t, String name) {
        boolean[] found = {false};
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitIdentifier(IdentifierTree i, Void v) {
                if (i.getName().contentEquals(name)) found[0] = true;
                return null;
            }
        }.scan(t, null);
        return found[0];
    }

    /**
     * The names of the variables declared in {@code t}.
     */
    static Set<String> declared(Tree t) {
        Set<String> out = new HashSet<>();
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitVariable(VariableTree v, Void p) {
                out.add(v.getName().toString());
                return super.visitVariable(v, p);
            }
        }.scan(t, null);
        return out;
    }

    /**
     * The method, lambda or initializer around {@code path}, or the class at the top.
     */
    static Tree enclosingBody(TreePath path) {
        for (TreePath p = path; p != null; p = p.getParentPath()) {
            Tree t = p.getLeaf();
            if (t instanceof MethodTree || t instanceof ClassTree) return t;
            if (t instanceof BlockTree
                    && p.getParentPath() != null
                    && p.getParentPath().getLeaf() instanceof ClassTree)
                return t;
        }
        return path.getCompilationUnit();
    }

    static final class PatternVariableCanBeUsed extends Inspection {
        PatternVariableCanBeUsed() {
            super(
                    "PatternVariableCanBeUsed",
                    "style",
                    Types.NONE,
                    "`if (o instanceof String) { String s = (String) o; ... }`, where `s` can be a pattern variable:"
                            + " `if (o instanceof String s)`. Only when `o` is a name that the `if` never assigns, the"
                            + " cast is to the same type as the test, and no other variable in the method has the name."
                            + " The fix moves the name into the test and deletes the declaration."
            );
        }

        @Override
        public int since() {
            return 16;
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitIf(IfTree t, Void v) {
                    if (t.getThenStatement() instanceof BlockTree then) {
                        for (InstanceOfTree io : tests(t.getCondition())) {
                            check(t, io, then);
                        }
                    }
                    return super.visitIf(t, v);
                }

                private void check(IfTree t, InstanceOfTree io, BlockTree then) {
                    if (io.getPattern() != null || !(Scan.strip(io.getExpression()) instanceof IdentifierTree id))
                        return;
                    String tested = id.getName().toString();
                    if (assigns(then, tested) || assigns(t.getCondition(), tested)) return;
                    List<? extends StatementTree> st = then.getStatements();
                    for (int k = 0; k < st.size(); k++) {
                        if (!(st.get(k) instanceof VariableTree var) || var.getInitializer() == null) continue;
                        if (!(Scan.strip(var.getInitializer()) instanceof TypeCastTree cast)
                                || !(Scan.strip(cast.getExpression()) instanceof IdentifierTree castOf)
                                || !castOf.getName().contentEquals(tested)
                                || !Scan.same(cast.getType(), io.getType())
                                || !Scan.same(var.getType(), cast.getType())
                                || !var.getModifiers().getAnnotations().isEmpty()
                                || s.hasComment(var)) {
                            continue;
                        }
                        String name = var.getName().toString();
                        Tree body = enclosingBody(getCurrentPath());
                        if (countDeclared(body, name) != 1 || mentions(t.getCondition(), name)) return;
                        for (int j = 0; j < k; j++)
                            if (mentions(st.get(j), name)) return;
                        String mods = var.getModifiers().getFlags().contains(Modifier.FINAL) ? "final " : "";
                        List<Fix.Edit> edits = new ArrayList<>();
                        if (!mods.isEmpty())
                            edits.add(new Fix.Edit(s.start(io.getType()), s.start(io.getType()), mods));
                        edits.add(new Fix.Edit(s.end(io.getType()), s.end(io.getType()), " " + name));
                        edits.add(deleteLine(s.source(), s.start(var), s.end(var)));
                        int at = nameAt(s, var);
                        s.report(
                                at,
                                at + name.length(),
                                "Variable '" + name + "' can be replaced with a pattern variable",
                                new Fix("Use a pattern variable", edits)
                        );
                        return;
                    }
                }
            }.run();
        }

        private static int countDeclared(Tree body, String name) {
            int[] n = {0};
            new TreeScanner<Void, Void>() {
                @Override
                public Void visitVariable(VariableTree v, Void p) {
                    if (v.getName().contentEquals(name)) n[0]++;
                    return super.visitVariable(v, p);
                }

                @Override
                public Void visitInstanceOf(InstanceOfTree i, Void p) {
                    if (i.getPattern() != null && i.getPattern().toString().matches(".*\\b" + name + "\\b.*")) n[0]++;
                    return super.visitInstanceOf(i, p);
                }
            }.scan(body, null);
            return n[0];
        }

        /**
         * The type tests that decide whether {@code c} is true: {@code c} itself, or the operands of an {@code &&}.
         */
        private static List<InstanceOfTree> tests(ExpressionTree c) {
            c = Scan.strip(c);
            if (c instanceof InstanceOfTree i) return List.of(i);
            if (c instanceof BinaryTree b && b.getKind() == Tree.Kind.CONDITIONAL_AND) {
                List<InstanceOfTree> out = new ArrayList<>(tests(b.getLeftOperand()));
                out.addAll(tests(b.getRightOperand()));
                return out;
            }
            return List.of();
        }
    }

    static final class EnhancedSwitchMigration extends Inspection {
        EnhancedSwitchMigration() {
            super(
                    "EnhancedSwitchMigration",
                    "style",
                    Types.NONE,
                    "A `switch` statement with `case ...:` labels whose cases all return a value, or all assign one"
                            + " variable and `break`, and that has a `default`: it can be a `switch` expression with"
                            + " `->` cases, `return switch (x) { case A -> 1; default -> 2; };`. Cases that only"
                            + " `throw` are kept as they are; cases that fall through, have more statements, patterns "
                            + "or"
                            + " guards, and switches with comments are left alone. The fix rewrites it."
            );
        }

        /**
         * The labels of one group of cases and the statements they run.
         */
        private record Group(List<String> labels, boolean isDefault, List<? extends StatementTree> statements) {
        }

        @Override
        public int since() {
            return 14;
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitSwitch(SwitchTree sw, Void v) {
                    check(sw);
                    return super.visitSwitch(sw, v);
                }

                private void check(SwitchTree sw) {
                    if (sw.getCases().isEmpty() || s.hasComment(sw)) return;
                    List<Group> groups = new ArrayList<>();
                    List<String> labels = new ArrayList<>();
                    boolean isDefault = false;
                    for (CaseTree c : sw.getCases()) {
                        if (c.getCaseKind() != CaseTree.CaseKind.STATEMENT || c.getGuard() != null) return;
                        for (CaseLabelTree l : c.getLabels()) {
                            if (l instanceof DefaultCaseLabelTree) isDefault = true;
                            else if (l instanceof ConstantCaseLabelTree k
                                    && !Scan.isNull(k.getConstantExpression())) {
                                labels.add(s.text(k.getConstantExpression()));
                            } else return;
                        }
                        if (c.getStatements() == null || c.getStatements().isEmpty()) continue;
                        groups.add(new Group(labels, isDefault, c.getStatements()));
                        labels = new ArrayList<>();
                        isDefault = false;
                    }
                    if (!labels.isEmpty() || isDefault || groups.stream().noneMatch(Group::isDefault)) return;
                    String target = target(groups);
                    if (target == null) return;
                    String src = s.source();
                    int brace = src.indexOf('{', s.end(sw.getExpression()));
                    if (brace < 0) return;
                    String head = src.substring(s.start(sw), brace).stripTrailing();
                    String base = indent(src, s.start(sw));
                    String inner = indent(src, s.start(sw.getCases().getFirst()));
                    if (inner.length() <= base.length()) inner = base + "    ";
                    StringBuilder sb = new StringBuilder(target.isEmpty() ? "return " : target + " = ")
                            .append(head)
                            .append(" {\n");
                    for (Group g : groups) {
                        sb.append(inner)
                                .append(g.isDefault() ? "default" : "case " + String.join(", ", g.labels()))
                                .append(" -> ");
                        StatementTree first = g.statements().getFirst();
                        switch (first) {
                            case ThrowTree th -> sb.append(s.text(th).strip());
                            case ReturnTree r -> sb.append(s.text(r.getExpression())).append(';');
                            case ExpressionStatementTree e when e.getExpression() instanceof AssignmentTree a ->
                                    sb.append(s.text(a.getExpression())).append(';');
                            default -> {
                                return;
                            }
                        }
                        if (sb.charAt(sb.length() - 1) != ';') sb.append(';');
                        sb.append('\n');
                    }
                    sb.append(base).append("};");
                    int at = s.start(sw);
                    String what = target.isEmpty() ? "'return switch'" : "'" + target + " = switch'";
                    s.report(
                            at,
                            at + "switch".length(),
                            "'switch' statement can be " + what + " with '->' cases",
                            Fix.replace("Use a switch expression", s.start(sw), s.end(sw), sb.toString())
                    );
                }
            }.run();
        }

        /**
         * {@code ""} if every group returns a value (or throws), the variable's name if every group assigns it and
         * then breaks (the last one may end without {@code break}), or null.
         */
        private static String target(List<Group> groups) {
            String target = null;
            boolean any = false;
            for (int k = 0; k < groups.size(); k++) {
                List<? extends StatementTree> st = groups.get(k).statements();
                StatementTree first = st.getFirst();
                if (first instanceof ThrowTree && st.size() == 1) continue;
                String t;
                if (first instanceof ReturnTree r && r.getExpression() != null && st.size() == 1) {
                    t = "";
                } else if (first instanceof ExpressionStatementTree e
                        && e.getExpression() instanceof AssignmentTree a
                        && Scan.strip(a.getVariable()) instanceof IdentifierTree id
                        && (st.size() == 2 && st.get(1) instanceof BreakTree b && b.getLabel() == null
                                || st.size() == 1 && k == groups.size() - 1)) {
                    t = id.getName().toString();
                } else {
                    return null;
                }
                if (target != null && !target.equals(t)) return null;
                target = t;
                any = true;
            }
            return any ? target : null;
        }
    }

    static final class ForCanBeForeach extends Inspection {
        ForCanBeForeach() {
            super(
                    "ForCanBeForeach",
                    "style",
                    Types.OPTIONAL,
                    "`for (int i = 0; i < a.length; i++)` whose body only reads `a[i]` (or, with types, a `List`'s"
                            + " `list.get(i)`), never assigns `i`, `a` or an element of `a`, and does not use `i`"
                            + " otherwise: an enhanced `for`, `for (T x : a)`. The fix rewrites the loop."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitForLoop(ForLoopTree f, Void v) {
                    check(f);
                    return super.visitForLoop(f, v);
                }

                private void check(ForLoopTree f) {
                    if (f.getInitializer().size() != 1
                            || !(f.getInitializer().getFirst() instanceof VariableTree init)
                            || Scan.integer(init.getInitializer()) == null
                            || Scan.integer(init.getInitializer()) != 0
                            || f.getUpdate().size() != 1
                            || f.getCondition() == null
                            || f.getStatement() == null) {
                        return;
                    }
                    String i = init.getName().toString();
                    if (!increments(f.getUpdate().getFirst().getExpression(), i)) return;
                    ExpressionTree bound = bound(f.getCondition(), i);
                    if (bound == null) return;
                    ExpressionTree coll;
                    boolean array;
                    if (bound instanceof MemberSelectTree m && m.getIdentifier().contentEquals("length")) {
                        coll = m.getExpression();
                        array = true;
                    } else if (Scan.strip(bound) instanceof MethodInvocationTree m && Scan.calls(m, "size", 0)) {
                        coll = Scan.receiver(m);
                        array = false;
                        if (coll == null || !s.typed() || !s.isA(coll, "java.util.List")) return;
                    } else {
                        return;
                    }
                    if (!(Scan.strip(coll) instanceof IdentifierTree collId)) return;
                    String name = collId.getName().toString();
                    StatementTree body = f.getStatement();
                    if (assigns(body, i) || assigns(body, name) || writesElement(body, name)) return;
                    List<Tree> uses = new ArrayList<>();
                    boolean[] other = {false};
                    new TreeScanner<Void, Void>() {
                        @Override
                        public Void visitArrayAccess(ArrayAccessTree a, Void v) {
                            if (array && isIndex(a.getExpression(), a.getIndex())) {
                                uses.add(a);
                                return null;
                            }
                            return super.visitArrayAccess(a, v);
                        }

                        @Override
                        public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                            if (!array
                                    && Scan.calls(m, "get", 1)
                                    && Scan.receiver(m) != null
                                    && isIndex(Scan.receiver(m), m.getArguments().getFirst())) {
                                uses.add(m);
                                return null;
                            }
                            return super.visitMethodInvocation(m, v);
                        }

                        @Override
                        public Void visitIdentifier(IdentifierTree id, Void v) {
                            if (id.getName().contentEquals(i) || id.getName().contentEquals(name)) other[0] = true;
                            return null;
                        }

                        private boolean isIndex(ExpressionTree on, ExpressionTree index) {
                            return same(on)
                                    && Scan.strip(index) instanceof IdentifierTree x
                                    && x.getName().contentEquals(i);
                        }

                        private boolean same(ExpressionTree on) {
                            return Scan.same(on, coll);
                        }
                    }.scan(body, null);
                    if (uses.isEmpty() || other[0] || s.hasComment(f) && commentInHeader(f)) return;
                    String element = elementName(name, enclosingBody(getCurrentPath()));
                    if (element == null) return;
                    String type = elementType(coll, name, uses.getFirst(), array);
                    String src = s.source();
                    int close = src.lastIndexOf(')', s.start(body));
                    if (close < s.start(f)) return;
                    List<Fix.Edit> edits = new ArrayList<>();
                    edits.add(new Fix.Edit(
                            s.start(f),
                            close + 1,
                            "for (" + type + " " + element + " : " + s.text(coll) + ")"
                    ));
                    for (Tree u : uses) edits.add(new Fix.Edit(s.start(u), s.end(u), element));
                    int at = s.start(f);
                    s.report(
                            at,
                            at + "for".length(),
                            "'for' loop can be replaced with enhanced 'for'",
                            new Fix("Use an enhanced for", edits)
                    );
                }

                private boolean commentInHeader(ForLoopTree f) {
                    int end = s.start(f.getStatement());
                    return s.comments().stream().anyMatch(c -> c.start() >= s.start(f) && c.end() <= end);
                }

                /**
                 * The element's type as the collection's only declaration in the file writes it, its primitive or
                 * {@code java.lang} type, or {@code var}.
                 */
                private String elementType(ExpressionTree coll, String name, Tree use, boolean array) {
                    VariableTree decl = onlyDeclaration(s.root(), name);
                    if (decl != null
                            && (!s.typed()
                                    || Objects.equals(String.valueOf(s.type(decl)), String.valueOf(s.type(coll))))) {
                        Tree t = decl.getType();
                        if (array && t instanceof ArrayTypeTree at) return s.text(at.getType());
                        if (!array
                                && t instanceof ParameterizedTypeTree p
                                && p.getTypeArguments().size() == 1
                                && !(p.getTypeArguments().getFirst() instanceof WildcardTree)) {
                            return s.text(p.getTypeArguments().getFirst());
                        }
                    }
                    TypeMirror t = s.type(use);
                    if (t == null) return "var";
                    if (t.getKind().isPrimitive()) return t.toString();
                    if (t instanceof DeclaredType d
                            && d.getTypeArguments().isEmpty()
                            && d.asElement() instanceof TypeElement te
                            && te.getQualifiedName().toString().equals("java.lang." + te.getSimpleName())) {
                        return te.getSimpleName().toString();
                    }
                    return "var";
                }
            }.run();
        }

        private static VariableTree onlyDeclaration(Tree root, String name) {
            List<VariableTree> found = new ArrayList<>();
            new TreeScanner<Void, Void>() {
                @Override
                public Void visitVariable(VariableTree v, Void p) {
                    if (v.getName().contentEquals(name)) found.add(v);
                    return super.visitVariable(v, p);
                }
            }.scan(root, null);
            return found.size() == 1 ? found.getFirst() : null;
        }

        static boolean increments(ExpressionTree e, String i) {
            e = Scan.strip(e);
            if (e instanceof UnaryTree u
                    && (u.getKind() == Tree.Kind.POSTFIX_INCREMENT || u.getKind() == Tree.Kind.PREFIX_INCREMENT)) {
                return Scan.strip(u.getExpression()) instanceof IdentifierTree id && id.getName().contentEquals(i);
            }
            return e instanceof CompoundAssignmentTree c
                    && c.getKind() == Tree.Kind.PLUS_ASSIGNMENT
                    && Scan.strip(c.getVariable()) instanceof IdentifierTree id
                    && id.getName().contentEquals(i)
                    && Objects.equals(Scan.integer(c.getExpression()), 1L);
        }

        /**
         * {@code n} in {@code i < n} or {@code n > i}, or null.
         */
        private static ExpressionTree bound(ExpressionTree c, String i) {
            if (!(Scan.strip(c) instanceof BinaryTree b)) return null;
            ExpressionTree l = Scan.strip(b.getLeftOperand()), r = Scan.strip(b.getRightOperand());
            if (b.getKind() == Tree.Kind.LESS_THAN && l instanceof IdentifierTree id && id.getName().contentEquals(i))
                return r;
            if (b.getKind() == Tree.Kind.GREATER_THAN
                    && r instanceof IdentifierTree id
                    && id.getName().contentEquals(i))
                return l;
            return null;
        }

        private static boolean writesElement(Tree body, String name) {
            boolean[] found = {false};
            new TreeScanner<Void, Void>() {
                @Override
                public Void visitAssignment(AssignmentTree a, Void v) {
                    check(a.getVariable());
                    return super.visitAssignment(a, v);
                }

                @Override
                public Void visitCompoundAssignment(CompoundAssignmentTree a, Void v) {
                    check(a.getVariable());
                    return super.visitCompoundAssignment(a, v);
                }

                @Override
                public Void visitUnary(UnaryTree u, Void v) {
                    check(u.getExpression());
                    return super.visitUnary(u, v);
                }

                private void check(ExpressionTree e) {
                    if (Scan.strip(e) instanceof ArrayAccessTree a && mentions(a.getExpression(), name))
                        found[0] = true;
                }
            }.scan(body, null);
            return found[0];
        }

        /**
         * A name for the element of {@code coll} that no variable in {@code scope} has: the singular of a plural
         * name, or {@code element}.
         */
        private static String elementName(String coll, Tree scope) {
            Set<String> taken = declared(scope);
            List<String> options = new ArrayList<>();
            if (coll.length() > 1 && coll.endsWith("s") && !coll.endsWith("ss"))
                options.add(coll.substring(0, coll.length() - 1));
            options.add("element");
            options.add("item");
            for (String o : options)
                if (!taken.contains(o) && !mentions(scope, o)) return o;
            return null;
        }
    }

    static final class Convert2Diamond extends Inspection {
        Convert2Diamond() {
            super(
                    "Convert2Diamond",
                    "style",
                    Types.OPTIONAL,
                    "`new ArrayList<String>()` where the diamond, `new ArrayList<>()`, infers the same type arguments."
                            + " With types, javac confirms it for any `new` with type arguments, and that it calls the"
                            + " same constructor; without, only a variable's initializer that names the variable's own"
                            + " type with the same arguments, with a fix if nothing is passed to the constructor. The"
                            + " fix replaces the arguments with `<>`, and `jpm format` applies it without"
                            + " `linter.quickFix`."
            );
        }

        @Override
        public int since() {
            return 7;
        }

        @Override
        protected void run(Scan s) {
            List<Change> changes = new ArrayList<>();
            new Visitor(s) {
                @Override
                public Void visitNewClass(NewClassTree nc, Void v) {
                    check(nc);
                    return super.visitNewClass(nc, v);
                }

                private void check(NewClassTree nc) {
                    if (!(nc.getIdentifier() instanceof ParameterizedTypeTree p)
                            || p.getTypeArguments().isEmpty()
                            || nc.getClassBody() != null
                            || !nc.getTypeArguments().isEmpty()
                            || nc.getEnclosingExpression() != null
                            || s.text(p).contains("@")
                            || s.hasComment(p)) {
                        return;
                    }
                    String src = s.source();
                    String text = src.substring(s.start(nc), s.end(p.getType()))
                            + "<>" + src.substring(s.end(p), s.end(nc));
                    Change c = new Change(
                            nc,
                            text,
                            null,
                            p,
                            "Explicit type arguments can be replaced with <>",
                            "Use the diamond"
                    );
                    if (!s.typed()) {
                        if (parent() instanceof VariableTree var
                                && var.getInitializer() == nc
                                && Scan.same(var.getType(), p)) {
                            if (nc.getArguments().isEmpty()) report(s, c);
                            else s.report(p, c.message());
                        }
                        return;
                    }
                    TypeMirror t = s.type(nc);
                    if (t != null && !(standalone(nc) && loses(s, nc, t)))
                        changes.add(new Change(nc, text, t.toString(), p, c.message(), c.description()));
                }

                /**
                 * True where nothing expects a type of {@code nc}: the initializer of a {@code var}, and what a member is
                 * selected from.
                 */
                private boolean standalone(NewClassTree nc) {
                    if (parent() instanceof MemberSelectTree) return true;
                    return parent() instanceof VariableTree var
                            && var.getInitializer() == nc
                            && s.source().substring(s.start(var), s.start(nc)).matches(
                                    "(?s).*\\bvar\\s+" + Pattern.quote(var.getName().toString()) + "\\s*=\\s*"
                            );
                }
            }.run();
            for (Change c : confirmed(s, changes, true)) report(s, c);
        }

        /**
         * True if the diamond surely infers another type than {@code t} for {@code nc}, where nothing expects one: a type
         * parameter that no parameter of the constructor and no bound mentions becomes its bound, {@code Object} mostly. This
         * spares javac the question for {@code var names = new ArrayList<String>()}, which it would have to answer for each
         * alone, as one such change fails all.
         */
        private static boolean loses(Scan s, NewClassTree nc, TypeMirror t) {
            if (!(t instanceof DeclaredType d)
                    || !(d.asElement() instanceof TypeElement te)
                    || !(s.element(nc) instanceof ExecutableElement constructor)
                    || !constructor.getTypeParameters().isEmpty()) {
                return false;
            }
            List<TypeMirror> known = new ArrayList<>();
            for (var p : constructor.getParameters()) known.add(p.asType());
            for (var p : te.getTypeParameters()) known.addAll(p.getBounds());
            for (int i = 0; i < Math.min(te.getTypeParameters().size(), d.getTypeArguments().size()); i++) {
                TypeParameterElement p = te.getTypeParameters().get(i);
                if (p.getBounds().size() != 1
                        || te.getTypeParameters().stream().anyMatch(q -> mentions(p.getBounds().getFirst(), q))
                        || known.stream().anyMatch(k -> mentions(k, p))) {
                    continue;
                }
                if (!s.typeUtils().isSameType(d.getTypeArguments().get(i), p.getBounds().getFirst())) return true;
            }
            return false;
        }

        private static boolean mentions(TypeMirror t, TypeParameterElement p) {
            return switch (t) {
                case TypeVariable v -> v.asElement().equals(p);
                case ArrayType a -> mentions(a.getComponentType(), p);
                case WildcardType w -> w.getExtendsBound() != null && mentions(w.getExtendsBound(), p)
                        || w.getSuperBound() != null && mentions(w.getSuperBound(), p);
                case DeclaredType d -> mentions(d.getEnclosingType(), p)
                        || d.getTypeArguments().stream().anyMatch(a -> mentions(a, p));
                case IntersectionType i -> i.getBounds().stream().anyMatch(b -> mentions(b, p));
                default -> false;
            };
        }
    }

    /**
     * The one abstract method of a functional interface, or null.
     */
    static ExecutableElement functionalMethod(Scan s, TypeElement te) {
        if (te.getKind() != ElementKind.INTERFACE) return null;
        ExecutableElement found = null;
        for (Element e : s.elementUtils().getAllMembers(te)) {
            if (!(e instanceof ExecutableElement m) || !m.getModifiers().contains(Modifier.ABSTRACT)) continue;
            if (objectMethod(m)) continue;
            if (found != null
                    && !s.elementUtils().overrides(found, m, te)
                    && !s.elementUtils().overrides(m, found, te))
                return null;
            if (found == null) found = m;
        }
        return found;
    }

    private static final Set<String> OBJECT_METHODS = Set.of(
            "equals", "hashCode", "toString", "getClass", "notify", "notifyAll", "wait", "clone", "finalize"
    );

    private static boolean objectMethod(ExecutableElement m) {
        String n = m.getSimpleName().toString();
        return n.equals("equals") && m.getParameters().size() == 1
                || (n.equals("hashCode") || n.equals("toString")) && m.getParameters().isEmpty();
    }

    static final class Convert2Lambda extends Inspection {
        Convert2Lambda() {
            super(
                    "Convert2Lambda",
                    "style",
                    Types.REQUIRED,
                    "An anonymous class of a functional interface whose only member is the method it implements, and"
                            + " whose body does not use `this`, `super` or the members of the class it would no longer"
                            + " be in: a lambda. javac confirms that the lambda has the same type and that a call it is"
                            + " passed to calls the same method. The fix rewrites it."
            );
        }

        @Override
        public int since() {
            return 8;
        }

        @Override
        protected void run(Scan s) {
            List<Change> changes = new ArrayList<>();
            new Visitor(s) {
                @Override
                public Void visitNewClass(NewClassTree nc, Void v) {
                    check(nc);
                    return super.visitNewClass(nc, v);
                }

                private void check(NewClassTree nc) {
                    ClassTree body = nc.getClassBody();
                    if (body == null || !nc.getArguments().isEmpty() || nc.getEnclosingExpression() != null) return;
                    if (nc.getIdentifier() instanceof ParameterizedTypeTree p && p.getTypeArguments().isEmpty()) return;
                    MethodTree method = null;
                    for (Tree m : body.getMembers()) {
                        if (m instanceof MethodTree mt && mt.getName().contentEquals("<init>")) continue;
                        if (method != null || !(m instanceof MethodTree mt)) return;
                        method = mt;
                    }
                    if (method == null || method.getBody() == null || !method.getTypeParameters().isEmpty()) return;
                    for (var a : method.getModifiers().getAnnotations())
                        if (!Scan.simpleName(a.getAnnotationType()).equals("Override")) return;
                    if (!(s.element(nc.getIdentifier()) instanceof TypeElement te)) return;
                    ExecutableElement fm = functionalMethod(s, te);
                    if (fm == null || !fm.getSimpleName().contentEquals(method.getName())) return;
                    int bs = s.start(method.getBody()), be = s.end(method.getBody());
                    for (var c : s.comments())
                        if (c.start() >= s.start(nc) && c.end() <= s.end(nc) && (c.start() < bs || c.end() > be))
                            return;
                    Set<String> members = new HashSet<>(OBJECT_METHODS);
                    for (Element e : s.elementUtils().getAllMembers(te)) members.add(e.getSimpleName().toString());
                    if (usesOwnMembers(method.getBody(), members)) return;
                    TypeMirror t = s.type(nc.getIdentifier());
                    if (t == null) return;
                    List<String> params = new ArrayList<>();
                    for (VariableTree p : method.getParameters()) params.add(p.getName().toString());
                    String head = params.size() == 1 ? params.getFirst() : "(" + String.join(", ", params) + ")";
                    String text = head + " -> " + lambdaBody(s, method.getBody());
                    changes.add(new Change(
                            nc,
                            text,
                            t.toString(),
                            nc.getIdentifier(),
                            "Anonymous " + te.getSimpleName() + " can be replaced with a lambda",
                            "Replace with a lambda"
                    ));
                }
            }.run();
            for (Change c : confirmed(s, changes)) report(s, c);
        }

        private static boolean usesOwnMembers(Tree body, Set<String> members) {
            boolean[] found = {false};
            new TreeScanner<Void, Void>() {
                @Override
                public Void visitIdentifier(IdentifierTree i, Void v) {
                    String n = i.getName().toString();
                    if (n.equals("this") || n.equals("super") || members.contains(n)) found[0] = true;
                    return null;
                }

                @Override
                public Void visitClass(ClassTree c, Void v) {
                    found[0] = true;
                    return null;
                }
            }.scan(body, null);
            return found[0];
        }
    }

    /**
     * A lambda's body for a method body: the expression of a lone {@code return} or expression statement, or the
     * block.
     */
    static String lambdaBody(Scan s, BlockTree b) {
        if (b.getStatements().size() == 1 && !s.hasComment(b)) {
            StatementTree only = b.getStatements().getFirst();
            if (only instanceof ReturnTree r && r.getExpression() != null) return s.text(r.getExpression());
            if (only instanceof ExpressionStatementTree e) return s.text(e.getExpression());
        }
        return s.text(b);
    }

    static final class Convert2MethodRef extends Inspection {
        Convert2MethodRef() {
            super(
                    "Convert2MethodRef",
                    "style",
                    Types.REQUIRED,
                    "A lambda that only calls one method or constructor with its parameters, in order: a method"
                            + " reference, `x -> foo(x)` as `this::foo`, `s -> s.trim()` as `String::trim`, `() -> new"
                            + " A()` as `A::new`. Only when the receiver is `this`, `super`, a type or a local "
                            + "variable,"
                            + " so that nothing is evaluated earlier than before, and javac confirms that the"
                            + " reference has the lambda's type. The fix rewrites it."
            );
        }

        @Override
        public int since() {
            return 8;
        }

        @Override
        protected void run(Scan s) {
            List<Change> changes = new ArrayList<>();
            new Visitor(s) {
                @Override
                public Void visitLambdaExpression(LambdaExpressionTree l, Void v) {
                    check(l);
                    return super.visitLambdaExpression(l, v);
                }

                private void check(LambdaExpressionTree l) {
                    if (s.hasComment(l)) return;
                    ExpressionTree e = body(l);
                    if (e == null) return;
                    List<String> params = new ArrayList<>();
                    for (VariableTree p : l.getParameters()) params.add(p.getName().toString());
                    String ref = reference(l, e, params);
                    TypeMirror t = s.type(l);
                    if (ref == null || t == null) return;
                    changes.add(new Change(
                            l,
                            ref,
                            t.toString(),
                            l,
                            "Lambda can be replaced with method reference '" + ref + "'",
                            "Replace with a method reference"
                    ));
                }

                private String reference(LambdaExpressionTree l, ExpressionTree e, List<String> params) {
                    if (e instanceof NewClassTree nc) {
                        if (nc.getClassBody() != null
                                || nc.getEnclosingExpression() != null
                                || !nc.getTypeArguments().isEmpty()
                                || !names(nc.getArguments(), params, 0)) {
                            return null;
                        }
                        String type = s.text(nc.getIdentifier());
                        if (type.endsWith("<>")) type = type.substring(0, type.length() - 2);
                        return type + "::new";
                    }
                    if (e instanceof NewArrayTree na) {
                        if (na.getType() == null
                                || na.getInitializers() != null
                                || na.getDimensions().size() != 1
                                || params.size() != 1
                                || !(Scan.strip(na.getDimensions().getFirst()) instanceof IdentifierTree d)
                                || !d.getName().contentEquals(params.getFirst())) {
                            return null;
                        }
                        return s.text(na.getType()) + "[]::new";
                    }
                    if (!(e instanceof MethodInvocationTree m) || !m.getTypeArguments().isEmpty()) return null;
                    String name = Scan.name(m);
                    ExpressionTree recv = Scan.receiver(m);
                    if (names(m.getArguments(), params, 0)) {
                        if (recv == null) {
                            if (!(s.element(m) instanceof ExecutableElement ee)) return null;
                            if (ee.getModifiers().contains(Modifier.STATIC)) {
                                return ee.getEnclosingElement().getSimpleName() + "::" + name;
                            }
                            return "this::" + name;
                        }
                        String r = s.text(recv);
                        if (r.equals("this") || r.equals("super")) return r + "::" + name;
                        Element re = s.element(recv);
                        if (re instanceof TypeElement) return r + "::" + name;
                        if (recv instanceof IdentifierTree id
                                && re != null
                                && !params.contains(id.getName().toString())
                                && (re.getKind() == ElementKind.LOCAL_VARIABLE
                                        || re.getKind() == ElementKind.PARAMETER
                                        || re.getKind() == ElementKind.RESOURCE_VARIABLE)) {
                            return r + "::" + name;
                        }
                        return null;
                    }
                    if (!params.isEmpty()
                            && recv instanceof IdentifierTree id
                            && id.getName().contentEquals(params.getFirst())
                            && names(m.getArguments(), params, 1)) {
                        VariableTree first = l.getParameters().getFirst();
                        String type = null;
                        if (first.getType() != null
                                && s.end(first.getType()) > s.start(first.getType())
                                && !first.getType().toString().equals("var")) {
                            type = first.getType() instanceof ParameterizedTypeTree p
                                    ? s.text(p.getType())
                                    : s.text(first.getType());
                        } else if (s.type(recv) instanceof DeclaredType d && d.asElement() instanceof TypeElement te) {
                            type = te.getSimpleName().toString();
                        } else if (s.type(recv) instanceof ArrayType) {
                            return null;
                        }
                        return type == null ? null : type + "::" + name;
                    }
                    return null;
                }
            }.run();
            for (Change c : confirmed(s, changes)) report(s, c);
        }

        private static ExpressionTree body(LambdaExpressionTree l) {
            if (l.getBody() instanceof ExpressionTree e) return Scan.strip(e);
            if (l.getBody() instanceof BlockTree b && b.getStatements().size() == 1) {
                StatementTree only = b.getStatements().getFirst();
                if (only instanceof ReturnTree r && r.getExpression() != null) return Scan.strip(r.getExpression());
                if (only instanceof ExpressionStatementTree e) return Scan.strip(e.getExpression());
            }
            return null;
        }

        /**
         * True if {@code args} are the names {@code params} from {@code from} on, in order.
         */
        private static boolean names(List<? extends ExpressionTree> args, List<String> params, int from) {
            if (args.size() != params.size() - from) return false;
            for (int k = 0; k < args.size(); k++) {
                if (!(Scan.strip(args.get(k)) instanceof IdentifierTree id)
                        || !id.getName().contentEquals(params.get(k + from))) {
                    return false;
                }
            }
            return true;
        }
    }

    static final class TextBlockMigration extends Inspection {
        TextBlockMigration() {
            super(
                    "TextBlockMigration",
                    "style",
                    Types.NONE,
                    "A concatenation of three or more string literals, each but the last ending in `\\n`, with no other"
                            + " line break: a text block reads better. The fix writes the text block, escaping what"
                            + " needs it, such as trailing spaces as `\\s`."
            );
        }

        @Override
        public int since() {
            return 15;
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitLiteral(LiteralTree l, Void v) {
                    if (l.getKind() == Tree.Kind.STRING_LITERAL) check(l);
                    return null;
                }

                /**
                 * javac's parser folds a concatenation of string literals into one literal, so its parts are read
                 * from the source.
                 */
                private void check(LiteralTree l) {
                    List<String> parts = parts(s.text(l));
                    if (parts == null || parts.size() < 3) return;
                    StringBuilder value = new StringBuilder();
                    for (int k = 0; k < parts.size(); k++) {
                        String p = parts.get(k);
                        int nl = p.indexOf('\n');
                        boolean last = k == parts.size() - 1;
                        if (!last && nl != p.length() - 1 || last && nl >= 0 && nl != p.length() - 1) return;
                        value.append(p);
                    }
                    if (!value.toString().equals(l.getValue())) return;
                    String indent = indent(s.source(), s.start(l)) + "        ";
                    s.report(
                            s.start(l),
                            s.source().indexOf('"', s.start(l) + 1) + 1,
                            "String concatenation can be a text block",
                            s.replace("Use a text block", l, textBlock(value.toString(), indent))
                    );
                }
            }.run();
        }

        /**
         * The values of the string literals {@code text} joins with {@code +}, or null if it is anything else (one
         * with a comment or a unicode escape, a text block).
         */
        static List<String> parts(String text) {
            List<String> out = new ArrayList<>();
            int k = 0, n = text.length();
            boolean plus = true;
            while (k < n) {
                char c = text.charAt(k);
                if (Character.isWhitespace(c)) {
                    k++;
                } else if (c == '+' && !plus) {
                    plus = true;
                    k++;
                } else if (c == '"' && plus) {
                    if (text.startsWith("\"\"\"", k)) return null;
                    StringBuilder sb = new StringBuilder();
                    k++;
                    while (k < n && text.charAt(k) != '"') {
                        char d = text.charAt(k);
                        if (d == '\n') return null;
                        if (d != '\\') {
                            sb.append(d);
                            k++;
                            continue;
                        }
                        if (k + 1 >= n) return null;
                        char e = text.charAt(k + 1);
                        k += 2;
                        switch (e) {
                            case 'n' -> sb.append('\n');
                            case 't' -> sb.append('\t');
                            case 'r' -> sb.append('\r');
                            case 'b' -> sb.append('\b');
                            case 'f' -> sb.append('\f');
                            case 's' -> sb.append(' ');
                            case '"', '\'', '\\' -> sb.append(e);
                            default -> {
                                if (e < '0' || e > '7') return null;
                                int value = e - '0', digits = 1, max = e <= '3' ? 3 : 2;
                                while (digits < max && k < n && text.charAt(k) >= '0' && text.charAt(k) <= '7') {
                                    value = value * 8 + text.charAt(k++) - '0';
                                    digits++;
                                }
                                sb.append((char) value);
                            }
                        }
                    }
                    if (k >= n) return null;
                    k++;
                    out.add(sb.toString());
                    plus = false;
                } else {
                    return null;
                }
            }
            return plus ? null : out;
        }

        /**
         * {@code value} as a text block whose lines start with {@code indent}.
         */
        static String textBlock(String value, String indent) {
            StringBuilder sb = new StringBuilder("\"\"\"\n");
            boolean endsWithNewline = value.endsWith("\n");
            String[] lines = (endsWithNewline ? value.substring(0, value.length() - 1) : value).split("\n", -1);
            for (int k = 0; k < lines.length; k++) {
                String line = escape(lines[k]);
                if (line.endsWith(" ")) line = line.substring(0, line.length() - 1) + "\\s";
                sb.append(line.isEmpty() ? "" : indent).append(line);
                if (k < lines.length - 1 || endsWithNewline) sb.append('\n');
                else sb.append("\\\n");
            }
            return sb.append(indent).append("\"\"\"").toString();
        }

        private static String escape(String line) {
            StringBuilder sb = new StringBuilder();
            for (int k = 0; k < line.length(); k++) {
                char c = line.charAt(k);
                switch (c) {
                    case '\\' -> sb.append("\\\\");
                    case '\t' -> sb.append("\\t");
                    case '\r' -> sb.append("\\r");
                    case '\b' -> sb.append("\\b");
                    case '\f' -> sb.append("\\f");
                    case '"' -> sb.append(line.startsWith("\"\"\"", k) ? "\\\"" : "\"");
                    default -> {
                        if (c < 0x20) sb.append(String.format("\\%03o", (int) c));
                        else sb.append(c);
                    }
                }
            }
            return sb.toString();
        }
    }
}
