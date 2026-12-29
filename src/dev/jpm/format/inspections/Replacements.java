package dev.jpm.format.inspections;

import com.sun.source.tree.ArrayAccessTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.CompoundAssignmentTree;
import com.sun.source.tree.ConditionalExpressionTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.NewArrayTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.SwitchExpressionTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TypeCastTree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.util.TreePath;
import dev.jpm.format.api.Fix;

import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.List;

/**
 * IntelliJ's inspections about calls and casts that something simpler does as well, or that cannot work.
 */
final class Replacements {
    private Replacements() {
    }

    static List<Inspection> all() {
        return List.of(
                new ReplaceAllNonRegex(),
                new Java8ListSort(),
                new SuspiciousToArrayCall(),
                new StringBufferReplaceableByString(),
                new RedundantCast()
        );
    }

    static final class ReplaceAllNonRegex extends Inspection {
        ReplaceAllNonRegex() {
            super(
                    "ReplaceAllNonRegex",
                    "performance",
                    Types.REQUIRED,
                    "`s.replaceAll(\"a, b\", \"c\")` with a pattern that has nothing special to regular expressions:"
                            + " `s.replace(\"a, b\", \"c\")` does the same without compiling one. The fix rewrites "
                            + "it."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (Scan.calls(m, "replaceAll", 2)
                            && m.getMethodSelect() instanceof MemberSelectTree select
                            && s.is(select.getExpression(), "java.lang.String")) {
                        String regex = Scan.string(m.getArguments().getFirst()),
                                by = Scan.string(m.getArguments().get(1));
                        if (regex != null
                                && by != null
                                && !regex.isEmpty()
                                && plain(regex, "\\^$.|?*+()[]{}")
                                && plain(by, "\\$")) {
                            int end = s.end(select);
                            s.report(
                                    m,
                                    "'replaceAll()' without a regular expression can be 'replace()'",
                                    Fix.replace("Use replace()", end - "replaceAll".length(), end, "replace")
                            );
                        }
                    }
                    return super.visitMethodInvocation(m, v);
                }
            }.run();
        }

