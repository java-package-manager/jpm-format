package dev.jpm.format.inspections;

import com.sun.source.tree.ArrayAccessTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.CompoundAssignmentTree;
import com.sun.source.tree.EnhancedForLoopTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.NewArrayTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.util.TreePath;

import javax.lang.model.element.ExecutableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import java.util.List;
import java.util.Set;

/**
 * What {@link MismatchedCollections} finds, for other things that have contents: string builders and arrays.
 */
final class MismatchedContents {
    private MismatchedContents() {
    }

    static final class MismatchedStringBuilderQueryUpdate extends MismatchedCollections {
        private static final List<String> BUILDERS = List.of(
                "java.lang.StringBuilder", "java.lang.StringBuffer", "java.util.StringJoiner"
        );
        /**
         * Methods that may add something and return the builder.
         */
        private static final Set<String> ADDING = Set.of(
                "add", "append", "appendCodePoint", "insert", "repeat", "replace"
        );
        /**
         * Methods that change the builder, but add nothing to an empty one, and return it.
         */
        private static final Set<String> REMOVING = Set.of("delete", "deleteCharAt", "reverse");
        private static final Set<String> READING = Set.of(
                "capacity",
                "charAt",
                "chars",
                "codePointAt",
                "codePointBefore",
                "codePointCount",
                "codePoints",
                "compareTo",
                "getChars",
                "indexOf",
                "isEmpty",
                "lastIndexOf",
                "length",
                "offsetByCodePoints",
                "subSequence",
                "substring",
                "toString"
        );

        MismatchedStringBuilderQueryUpdate() {
            super(
                    "MismatchedStringBuilderQueryUpdate",
                    "A local variable or `private` field with a `StringBuilder`, `StringBuffer` or `StringJoiner` that "
                            + "is"
                            + " written to but never read, or read although nothing is ever written to it. One that "
                            + "goes"
                            + " anywhere else, as it is passed on, returned or assigned, is not reported."
            );
        }

        @Override
        protected String noun(TypeMirror type) {
            String name = type.toString();
            return name.substring(name.lastIndexOf('.') + 1);
        }

        @Override
        protected boolean holds(Scan s, TypeMirror type) {
            return BUILDERS.stream().anyMatch(b -> s.types().is(type, b));
        }

        @Override
        protected void follow(Uses uses, Usage u, TreePath path) {
            TreePath at = path;
            while (true) {
                TreePath up = at.getParentPath();
                if (!(up.getLeaf() instanceof MemberSelectTree m)
                        || !(up.getParentPath().getLeaf() instanceof MethodInvocationTree call)
                        || call.getMethodSelect() != m) {
                    u.escapes = true;
                    return;
                }
                String name = m.getIdentifier().toString();
                TreePath result = Uses.outermost(up.getParentPath());
                if (READING.contains(name)) {
                    u.reads = true;
                    return;
                }
                if (name.equals("setLength") || name.equals("setCharAt")) {
                    u.adds = true;
                    u.updates = true;
                    return;
                }
                boolean adds = ADDING.contains(name);
                if (!adds && !REMOVING.contains(name)) {
                    u.escapes = true;
                    return;
                }
                u.adds |= adds;
                u.updates = true;
                if (uses.isDropped(result)) return;
                at = result;
            }
        }

        @Override
        protected Origin origin(Scan s, ExpressionTree value) {
            if (!(value instanceof NewClassTree n)
                    || n.getClassBody() != null
                    || !(s.element(n) instanceof ExecutableElement constructor))
                return Origin.UNKNOWN;
            boolean text = !s.is(n, "java.util.StringJoiner")
                    && constructor.getParameters().stream().anyMatch(p -> !p.asType().getKind().isPrimitive());
            return text ? Origin.FILLED : Origin.EMPTY;
        }
    }

    static final class MismatchedArrayReadWrite extends MismatchedCollections {
        /**
         * Methods of {@code Arrays} that only read the arrays they are given.
         */
        private static final Set<String> READING = Set.of(
                "binarySearch",
                "compare",
                "copyOf",
                "copyOfRange",
                "deepEquals",
                "deepHashCode",
                "deepToString",
                "equals",
                "hashCode",
                "mismatch",
                "stream",
                "toString"
        );

