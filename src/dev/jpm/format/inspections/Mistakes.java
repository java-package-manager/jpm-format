package dev.jpm.format.inspections;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.BlockTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.ConditionalExpressionTree;
import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewArrayTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ThrowTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TypeCastTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreeScanner;
import dev.jpm.format.api.Fix;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.NestingKind;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Inspections of code that compiles and does something else than it looks like, or fails when it runs.
 */
final class Mistakes {
    private Mistakes() {
    }

    static List<Inspection> all() {
        return List.of(
                new NullThrown(),
                new CovariantEquals(),
                new ClassExplicitlyAnnotation(),
                new EscapedSpace(),
                new NegativeIntConstantInLongContext(),
                new StringTokenizerDelimiter(),
                new UseOfIndexZeroInJDBCResultSet(),
                new ScheduledThreadPoolExecutorWithZeroCoreThreads(),
                new ExternalizableWithoutPublicNoArgConstructor(),
                new SerializableRecordContainsIgnoredMembers(),
                new EndlessStream(),
                new SuspiciousTernaryOperatorInVarargsCall(),
                new SuspiciousArrayCast(),
                new StaticInitializerReferencesSubClass(),
                new StaticMethodReferencedViaSubclass(),
                new StaticFieldReferencedViaSubclass(),
                new InnerClassReferencedViaSubclass(),
                new DefaultAnnotationParam(),
                new MismatchedJavadocCode(),
                new SuspiciousInvocationHandlerImplementation(),
                new WriteOnlyObject()
        );
    }

    /**
     * Reports the name {@code name}, the first one at or after {@code from}.
     */
    private static void reportName(Scan s, int from, String name, String message) {
        int at = s.source().indexOf(name, from);
        if (at >= 0) s.report(at, at + name.length(), message, null);
    }

    static final class NullThrown extends Inspection {
        NullThrown() {
            super(
                    "NullThrown",
                    "correctness",
                    Types.NONE,
                    "`throw null`, which throws a `NullPointerException` that says nothing."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitThrow(ThrowTree t, Void v) {
                    if (Scan.isNull(t.getExpression()))
                        s.report(t.getExpression(), "'throw null' throws a NullPointerException");
                    return super.visitThrow(t, v);
                }
            }.run();
        }
    }

    static final class CovariantEquals extends Inspection {
        CovariantEquals() {
            super(
                    "CovariantEquals",
                    "correctness",
                    Types.NONE,
                    "`equals(Person other)` in a class without `equals(Object)`: collections and `Objects.equals()` do "
                            + "not"
                            + " call it."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("equals")) return;
            new Visitor(s) {
                @Override
                public Void visitClass(ClassTree c, Void v) {
                    List<MethodTree> equals = c.getMembers()
                            .stream()
                            .filter(m -> m instanceof MethodTree e
                                    && e.getName().contentEquals("equals")
                                    && e.getParameters().size() == 1
                                    && !e.getModifiers().getFlags().contains(Modifier.STATIC))
                            .map(MethodTree.class::cast)
                            .toList();
                    if (equals.stream()
                            .noneMatch(m -> Scan.simpleName(m.getParameters().getFirst().getType()).equals("Object")))
                        for (MethodTree m : equals)
                            reportName(
                                    s,
                                    s.end(m.getReturnType()),
                                    "equals",
                                    "This does not override 'equals(Object)', which collections call"
                            );
                    return super.visitClass(c, v);
                }
            }.run();
        }
    }

    static final class ClassExplicitlyAnnotation extends Inspection {
        ClassExplicitlyAnnotation() {
            super(
                    "ClassExplicitlyAnnotation",
                    "correctness",
                    Types.REQUIRED,
                    "A class or an interface that extends an annotation interface, which does not make it an "
                            + "annotation."
                            + " Subclasses of an `AnnotationLiteral` are meant to."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitClass(ClassTree c, Void v) {
                    if (!Scan.simpleName(c.getExtendsClause()).equals("AnnotationLiteral"))
                        for (Tree t : c.getImplementsClause())
                            if (s.element(t) instanceof TypeElement e && e.getKind() == ElementKind.ANNOTATION_TYPE)
                                s.report(t, "'" + e.getSimpleName() + "' is an annotation: did you mean '@"
                                        + e.getSimpleName() + "'?");
                    return super.visitClass(c, v);
                }
            }.run();
        }
    }

