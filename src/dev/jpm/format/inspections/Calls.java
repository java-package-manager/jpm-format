package dev.jpm.format.inspections;

import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.TreePath;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.PrimitiveType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import javax.lang.model.type.WildcardType;
import javax.lang.model.util.ElementFilter;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.List;
import java.util.Set;

/**
 * Inspections of calls that compile although an argument cannot be what the method needs.
 */
final class Calls {
    private Calls() {
    }

    static List<Inspection> all() {
        return List.of(
                new EqualsBetweenInconvertibleTypes(),
                new SuspiciousMethodCalls(),
                new ArrayObjectsEquals(),
                new NewStringBufferWithCharArgument(),
                new NullArgumentToVariableArgMethod(),
                new ReflectionForUnavailableAnnotation(),
                new ThreadWithDefaultRunMethod()
        );
    }

    /**
     * The method that {@code m} calls, or null if it is not known.
     */
    static ExecutableElement method(Scan s, MethodInvocationTree m) {
        return s.element(m) instanceof ExecutableElement e ? e : null;
    }

    static boolean in(ExecutableElement method, String type) {
        return method != null
                && method.getEnclosingElement() instanceof TypeElement t
                && t.getQualifiedName().contentEquals(type);
    }

    /**
     * True if the only parameter of {@code method}, or its first one, is an {@code Object}.
     */
    private static boolean takesObject(Scan s, ExecutableElement method) {
        return method != null
                && !method.getParameters().isEmpty()
                && s.types().is(method.getParameters().getFirst().asType(), "java.lang.Object");
    }

    /**
     * True if the call at {@code path} is what an assertion expects to be false, as a test of {@code equals} does.
     */
    static boolean expectedFalse(TreePath path) {
        TreePath up = path.getParentPath();
        while (up != null && up.getLeaf() instanceof ParenthesizedTree) up = up.getParentPath();
        return up != null && up.getLeaf() instanceof MethodInvocationTree m && Scan.name(m).equals("assertFalse");
    }

    /**
     * What is known of the class of a value of type {@code t}, boxed: a class or an array, or null.
     */
    private static TypeMirror known(Scan s, TypeMirror t) {
        return switch (t) {
            case null -> null;
            case PrimitiveType p -> s.typeUtils().boxedClass(p).asType();
            case TypeVariable v -> known(s, v.getUpperBound());
            case WildcardType w -> known(s, w.getExtendsBound());
            case ArrayType a -> a;
            case DeclaredType d when d.getKind() == TypeKind.DECLARED -> s.typeUtils().erasure(d);
            default -> null;
        };
    }

    /**
     * True if no object can be both an {@code a} and a {@code b}, and the two have no supertype in common that says when its
     * objects are equal, as {@code List} does for an {@code ArrayList} and a {@code LinkedList}. {@code Collection} only says that
     * a list and a set are never equal.
     */
    static boolean neverEqual(Scan s, TypeMirror a, TypeMirror b) {
        TypeMirror x = known(s, a), y = known(s, b);
        if (x == null || y == null || x.getKind() == TypeKind.ARRAY && y.getKind() == TypeKind.ARRAY) return false;
        if (s.typeUtils().isSubtype(x, y) || s.typeUtils().isSubtype(y, x)) return false;
        if (x instanceof DeclaredType d && y instanceof DeclaredType e) {
            TypeElement c = (TypeElement) d.asElement(), f = (TypeElement) e.asElement();
            if (open(c) && f.getKind().isInterface() || open(f) && c.getKind().isInterface()) return false;
        }
        return !shareEquals(s, x, y);
    }

    /**
     * True if a subclass of {@code t} may implement any interface.
     */
    private static boolean open(TypeElement t) {
        return !t.getModifiers().contains(Modifier.FINAL);
    }

    private static boolean shareEquals(Scan s, TypeMirror a, TypeMirror b) {
        for (TypeMirror up : s.typeUtils().directSupertypes(a)) {
            if (s.types().is(up, "java.lang.Object")) continue;
            TypeMirror erased = s.typeUtils().erasure(up);
            boolean says = !s.types().is(up, "java.util.Collection") && declaresEquals(s, up);
            if (says && s.typeUtils().isSubtype(b, erased) || shareEquals(s, erased, b)) return true;
        }
        return false;
    }

