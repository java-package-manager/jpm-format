package dev.jpm.format.inspections;

import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.BindingPatternTree;
import com.sun.source.tree.BlockTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.ConditionalExpressionTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.ForLoopTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.IfTree;
import com.sun.source.tree.InstanceOfTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.StatementTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TryTree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.tree.WhileLoopTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreeScanner;
import dev.jpm.format.Project;
import dev.jpm.format.api.Fix;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.PrimitiveType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

/**
 * IntelliJ's inspections for code that a newer Java has a method or a statement for. Each is quiet in a module that is compiled
 * for an older one ({@link Inspection#since()}).
 */
final class NewerJava {
    private static final String STREAM = "java.util.stream.Stream", OPTIONAL = "java.util.Optional";

    private NewerJava() {
    }

    static List<Inspection> all() {
        return List.of(
                new UseCompareMethod(),
                new TryFinallyCanBeTryWithResources(),
                new Java8MapApi(),
                new Java8CollectionRemoveIf(),
                new Java8ListReplaceAll(),
                new SimplifyStreamApiCallChains(),
                new SimplifyOptionalCallChains(),
                new ComparatorCombinators(),
                new Java9CollectionFactory(),
                new StringRepeatCanBeUsed(),
                new ReadWriteStringCanBeUsed(),
                new DeconstructionCanBeUsed()
        );
    }

    /**
     * True if {@code call} calls {@code name} of the class {@code owner} or, if it is not static, of one of its subclasses, with
     * {@code args} arguments.
     */
    static boolean calls(Scan s, Tree call, String owner, String name, int args) {
        if (!Scan.calls(call, name, args) || !(s.element(call) instanceof ExecutableElement e)) return false;
        if (e.getModifiers().contains(Modifier.STATIC))
            return e.getEnclosingElement() instanceof TypeElement t && t.getQualifiedName().contentEquals(owner);
        ExpressionTree on = Scan.receiver((MethodInvocationTree) call);
        return on != null && s.isA(on, owner);
    }

    /**
     * How the file writes the class {@code qualified}: by its simple name where that is what it means.
     */
    static String named(Scan s, String qualified) {
        String simple = qualified.substring(qualified.lastIndexOf('.') + 1);
        String pack = qualified.substring(0, qualified.lastIndexOf('.'));
        boolean single = false, all = pack.equals("java.lang"), other = false;
        for (var i : s.root().getImports()) {
            String name = i.getQualifiedIdentifier().toString();
            if (i.isStatic()) continue;
            single |= name.equals(qualified);
            other |= !name.equals(qualified) && name.endsWith("." + simple);
            all |= name.equals(pack + ".*");
        }
        return !other && (single || all) ? simple : qualified;
    }

    private static boolean compiles(Scan s, List<Fix.Edit> edits) {
        String changed = Fix.apply(s.source(), edits);
        Project.Checked c = s.check(changed);
        return c != null && !c.errors() && s.flows(changed);
    }