    static final class EscapedSpace extends Inspection {
        EscapedSpace() {
            super(
                    "EscapedSpace",
                    "correctness",
                    Types.NONE,
                    "The escape `\\s` anywhere but at the end of a line in a text block, or in a row of them: it is a"
                            + " space, and not the `\\\\s` of a regular expression."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("\\s")) return;
            new Visitor(s) {
                @Override
                public Void visitLiteral(LiteralTree l, Void v) {
                    if (l.getKind() == Tree.Kind.STRING_LITERAL || l.getKind() == Tree.Kind.CHAR_LITERAL) check(l);
                    return null;
                }

                private void check(LiteralTree l) {
                    String src = s.source();
                    boolean block = src.startsWith("\"\"\"", s.start(l));
                    int end = s.end(l);
                    for (int i = s.start(l); i < end - 1; i++) {
                        if (src.charAt(i) != '\\') continue;
                        int from = i++;
                        if (src.charAt(i) != 's') continue;
                        while (src.startsWith("\\s", i + 1)) i += 2;
                        boolean row = i - from > 1;
                        char next = src.charAt(i + 1);
                        if (!row && !(block && (next == '\n' || next == '\r')))
                            s.report(from, i + 1, "'\\s' is a space: a regular expression needs '\\\\s'", null);
                    }
                }
            }.run();
        }
    }

    static final class NegativeIntConstantInLongContext extends Inspection {
        NegativeIntConstantInLongContext() {
            super(
                    "NegativeIntConstantInLongContext",
                    "correctness",
                    Types.REQUIRED,
                    "A hexadecimal `int` constant that is negative where a `long` is needed: `x & 0xFFFFFFFF` leaves "
                            + "the"
                            + " `long` `x` as it is, as the constant is -1. `0xFFFFFFFFL` is the lower 32 bits."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("0x", "0X")) return;
            new Visitor(s) {
                @Override
                public Void visitLiteral(LiteralTree l, Void v) {
                    if (l.getKind() == Tree.Kind.INT_LITERAL
                            && l.getValue() instanceof Integer i
                            && i < 0
                            && s.text(l).regionMatches(true, 0, "0x", 0, 2)
                            && widened(l))
                        s.report(l, "This is the int " + i + ", made a long: add 'L' if its upper bits should be 0");
                    return null;
                }

                private boolean widened(LiteralTree l) {
                    return switch (parent()) {
                        case BinaryTree b -> b.getKind() != Tree.Kind.LEFT_SHIFT
                                && b.getKind() != Tree.Kind.RIGHT_SHIFT
                                && b.getKind() != Tree.Kind.UNSIGNED_RIGHT_SHIFT
                                && s.primitive(b.getLeftOperand() == l ? b.getRightOperand() : b.getLeftOperand())
                                        == TypeKind.LONG;
                        case VariableTree x -> s.primitive(x.getType()) == TypeKind.LONG;
                        case AssignmentTree a -> s.primitive(a.getVariable()) == TypeKind.LONG;
                        case MethodInvocationTree m -> s.element(m) instanceof ExecutableElement e
                                && m.getArguments().contains(l)
                                && m.getArguments().indexOf(l) < e.getParameters().size()
                                && e.getParameters().get(m.getArguments().indexOf(l)).asType().getKind()
                                        == TypeKind.LONG;
                        case null, default -> false;
                    };
                }
            }.run();
        }
    }

