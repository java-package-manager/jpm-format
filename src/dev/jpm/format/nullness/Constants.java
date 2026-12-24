package dev.jpm.format.nullness;

import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.util.TreePath;
import dev.jpm.format.api.TypeInfo;

import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;

/**
 * The values of constant expressions: literals, constant variables, signs, and sums, differences and products.
 */
public final class Constants {
    private Constants() {
    }

    /**
     * The value of {@code expression} in {@code ti}'s file, a {@link Long} for integers and characters or a {@link String};
     * null if it is not constant or something else.
     */
    public static Object of(TypeInfo ti, ExpressionTree expression) {
        ExpressionTree e = expression;
        while (e instanceof ParenthesizedTree p) e = p.getExpression();
        return switch (e) {
            case LiteralTree l -> plain(l.getValue());
            case IdentifierTree i -> variable(ti, i);
            case MemberSelectTree m -> variable(ti, m);
            case UnaryTree u when of(ti, u.getExpression()) instanceof Long n -> switch (u.getKind()) {
                case UNARY_MINUS -> wrapped(ti, u, -n);
                case UNARY_PLUS -> n;
                case BITWISE_COMPLEMENT -> ~n;
                default -> null;
            };
            case BinaryTree b -> {
                Object x = of(ti, b.getLeftOperand()), y = x == null ? null : of(ti, b.getRightOperand());
                if (y == null) yield null;
                if (x instanceof Long n && y instanceof Long k) {
                    yield switch (b.getKind()) {
                        case PLUS -> wrapped(ti, b, n + k);
                        case MINUS -> wrapped(ti, b, n - k);
                        case MULTIPLY -> wrapped(ti, b, n * k);
                        default -> null;
                    };
                }
                yield b.getKind() == Tree.Kind.PLUS && x instanceof String && y instanceof String
                        ? x + (String) y
                        : null;
            }
            default -> null;
        };
    }

    private static Object variable(TypeInfo ti, ExpressionTree e) {
        return ti.trees().getElement(path(ti, e)) instanceof VariableElement x ? plain(x.getConstantValue()) : null;
    }

    private static Object wrapped(TypeInfo ti, ExpressionTree e, long value) {
        TypeMirror t = ti.trees().getTypeMirror(path(ti, e));
        return t != null && t.getKind() == TypeKind.LONG ? value : (Object) (long) (int) value;
    }

    private static TreePath path(TypeInfo ti, Tree t) {
        return new TreePath(new TreePath(ti.tree()), t);
    }

    /**
     * {@code value}, a {@link Long} if it is an integer or a character; null if it is no string either.
     */
    public static Object plain(Object value) {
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
}