        MismatchedArrayReadWrite() {
            super(
                    "MismatchedArrayReadWrite",
                    "A local variable or `private` field with an array whose elements are written but never read, or "
                            + "read"
                            + " although nothing is ever written to them. One of zeros that is copied or compared as a "
                            + "whole is"
                            + " fine. An array that goes anywhere else, as it is"
                            + " passed on, returned or assigned, is not reported."
            );
        }

        @Override
        protected String noun(TypeMirror type) {
            return "array";
        }

        @Override
        protected boolean holds(Scan s, TypeMirror type) {
            return type.getKind() == TypeKind.ARRAY;
        }

        @Override
        protected void follow(Uses uses, Usage u, TreePath path) {
            Tree node = path.getLeaf();
            TreePath up = path.getParentPath();
            switch (up.getLeaf()) {
                case ArrayAccessTree a when a.getExpression() == node -> element(uses, u, Uses.outermost(up));
                case EnhancedForLoopTree f when f.getExpression() == node -> {
                    if (nested(uses.s.type(node))) u.escapes = true;
                    else u.reads = true;
                }
                case MemberSelectTree m when m.getIdentifier().contentEquals("length") -> {
                }
                case MethodInvocationTree call when call.getArguments().contains(node) -> passed(
                        uses,
                        u,
                        call,
                        call.getArguments().indexOf(node)
                );
                default -> u.escapes = true;
            }
        }

        private static boolean nested(TypeMirror type) {
            return !(type instanceof ArrayType a) || a.getComponentType().getKind() == TypeKind.ARRAY;
        }

        /**
         * Notes what is done with the element at {@code path}.
         */
        private void element(Uses uses, Usage u, TreePath path) {
            Tree node = path.getLeaf();
            TreePath up = path.getParentPath();
            boolean written = switch (up.getLeaf()) {
                case AssignmentTree a -> a.getVariable() == node;
                case CompoundAssignmentTree a -> a.getVariable() == node;
                case UnaryTree t -> switch (t.getKind()) {
                    case PREFIX_INCREMENT, PREFIX_DECREMENT, POSTFIX_INCREMENT, POSTFIX_DECREMENT -> true;
                    default -> false;
                };
                default -> false;
            };
            if (written) {
                u.adds = true;
                uses.update(u, Uses.outermost(up));
            } else if (uses.s.isArray(node)) {
                follow(uses, u, path);
            } else {
                u.reads = true;
            }
        }

        private void passed(Uses uses, Usage u, MethodInvocationTree call, int argument) {
            ExecutableElement method = Calls.method(uses.s, call);
            String name = Scan.name(call);
            boolean flat = !nested(uses.s.type(call.getArguments().get(argument)));
            if (flat && Calls.in(method, "java.lang.System") && name.equals("arraycopy")) {
                if (argument == 0) {
                    readWhole(u);
                } else {
                    u.adds = true;
                    u.updates = true;
                }
            } else if (flat && Calls.in(method, "java.util.Arrays") && name.equals("fill") && argument == 0) {
                u.adds = true;
                u.updates = true;
            } else if (Calls.in(method, "java.util.Arrays") && READING.contains(name) && flat) {
                readWhole(u);
            } else {
                u.escapes = true;
            }
        }

        /**
         * Notes that all elements are copied or compared, for which an array of zeros is as good as any.
         */
        private static void readWhole(Usage u) {
            u.reads = true;
            u.adds = true;
        }

        @Override
        protected Origin origin(Scan s, ExpressionTree value) {
            if (!(value instanceof NewArrayTree a)) return Origin.UNKNOWN;
            if (a.getInitializers() != null) return Origin.FILLED;
            return a.getDimensions().stream().anyMatch(d -> Long.valueOf(0).equals(Scan.integer(d)))
                    ? Origin.FILLED
                    : Origin.EMPTY;
        }
    }
}
