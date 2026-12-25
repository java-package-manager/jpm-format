package dev.jpm.format.inspections;

import com.sun.source.tree.ArrayAccessTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompoundAssignmentTree;
import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.IfTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewArrayTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.StatementTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TypeCastTree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;

import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Inspections of calls and expressions that do nothing, or that a shorter one replaces.
 */
final class Redundant {
    private static final String STRING = "java.lang.String";

    private static final Map<String, TypeKind> BOXES = Map.of(
            "java.lang.Integer",
            TypeKind.INT,
            "java.lang.Long",
            TypeKind.LONG,
            "java.lang.Short",
            TypeKind.SHORT,
            "java.lang.Byte",
            TypeKind.BYTE,
            "java.lang.Character",
            TypeKind.CHAR,
            "java.lang.Boolean",
            TypeKind.BOOLEAN,
            "java.lang.Double",
            TypeKind.DOUBLE,
            "java.lang.Float",
            TypeKind.FLOAT
    );

    /**
     * The start of a variable whose type is inferred.
     */
    private static final Pattern VAR = Pattern.compile("(?:(?:final|@[\\w.]+)\\s+)*var\\s");

    private Redundant() {
    }

    static List<Inspection> all() {
        return List.of(
                new StringOperationCanBeSimplified(),
                new RedundantStreamOptionalCall(),
                new RedundantCollectionOperation(),
                new RedundantArrayCreation(),
                new RedundantTypeArguments(),
                new UnnecessaryBoxing(),
                new UnnecessaryUnboxing()
        );
    }

    /**
     * Collects expressions that a shorter one replaces, and reports those that javac confirms.
     */
    private abstract static class Shorter extends Inspection.Visitor {
        private final List<Migrations.Change> found = new ArrayList<>();
        private final Map<Tree, int[]> at = new IdentityHashMap<>();

        Shorter(Scan s) {
            super(s);
        }

        /**
         * Notes that {@code to}, of the type {@code type}, does the same as {@code e}. {@code from} is where the
         * redundant part of {@code e} starts; it goes on to the end.
         */
        void shorter(ExpressionTree e, String to, TypeMirror type, int from, String message, String fix) {
            if (type == null || s.hasComment(e)) return;
            found.add(new Migrations.Change(e, to, type.toString(), e, message, fix));
            at.put(e, new int[]{from, s.end(e)});
        }

        void report(boolean sameCall) {
            run();
            if (found.isEmpty()) return;
            for (Migrations.Change c : Migrations.confirmed(s, found, sameCall)) {
                int[] range = at.get(c.node());
                s.report(range[0], range[1], c.message(), s.replace(c.description(), c.node(), c.replacement()));
            }
        }

        /**
         * Where the name of the method that {@code m} calls starts, after its receiver {@code on} and the dot.
         */
        int nameStart(MethodInvocationTree m, ExpressionTree on) {
            return s.source().indexOf(Scan.name(m), s.end(on));
        }

        /**
         * {@code e} as it can be written where {@code whole} is now.
         */
        String inPlaceOf(ExpressionTree whole, ExpressionTree e) {
            boolean alone = switch (parent()) {
                case MethodInvocationTree m -> m.getArguments().contains(whole);
                case NewClassTree n -> n.getArguments().contains(whole);
                case VariableTree _, ReturnTree _, AssignmentTree _, ParenthesizedTree _ -> true;
                case ArrayAccessTree a -> a.getIndex() == whole;
                case null, default -> false;
            };
            return alone ? s.text(Scan.strip(e)) : Expressions.operand(s, e);
        }
    }

    static final class StringOperationCanBeSimplified extends Inspection {
        private static final Set<String> SAME_ON_BUILDERS =
                Set.of("substring", "charAt", "length", "indexOf", "lastIndexOf");