        private static boolean plain(String text, String special) {
            return text.chars().noneMatch(c -> special.indexOf(c) >= 0);
        }
    }

    static final class Java8ListSort extends Inspection {
        Java8ListSort() {
            super(
                    "Java8ListSort",
                    "style",
                    Types.REQUIRED,
                    "`Collections.sort(list, comparator)`, which is `list.sort(comparator)`, and "
                            + "`Collections.sort(list)`,"
                            + " which is `list.sort(null)`. The fix rewrites it."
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
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    int n = m.getArguments().size();
                    if (Scan.name(m).equals("sort")
                            && (n == 1 || n == 2)
                            && m.getTypeArguments().isEmpty()
                            && s.element(m) instanceof ExecutableElement e
                            && e.getEnclosingElement() instanceof TypeElement t
                            && t.getQualifiedName().contentEquals("java.util.Collections")
                            && !s.hasComment(m)) {
                        ExpressionTree list = m.getArguments().getFirst();
                        String by = n == 1 ? "null" : s.text(m.getArguments().get(1));
                        s.report(
                                m,
                                "'Collections.sort()' can be 'List.sort()'",
                                s.replace("Use List.sort()", m, Expressions.operand(s, list) + ".sort(" + by + ")")
                        );
                    }
                    return super.visitMethodInvocation(m, v);
                }
            }.run();
        }
    }

    static final class SuspiciousToArrayCall extends Inspection {
        SuspiciousToArrayCall() {
            super(
                    "SuspiciousToArrayCall",
                    "suspicious",
                    Types.REQUIRED,
                    "`toArray()` with an array the elements do not fit in, such as `strings.toArray(new Integer[0])`, "
                            + "which throws"
                            + " an `ArrayStoreException`, and `(String[]) strings.toArray()`, which throws a"
                            + " `ClassCastException`, as the array is an `Object[]`."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitTypeCast(TypeCastTree c, Void v) {
                    if (Scan.strip(c.getExpression()) instanceof MethodInvocationTree m
                            && Scan.calls(m, "toArray", 0)
                            && elements(s, m) != null
                            && s.type(c) instanceof ArrayType to
                            && to.getComponentType() instanceof DeclaredType d
                            && !d.toString().equals("java.lang.Object")) {
                        s.report(c, "'toArray()' returns an 'Object[]', which is not a '" + s.text(c.getType()) + "'");
                    }
                    return super.visitTypeCast(c, v);
                }

                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (Scan.calls(m, "toArray", 1)
                            && s.type(m.getArguments().getFirst()) instanceof ArrayType a
                            && elements(s, m) instanceof DeclaredType from
                            && a.getComponentType() instanceof DeclaredType to
                            && !castable(s, from, to)) {
                        s.report(
                                m.getArguments().getFirst(),
                                "Elements of type '" + name(from) + "' do not fit in an array of '" + name(to) + "'"
                        );
                    }
                    return super.visitMethodInvocation(m, v);
                }
            }.run();
        }

        private static String name(DeclaredType t) {
            return t.asElement().getSimpleName().toString();
        }

        private static boolean castable(Scan s, TypeMirror from, TypeMirror to) {
            TypeMirror a = s.typeUtils().erasure(from), b = s.typeUtils().erasure(to);
            if (s.typeUtils().isSubtype(a, b) || s.typeUtils().isSubtype(b, a)) return true;
            TypeElement x = (TypeElement) ((DeclaredType) a).asElement(),
                    y = (TypeElement) ((DeclaredType) b).asElement();
            boolean classes = !x.getKind().isInterface() && !y.getKind().isInterface();
            return !classes && !x.getModifiers().contains(Modifier.FINAL) && !y.getModifiers().contains(Modifier.FINAL);
        }

        /**
         * The type of the elements of the collection {@code m} is called on, or null.
         */
        private static TypeMirror elements(Scan s, MethodInvocationTree m) {
            ExpressionTree r = Scan.receiver(m);
            if (r == null || !s.isA(r, "java.util.Collection") || !(s.type(r) instanceof DeclaredType t)) return null;
            TypeElement collection = s.elementUtils().getTypeElement("java.util.Collection");
            if (collection == null) return null;
            TypeMirror up = above(s, t, collection);
            if (!(up instanceof DeclaredType d) || d.getTypeArguments().size() != 1) return null;
            return d.getTypeArguments().getFirst();
        }

        private static TypeMirror above(Scan s, TypeMirror t, TypeElement wanted) {
            if (t instanceof DeclaredType d && d.asElement().equals(wanted)) return t;
            for (TypeMirror up : s.typeUtils().directSupertypes(t)) {
                TypeMirror found = above(s, up, wanted);
                if (found != null) return found;
            }
            return null;
        }
    }

    static final class StringBufferReplaceableByString extends Inspection {
        StringBufferReplaceableByString() {
            super(
                    "StringBufferReplaceableByString",
                    "performance",
                    Types.REQUIRED,
                    "`new StringBuilder().append(a).append(b).toString()` in one expression, which is `a + b`: javac "
                            + "makes faster"
                            + " code of that. The fix rewrites it."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (Scan.calls(m, "toString", 0)
                            && Scan.receiver(m) instanceof MethodInvocationTree chain
                            && !s.hasComment(m)) {
                        String sum = sum(s, chain);
                        if (sum != null) {
                            Tree p = parent();
                            boolean apart = p instanceof MemberSelectTree
                                    || p instanceof BinaryTree
                                    || p instanceof TypeCastTree;
                            s.report(
                                    m,
                                    "The string can be built with '+'",
                                    s.replace("Use +", m, apart ? "(" + sum + ")" : sum)
                            );
                        }
                    }
                    return super.visitMethodInvocation(m, v);
                }
            }.run();
        }

        private static String sum(Scan s, MethodInvocationTree last) {
            List<ExpressionTree> parts = new ArrayList<>();
            ExpressionTree e = last;
            while (e instanceof MethodInvocationTree m && Scan.calls(m, "append", 1)) {
                parts.addFirst(m.getArguments().getFirst());
                e = Scan.receiver(m);
            }
            if (parts.size() < 2 && !(e instanceof NewClassTree n && n.getArguments().size() == 1) || parts.isEmpty())
                return null;
            if (!(e instanceof NewClassTree n)
                    || n.getClassBody() != null
                    || !s.is(n, "java.lang.StringBuilder") && !s.is(n, "java.lang.StringBuffer")
                    || n.getArguments().size() > 1)
                return null;
            if (n.getArguments().size() == 1) {
                ExpressionTree a = n.getArguments().getFirst();
                if (Scan.string(a) != null) parts.addFirst(a);
                else if (Scan.integer(a) == null) return null;
            }
            for (ExpressionTree p : parts) {
                TypeMirror t = s.type(p);
                if (t == null || t.getKind() == TypeKind.ARRAY || t.getKind() == TypeKind.NULL) return null;
            }
            StringBuilder out = new StringBuilder();
            boolean text = s.is(parts.getFirst(), "java.lang.String")
                    || parts.size() > 1 && s.is(parts.get(1), "java.lang.String");
            if (!text) out.append("\"\" + ");
            for (int k = 0; k < parts.size(); k++)
                out.append(k == 0 ? "" : " + ").append(Expressions.operand(s, parts.get(k)));
            return out.toString();
        }
    }

    static final class RedundantCast extends Inspection {
        RedundantCast() {
            super(
                    "RedundantCast",
                    "complexity",
                    Types.REQUIRED,
                    "A cast to the type the expression has already: `(String) name` for a `String name`. Casts that "
                            + "choose an"
                            + " overload, a type argument or the type of a lambda are not reported. The fix removes "
                            + "it, and `jpm format` applies it without `linter.quickFix`."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitTypeCast(TypeCastTree c, Void v) {
                    ExpressionTree e = Scan.strip(c.getExpression());
                    TypeMirror to = s.type(c.getType()), from = s.type(e);
                    if (to != null
                            && from != null
                            && s.typeUtils().isSameType(to, from)
                            && standsAlone(s, e)
                            && !s.text(c.getType()).contains("@")
                            && !makesLambdaAValue(getCurrentPath(), e)) {
                        TreePath at = getCurrentPath();
                        ExpressionTree inner = c.getExpression();
                        if (parent() instanceof ParenthesizedTree && !(e instanceof BinaryTree)) {
                            Tree outer = getCurrentPath().getParentPath().getParentPath().getLeaf();
                            if (outer instanceof MemberSelectTree
                                    || outer instanceof TypeCastTree
                                    || outer instanceof ArrayAccessTree
                                    || outer instanceof BinaryTree) {
                                at = at.getParentPath();
                            }
                        }
                        Tree whole = at.getLeaf();
                        if (s.hasComment(whole)) return super.visitTypeCast(c, v);
                        String text = Expressions.inPlaceOf(s, at.getParentPath().getLeaf(), whole, inner);
                        int start = s.start(whole);
                        if (start > 0 && Character.isJavaIdentifierPart(s.source().charAt(start - 1)))
                            text = " " + text;
                        s.report(
                                c,
                                "The expression is a '" + s.text(c.getType()) + "' already",
                                s.replace("Remove the cast", whole, text)
                        );
                    }
                    return super.visitTypeCast(c, v);
                }
            }.run();
        }

        /**
         * True if the cast at {@code cast} is the body of a lambda that is passed to a call, and {@code e}, what it
         * casts, can be a statement: without the cast the lambda also fits an interface whose method returns nothing, and
         * the call may choose another overload.
         */
        private static boolean makesLambdaAValue(TreePath cast, ExpressionTree e) {
            TreePath parent = cast.getParentPath();
            if (!(parent.getLeaf() instanceof LambdaExpressionTree)) return false;
            TreePath user = parent.getParentPath();
            while (user.getLeaf() instanceof ParenthesizedTree || user.getLeaf() instanceof ConditionalExpressionTree)
                user = user.getParentPath();
            if (!(user.getLeaf() instanceof MethodInvocationTree || user.getLeaf() instanceof NewClassTree))
                return false;
            return switch (e) {
                case MethodInvocationTree _, NewClassTree _, AssignmentTree _, CompoundAssignmentTree _ -> true;
                case UnaryTree u -> switch (u.getKind()) {
                    case PREFIX_INCREMENT, PREFIX_DECREMENT, POSTFIX_INCREMENT, POSTFIX_DECREMENT -> true;
                    default -> false;
                };
                default -> false;
            };
        }

        /**
         * True if the type of {@code e} does not depend on what it is used for.
         */
        private static boolean standsAlone(Scan s, ExpressionTree e) {
            return switch (e) {
                case LambdaExpressionTree _, MemberReferenceTree _, ConditionalExpressionTree _, SwitchExpressionTree _ ->
                        false;
                case NewClassTree n -> !s.text(n.getIdentifier()).endsWith("<>");
                case NewArrayTree n -> n.getType() != null;
                case MethodInvocationTree m -> s.element(m) instanceof ExecutableElement x
                        && x.getTypeParameters().isEmpty();
                default -> true;
            };
        }
    }
}