    static final class StringTokenizerDelimiter extends Inspection {
        StringTokenizerDelimiter() {
            super(
                    "StringTokenizerDelimiter",
                    "correctness",
                    Types.REQUIRED,
                    "A character twice in the delimiters of a `StringTokenizer`: it splits at each of the characters, "
                            + "not"
                            + " at the whole string."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("StringTokenizer")) return;
            new Visitor(s) {
                @Override
                public Void visitNewClass(NewClassTree n, Void v) {
                    if (s.is(n, "java.util.StringTokenizer") && n.getArguments().size() >= 2)
                        check(n.getArguments().get(1));
                    return super.visitNewClass(n, v);
                }

                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (NewerJava.calls(s, m, "java.util.StringTokenizer", "nextToken", 1))
                        check(m.getArguments().getFirst());
                    return super.visitMethodInvocation(m, v);
                }

                private void check(ExpressionTree e) {
                    String text = Scan.string(e);
                    if (text != null && text.chars().distinct().count() < text.length())
                        s.report(e, "A character is here twice: each one is a delimiter, not the whole string");
                }
            }.run();
        }
    }

    static final class UseOfIndexZeroInJDBCResultSet extends Inspection {
        UseOfIndexZeroInJDBCResultSet() {
            super(
                    "UseOfIndexZeroInJDBCResultSet",
                    "correctness",
                    Types.REQUIRED,
                    "Column 0 of a `ResultSet` or parameter 0 of a `PreparedStatement`: they count from 1."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("java.sql")) return;
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    ExpressionTree on = Scan.receiver(m);
                    List<? extends ExpressionTree> args = m.getArguments();
                    String name = Scan.name(m);
                    if (on != null
                            && !args.isEmpty()
                            && Long.valueOf(0).equals(Scan.integer(args.getFirst()))
                            && ((name.startsWith("get") || name.startsWith("update")) && s.isA(on, "java.sql.ResultSet")
                                    || name.startsWith("set")
                                            && args.size() > 1
                                            && s.isA(on, "java.sql.PreparedStatement")))
                        s.report(args.getFirst(), "JDBC counts from 1");
                    return super.visitMethodInvocation(m, v);
                }
            }.run();
        }
    }

    static final class ScheduledThreadPoolExecutorWithZeroCoreThreads extends Inspection {
        private static final String POOL = "java.util.concurrent.ScheduledThreadPoolExecutor";

        ScheduledThreadPoolExecutorWithZeroCoreThreads() {
            super(
                    "ScheduledThreadPoolExecutorWithZeroCoreThreads",
                    "correctness",
                    Types.REQUIRED,
                    "A `ScheduledThreadPoolExecutor` with no core threads, which may have no thread to run its tasks."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("ScheduledThreadPoolExecutor")) return;
            new Visitor(s) {
                @Override
                public Void visitNewClass(NewClassTree n, Void v) {
                    if (s.isA(n, POOL)) check(n.getArguments());
                    return super.visitNewClass(n, v);
                }

                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (Scan.receiver(m) != null
                            && Scan.calls(m, "setCorePoolSize", 1)
                            && s.isA(Scan.receiver(m), POOL))
                        check(m.getArguments());
                    return super.visitMethodInvocation(m, v);
                }

                private void check(List<? extends ExpressionTree> args) {
                    if (!args.isEmpty() && Long.valueOf(0).equals(Scan.integer(args.getFirst())))
                        s.report(args.getFirst(), "Without core threads, the pool may run nothing");
                }
            }.run();
        }
    }

    static final class ExternalizableWithoutPublicNoArgConstructor extends Inspection {
        ExternalizableWithoutPublicNoArgConstructor() {
            super(
                    "ExternalizableWithoutPublicNoArgConstructor",
                    "correctness",
                    Types.REQUIRED,
                    "An `Externalizable` class without a public constructor that takes no arguments: reading one fails "
                            + "with"
                            + " an `InvalidClassException`. One with a `writeReplace()` is not read itself."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("Externaliz")) return;
            new Visitor(s) {
                @Override
                public Void visitClass(ClassTree c, Void v) {
                    if (c.getKind() == Tree.Kind.CLASS
                            && !c.getSimpleName().isEmpty()
                            && s.element(c) instanceof TypeElement t
                            && !t.getModifiers().contains(Modifier.ABSTRACT)
                            && s.isA(t.asType(), "java.io.Externalizable")
                            && t.getEnclosedElements().stream().noneMatch(e -> readable(e)))
                        reportName(
                                s,
                                s.source().indexOf("class", Math.max(s.start(c), s.end(c.getModifiers()))) + 5,
                                c.getSimpleName().toString(),
                                "An Externalizable class needs a public constructor without parameters"
                        );
                    return super.visitClass(c, v);
                }

                private static boolean readable(Element e) {
                    return e instanceof ExecutableElement x
                            && x.getParameters().isEmpty()
                            && (x.getSimpleName().contentEquals("writeReplace")
                                    || x.getKind() == ElementKind.CONSTRUCTOR
                                            && x.getModifiers().contains(Modifier.PUBLIC));
                }
            }.run();
        }
    }

    static final class SerializableRecordContainsIgnoredMembers extends Inspection {
        private static final Set<String> IGNORED = Set.of(
                "writeObject", "readObject", "readObjectNoData", "writeExternal", "readExternal"
        );

        SerializableRecordContainsIgnoredMembers() {
            super(
                    "SerializableRecordContainsIgnoredMembers",
                    "correctness",
                    Types.REQUIRED,
                    "`readObject()`, `writeObject()`, `serialPersistentFields` and the like in a serializable record:"
                            + " serialization ignores them there."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("record ")) return;
            new Visitor(s) {
                @Override
                public Void visitClass(ClassTree c, Void v) {
                    if (c.getKind() == Tree.Kind.RECORD
                            && s.element(c) instanceof TypeElement t
                            && s.isA(t.asType(), "java.io.Serializable"))
                        for (Tree m : c.getMembers()) check(m);
                    return super.visitClass(c, v);
                }

                private void check(Tree member) {
                    String message = "Serialization ignores this in a record";
                    if (member instanceof MethodTree m
                            && IGNORED.contains(m.getName().toString())
                            && m.getParameters().size() == (m.getName().contentEquals("readObjectNoData") ? 0 : 1)
                            && m.getParameters().stream().allMatch(p -> stream(p.getType())))
                        reportName(s, s.end(m.getReturnType()), m.getName().toString(), message);
                    else if (member instanceof VariableTree f
                            && f.getName().contentEquals("serialPersistentFields")
                            && f.getModifiers().getFlags().contains(Modifier.STATIC))
                        reportName(s, s.end(f.getType()), "serialPersistentFields", message);
                }

                private boolean stream(Tree type) {
                    return s.isA(type, "java.io.ObjectInput") || s.isA(type, "java.io.ObjectOutput");
                }
            }.run();
        }
    }

    static final class EndlessStream extends Inspection {
        private static final Set<String> ENDS = Set.of(
                "collect",
                "toList",
                "toArray",
                "count",
                "reduce",
                "sum",
                "min",
                "max",
                "average",
                "summaryStatistics",
                "sorted"
        );
        private static final Set<String> KEEPS = Set.of(
                "map",
                "mapToInt",
                "mapToLong",
                "mapToDouble",
                "mapToObj",
                "boxed",
                "asLongStream",
                "asDoubleStream",
                "filter",
                "skip",
                "unordered",
                "sequential",
                "parallel",
                "distinct"
        );

        EndlessStream() {
            super(
                    "EndlessStream",
                    "correctness",
                    Types.REQUIRED,
                    "`Stream.iterate(0, i -> i + 1).toList()`: a stream without an end, from `iterate()` or "
                            + "`generate()`,"
                            + " given to an operation that needs all of it. It lacks a `limit()` or `takeWhile()`."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("iterate(", "generate(")) return;
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (ENDS.contains(Scan.name(m))) check(m);
                    return super.visitMethodInvocation(m, v);
                }

                private void check(MethodInvocationTree m) {
                    ExpressionTree on = Scan.receiver(m);
                    while (on != null
                            && Scan.strip(on) instanceof MethodInvocationTree c
                            && s.isA(c, "java.util.stream.BaseStream")) {
                        if (KEEPS.contains(Scan.name(c))) {
                            on = Scan.receiver(c);
                            continue;
                        }
                        boolean endless = Scan.calls(c, "iterate", 2) || Scan.calls(c, "generate", 1);
                        if (endless
                                && s.element(c) instanceof ExecutableElement e
                                && e.getModifiers().contains(Modifier.STATIC)
                                && s.elementUtils().getPackageOf(e).getQualifiedName()
                                        .contentEquals("java.util.stream")) {
                            int at = s.source().indexOf(Scan.name(m), s.end(Scan.receiver(m)));
                            s.report(
                                    at,
                                    at + Scan.name(m).length(),
                                    "The stream has no end, and '" + Scan.name(m) + "()' needs all of it",
                                    null
                            );
                        }
                        return;
                    }
                }
            }.run();
        }
    }

    static final class SuspiciousTernaryOperatorInVarargsCall extends Inspection {
        SuspiciousTernaryOperatorInVarargsCall() {
            super(
                    "SuspiciousTernaryOperatorInVarargsCall",
                    "correctness",
                    Types.REQUIRED,
                    "`String.format(\"%s\", all ? array : \"none\")`: with an array in only one branch, the array is "
                            + "passed"
                            + " as one argument, not as the arguments."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("?")) return;
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    check(m, m.getArguments());
                    return super.visitMethodInvocation(m, v);
                }

                @Override
                public Void visitNewClass(NewClassTree n, Void v) {
                    check(n, n.getArguments());
                    return super.visitNewClass(n, v);
                }

                private void check(Tree call, List<? extends ExpressionTree> args) {
                    if (args.isEmpty()
                            || !(Scan.strip(args.getLast()) instanceof ConditionalExpressionTree c)
                            || !(s.element(call) instanceof ExecutableElement e)
                            || !e.isVarArgs()
                            || args.size() != e.getParameters().size()
                            || !(e.getParameters().getLast().asType() instanceof ArrayType many)
                            || many.getComponentType().getKind().isPrimitive())
                        return;
                    TypeMirror a = s.type(c.getTrueExpression()), b = s.type(c.getFalseExpression());
                    if (a == null || b == null || a.getKind() == TypeKind.NULL || b.getKind() == TypeKind.NULL) return;
                    if (objects(a) != objects(b)
                            && (a.getKind() == TypeKind.ARRAY) != (b.getKind() == TypeKind.ARRAY))
                        s.report(c, "The array is passed as one argument, since the other branch is none");
                }

                private static boolean objects(TypeMirror t) {
                    return t instanceof ArrayType a && !a.getComponentType().getKind().isPrimitive();
                }
            }.run();
        }
    }

    static final class SuspiciousArrayCast extends Inspection {
        SuspiciousArrayCast() {
            super(
                    "SuspiciousArrayCast",
                    "correctness",
                    Types.REQUIRED,
                    "A cast of an array to one of a more specific type, `(Long[]) numbers`, which fails unless the "
                            + "array"
                            + " was made as one. The results of calls are left alone, as are generic arrays."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("[])")) return;
            new Visitor(s) {
                @Override
                public Void visitTypeCast(TypeCastTree c, Void v) {
                    ExpressionTree e = Scan.strip(c.getExpression());
                    if (!(e instanceof MethodInvocationTree)
                            && s.type(c.getType()) instanceof ArrayType to
                            && s.type(e) instanceof ArrayType from
                            && to.getComponentType() instanceof DeclaredType narrow
                            && from.getComponentType() instanceof DeclaredType wide
                            && !s.typeUtils().isSameType(s.typeUtils().erasure(narrow), s.typeUtils().erasure(wide))
                            && s.typeUtils().isSubtype(s.typeUtils().erasure(narrow), s.typeUtils().erasure(wide)))
                        s.report(c.getType(), "The cast fails unless the array was created as '" + to + "'");
                    return super.visitTypeCast(c, v);
                }
            }.run();
        }
    }

    static final class StaticInitializerReferencesSubClass extends Inspection {
        StaticInitializerReferencesSubClass() {
            super(
                    "StaticInitializerReferencesSubClass",
                    "correctness",
                    Types.REQUIRED,
                    "A class that creates an object of its own subclass while it is initialized: `static final Parent "
                            + "NONE ="
                            + " new Child();`. Two threads that need one class each wait for each other forever. "
                            + "Private"
                            + " subclasses, which others cannot need first, are left alone."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitClass(ClassTree c, Void v) {
                    if (c.getKind() == Tree.Kind.CLASS && s.element(c) instanceof TypeElement t)
                        for (Tree m : c.getMembers()) {
                            if (m instanceof VariableTree f
                                    && f.getModifiers().getFlags().contains(Modifier.STATIC)
                                    && f.getInitializer() != null)
                                check(f.getInitializer(), t);
                            if (m instanceof BlockTree b && b.isStatic()) check(b, t);
                        }
                    return super.visitClass(c, v);
                }

                private void check(Tree init, TypeElement t) {
                    new TreeScanner<Void, Void>() {
                        @Override
                        public Void visitClass(ClassTree c, Void v) {
                            return null;
                        }

                        @Override
                        public Void visitLambdaExpression(LambdaExpressionTree l, Void v) {
                            return null;
                        }

                        @Override
                        public Void visitNewClass(NewClassTree n, Void v) {
                            if (n.getClassBody() == null
                                    && s.type(n) instanceof DeclaredType d
                                    && d.asElement() instanceof TypeElement sub
                                    && !sub.equals(t)
                                    && !sub.getModifiers().contains(Modifier.PRIVATE)
                                    && s.isA(d, t.getQualifiedName().toString()))
                                s.report(
                                        n.getIdentifier(),
                                        "'" + t.getSimpleName() + "' needs its subclass '" + sub.getSimpleName()
                                                + "' while it is initialized, which can deadlock"
                                );
                            return super.visitNewClass(n, v);
                        }
                    }.scan(init, null);
                }
            }.run();
        }
    }

    /**
     * Reports members named through a subclass of the class that declares them.
     */
    private abstract static class ViaSubclass extends Inspection {
        private final String what;

        ViaSubclass(String id, String what, String summary) {
            super(id, "style", Types.REQUIRED, summary);
            this.what = what;
        }

        abstract boolean applies(Element e);

        @Override
        protected final void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitImport(ImportTree i, Void v) {
                    return null;
                }

                @Override
                public Void visitMemberSelect(MemberSelectTree m, Void v) {
                    if (s.element(m) instanceof Element e
                            && applies(e)
                            && e.getEnclosingElement() instanceof TypeElement owner
                            && s.element(m.getExpression()) instanceof TypeElement via
                            && !via.equals(owner)
                            && owner.asType().getKind() != TypeKind.ERROR
                            && via.asType().getKind() != TypeKind.ERROR
                            && (owner.getModifiers().contains(Modifier.PUBLIC)
                                    || here(owner) && !owner.getModifiers().contains(Modifier.PRIVATE))
                            && s.start(m.getExpression()) >= 0)
                        s.report(
                                m.getExpression(),
                                what + " '" + e.getSimpleName() + "' is declared in '" + owner.getSimpleName()
                                        + "', not in '" + via.getSimpleName() + "'",
                                m.getExpression().toString().contains("<")
                                        ? null
                                        : s.replace(
                                                "Name '" + owner.getSimpleName() + "'",
                                                m.getExpression(),
                                                here(owner) && owner.getNestingKind() == NestingKind.TOP_LEVEL
                                                        ? owner.getSimpleName().toString()
                                                        : NewerJava.named(s, owner.getQualifiedName().toString())
                                        )
                        );
                    return super.visitMemberSelect(m, v);
                }

                private boolean here(TypeElement t) {
                    Tree own = s.root().getPackageName();
                    return s.elementUtils().getPackageOf(t).getQualifiedName()
                            .contentEquals(own == null ? "" : own.toString());
                }
            }.run();
        }
    }

    static final class StaticMethodReferencedViaSubclass extends ViaSubclass {
        StaticMethodReferencedViaSubclass() {
            super(
                    "StaticMethodReferencedViaSubclass",
                    "The static method",
                    "`Child.create()` for a static method that `Parent` declares. The fix names the class that has it."
            );
        }

        @Override
        boolean applies(Element e) {
            return e.getKind() == ElementKind.METHOD && e.getModifiers().contains(Modifier.STATIC);
        }
    }

    static final class StaticFieldReferencedViaSubclass extends ViaSubclass {
        StaticFieldReferencedViaSubclass() {
            super(
                    "StaticFieldReferencedViaSubclass",
                    "The static field",
                    "`Child.MAX` for a static field that `Parent` declares. The fix names the class that has it."
            );
        }

        @Override
        boolean applies(Element e) {
            return e.getKind() == ElementKind.FIELD
                    && e.getModifiers().contains(Modifier.STATIC)
                    && !e.getSimpleName().contentEquals("class");
        }
    }

    static final class InnerClassReferencedViaSubclass extends ViaSubclass {
        InnerClassReferencedViaSubclass() {
            super(
                    "InnerClassReferencedViaSubclass",
                    "The class",
                    "`Child.Entry` for a nested class that `Parent` declares. The fix names the class that has it."
            );
        }

        @Override
        boolean applies(Element e) {
            return e instanceof TypeElement && e.getModifiers().contains(Modifier.STATIC);
        }
    }

    static final class DefaultAnnotationParam extends Inspection {
        DefaultAnnotationParam() {
            super(
                    "DefaultAnnotationParam",
                    "complexity",
                    Types.REQUIRED,
                    "An annotation's element set to the value it has anyway: `@Test(timeout = 0)`. The fix removes it."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitAnnotation(AnnotationTree a, Void v) {
                    List<? extends ExpressionTree> args = a.getArguments();
                    for (int i = 0; i < args.size(); i++)
                        if (args.get(i) instanceof AssignmentTree set
                                && s.element(set.getVariable()) instanceof ExecutableElement e
                                && e.getDefaultValue() != null
                                && same(Scan.strip(set.getExpression()), e.getDefaultValue().getValue()))
                            report(a, args, i, e);
                    return super.visitAnnotation(a, v);
                }

                private void report(AnnotationTree a, List<? extends ExpressionTree> args, int i, ExecutableElement e) {
                    int from = s.start(args.get(i)), to = s.end(args.get(i));
                    if (args.size() == 1) from = s.start(((AssignmentTree) args.getFirst()).getExpression());
                    if (args.size() == 1
                            && s.source().startsWith(e.getSimpleName().toString(), s.start(args.getFirst())))
                        from = s.start(args.getFirst());
                    Fix.Edit edit = args.size() == 1
                            ? new Fix.Edit(s.end(a.getAnnotationType()), s.end(a), "")
                            : i == 0
                                    ? new Fix.Edit(from, s.start(args.get(1)), "")
                                    : new Fix.Edit(s.end(args.get(i - 1)), to, "");
                    s.report(
                            from,
                            to,
                            "This is the default of '" + e.getSimpleName() + "'",
                            s.hasComment(a) ? null : new Fix("Remove it", List.of(edit))
                    );
                }

                private boolean same(ExpressionTree e, Object value) {
                    if (e instanceof NewArrayTree n)
                        return n.getInitializers() != null
                                && n.getInitializers().isEmpty()
                                && value instanceof List<?> l
                                && l.isEmpty();
                    if (value instanceof VariableElement constant) return constant.equals(s.element(e));
                    if (value instanceof TypeMirror t)
                        return e instanceof MemberSelectTree m
                                && m.getIdentifier().contentEquals("class")
                                && s.type(m.getExpression()) instanceof TypeMirror is
                                && s.typeUtils().isSameType(s.typeUtils().erasure(is), s.typeUtils().erasure(t));
                    Long number = Scan.integer(e);
                    if (number != null)
                        return value instanceof Number n && !(n instanceof Double) && !(n instanceof Float)
                                && n.longValue() == number;
                    return e instanceof LiteralTree l && value.equals(l.getValue());
                }
            }.run();
        }
    }

    static final class MismatchedJavadocCode extends Inspection {
        private static final Pattern RETURNS = Pattern.compile(
                "@return\\s+(?:\\{@code\\s+|<code>|<tt>)?(true|false|null)\\b"
        );

        MismatchedJavadocCode() {
            super(
                    "MismatchedJavadocCode",
                    "correctness",
                    Types.REQUIRED,
                    "Javadoc that says `@return true` where the method returns nothing, a number or a string, or"
                            + " `@return null` where it returns a primitive value."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("@return")) return;
            new Visitor(s) {
                @Override
                public Void visitMethod(MethodTree m, Void v) {
                    String doc = m.getReturnType() == null ? null : s.types().trees().getDocComment(getCurrentPath());
                    TypeMirror type = doc == null ? null : s.type(m.getReturnType());
                    if (type != null) {
                        Matcher says = RETURNS.matcher(doc);
                        if (says.find() && !fits(says.group(1), type))
                            s.report(
                                    m.getReturnType(),
                                    "The Javadoc says this returns '" + says.group(1) + "', but it returns '" + type
                                            + "'"
                            );
                    }
                    return super.visitMethod(m, v);
                }

                private boolean fits(String value, TypeMirror type) {
                    TypeKind kind = type.getKind();
                    if (kind == TypeKind.VOID) return false;
                    if (value.equals("null")) return !kind.isPrimitive();
                    return kind == TypeKind.BOOLEAN
                            || !kind.isPrimitive() && !type.toString().equals("java.lang.String");
                }
            }.run();
        }
    }

    static final class SuspiciousInvocationHandlerImplementation extends Inspection {
        SuspiciousInvocationHandlerImplementation() {
            super(
                    "SuspiciousInvocationHandlerImplementation",
                    "correctness",
                    Types.REQUIRED,
                    "An `InvocationHandler` that never looks at which method was called: `hashCode()`, `equals()` and"
                            + " `toString()` of the proxy come to it too. One that only throws is meant to."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("InvocationHandler", "newProxyInstance")) return;
            new Visitor(s) {
                @Override
                public Void visitLambdaExpression(LambdaExpressionTree l, Void v) {
                    if (l.getParameters().size() == 3 && s.is(l, "java.lang.reflect.InvocationHandler"))
                        check(l, l.getParameters().get(1), l.getBody());
                    return super.visitLambdaExpression(l, v);
                }

                @Override
                public Void visitMethod(MethodTree m, Void v) {
                    if (m.getName().contentEquals("invoke")
                            && m.getParameters().size() == 3
                            && m.getBody() != null
                            && s.is(m.getParameters().get(1).getType(), "java.lang.reflect.Method")
                            && s.element(m) instanceof ExecutableElement e
                            && e.getEnclosingElement() instanceof TypeElement t
                            && s.isA(t.asType(), "java.lang.reflect.InvocationHandler"))
                        check(m.getReturnType(), m.getParameters().get(1), m.getBody());
                    return super.visitMethod(m, v);
                }

                private void check(Tree at, VariableTree method, Tree body) {
                    if (Migrations.mentions(body, method.getName().toString())
                            || body instanceof BlockTree b
                                    && b.getStatements().size() == 1
                                    && b.getStatements().getFirst() instanceof ThrowTree)
                        return;
                    s.report(at, "'hashCode()', 'equals()' and 'toString()' come here too: look at the method");
                }
            }.run();
        }
    }

    static final class WriteOnlyObject extends Inspection {
        private static final Set<String> OWN_STATE = Set.of(
                "java.util.concurrent.atomic.AtomicInteger",
                "java.util.concurrent.atomic.AtomicLong",
                "java.util.concurrent.atomic.AtomicBoolean",
                "java.util.concurrent.atomic.AtomicReference",
                "java.util.concurrent.atomic.LongAdder",
                "java.util.concurrent.atomic.DoubleAdder",
                "java.util.BitSet",
                "java.util.StringJoiner"
        );

        WriteOnlyObject() {
            super(
                    "WriteOnlyObject",
                    "suspicious",
                    Types.REQUIRED,
                    "A local `AtomicInteger`, `AtomicReference`, `LongAdder`, `BitSet`, `StringJoiner` or the like "
                            + "that is"
                            + " changed and never read."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("Atomic", "Adder", "BitSet", "StringJoiner")) return;
            new Visitor(s) {
                @Override
                public Void visitVariable(VariableTree x, Void v) {
                    if (s.element(x) instanceof VariableElement e
                            && e.getKind() == ElementKind.LOCAL_VARIABLE
                            && Scan.strip(x.getInitializer()) instanceof NewClassTree n
                            && n.getClassBody() == null
                            && s.typeUtils().erasure(e.asType()) instanceof DeclaredType t
                            && OWN_STATE.contains(t.toString()))
                        check(x, e);
                    return super.visitVariable(x, v);
                }

                private void check(VariableTree x, VariableElement e) {
                    int[] uses = {0, 0};
                    new TreeScanner<Void, Void>() {
                        @Override
                        public Void visitExpressionStatement(ExpressionStatementTree t, Void v) {
                            if (Scan.strip(t.getExpression()) instanceof MethodInvocationTree m
                                    && Scan.receiver(m) instanceof IdentifierTree i
                                    && e.equals(s.element(i))
                                    && m.getArguments().stream()
                                            .noneMatch(a -> Scan.strip(a) instanceof LambdaExpressionTree))
                                uses[0]++;
                            return super.visitExpressionStatement(t, v);
                        }

                        @Override
                        public Void visitIdentifier(IdentifierTree i, Void v) {
                            if (i.getName().equals(x.getName()) && e.equals(s.element(i))) uses[1]++;
                            return null;
                        }
                    }.scan(parent(), null);
                    if (uses[0] > 0 && uses[0] == uses[1]) {
                        int at = Migrations.nameAt(s, x);
                        s.report(at, at + x.getName().length(), "'" + x.getName() + "' is changed but never read",
                                null);
                    }
                }
            }.run();
        }
    }
}