    private static boolean declaresEquals(Scan s, TypeMirror type) {
        return type instanceof DeclaredType d
                && ElementFilter.methodsIn(d.asElement().getEnclosedElements())
                        .stream()
                        .anyMatch(
                                m -> m.getSimpleName().contentEquals("equals")
                                        && m.getParameters().size() == 1
                                        && takesObject(s, m)
                        );
    }

    /**
     * {@code t} as messages show it: without packages.
     */
    static String shown(TypeMirror t) {
        return t.toString().replaceAll("@[\\w.]+(\\([^)]*\\))? ?", "").replaceAll("\\b[a-z_][\\w]*\\.", "");
    }

    static final class EqualsBetweenInconvertibleTypes extends Inspection {
        EqualsBetweenInconvertibleTypes() {
            super(
                    "EqualsBetweenInconvertibleTypes",
                    "correctness",
                    Types.REQUIRED,
                    "`a.equals(b)` or `Objects.equals(a, b)` where no object can be of both types, such as a `Long` "
                            + "and an `int`,"
                            + " so that they are never equal. Not reported: types with a common supertype that defines "
                            + "`equals`, such as"
                            + " two kinds of `List`, and the argument of `assertFalse`."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    ExpressionTree a = null, b = null;
                    if (Scan.calls(m, "equals", 1)) {
                        a = Scan.receiver(m);
                        b = m.getArguments().getFirst();
                    } else if (Scan.calls(m, "equals", 2) && in(method(s, m), "java.util.Objects")) {
                        a = m.getArguments().getFirst();
                        b = m.getArguments().getLast();
                    }
                    if (a != null && !expectedFalse(getCurrentPath()) && takesObject(s, method(s, m))) {
                        TypeMirror x = s.type(a), y = s.type(b);
                        if (x != null && y != null && neverEqual(s, x, y)) {
                            s.report(
                                    m,
                                    "'equals()' between '" + shown(x) + "' and '" + shown(y)
                                            + "', which are never equal"
                            );
                        }
                    }
                    return super.visitMethodInvocation(m, v);
                }
            }.run();
        }
    }

    static final class SuspiciousMethodCalls extends Inspection {
        /**
         * The methods that take any object, and which type argument of the collection or map it is compared with.
         */
        private static final Set<String> ELEMENT = Set.of("contains", "remove", "indexOf", "lastIndexOf");
        private static final Set<String> KEY = Set.of("get", "containsKey", "remove", "getOrDefault");

        SuspiciousMethodCalls() {
            super(
                    "SuspiciousMethodCalls",
                    "correctness",
                    Types.REQUIRED,
                    "A call such as `list.contains(o)` or `map.get(key)` with an object that cannot be in the "
                            + "collection, as its"
                            + " type and that of the elements or keys exclude each other: `longs.contains(1)` for a "
                            + "`List<Long>`. These"
                            + " methods take any `Object`, so that it compiles. The argument of `assertFalse` is not "
                            + "reported."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    String name = Scan.name(m);
                    ExpressionTree r = Scan.receiver(m);
                    boolean element = ELEMENT.contains(name),
                            key = KEY.contains(name),
                            value = name.equals("containsValue");
                    if (r != null && (element || key || value) && !m.getArguments().isEmpty())
                        check(m, r, element, value);
                    return super.visitMethodInvocation(m, v);
                }

                private void check(MethodInvocationTree m, ExpressionTree r, boolean element, boolean value) {
                    TypeMirror in = null;
                    if (element && s.isA(r, "java.util.Collection"))
                        in = argument(s.type(r), "java.util.Collection", 0);
                    else if (s.isA(r, "java.util.Map")) in = argument(s.type(r), "java.util.Map", value ? 1 : 0);
                    if (in == null || expectedFalse(getCurrentPath()) || !takesObject(s, method(s, m))) return;
                    ExpressionTree arg = m.getArguments().getFirst();
                    TypeMirror given = s.type(arg);
                    if (given == null || !neverEqual(s, in, given)) return;
                    s.report(arg, "'" + shown(s.type(r)) + "' cannot contain a '" + shown(given) + "'");
                }

                private TypeMirror argument(TypeMirror type, String of, int k) {
                    if (type instanceof TypeVariable t) return argument(t.getUpperBound(), of, k);
                    if (!(type instanceof DeclaredType d)) return null;
                    if (s.types().is(d, of))
                        return d.getTypeArguments().size() > k ? d.getTypeArguments().get(k) : null;
                    for (TypeMirror up : s.typeUtils().directSupertypes(d))
                        if (s.isA(up, of)) return argument(up, of, k);
                    return null;
                }
            }.run();
        }
    }

    static final class ArrayObjectsEquals extends Inspection {
        ArrayObjectsEquals() {
            super(
                    "ArrayObjectsEquals",
                    "correctness",
                    Types.REQUIRED,
                    "`Objects.equals(a, b)` on arrays, which compares identity, and `Arrays.equals` and "
                            + "`Arrays.hashCode` on arrays"
                            + " of arrays, which do so for the inner ones. The fix calls the method that looks at the "
                            + "elements."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    boolean equals = Scan.calls(m, "equals", 2);
                    if (equals || Scan.calls(m, "hashCode", 1)) check(m, equals);
                    return super.visitMethodInvocation(m, v);
                }

                private void check(MethodInvocationTree m, boolean equals) {
                    List<? extends ExpressionTree> args = m.getArguments();
                    if (!(s.type(args.getFirst()) instanceof ArrayType a)
                            || !(s.type(args.getLast()) instanceof ArrayType b))
                        return;
                    ExecutableElement method = method(s, m);
                    boolean deep = a.getComponentType().getKind() == TypeKind.ARRAY
                            && b.getComponentType().getKind() == TypeKind.ARRAY;
                    String use;
                    if (equals && in(method, "java.util.Objects")) use = deep ? "deepEquals" : "equals";
                    else if (deep && in(method, "java.util.Arrays")) use = equals ? "deepEquals" : "deepHashCode";
                    else return;
                    boolean fits = deep
                            || s.typeUtils().isSameType(a, b)
                            || !a.getComponentType().getKind().isPrimitive()
                                    && !b.getComponentType().getKind().isPrimitive();
                    String all = s.source().substring(s.start(args.getFirst()), s.end(args.getLast()));
                    s.report(
                            m,
                            "'" + Scan.name(m) + "()' compares " + (deep ? "the inner arrays" : "the arrays")
                                    + " by identity",
                            fits
                                    ? s.replace(
                                            "Use Arrays." + use + "()",
                                            m,
                                            "java.util.Arrays." + use + "(" + all + ")"
                                    )
                                    : null
                    );
                }
            }.run();
        }
    }

    static final class NewStringBufferWithCharArgument extends Inspection {
        NewStringBufferWithCharArgument() {
            super(
                    "NewStringBufferWithCharArgument",
                    "correctness",
                    Types.REQUIRED,
                    "`new StringBuilder('(')` or `new StringBuffer(c)` with a `char`, which is taken as the initial "
                            + "capacity and not as"
                            + " text. The fix passes a string."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitNewClass(NewClassTree n, Void v) {
                    if (n.getArguments().size() == 1
                            && Scan.simpleName(n.getIdentifier()).startsWith("StringBu")
                            && (s.is(n, "java.lang.StringBuilder") || s.is(n, "java.lang.StringBuffer"))
                            && s.primitive(n.getArguments().getFirst()) == TypeKind.CHAR) {
                        ExpressionTree arg = n.getArguments().getFirst();
                        s.report(
                                arg,
                                "'char' is taken as the initial capacity",
                                s.replace("Pass a string", arg, string(arg))
                        );
                    }
                    return super.visitNewClass(n, v);
                }

                private String string(ExpressionTree arg) {
                    String text = s.text(arg);
                    if (!(arg instanceof LiteralTree)) return "String.valueOf(" + text + ")";
                    String c = text.substring(1, text.length() - 1);
                    return "\"" + (c.equals("\"") ? "\\\"" : c.equals("\\'") ? "'" : c) + "\"";
                }
            }.run();
        }
    }

    static final class NullArgumentToVariableArgMethod extends Inspection {
        NullArgumentToVariableArgMethod() {
            super(
                    "NullArgumentToVariableArgMethod",
                    "suspicious",
                    Types.REQUIRED,
                    "`null` as the only argument for a varargs parameter: the method gets `null` instead of an array "
                            + "with one `null`."
                            + " Cast it to the type that is meant. Not reported: a parameter such as `char...`, where "
                            + "only the array can be"
                            + " `null`, and reflection (`getMethod(name, null)`), where `null` stands for none."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (nullLast(m.getArguments())) check(method(s, m), m.getArguments());
                    return super.visitMethodInvocation(m, v);
                }

                @Override
                public Void visitNewClass(NewClassTree n, Void v) {
                    if (nullLast(n.getArguments()) && s.element(n) instanceof ExecutableElement e)
                        check(e, n.getArguments());
                    return super.visitNewClass(n, v);
                }

                private boolean nullLast(List<? extends ExpressionTree> args) {
                    return !args.isEmpty() && Scan.isNull(args.getLast());
                }

                private void check(ExecutableElement method, List<? extends ExpressionTree> args) {
                    if (method == null || !method.isVarArgs() || reflective(method)) return;
                    if (method.getParameters().size() != args.size()) return;
                    if (method.getParameters().getLast().asType() instanceof ArrayType a
                            && a.getComponentType().getKind().isPrimitive())
                        return;
                    s.report(
                            args.getLast(),
                            "'null' is passed as the whole array of '"
                                    + method.getParameters().getLast().getSimpleName() + "'"
                    );
                }

                private boolean reflective(ExecutableElement method) {
                    return in(method, "java.lang.Class")
                            || s.elementUtils()
                                    .getPackageOf(method)
                                    .getQualifiedName()
                                    .contentEquals("java.lang.reflect");
                }
            }.run();
        }
    }

    static final class ReflectionForUnavailableAnnotation extends Inspection {
        private static final Set<String> METHODS = Set.of(
                "isAnnotationPresent",
                "getAnnotation",
                "getAnnotationsByType",
                "getDeclaredAnnotation",
                "getDeclaredAnnotationsByType"
        );

        ReflectionForUnavailableAnnotation() {
            super(
                    "ReflectionForUnavailableAnnotation",
                    "correctness",
                    Types.REQUIRED,
                    "`isAnnotationPresent(X.class)`, `getAnnotation(X.class)` and the like for an annotation without"
                            + " `@Retention(RetentionPolicy.RUNTIME)`, which reflection never finds."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (METHODS.contains(Scan.name(m))
                            && m.getArguments().size() == 1
                            && Scan.strip(m.getArguments().getFirst()) instanceof MemberSelectTree c
                            && c.getIdentifier().contentEquals("class")
                            && s.element(c.getExpression()) instanceof TypeElement a
                            && a.getKind() == ElementKind.ANNOTATION_TYPE
                            && !runtime(a)
                            && reflective(method(s, m))) {
                        s.report(c, "Annotation '" + a.getSimpleName() + "' is not retained for reflection");
                    }
                    return super.visitMethodInvocation(m, v);
                }

                private boolean runtime(TypeElement a) {
                    Retention r = a.getAnnotation(Retention.class);
                    return r != null && r.value() == RetentionPolicy.RUNTIME;
                }

                private boolean reflective(Element method) {
                    if (method == null) return false;
                    String in = s.elementUtils().getPackageOf(method).getQualifiedName().toString();
                    return in.equals("java.lang") || in.equals("java.lang.reflect");
                }
            }.run();
        }
    }

    static final class ThreadWithDefaultRunMethod extends Inspection {
        ThreadWithDefaultRunMethod() {
            super(
                    "ThreadWithDefaultRunMethod",
                    "suspicious",
                    Types.REQUIRED,
                    "`new Thread()` without a `Runnable` and without overriding `run()`, which does nothing when it is "
                            + "started."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitNewClass(NewClassTree n, Void v) {
                    if (Scan.simpleName(n.getIdentifier()).equals("Thread")
                            && s.is(n.getIdentifier(), "java.lang.Thread")
                            && (n.getClassBody() == null
                                    || n.getClassBody().getMembers().stream().noneMatch(this::isRun))
                            && n.getArguments().stream()
                                    .allMatch(a -> s.is(a, "java.lang.String") || s.is(a, "java.lang.ThreadGroup"))) {
                        s.report(n.getIdentifier(), "Thread without a 'Runnable' or a 'run()' method does nothing");
                    }
                    return super.visitNewClass(n, v);
                }

                private boolean isRun(Tree member) {
                    return member instanceof MethodTree m
                            && m.getName().contentEquals("run")
                            && m.getParameters().isEmpty();
                }
            }.run();
        }
    }
}