        StringOperationCanBeSimplified() {
            super(
                    "StringOperationCanBeSimplified",
                    "complexity",
                    Types.REQUIRED,
                    "Calls that make the string they already have: `name.toString()`, `new String(name)`,"
                            + " `name.substring(0)`, the end in `name.substring(2, name.length())`, and"
                            + " `builder.toString().substring(1, 3)`, which the builder can do itself. A `new "
                            + "String(...)`"
                            + " that is compared with `==` or kept in a `static final` field is meant to be another "
                            + "object."
                            + " The fix removes the call."
            );
        }

        @Override
        protected void run(Scan s) {
            new Shorter(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    ExpressionTree on = Scan.receiver(m);
                    if (on != null
                            && !on.toString().equals("super")
                            && !(parent() instanceof ExpressionStatementTree))
                        check(m, on);
                    return super.visitMethodInvocation(m, v);
                }

                private void check(MethodInvocationTree m, ExpressionTree on) {
                    List<? extends ExpressionTree> args = m.getArguments();
                    boolean string = s.is(on, STRING);
                    if (string && Scan.calls(m, "toString", 0)) {
                        remove(m, on, "'toString()' on a string returns the string itself");
                    } else if (string && Scan.calls(m, "substring", 1) && isZero(args.getFirst())) {
                        remove(m, on, "'substring(0)' is the whole string");
                    } else if ((string || builder(on))
                            && Scan.calls(m, "substring", 2)
                            && Scan.pure(on)
                            && Scan.calls(Scan.strip(args.get(1)), "length", 0)
                            && Scan.same(Scan.receiver((MethodInvocationTree) Scan.strip(args.get(1))), on)) {
                        if (string && isZero(args.getFirst()))
                            remove(m, on, "'substring()' from the start to the end is the whole string");
                        else
                            shorter(
                                    m,
                                    s.source().substring(s.start(m), s.end(args.getFirst())) + ")",
                                    s.type(m),
                                    s.start(args.get(1)),
                                    "'substring()' goes to the end without this argument",
                                    "Remove the argument"
                            );
                    } else if (Scan.strip(on) instanceof MethodInvocationTree to
                            && Scan.calls(to, "toString", 0)
                            && Scan.receiver(to) != null
                            && builder(Scan.receiver(to))
                            && SAME_ON_BUILDERS.contains(Scan.name(m))
                            && args.stream().allMatch(a -> s.is(a, STRING) || s.primitive(a) != null)) {
                        shorter(
                                m,
                                s.text(Scan.receiver(to)) + "." + s.source().substring(nameStart(m, on), s.end(m)),
                                s.type(m),
                                nameStart(to, Scan.receiver(to)),
                                "'" + Scan.name(m) + "()' works on the builder itself, without a string",
                                "Remove 'toString()'"
                        );
                    }
                }

                private void remove(MethodInvocationTree m, ExpressionTree on, String message) {
                    shorter(m, inPlaceOf(m, on), s.type(m), nameStart(m, on), message, "Remove the call");
                }

                private boolean builder(ExpressionTree e) {
                    return s.is(e, "java.lang.StringBuilder") || s.is(e, "java.lang.StringBuffer");
                }

                private static boolean isZero(ExpressionTree e) {
                    return Long.valueOf(0).equals(Scan.integer(e));
                }

                @Override
                public Void visitNewClass(NewClassTree n, Void v) {
                    if (n.getClassBody() == null && s.is(n, STRING) && !identity(parent())) {
                        List<? extends ExpressionTree> args = n.getArguments();
                        String to = args.isEmpty()
                                ? "\"\""
                                : args.size() == 1 && s.is(args.getFirst(), STRING)
                                ? inPlaceOf(n, args.getFirst())
                                : null;
                        if (to != null)
                            shorter(n, to, s.type(n), s.start(n), "A string needs no copy", "Remove 'new String()'");
                    }
                    return super.visitNewClass(n, v);
                }

                private static boolean identity(Tree parent) {
                    return parent instanceof BinaryTree b
                            && (b.getKind() == Tree.Kind.EQUAL_TO || b.getKind() == Tree.Kind.NOT_EQUAL_TO)
                            || parent instanceof MethodInvocationTree m && Scan.name(m).endsWith("Same")
                            || parent instanceof VariableTree x
                                    && x.getModifiers().getFlags().contains(Modifier.FINAL)
                                    && x.getModifiers().getFlags().contains(Modifier.STATIC);
                }
            }.report(false);
        }
    }

    static final class RedundantStreamOptionalCall extends Inspection {
        private static final Set<String> STREAMS = Set.of(
                "java.util.stream.Stream",
                "java.util.stream.IntStream",
                "java.util.stream.LongStream",
                "java.util.stream.DoubleStream"
        );

        /**
         * What a stream ends with that has the same result in any order.
         */
        private static final Set<String> ANY_ORDER = Set.of("count", "anyMatch", "allMatch", "noneMatch");

        RedundantStreamOptionalCall() {
            super(
                    "RedundantStreamOptionalCall",
                    "complexity",
                    Types.REQUIRED,
                    "Steps of a `Stream` or `Optional` that change nothing: `map(x -> x)`, `filter(x -> true)`,"
                            + " `sorted()` before `count()`, `anyMatch()` or `collect(Collectors.toSet())`, and"
                            + " `distinct()` twice, on the stream of a `Set` or before what does not count duplicates."
                            + " The fix removes the step."
            );
        }

        @Override
        public int since() {
            return 8;
        }

        @Override
        protected void run(Scan s) {
            new Shorter(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    ExpressionTree on = Scan.receiver(m);
                    if (on != null && of(m)) {
                        String why = why(m, Scan.strip(on));
                        if (why != null)
                            shorter(
                                    m,
                                    s.text(on),
                                    s.type(m),
                                    nameStart(m, on),
                                    "'" + Scan.name(m) + "()' is redundant: " + why,
                                    "Remove '" + Scan.name(m) + "()'"
                            );
                    }
                    return super.visitMethodInvocation(m, v);
                }

                private boolean of(ExpressionTree call) {
                    if (!(call instanceof MethodInvocationTree m)) return false;
                    ExecutableElement method = Calls.method(s, m);
                    return Calls.in(method, "java.util.Optional")
                            || STREAMS.stream().anyMatch(t -> Calls.in(method, t));
                }

                private String why(MethodInvocationTree m, ExpressionTree on) {
                    List<? extends ExpressionTree> args = m.getArguments();
                    return switch (Scan.name(m)) {
                        case "map" -> args.size() == 1 && identity(args.getFirst()) ? "it returns what it gets" : null;
                        case "filter" -> args.size() == 1
                                && Scan.strip(args.getFirst()) instanceof LambdaExpressionTree l
                                && l.getBody() instanceof ExpressionTree e
                                && Boolean.TRUE.equals(Scan.bool(e))
                                ? "it lets everything through"
                                : null;
                        case "sorted" -> anyOrder() ? "the order makes no difference to what follows" : null;
                        case "distinct" -> of(on) && Scan.calls(on, "distinct", 0) || set(on)
                                ? "there are no duplicates"
                                : anyOrder() && !next("count") ? "duplicates make no difference to what follows" : null;
                        default -> null;
                    };
                }

                /**
                 * The call on the result of the one being visited, or null.
                 */
                private MethodInvocationTree next() {
                    TreePath up = getCurrentPath().getParentPath();
                    return up.getParentPath() != null
                            && up.getParentPath().getLeaf() instanceof MethodInvocationTree n
                            && n.getMethodSelect() == up.getLeaf()
                            && of(n)
                            ? n
                            : null;
                }

                private boolean next(String name) {
                    MethodInvocationTree n = next();
                    return n != null && Scan.name(n).equals(name);
                }

                private boolean anyOrder() {
                    MethodInvocationTree n = next();
                    if (n == null) return false;
                    if (ANY_ORDER.contains(Scan.name(n))) return true;
                    return Scan.calls(n, "collect", 1)
                            && Scan.strip(n.getArguments().getFirst()) instanceof MethodInvocationTree c
                            && Calls.in(Calls.method(s, c), "java.util.stream.Collectors")
                            && (Scan.calls(c, "toSet", 0) || Scan.calls(c, "toUnmodifiableSet", 0));
                }

                private boolean set(ExpressionTree on) {
                    return Scan.calls(on, "stream", 0)
                            && Scan.receiver((MethodInvocationTree) on) instanceof ExpressionTree of
                            && s.isA(of, "java.util.Set")
                            && !s.isA(of, "java.util.SortedSet");
                }

                private boolean identity(ExpressionTree e) {
                    return switch (Scan.strip(e)) {
                        case LambdaExpressionTree l -> l.getParameters().size() == 1
                                && l.getBody() instanceof ExpressionTree b
                                && Scan.strip(b) instanceof IdentifierTree i
                                && i.getName().equals(l.getParameters().getFirst().getName());
                        case MethodInvocationTree m -> Scan.calls(m, "identity", 0)
                                && (Calls.in(Calls.method(s, m), "java.util.function.Function")
                                        || Calls.in(Calls.method(s, m), "java.util.function.UnaryOperator"));
                        default -> false;
                    };
                }
            }.report(false);
        }
    }

    static final class RedundantCollectionOperation extends Inspection {
        RedundantCollectionOperation() {
            super(
                    "RedundantCollectionOperation",
                    "complexity",
                    Types.REQUIRED,
                    "Roundabout ways to use a collection: `c.containsAll(List.of(x))` (`c.contains(x)`),"
                            + " `map.keySet().contains(k)` (`map.containsKey(k)`), `map.values().isEmpty()`"
                            + " (`map.isEmpty()`), and a question that the call answers itself:"
                            + " `if (c.contains(x)) c.remove(x);`, `if (!set.contains(x)) set.add(x);`."
                            + " The fix rewrites it."
            );
        }

        @Override
        protected void run(Scan s) {
            new Shorter(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    ExpressionTree on = Scan.receiver(m);
                    if (on != null) {
                        if (Scan.calls(m, "containsAll", 1) && s.isA(on, "java.util.Collection"))
                            only(m, on, Scan.strip(m.getArguments().getFirst()));
                        if (Scan.strip(on) instanceof MethodInvocationTree view) view(m, view);
                    }
                    return super.visitMethodInvocation(m, v);
                }

                private void only(MethodInvocationTree m, ExpressionTree on, ExpressionTree arg) {
                    if (!(arg instanceof MethodInvocationTree one) || one.getArguments().size() != 1) return;
                    ExecutableElement method = Calls.method(s, one);
                    boolean single = switch (Scan.name(one)) {
                        case "singletonList", "singleton" -> Calls.in(method, "java.util.Collections");
                        case "of" -> !method.isVarArgs()
                                && (Calls.in(method, "java.util.List") || Calls.in(method, "java.util.Set"));
                        default -> false;
                    };
                    if (single)
                        rewrite(
                                m,
                                s.text(on) + ".contains(" + s.text(one.getArguments().getFirst()) + ")",
                                "contains()"
                        );
                }

                private void view(MethodInvocationTree m, MethodInvocationTree view) {
                    ExpressionTree map = Scan.receiver(view);
                    if (map == null
                            || !view.getArguments().isEmpty()
                            || !s.isA(map, "java.util.Map")
                            || map.toString().equals("super")
                            || map.toString().equals("this"))
                        return;
                    String name = Scan.name(view);
                    if (!name.equals("keySet") && !name.equals("values") && !name.equals("entrySet")) return;
                    if (Scan.calls(m, "size", 0) || Scan.calls(m, "isEmpty", 0))
                        rewrite(m, s.text(map) + "." + Scan.name(m) + "()", Scan.name(m) + "()");
                    if (Scan.calls(m, "contains", 1) && !name.equals("entrySet")) {
                        String is = name.equals("keySet") ? "containsKey" : "containsValue";
                        rewrite(m, s.text(map) + "." + is + "(" + s.text(m.getArguments().getFirst()) + ")", is + "()");
                    }
                }

                private void rewrite(MethodInvocationTree m, String to, String is) {
                    shorter(m, to, s.type(m), s.start(m), "'" + is + "' does the same", "Use '" + is + "'");
                }

                @Override
                public Void visitIf(IfTree i, Void v) {
                    List<? extends StatementTree> then = Scan.statements(i.getThenStatement());
                    ExpressionTree c = Scan.strip(i.getCondition());
                    boolean not = c.getKind() == Tree.Kind.LOGICAL_COMPLEMENT;
                    if (not) c = Scan.strip(((UnaryTree) c).getExpression());
                    if (i.getElseStatement() == null
                            && then.size() == 1
                            && c instanceof MethodInvocationTree ask
                            && Scan.expression(then.getFirst()) instanceof MethodInvocationTree does
                            && answers(ask, does, not)
                            && !s.hasComment(i))
                        s.report(
                                i.getCondition(),
                                "'" + Scan.name(does) + "()' looks for the element itself",
                                s.replace("Remove the condition", i, s.text(then.getFirst()))
                        );
                    return super.visitIf(i, v);
                }

                private boolean answers(MethodInvocationTree ask, MethodInvocationTree does, boolean not) {
                    ExpressionTree on = Scan.receiver(ask);
                    if (on == null
                            || ask.getArguments().size() != 1
                            || does.getArguments().size() != 1
                            || !Scan.same(on, Scan.receiver(does))
                            || !Scan.pure(on)
                            || !Scan.same(ask.getArguments().getFirst(), does.getArguments().getFirst())
                            || !Scan.pure(ask.getArguments().getFirst()))
                        return false;
                    ExecutableElement method = Calls.method(s, does);
                    boolean object = method != null
                            && s.types().is(method.getParameters().getFirst().asType(), "java.lang.Object");
                    return switch (Scan.name(ask) + " " + Scan.name(does)) {
                        case "contains remove" -> !not && object && s.isA(on, "java.util.Collection");
                        case "containsKey remove" -> !not && object && s.isA(on, "java.util.Map");
                        case "contains add" -> not && s.isA(on, "java.util.Set");
                        default -> false;
                    };
                }
            }.report(false);
        }
    }

    static final class RedundantArrayCreation extends Inspection {
        RedundantArrayCreation() {
            super(
                    "RedundantArrayCreation",
                    "complexity",
                    Types.REQUIRED,
                    "An array created only to be passed as variable arguments, which the call does itself:"
                            + " `Arrays.asList(new String[]{\"a\", \"b\"})`. The fix passes the elements."
            );
        }

        @Override
        protected void run(Scan s) {
            new Shorter(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    check(m, m.getArguments());
                    return super.visitMethodInvocation(m, v);
                }

                @Override
                public Void visitNewClass(NewClassTree n, Void v) {
                    if (n.getClassBody() == null) check(n, n.getArguments());
                    return super.visitNewClass(n, v);
                }

                private void check(ExpressionTree call, List<? extends ExpressionTree> args) {
                    if (args.isEmpty()
                            || !(Scan.strip(args.getLast()) instanceof NewArrayTree a)
                            || a.getType() == null
                            || !(s.element(call) instanceof ExecutableElement e)
                            || !e.isVarArgs()
                            || e.getParameters().size() != args.size()
                            || !(s.type(a) instanceof ArrayType array))
                        return;
                    List<? extends ExpressionTree> elements = a.getInitializers();
                    String to;
                    if (elements == null || elements.isEmpty()) {
                        boolean empty = elements != null
                                || a.getDimensions().size() == 1
                                        && Long.valueOf(0).equals(Scan.integer(a.getDimensions().getFirst()));
                        if (!empty) return;
                        to = "";
                    } else {
                        if (elements.stream().anyMatch(x -> x instanceof NewArrayTree n && n.getType() == null)) return;
                        if (elements.size() == 1 && passedWhole(elements.getFirst(), array)) return;
                        to = s.source().substring(s.start(elements.getFirst()), s.end(elements.getLast()));
                    }
                    int from = to.isEmpty() && args.size() > 1
                            ? s.end(args.get(args.size() - 2))
                            : s.start(args.getLast());
                    String src = s.source();
                    shorter(
                            call,
                            src.substring(s.start(call), from) + to + src.substring(s.end(args.getLast()), s.end(call)),
                            s.type(call),
                            s.start(args.getLast()),
                            "The call creates the array for its variable arguments itself",
                            "Pass the elements"
                    );
                }

                /**
                 * True if {@code e} alone would be the array of arguments instead of its element.
                 */
                private boolean passedWhole(ExpressionTree e, ArrayType array) {
                    TypeMirror t = s.type(e);
                    return t == null || t.getKind() == TypeKind.NULL || s.typeUtils().isAssignable(t, array);
                }
            }.report(true);
        }
    }

    static final class RedundantTypeArguments extends Inspection {
        RedundantTypeArguments() {
            super(
                    "RedundantTypeArguments",
                    "complexity",
                    Types.REQUIRED,
                    "Type arguments of a call that the compiler infers: `Arrays.<String>asList(\"a\")`. The fix removes"
                            + " them."
            );
        }

        @Override
        protected void run(Scan s) {
            new Shorter(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    ExpressionTree on = Scan.receiver(m);
                    if (on != null && !m.getTypeArguments().isEmpty()) {
                        String src = s.source();
                        int from = src.lastIndexOf('<', s.start(m.getTypeArguments().getFirst()));
                        int to = src.indexOf('>', s.end(m.getTypeArguments().getLast())) + 1;
                        if (from > s.end(on) && to > from && !src.substring(from, to).contains("@"))
                            shorter(
                                    m,
                                    src.substring(s.start(m), from) + src.substring(to, s.end(m)).stripLeading(),
                                    s.type(m),
                                    from,
                                    "The compiler infers these type arguments",
                                    "Remove the type arguments"
                            );
                    }
                    return super.visitMethodInvocation(m, v);
                }
            }.report(true);
        }
    }

    /**
     * True if a value of any type can stand where {@code e}, a child of {@code path}'s leaf, is, and is converted as the
     * place asks for: an argument, or what is assigned, returned or cast.
     */
    private static boolean converted(Scan s, TreePath path, ExpressionTree e) {
        return switch (path.getLeaf()) {
            case MethodInvocationTree m -> m.getArguments().contains(e);
            case NewClassTree n -> n.getArguments().contains(e);
            case VariableTree x -> x.getInitializer() == e && !VAR.matcher(s.text(x)).lookingAt();
            case AssignmentTree a -> a.getExpression() == e;
            case ReturnTree _ -> function(path) instanceof MethodTree;
            default -> false;
        };
    }

    /**
     * The method or lambda that the leaf of {@code path} is in.
     */
    private static Tree function(TreePath path) {
        for (TreePath p = path; p != null; p = p.getParentPath())
            if (p.getLeaf() instanceof MethodTree
                    || p.getLeaf() instanceof LambdaExpressionTree
                    || p.getLeaf() instanceof ClassTree)
                return p.getLeaf();
        return null;
    }

    static final class UnnecessaryBoxing extends Inspection {
        UnnecessaryBoxing() {
            super(
                    "UnnecessaryBoxing",
                    "complexity",
                    Types.REQUIRED,
                    "`Integer.valueOf(n)` and the like where the compiler boxes the value itself: assigned, returned or"
                            + " passed to what takes an object. Calls that choose an overload are not reported. The fix"
                            + " removes the call."
            );
        }

        @Override
        protected void run(Scan s) {
            new Shorter(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    TreePath up = getCurrentPath().getParentPath();
                    if (Scan.calls(m, "valueOf", 1) && s.primitive(m.getArguments().getFirst()) != null) {
                        TypeKind boxes = BOXES.get(String.valueOf(s.type(m)));
                        ExpressionTree arg = m.getArguments().getFirst();
                        if (boxes == s.primitive(arg) && converted(s, up, m))
                            shorter(
                                    m,
                                    inPlaceOf(m, arg),
                                    s.type(arg),
                                    s.start(m),
                                    "The value is boxed without 'valueOf()'",
                                    "Remove 'valueOf()'"
                            );
                    }
                    return super.visitMethodInvocation(m, v);
                }
            }.report(false);
        }
    }

    static final class UnnecessaryUnboxing extends Inspection {
        UnnecessaryUnboxing() {
            super(
                    "UnnecessaryUnboxing",
                    "complexity",
                    Types.REQUIRED,
                    "`x.intValue()` on an `Integer`, and the like, where the compiler unboxes the value itself:"
                            + " assigned to a primitive, in arithmetic, as a condition. Calls that choose an overload, "
                            + "and"
                            + " those in a comparison that would compare objects without them, are not reported. The "
                            + "fix"
                            + " removes the call."
            );
        }

        @Override
        protected void run(Scan s) {
            new Shorter(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    ExpressionTree on = Scan.receiver(m);
                    if (on != null && m.getArguments().isEmpty()) {
                        TypeKind boxes = BOXES.get(String.valueOf(s.type(on)));
                        if (boxes != null
                                && Scan.name(m).equals(boxes.name().toLowerCase(Locale.ROOT) + "Value")
                                && unboxes(m))
                            shorter(
                                    m,
                                    inPlaceOf(m, on),
                                    s.type(on),
                                    nameStart(m, on),
                                    "The value is unboxed without '" + Scan.name(m) + "()'",
                                    "Remove '" + Scan.name(m) + "()'"
                            );
                    }
                    return super.visitMethodInvocation(m, v);
                }

                private boolean unboxes(ExpressionTree e) {
                    TreePath up = getCurrentPath().getParentPath();
                    return switch (up.getLeaf()) {
                        case MethodInvocationTree m -> primitiveParameter(m, m.getArguments().indexOf(e));
                        case NewClassTree n -> primitiveParameter(n, n.getArguments().indexOf(e));
                        case VariableTree x -> converted(s, up, e) && s.primitive(x.getType()) != null;
                        case AssignmentTree a -> converted(s, up, e) && s.primitive(a.getVariable()) != null;
                        case CompoundAssignmentTree a -> a.getExpression() == e && s.primitive(a.getVariable()) != null;
                        case ReturnTree _ -> function(up) instanceof MethodTree f
                                && s.primitive(f.getReturnType()) != null;
                        case BinaryTree b -> {
                            ExpressionTree other =
                                    Scan.strip(b.getLeftOperand() == e ? b.getRightOperand() : b.getLeftOperand());
                            boolean objects = (b.getKind() == Tree.Kind.EQUAL_TO
                                    || b.getKind() == Tree.Kind.NOT_EQUAL_TO)
                                    && other instanceof MethodInvocationTree o
                                    && Scan.name(o).endsWith("Value");
                            yield s.primitive(other) != null && !objects;
                        }
                        case UnaryTree _ -> true;
                        case IfTree _ -> true;
                        case ArrayAccessTree a -> a.getIndex() == e;
                        case TypeCastTree c -> s.primitive(c.getType()) != null;
                        case ParenthesizedTree _ -> up.getParentPath().getLeaf() instanceof IfTree;
                        default -> false;
                    };
                }

                private boolean primitiveParameter(ExpressionTree call, int index) {
                    return index >= 0
                            && s.element(call) instanceof ExecutableElement e
                            && index < e.getParameters().size()
                            && e.getParameters().get(index).asType().getKind().isPrimitive();
                }
            }.report(false);
        }
    }
}