    /**
     * How often {@code t} mentions {@code name}.
     */
    private static int uses(Tree t, String name) {
        int[] n = {0};
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitIdentifier(IdentifierTree i, Void v) {
                if (i.getName().contentEquals(name)) n[0]++;
                return null;
            }
        }.scan(t, null);
        return n[0];
    }

    private static StatementTree only(StatementTree t) {
        List<? extends StatementTree> all = Scan.statements(t);
        return all.size() == 1 ? all.getFirst() : null;
    }

    /**
     * True if {@code e} is a literal that is not {@code null}, or a constant of a primitive type, {@code String} or an enum.
     */
    private static boolean constant(Scan s, ExpressionTree e) {
        ExpressionTree x = Scan.strip(e);
        if (x instanceof UnaryTree u) return u.getKind() == Tree.Kind.UNARY_MINUS && constant(s, u.getExpression());
        if (x instanceof LiteralTree) return !Scan.isNull(x);
        return s.element(x) instanceof VariableElement v
                && (v.getKind() == ElementKind.ENUM_CONSTANT
                        || v.getConstantValue() != null && v.getModifiers().contains(Modifier.STATIC));
    }

    static final class UseCompareMethod extends Inspection {
        UseCompareMethod() {
            super(
                    "UseCompareMethod",
                    "style",
                    Types.REQUIRED,
                    "`a < b ? -1 : a > b ? 1 : 0`, in any order, for two integers or characters: `Integer.compare(a, "
                            + "b)`,"
                            + " or `Long.compare(a, b)`. Not for `float` and `double`, where `NaN` makes a difference."
                            + " The fix rewrites it."
            );
        }

        @Override
        public int since() {
            return 7;
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitConditionalExpression(ConditionalExpressionTree c, Void v) {
                    if (Scan.strip(c.getFalseExpression()) instanceof ConditionalExpressionTree inner
                            && Scan.strip(c.getCondition()) instanceof BinaryTree x
                            && Scan.strip(inner.getCondition()) instanceof BinaryTree y
                            && !s.hasComment(c)) {
                        ExpressionTree a = Scan.strip(x.getLeftOperand()), b = Scan.strip(x.getRightOperand());
                        Integer first = side(x, a, b), second = side(y, a, b);
                        Long one = Scan.integer(c.getTrueExpression()),
                                two = Scan.integer(inner.getTrueExpression()),
                                three = Scan.integer(inner.getFalseExpression());
                        String type = type(a, b);
                        if (first != null
                                && second != null
                                && !first.equals(second)
                                && one != null
                                && two != null
                                && three != null
                                && type != null
                                && Scan.pure(a)
                                && Scan.pure(b)) {
                            int sign = first != 0 ? (int) (one * first) : (int) (two * second);
                            if (Math.abs(sign) == 1
                                    && one == (long) first * sign
                                    && two == (long) second * sign
                                    && three == (long) -(first + second) * sign) {
                                String l = s.text(sign > 0 ? a : b), r = s.text(sign > 0 ? b : a);
                                s.report(
                                        c,
                                        "Can be replaced with '" + type + ".compare()'",
                                        s.replace(
                                                "Use " + type + ".compare()",
                                                c,
                                                type + ".compare(" + l + ", " + r + ")"
                                        )
                                );
                            }
                        }
                    }
                    return super.visitConditionalExpression(c, v);
                }

                /**
                 * What {@code a} compared with {@code b} is where {@code t} is true: -1, 0 or 1; null if {@code t} is about
                 * something else.
                 */
                private Integer side(BinaryTree t, ExpressionTree a, ExpressionTree b) {
                    boolean same = Scan.same(t.getLeftOperand(), a) && Scan.same(t.getRightOperand(), b);
                    if (!same && !(Scan.same(t.getLeftOperand(), b) && Scan.same(t.getRightOperand(), a))) return null;
                    return switch (t.getKind()) {
                        case LESS_THAN -> same ? -1 : 1;
                        case GREATER_THAN -> same ? 1 : -1;
                        case EQUAL_TO -> 0;
                        default -> null;
                    };
                }

                private String type(ExpressionTree a, ExpressionTree b) {
                    TypeKind x = s.primitive(a), y = s.primitive(b);
                    if (!Expressions.integralKind(x) || !Expressions.integralKind(y)) return null;
                    return x == TypeKind.LONG || y == TypeKind.LONG ? "Long" : "Integer";
                }
            }.run();
        }
    }

    static final class TryFinallyCanBeTryWithResources extends Inspection {
        TryFinallyCanBeTryWithResources() {
            super(
                    "TryFinallyCanBeTryWithResources",
                    "style",
                    Types.REQUIRED,
                    "`X x = open(); try { ... } finally { x.close(); }`, which is `try (X x = open()) { ... }`: that "
                            + "also"
                            + " keeps the exception of the body if `close()` throws another. Reported if the "
                            + "declaration"
                            + " is right before the `try`, `x` is not used after it, the `finally` does nothing else "
                            + "and"
                            + " there is no `catch`, which would then also catch what `open()` throws. The fix "
                            + "rewrites it."
            );
        }

        @Override
        public int since() {
            return 7;
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitBlock(BlockTree b, Void v) {
                    List<? extends StatementTree> all = b.getStatements();
                    for (int k = 1; k < all.size(); k++) {
                        if (all.get(k) instanceof TryTree t && all.get(k - 1) instanceof VariableTree x)
                            check(x, t, all.subList(k + 1, all.size()));
                    }
                    return super.visitBlock(b, v);
                }

                private void check(VariableTree x, TryTree t, List<? extends StatementTree> after) {
                    String name = x.getName().toString();
                    if (t.getFinallyBlock() == null
                            || !t.getCatches().isEmpty()
                            || !t.getResources().isEmpty()
                            || x.getInitializer() == null
                            || !s.isA(x, "java.lang.AutoCloseable")
                            || !closes(only(t.getFinallyBlock()), name)
                            || Migrations.assigns(t, name)
                            || after.stream().anyMatch(a -> Migrations.mentions(a, name)))
                        return;
                    String src = s.source();
                    int body = s.start(t.getBlock()), end = s.end(t.getBlock());
                    if (!src.substring(s.end(x), s.start(t)).isBlank() || comments(s.start(x), body, end, s.end(t)))
                        return;
                    String resource = src.substring(s.start(x), s.end(x));
                    List<Fix.Edit> edits = List.of(
                            new Fix.Edit(
                                    s.start(x),
                                    body,
                                    "try (" + resource.substring(0, resource.lastIndexOf(';')).stripTrailing() + ") "
                            ),
                            new Fix.Edit(end, s.end(t), "")
                    );
                    if (!compiles(s, edits)) return;
                    int at = s.start(t);
                    s.report(
                            at,
                            at + "try".length(),
                            "'try' can use automatic resource management",
                            new Fix("Use try-with-resources", edits)
                    );
                }

                private boolean comments(int from, int to, int then, int until) {
                    return s.comments().stream()
                            .anyMatch(c -> c.start() >= from && c.end() <= to || c.start() >= then && c.end() <= until);
                }

                private boolean closes(StatementTree t, String name) {
                    if (t instanceof IfTree i
                            && i.getElseStatement() == null
                            && name.equals(Nullness.nullTest(i.getCondition(), Tree.Kind.NOT_EQUAL_TO)))
                        return closes(only(i.getThenStatement()), name);
                    return Scan.expression(t) instanceof MethodInvocationTree m
                            && Scan.calls(m, "close", 0)
                            && Scan.receiver(m) instanceof IdentifierTree i
                            && i.getName().contentEquals(name);
                }
            }.run();
        }
    }

    static final class Java8MapApi extends Inspection {
        Java8MapApi() {
            super(
                    "Java8MapApi",
                    "style",
                    Types.REQUIRED,
                    "`map.containsKey(k) ? map.get(k) : other`, which is `map.getOrDefault(k, other)` if `other` is a "
                            + "name"
                            + " or a literal; and `V v = map.get(k); if (v == null) { v = new V(); map.put(k, v); }`,"
                            + " which is `V v = map.computeIfAbsent(k, x -> new V())`. `if (!map.containsKey(k))"
                            + " map.put(k, v)` is not reported: `putIfAbsent` also replaces a `null`. The fix rewrites "
                            + "it."
            );
        }

        @Override
        public int since() {
            return 8;
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitConditionalExpression(ConditionalExpressionTree c, Void v) {
                    ExpressionTree test = Scan.strip(c.getCondition());
                    boolean not = test instanceof UnaryTree u && u.getKind() == Tree.Kind.LOGICAL_COMPLEMENT;
                    if (not) test = Scan.strip(((UnaryTree) test).getExpression());
                    ExpressionTree get = Scan.strip(not ? c.getFalseExpression() : c.getTrueExpression());
                    ExpressionTree other = Scan.strip(not ? c.getTrueExpression() : c.getFalseExpression());
                    if (calls(s, test, "java.util.Map", "containsKey", 1)
                            && calls(s, get, "java.util.Map", "get", 1)
                            && simple(other)
                            && sameCall((MethodInvocationTree) test, (MethodInvocationTree) get)
                            && !s.hasComment(c)) {
                        MethodInvocationTree m = (MethodInvocationTree) get;
                        TypeMirror t = s.type(c);
                        String type = t instanceof PrimitiveType p
                                ? s.typeUtils().boxedClass(p).toString()
                                : String.valueOf(t);
                        String to = s.text(Scan.receiver(m)) + ".getOrDefault(" + s.text(m.getArguments().getFirst())
                                + ", " + s.text(other) + ")";
                        Migrations.confirmed(
                                        s,
                                        List.of(new Migrations.Change(
                                                c,
                                                to,
                                                type,
                                                c,
                                                "Can be replaced with 'Map.getOrDefault()'",
                                                "Use Map.getOrDefault()"
                                        ))
                                )
                                .forEach(x -> Migrations.report(s, x));
                    }
                    return super.visitConditionalExpression(c, v);
                }

                @Override
                public Void visitBlock(BlockTree b, Void v) {
                    List<? extends StatementTree> all = b.getStatements();
                    for (int k = 1; k < all.size(); k++)
                        if (all.get(k) instanceof IfTree i && all.get(k - 1) instanceof VariableTree x) put(x, i);
                    return super.visitBlock(b, v);
                }

                private void put(VariableTree x, IfTree i) {
                    String name = x.getName().toString();
                    List<? extends StatementTree> then = Scan.statements(i.getThenStatement());
                    if (i.getElseStatement() != null
                            || !name.equals(Nullness.nullTest(i.getCondition(), Tree.Kind.EQUAL_TO))
                            || then.size() != 2
                            || x.getInitializer() == null
                            || !calls(s, Scan.strip(x.getInitializer()), "java.util.Map", "get", 1)
                            || !(Scan.expression(then.getFirst()) instanceof AssignmentTree a)
                            || !(Scan.strip(a.getVariable()) instanceof IdentifierTree id)
                            || !id.getName().contentEquals(name)
                            || !(Scan.strip(a.getExpression()) instanceof NewClassTree made)
                            || made.getClassBody() != null
                            || !made.getArguments().stream().allMatch(this::simple)
                            || !(Scan.expression(then.get(1)) instanceof MethodInvocationTree put)
                            || !calls(s, put, "java.util.Map", "put", 2)
                            || !(Scan.strip(put.getArguments().get(1)) instanceof IdentifierTree value)
                            || !value.getName().contentEquals(name))
                        return;
                    MethodInvocationTree get = (MethodInvocationTree) Scan.strip(x.getInitializer());
                    if (!sameCall(get, put)) return;
                    String src = s.source();
                    if (s.comments().stream().anyMatch(c -> c.start() >= s.start(x) && c.end() <= s.end(i))) return;
                    Set<String> taken = Migrations.declared(Migrations.enclosingBody(getCurrentPath()));
                    String key = Stream.of("k", "key", "x")
                            .filter(n -> !taken.contains(n)
                                    && !Migrations.mentions(Migrations.enclosingBody(getCurrentPath()), n))
                            .findFirst()
                            .orElse(null);
                    if (key == null) return;
                    List<Fix.Edit> edits = List.of(
                            new Fix.Edit(
                                    s.start(x.getInitializer()),
                                    s.end(x.getInitializer()),
                                    s.text(Scan.receiver(get))
                                            + ".computeIfAbsent(" + s.text(get.getArguments().getFirst()) + ", " + key
                                            + " -> " + s.text(made) + ")"
                            ),
                            new Fix.Edit(s.end(x), src.startsWith(";", s.end(i)) ? s.end(i) + 1 : s.end(i), "")
                    );
                    if (compiles(s, edits))
                        s.report(
                                get,
                                "Can be replaced with 'Map.computeIfAbsent()'",
                                new Fix("Use Map.computeIfAbsent()", edits)
                        );
                }

                private boolean simple(ExpressionTree e) {
                    ExpressionTree x = Scan.strip(e);
                    return x instanceof LiteralTree || x instanceof IdentifierTree || constant(s, x);
                }

                /**
                 * True if both have the same map and the same key, and evaluating them again changes nothing.
                 */
                private boolean sameCall(MethodInvocationTree a, MethodInvocationTree b) {
                    ExpressionTree on = Scan.receiver(a), key = a.getArguments().getFirst();
                    return Scan.same(on, Scan.receiver(b))
                            && Scan.same(key, b.getArguments().getFirst())
                            && Scan.pure(on)
                            && Scan.pure(key);
                }
            }.run();
        }
    }

    static final class Java8CollectionRemoveIf extends Inspection {
        Java8CollectionRemoveIf() {
            super(
                    "Java8CollectionRemoveIf",
                    "style",
                    Types.REQUIRED,
                    "A loop over a collection's iterator that only removes the elements a condition holds for:"
                            + " `collection.removeIf(x -> condition)`. The fix rewrites it."
            );
        }

        @Override
        public int since() {
            return 8;
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitForLoop(ForLoopTree f, Void v) {
                    if (f.getUpdate().isEmpty()
                            && f.getInitializer().size() == 1
                            && f.getInitializer().getFirst() instanceof VariableTree it)
                        check(f, it, f.getCondition(), f.getStatement(), s.start(f));
                    return super.visitForLoop(f, v);
                }

                @Override
                public Void visitBlock(BlockTree b, Void v) {
                    List<? extends StatementTree> all = b.getStatements();
                    for (int k = 1; k < all.size(); k++) {
                        if (all.get(k) instanceof WhileLoopTree w
                                && all.get(k - 1) instanceof VariableTree it
                                && all.subList(k + 1, all.size())
                                        .stream()
                                        .noneMatch(t -> Migrations.mentions(t, it.getName().toString())))
                            check(w, it, w.getCondition(), w.getStatement(), s.start(it));
                    }
                    return super.visitBlock(b, v);
                }

                private void check(
                        StatementTree loop,
                        VariableTree it,
                        ExpressionTree condition,
                        StatementTree body,
                        int from
                ) {
                    String name = it.getName().toString();
                    List<? extends StatementTree> all = Scan.statements(body);
                    if (it.getInitializer() == null
                            || condition == null
                            || !calls(s, Scan.strip(it.getInitializer()), "java.util.Collection", "iterator", 0)
                            || !on(condition, "hasNext", name)
                            || all.size() != 2
                            || !(all.getFirst() instanceof VariableTree x)
                            || x.getInitializer() == null
                            || !on(x.getInitializer(), "next", name)
                            || !(all.getLast() instanceof IfTree i)
                            || i.getElseStatement() != null
                            || Migrations.mentions(i.getCondition(), name)
                            || !on(Scan.expression(only(i.getThenStatement())), "remove", name)
                            || s.comments().stream().anyMatch(c -> c.start() >= from && c.end() <= s.end(loop)))
                        return;
                    ExpressionTree of = Scan.receiver((MethodInvocationTree) Scan.strip(it.getInitializer()));
                    List<Fix.Edit> edits = List.of(new Fix.Edit(
                            from,
                            s.end(loop),
                            s.text(of) + ".removeIf(" + x.getName() + " -> " + s.text(Scan.strip(i.getCondition()))
                                    + ");"
                    ));
                    if (!compiles(s, edits)) return;
                    int at = s.start(loop);
                    s.report(
                            at,
                            at + (loop instanceof ForLoopTree ? "for" : "while").length(),
                            "The loop can be replaced with 'Collection.removeIf()'",
                            new Fix("Use Collection.removeIf()", edits)
                    );
                }

                private boolean on(ExpressionTree e, String method, String name) {
                    return e != null
                            && Scan.strip(e) instanceof MethodInvocationTree m
                            && Scan.calls(m, method, 0)
                            && Scan.receiver(m) instanceof IdentifierTree i
                            && i.getName().contentEquals(name);
                }
            }.run();
        }
    }

    static final class Java8ListReplaceAll extends Inspection {
        Java8ListReplaceAll() {
            super(
                    "Java8ListReplaceAll",
                    "style",
                    Types.REQUIRED,
                    "`for (int i = 0; i < list.size(); i++) list.set(i, f(list.get(i)));`, which is"
                            + " `list.replaceAll(x -> f(x))`, if the index and the list are used for nothing else."
                            + " The fix rewrites it."
            );
        }

        @Override
        public int since() {
            return 8;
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
                            || !(f.getInitializer().getFirst() instanceof VariableTree i)
                            || i.getInitializer() == null
                            || !(Scan.integer(i.getInitializer()) instanceof Long from)
                            || from != 0
                            || f.getCondition() == null
                            || !(Scan.strip(f.getCondition()) instanceof BinaryTree c)
                            || c.getKind() != Tree.Kind.LESS_THAN
                            || !isName(c.getLeftOperand(), i.getName().toString())
                            || f.getUpdate().size() != 1
                            || !Migrations.ForCanBeForeach.increments(
                                    f.getUpdate().getFirst().getExpression(),
                                    i.getName().toString()
                            )
                            || !(Scan.expression(only(f.getStatement())) instanceof MethodInvocationTree set)
                            || !calls(s, set, "java.util.List", "set", 2)
                            || !(Scan.receiver(set) instanceof IdentifierTree list)
                            || !isName(set.getArguments().getFirst(), i.getName().toString())
                            || !calls(s, Scan.strip(c.getRightOperand()), "java.util.List", "size", 0)
                            || !isName(
                                    Scan.receiver((MethodInvocationTree) Scan.strip(c.getRightOperand())),
                                    list.getName().toString()
                            )
                            || s.hasComment(f))
                        return;
                    ExpressionTree value = set.getArguments().get(1);
                    List<ExpressionTree> gets = new ArrayList<>();
                    new TreeScanner<Void, Void>() {
                        @Override
                        public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                            if (calls(s, m, "java.util.List", "get", 1)
                                    && isName(Scan.receiver(m), list.getName().toString())
                                    && isName(m.getArguments().getFirst(), i.getName().toString())) {
                                gets.add(m);
                                return null;
                            }
                            return super.visitMethodInvocation(m, v);
                        }
                    }.scan(value, null);
                    if (gets.isEmpty()
                            || uses(value, list.getName().toString()) != gets.size()
                            || uses(value, i.getName().toString()) != gets.size())
                        return;
                    Tree body = Migrations.enclosingBody(getCurrentPath());
                    String name = Stream.of("x", "e", "element")
                            .filter(n -> !Migrations.mentions(body, n) && !Migrations.declared(body).contains(n))
                            .findFirst()
                            .orElse(null);
                    if (name == null) return;
                    StringBuilder to = new StringBuilder(s.text(value));
                    for (ExpressionTree g : gets.reversed())
                        to.replace(s.start(g) - s.start(value), s.end(g) - s.start(value), name);
                    List<Fix.Edit> edits = List.of(new Fix.Edit(
                            s.start(f),
                            s.end(f),
                            list.getName() + ".replaceAll(" + name + " -> " + to + ");"
                    ));
                    if (!compiles(s, edits)) return;
                    int at = s.start(f);
                    s.report(
                            at,
                            at + "for".length(),
                            "The loop can be replaced with 'List.replaceAll()'",
                            new Fix("Use List.replaceAll()", edits)
                    );
                }

                private boolean isName(ExpressionTree e, String name) {
                    return e != null && Scan.strip(e) instanceof IdentifierTree i && i.getName().contentEquals(name);
                }
            }.run();
        }
    }

    /**
     * Collects calls that a shorter chain of calls can replace.
     */
    private abstract static class Chains extends Inspection.Visitor {
        private final List<Migrations.Change> found = new ArrayList<>();

        Chains(Scan s) {
            super(s);
        }

        void shorter(ExpressionTree e, String to, String was, String is) {
            shorter(e, to, String.valueOf(s.type(e)), was, is);
        }

        /**
         * Notes that {@code to}, whose type is {@code type}, does the same as {@code e}.
         */
        void shorter(ExpressionTree e, String to, String type, String was, String is) {
            if (s.hasComment(e)) return;
            found.add(new Migrations.Change(
                    e,
                    to,
                    type,
                    e,
                    "'" + was + "' can be replaced with '" + is + "'",
                    "Use " + is
            ));
        }

        void report() {
            run();
            if (found.isEmpty()) return;
            for (Migrations.Change c : Migrations.confirmed(s, found)) Migrations.report(s, c);
        }

        /**
         * The text up to the end of {@code on} and then {@code call}.
         */
        String then(ExpressionTree on, String call) {
            return s.text(on) + "." + call;
        }

        /**
         * What {@code e} negates, or null.
         */
        static ExpressionTree negated(UnaryTree e) {
            return e.getKind() == Tree.Kind.LOGICAL_COMPLEMENT ? Scan.strip(e.getExpression()) : null;
        }
    }

    static final class SimplifyStreamApiCallChains extends Inspection {
        SimplifyStreamApiCallChains() {
            super(
                    "SimplifyStreamApiCallChains",
                    "style",
                    Types.REQUIRED,
                    "Calls on a stream that a shorter chain does: `list.stream().forEach(f)` (`list.forEach(f)`),"
                            + " `filter(p).findFirst().isPresent()` (`anyMatch(p)`), `!s.anyMatch(p)` "
                            + "(`s.noneMatch(p)`),"
                            + " `collect(Collectors.counting())` (`count()`), `list.stream().toArray()`"
                            + " (`list.toArray()`), `Arrays.asList(a, b).stream()` and `List.of(a, b).stream()`"
                            + " (`Stream.of(a, b)`, which unlike `List.of` also takes `null`). The fix rewrites it."
            );
        }

        @Override
        public int since() {
            return 8;
        }

        @Override
        protected void run(Scan s) {
            new Chains(s) {
                @Override
                public Void visitUnary(UnaryTree u, Void v) {
                    ExpressionTree e = negated(u);
                    boolean any = e != null && calls(s, e, STREAM, "anyMatch", 1);
                    if (any || e != null && calls(s, e, STREAM, "noneMatch", 1)) {
                        MethodInvocationTree m = (MethodInvocationTree) e;
                        String is = any ? "noneMatch" : "anyMatch";
                        shorter(
                                u,
                                then(Scan.receiver(m), is + "(" + s.text(m.getArguments().getFirst()) + ")"),
                                "!" + Scan.name(m) + "()",
                                is + "()"
                        );
                    }
                    return super.visitUnary(u, v);
                }

                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    ExpressionTree on = Scan.receiver(m) == null ? null : Scan.strip(Scan.receiver(m));
                    if (on instanceof MethodInvocationTree of) chain(m, of, Scan.receiver(of));
                    if (calls(s, m, STREAM, "collect", 1)
                            && calls(s, m.getArguments().getFirst(), "java.util.stream.Collectors", "counting", 0))
                        shorter(m, then(on, "count()"), "long", "collect(counting())", "count()");
                    return super.visitMethodInvocation(m, v);
                }

                private void chain(MethodInvocationTree m, MethodInvocationTree of, ExpressionTree first) {
                    if (first != null && calls(s, of, "java.util.Collection", "stream", 0)) {
                        if (calls(s, m, STREAM, "forEach", 1))
                            shorter(
                                    m,
                                    then(first, "forEach(" + s.text(m.getArguments().getFirst()) + ")"),
                                    "stream().forEach()",
                                    "forEach()"
                            );
                        if (calls(s, m, STREAM, "toArray", 0))
                            shorter(m, then(first, "toArray()"), "stream().toArray()", "toArray()");
                    }
                    int count = of.getArguments().size();
                    boolean list = count > 0 && calls(s, of, "java.util.List", "of", count);
                    if (calls(s, m, "java.util.Collection", "stream", 0)
                            && (list || count > 1 && calls(s, of, "java.util.Arrays", "asList", count))) {
                        List<String> args = of.getArguments().stream().map(s::text).toList();
                        List<String> types = of.getTypeArguments().stream().map(s::text).toList();
                        shorter(
                                m,
                                named(s, STREAM)
                                        + "."
                                        + (types.isEmpty() ? "" : "<" + String.join(", ", types) + ">")
                                        + "of("
                                        + String.join(", ", args)
                                        + ")",
                                (list ? "List.of()" : "Arrays.asList()") + ".stream()",
                                "Stream.of()"
                        );
                    }
                    boolean present = calls(s, m, OPTIONAL, "isPresent", 0);
                    if ((present || calls(s, m, OPTIONAL, "isEmpty", 0))
                            && (calls(s, of, STREAM, "findFirst", 0) || calls(s, of, STREAM, "findAny", 0))
                            && first != null
                            && Scan.strip(first) instanceof MethodInvocationTree filter
                            && Scan.receiver(filter) != null
                            && calls(s, filter, STREAM, "filter", 1)) {
                        String is = present ? "anyMatch" : "noneMatch";
                        shorter(
                                m,
                                then(Scan.receiver(filter), is + "(" + s.text(filter.getArguments().getFirst()) + ")"),
                                "filter()." + Scan.name(of) + "()." + Scan.name(m) + "()",
                                is + "()"
                        );
                    }
                }
            }.report();
        }
    }

    static final class SimplifyOptionalCallChains extends Inspection {
        SimplifyOptionalCallChains() {
            super(
                    "SimplifyOptionalCallChains",
                    "style",
                    Types.REQUIRED,
                    "Calls on an `Optional` that a shorter one does: `!o.isPresent()` (`o.isEmpty()`), `!o.isEmpty()`"
                            + " (`o.isPresent()`) and `o.orElseGet(() -> null)` (`o.orElse(null)`). The fix rewrites "
                            + "it."
            );
        }

        @Override
        public int since() {
            return 11;
        }

        @Override
        protected void run(Scan s) {
            new Chains(s) {
                @Override
                public Void visitUnary(UnaryTree u, Void v) {
                    ExpressionTree e = negated(u);
                    boolean present = e != null && calls(s, e, OPTIONAL, "isPresent", 0);
                    if (present || e != null && calls(s, e, OPTIONAL, "isEmpty", 0)) {
                        ExpressionTree on = Scan.receiver((MethodInvocationTree) e);
                        String is = present ? "isEmpty()" : "isPresent()";
                        shorter(u, then(on, is), "!" + (present ? "isPresent()" : "isEmpty()"), is);
                    }
                    return super.visitUnary(u, v);
                }

                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (calls(s, m, OPTIONAL, "orElseGet", 1)
                            && Scan.strip(m.getArguments().getFirst()) instanceof LambdaExpressionTree l
                            && l.getBody() instanceof ExpressionTree e
                            && Scan.isNull(Scan.strip(e)))
                        shorter(m, then(Scan.receiver(m), "orElse(null)"), "orElseGet(() -> null)", "orElse(null)");
                    return super.visitMethodInvocation(m, v);
                }
            }.report();
        }
    }

    static final class ComparatorCombinators extends Inspection {
        ComparatorCombinators() {
            super(
                    "ComparatorCombinators",
                    "style",
                    Types.REQUIRED,
                    "A comparator `(a, b) -> a.f().compareTo(b.f())`, which is `Comparator.comparing(T::f)`, or"
                            + " `(a, b) -> Integer.compare(a.f(), b.f())`, which is `Comparator.comparingInt(T::f)` "
                            + "(and the"
                            + " same for `Long` and `Double`). The fix rewrites it."
            );
        }

        @Override
        public int since() {
            return 8;
        }

        @Override
        protected void run(Scan s) {
            List<Migrations.Change> found = new ArrayList<>();
            new Visitor(s) {
                @Override
                public Void visitLambdaExpression(LambdaExpressionTree l, Void v) {
                    if (l.getParameters().size() == 2
                            && s.is(l, "java.util.Comparator")
                            && l.getBody() instanceof ExpressionTree e
                            && Scan.strip(e) instanceof MethodInvocationTree m
                            && !s.hasComment(l))
                        compared(l, m);
                    return super.visitLambdaExpression(l, v);
                }

                private void compared(LambdaExpressionTree l, MethodInvocationTree m) {
                    ExpressionTree x, y;
                    String how;
                    if (Scan.calls(m, "compareTo", 1) && Scan.receiver(m) != null) {
                        x = Scan.receiver(m);
                        y = m.getArguments().getFirst();
                        how = "comparing";
                    } else {
                        String type = Stream.of("Integer", "Long", "Double")
                                .filter(t -> calls(s, m, "java.lang." + t, "compare", 2))
                                .findFirst()
                                .orElse(null);
                        if (type == null) return;
                        x = m.getArguments().getFirst();
                        y = m.getArguments().get(1);
                        how = "comparing" + (type.equals("Integer") ? "Int" : type);
                    }
                    String a = l.getParameters().getFirst().getName().toString();
                    String b = l.getParameters().get(1).getName().toString();
                    if (!(getter(x, a) instanceof String getter)
                            || !getter.equals(getter(y, b))
                            || !(s.type(l) instanceof DeclaredType d)
                            || d.getTypeArguments().size() != 1
                            || !(d.getTypeArguments().getFirst() instanceof DeclaredType of)
                            || !(of.asElement() instanceof TypeElement te)
                            || te.getQualifiedName().isEmpty())
                        return;
                    String owner = te.getQualifiedName().toString();
                    if (te.getEnclosingElement() instanceof TypeElement outer && inside(outer))
                        owner = te.getSimpleName().toString();
                    else if (owner.equals(s.root().getPackageName() + "." + te.getSimpleName())
                            || owner.startsWith("java.lang.") && owner.lastIndexOf('.') == "java.lang".length())
                        owner = te.getSimpleName().toString();
                    else if (owner.indexOf('.') > 0) owner = named(s, owner);
                    String to = named(s, "java.util.Comparator") + "." + how + "(" + owner + "::" + getter + ")";
                    found.add(new Migrations.Change(
                            l,
                            to,
                            String.valueOf(s.type(l)),
                            l,
                            "Can be replaced with 'Comparator." + how + "()'",
                            "Use Comparator." + how + "()"
                    ));
                }

                private boolean inside(TypeElement outer) {
                    for (TreePath p = getCurrentPath(); p != null; p = p.getParentPath())
                        if (p.getLeaf() instanceof ClassTree && outer.equals(s.element(p))) return true;
                    return false;
                }

                private String getter(ExpressionTree e, String on) {
                    return Scan.strip(e) instanceof MethodInvocationTree m
                            && m.getArguments().isEmpty()
                            && Scan.receiver(m) instanceof IdentifierTree i
                            && i.getName().contentEquals(on)
                            ? Scan.name(m)
                            : null;
                }
            }.run();
            if (found.isEmpty()) return;
            for (Migrations.Change c : Migrations.confirmed(s, found)) Migrations.report(s, c);
        }
    }

    static final class Java9CollectionFactory extends Inspection {
        Java9CollectionFactory() {
            super(
                    "Java9CollectionFactory",
                    "style",
                    Types.REQUIRED,
                    "`Collections.unmodifiableList(Arrays.asList(1, 2))`, which is `List.of(1, 2)`, and"
                            + " `Collections.unmodifiableSet(new HashSet<>(Arrays.asList(1, 2)))`, which is `Set.of(1, "
                            + "2)`."
                            + " Only for literals, constants and enum constants, since `List.of` and `Set.of` take no"
                            + " `null`, and for a set only if they differ, since `Set.of` throws for duplicates."
                            + " The fix rewrites it."
            );
        }

        @Override
        public int since() {
            return 9;
        }

        @Override
        protected void run(Scan s) {
            List<Migrations.Change> found = new ArrayList<>();
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    boolean list = calls(s, m, "java.util.Collections", "unmodifiableList", 1);
                    boolean set = !list && calls(s, m, "java.util.Collections", "unmodifiableSet", 1);
                    if ((list || set) && !s.hasComment(m)) {
                        ExpressionTree of = Scan.strip(m.getArguments().getFirst());
                        while (of instanceof NewClassTree n
                                && n.getClassBody() == null
                                && n.getArguments().size() == 1
                                && (s.is(n, "java.util.ArrayList") || s.is(n, "java.util.HashSet")))
                            of = Scan.strip(n.getArguments().getFirst());
                        if (calls(
                                s,
                                of,
                                "java.util.Arrays",
                                "asList",
                                ((of instanceof MethodInvocationTree x) ? x.getArguments().size() : 0)
                        ))
                            all(m, ((MethodInvocationTree) of).getArguments(), set);
                    }
                    return super.visitMethodInvocation(m, v);
                }

                private void all(MethodInvocationTree m, List<? extends ExpressionTree> args, boolean set) {
                    if (!args.stream().allMatch(a -> constant(s, a) && !s.isArray(a))) return;
                    if (set) {
                        Set<Object> different = new HashSet<>();
                        for (ExpressionTree a : args)
                            if (!different.add(value(a))) return;
                    }
                    String type = set ? "Set" : "List";
                    List<String> texts = args.stream().map(s::text).toList();
                    found.add(new Migrations.Change(
                            m,
                            named(s, "java.util." + type) + ".of(" + String.join(", ", texts) + ")",
                            String.valueOf(s.type(m)),
                            m,
                            "Can be replaced with '" + type + ".of()'",
                            "Use " + type + ".of()"
                    ));
                }

                private Object value(ExpressionTree a) {
                    if (Scan.strip(a) instanceof LiteralTree l) return l.getValue();
                    Element e = s.element(Scan.strip(a));
                    return e instanceof VariableElement x && x.getConstantValue() != null
                            ? x.getConstantValue()
                            : e == null ? Scan.strip(a).toString() : e;
                }
            }.run();
            if (found.isEmpty()) return;
            for (Migrations.Change c : Migrations.confirmed(s, found)) Migrations.report(s, c);
        }
    }

    static final class StringRepeatCanBeUsed extends Inspection {
        StringRepeatCanBeUsed() {
            super(
                    "StringRepeatCanBeUsed",
                    "style",
                    Types.REQUIRED,
                    "`for (int i = 0; i < n; i++) builder.append(\" \");`, which is `builder.append(\" \".repeat(n))`. "
                            + "The fix"
                            + " rewrites it, with `Math.max(0, n)` if `n` may be negative: `repeat` throws then."
            );
        }

        @Override
        public int since() {
            return 11;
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
                            || !(f.getInitializer().getFirst() instanceof VariableTree i)
                            || i.getInitializer() == null
                            || !(Scan.integer(i.getInitializer()) instanceof Long from)
                            || from != 0 && from != 1
                            || f.getCondition() == null
                            || !(Scan.strip(f.getCondition()) instanceof BinaryTree c)
                            || c.getKind() != (from == 0 ? Tree.Kind.LESS_THAN : Tree.Kind.LESS_THAN_EQUAL)
                            || !(Scan.strip(c.getLeftOperand()) instanceof IdentifierTree id)
                            || !id.getName().contentEquals(i.getName())
                            || s.primitive(c.getRightOperand()) != TypeKind.INT
                            || f.getUpdate().size() != 1
                            || !Migrations.ForCanBeForeach.increments(
                                    f.getUpdate().getFirst().getExpression(),
                                    i.getName().toString()
                            )
                            || !(Scan.expression(only(f.getStatement())) instanceof MethodInvocationTree m)
                            || !Scan.calls(m, "append", 1)
                            || !(Scan.receiver(m) instanceof IdentifierTree on)
                            || !s.isA(on, "java.lang.AbstractStringBuilder")
                                    && !s.is(on, "java.lang.StringBuilder")
                                    && !s.is(on, "java.lang.StringBuffer")
                            || s.hasComment(f))
                        return;
                    ExpressionTree n = Scan.strip(c.getRightOperand()), what = Scan.strip(m.getArguments().getFirst());
                    boolean length = n instanceof MethodInvocationTree x
                            && (Scan.calls(x, "length", 0) || Scan.calls(x, "size", 0))
                            && Scan.receiver(x) != null
                            && Scan.pure(Scan.receiver(x));
                    if (!length && !Scan.pure(n)
                            || Migrations.mentions(n, i.getName().toString())
                            || Migrations.mentions(n, on.getName().toString())
                            || !constant(s, what))
                        return;
                    String text = s.is(what, "java.lang.String")
                            ? Expressions.operand(s, what)
                            : what instanceof LiteralTree l && l.getValue() instanceof Character x
                                    ? literal(x)
                                    : s.type(what) == null ? null : "String.valueOf(" + s.text(what) + ")";
                    if (text == null) return;
                    boolean positive = length
                            || Scan.integer(n) instanceof Long k && k >= 0
                            || s.text(n).endsWith(".length");
                    String times = positive ? s.text(n) : "Math.max(0, " + s.text(n) + ")";
                    List<Fix.Edit> edits = List.of(new Fix.Edit(
                            s.start(f),
                            s.end(f),
                            on.getName() + ".append(" + text + ".repeat(" + times + "));"
                    ));
                    if (!compiles(s, edits)) return;
                    int at = s.start(f);
                    s.report(
                            at,
                            at + "for".length(),
                            "The loop can be replaced with 'String.repeat()'",
                            new Fix("Use String.repeat()", edits)
                    );
                }

                private String literal(char c) {
                    return switch (c) {
                        case '\n' -> "\"\\n\"";
                        case '\t' -> "\"\\t\"";
                        case '"' -> "\"\\\"\"";
                        case '\\' -> "\"\\\\\"";
                        default -> c >= ' ' && c < 127 ? "\"" + c + "\"" : null;
                    };
                }
            }.run();
        }
    }

    static final class ReadWriteStringCanBeUsed extends Inspection {
        ReadWriteStringCanBeUsed() {
            super(
                    "ReadWriteStringCanBeUsed",
                    "style",
                    Types.REQUIRED,
                    "`new String(Files.readAllBytes(path), charset)`, which is `Files.readString(path, charset)`, and"
                            + " `Files.write(path, text.getBytes(charset))`, which is `Files.writeString(path, text, "
                            + "charset)`;"
                            + " without the charset if it is `UTF_8`. Unlike the longer ones, they throw if the file "
                            + "or the text"
                            + " is not valid in that charset. The fix rewrites it."
            );
        }

        @Override
        public int since() {
            return 11;
        }

        @Override
        protected void run(Scan s) {
            List<Migrations.Change> found = new ArrayList<>();
            new Visitor(s) {
                @Override
                public Void visitNewClass(NewClassTree n, Void v) {
                    if (n.getArguments().size() == 2
                            && s.is(n, "java.lang.String")
                            && charset(n.getArguments().get(1)) instanceof String charset
                            && Scan.strip(n.getArguments().getFirst()) instanceof MethodInvocationTree read
                            && calls(s, read, "java.nio.file.Files", "readAllBytes", 1)
                            && Scan.receiver(read) != null
                            && !s.hasComment(n))
                        add(
                                n,
                                s.text(Scan.receiver(read)) + ".readString(" + s.text(read.getArguments().getFirst())
                                        + charset + ")",
                                "readString"
                        );
                    return super.visitNewClass(n, v);
                }

                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (Scan.name(m).equals("write")
                            && m.getArguments().size() >= 2
                            && calls(s, m, "java.nio.file.Files", "write", m.getArguments().size())
                            && Scan.receiver(m) != null
                            && Scan.strip(m.getArguments().get(1)) instanceof MethodInvocationTree bytes
                            && calls(s, bytes, "java.lang.String", "getBytes", 1)
                            && charset(bytes.getArguments().getFirst()) instanceof String charset
                            && !s.hasComment(m)) {
                        StringBuilder more = new StringBuilder();
                        for (ExpressionTree o : m.getArguments().subList(2, m.getArguments().size()))
                            more.append(", ").append(s.text(o));
                        add(
                                m,
                                s.text(Scan.receiver(m)) + ".writeString(" + s.text(m.getArguments().getFirst())
                                        + ", " + s.text(Scan.receiver(bytes)) + charset + more + ")",
                                "writeString"
                        );
                    }
                    return super.visitMethodInvocation(m, v);
                }

                private void add(Tree t, String to, String method) {
                    found.add(new Migrations.Change(
                            t,
                            to,
                            String.valueOf(s.type(t)),
                            t,
                            "Can be replaced with 'Files." + method + "()'",
                            "Use Files." + method + "()"
                    ));
                }

                /**
                 * The charset {@code e} as another argument, "" for UTF-8, or null if it is no {@code Charset}.
                 */
                private String charset(ExpressionTree e) {
                    if (!s.isA(e, "java.nio.charset.Charset")) return null;
                    Element x = s.element(Scan.strip(e));
                    boolean utf8 = x != null
                            && x.getSimpleName().contentEquals("UTF_8")
                            && Objects.toString(x.getEnclosingElement()).equals("java.nio.charset.StandardCharsets");
                    return utf8 ? "" : ", " + s.text(e);
                }
            }.run();
            if (found.isEmpty()) return;
            for (Migrations.Change c : Migrations.confirmed(s, found)) Migrations.report(s, c);
        }
    }

    static final class DeconstructionCanBeUsed extends Inspection {
        DeconstructionCanBeUsed() {
            super(
                    "DeconstructionCanBeUsed",
                    "style",
                    Types.REQUIRED,
                    "`if (o instanceof Point p) { int x = p.x(); int y = p.y(); ... }` for a record, whose components "
                            + "can"
                            + " be variables of a record pattern: `if (o instanceof Point(int x, int y))`. Only if the "
                            + "block"
                            + " starts with a variable for each component and `p` is used for nothing else. The fix "
                            + "rewrites"
                            + " it."
            );
        }

        @Override
        public int since() {
            return 21;
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitIf(IfTree i, Void v) {
                    if (i.getThenStatement() instanceof BlockTree then) {
                        ExpressionTree c = Scan.strip(i.getCondition());
                        while (c instanceof BinaryTree b && b.getKind() == Tree.Kind.CONDITIONAL_AND)
                            c = Scan.strip(b.getLeftOperand());
                        if (c instanceof InstanceOfTree of && of.getPattern() instanceof BindingPatternTree p)
                            check(of, p.getVariable(), then);
                    }
                    return super.visitIf(i, v);
                }

                private void check(InstanceOfTree test, VariableTree p, BlockTree then) {
                    String name = p.getName().toString();
                    if (!(s.type(p.getType()) instanceof DeclaredType d)
                            || !(d.asElement() instanceof TypeElement record)
                            || record.getKind() != ElementKind.RECORD
                            || !d.getTypeArguments().isEmpty()
                            || record.getRecordComponents().isEmpty())
                        return;
                    List<String> names = record.getRecordComponents().stream()
                            .map(c -> c.getSimpleName().toString())
                            .toList();
                    String[] parts = new String[names.size()];
                    List<Fix.Edit> edits = new ArrayList<>();
                    for (StatementTree t : then.getStatements()
                            .subList(0, Math.min(names.size(), then.getStatements().size()))) {
                        if (!(t instanceof VariableTree x)
                                || !(x.getInitializer() instanceof MethodInvocationTree m)
                                || !m.getArguments().isEmpty()
                                || !(Scan.receiver(m) instanceof IdentifierTree on)
                                || !on.getName().contentEquals(name)
                                || !names.contains(Scan.name(m))
                                || !x.getModifiers().getAnnotations().isEmpty()
                                || s.hasComment(x))
                            return;
                        int k = names.indexOf(Scan.name(m));
                        if (parts[k] != null
                                || x.getType() != null
                                        && s.type(x.getType()) != null
                                        && !s.typeUtils().isSameType(
                                                s.type(x.getType()),
                                                record.getRecordComponents().get(k).asType()
                                        ))
                            return;
                        parts[k] = s.source().substring(s.start(x), Migrations.nameAt(s, x) + x.getName().length());
                        edits.add(Migrations.deleteLine(s.source(), s.start(x), s.end(x)));
                    }
                    if (edits.size() < names.size()
                            || uses(Migrations.enclosingBody(getCurrentPath()), name) != names.size())
                        return;
                    int end = Migrations.nameAt(s, p) + name.length();
                    edits.addFirst(
                            new Fix.Edit(s.start(p), end, s.text(p.getType()) + "(" + String.join(", ", parts) + ")")
                    );
                    if (compiles(s, edits))
                        s.report(
                                test.getPattern(),
                                "The variable '" + name + "' can be replaced with a record pattern",
                                new Fix("Use a record pattern", edits)
                        );
                }
            }.run();
        }
    }
}
