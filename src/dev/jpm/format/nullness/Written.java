package dev.jpm.format.nullness;

import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.util.TreePath;
import dev.jpm.format.api.TypeInfo;

import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import javax.lang.model.type.WildcardType;
import java.util.ArrayList;
import java.util.List;

/**
 * Types as they were written, with the nullness annotations on their type arguments, which javac's types of expressions
 * do not have.
 */
public final class Written {
    /**
     * A type argument that may be null where one that may not be is asked for, and why it may not.
     */
    public record Mismatch(TypeMirror argument, String why) {
    }

    private Written() {
    }

    /**
     * The type {@code expression}, a variable or a call, was declared with, or null.
     */
    public static TypeMirror of(TypeInfo ti, ExpressionTree expression) {
        ExpressionTree e = expression;
        while (e instanceof ParenthesizedTree p) e = p.getExpression();
        if (e instanceof MethodInvocationTree m && element(ti, m) instanceof ExecutableElement x) {
            TypeMirror on = m.getMethodSelect() instanceof MemberSelectTree s ? result(ti, s.getExpression(), x) : null;
            return on != null ? on : x.getReturnType();
        }
        return (e instanceof IdentifierTree || e instanceof MemberSelectTree)
                && element(ti, e) instanceof VariableElement v
                ? v.asType()
                : null;
    }

    /**
     * The type {@code e} returns for {@code receiver}, with the annotations of its type arguments, or null.
     */
    static TypeMirror result(TypeInfo ti, ExpressionTree receiver, ExecutableElement e) {
        TypeMirror on = of(ti, receiver);
        if (!(on instanceof DeclaredType d) || d.getTypeArguments().isEmpty()) return null;
        try {
            return ti.types().asMemberOf(d, e) instanceof ExecutableType t ? t.getReturnType() : null;
        } catch (IllegalArgumentException x) {
            return null;
        }
    }

    private static Element element(TypeInfo ti, ExpressionTree e) {
        return ti.trees().getElement(new TreePath(new TreePath(ti.tree()), e));
    }

    /**
     * The first type argument of {@code from} that is {@code @Nullable} where {@code target} has one that is never null, by an
     * annotation on it or because it has none in code that is marked as non-null; or null.
     */
    public static Mismatch mismatch(TypeMirror from, Element target) {
        TypeMirror to = target instanceof ExecutableElement m ? m.getReturnType() : target.asType();
        return mismatch(from, to, NullAnnotations.marked(target));
    }

    private static Mismatch mismatch(TypeMirror from, TypeMirror to, String marked) {
        if (!(from instanceof DeclaredType f) || !(to instanceof DeclaredType t) || t.getTypeArguments().isEmpty())
            return null;
        List<TypeMirror> args = arguments((TypeElement) f.asElement(), f.getTypeArguments(), t.asElement());
        if (args == null || args.size() != t.getTypeArguments().size()) return null;
        for (int k = 0; k < t.getTypeArguments().size(); k++) {
            TypeMirror x = bound(args.get(k)), y = bound(t.getTypeArguments().get(k));
            if (x == null || y == null) continue;
            if (NullAnnotations.ofType(x).value() == Null.MAYBE) {
                NullAnnotations.Declared d = NullAnnotations.ofType(y);
                if (d.value() == Null.NON_NULL) return new Mismatch(x, d.why());
                if (!d.explicit() && marked != null && isPlain(y))
                    return new Mismatch(x, "not @Nullable in @" + marked + " code");
            }
            Mismatch within = mismatch(x, y, marked);
            if (within != null) return within;
        }
        return null;
    }

    /**
     * What values of the type argument {@code t} are, or null if that is not limited.
     */
    private static TypeMirror bound(TypeMirror t) {
        return t instanceof WildcardType w ? w.getExtendsBound() : t;
    }

    /**
     * True if {@code t} is a type that a default can make non-null: no type variable, and not {@code Void}.
     */
    private static boolean isPlain(TypeMirror t) {
        return t instanceof ArrayType
                || t instanceof DeclaredType d
                        && !((TypeElement) d.asElement()).getQualifiedName().contentEquals("java.lang.Void");
    }

    /**
     * The type arguments of {@code wanted} for a {@code type} with the arguments {@code args}, which is it or extends it;
     * else null. javac's own supertypes have no annotations.
     */
    private static List<TypeMirror> arguments(TypeElement type, List<? extends TypeMirror> args, Element wanted) {
        if (type.equals(wanted)) return List.copyOf(args);
        if (args.size() != type.getTypeParameters().size()) return null;
        List<TypeMirror> supertypes = new ArrayList<>(type.getInterfaces());
        supertypes.add(type.getSuperclass());
        for (TypeMirror s : supertypes) {
            if (!(s instanceof DeclaredType d)) continue;
            List<TypeMirror> passed = new ArrayList<>();
            for (TypeMirror a : d.getTypeArguments()) {
                int k = a instanceof TypeVariable v ? type.getTypeParameters().indexOf(v.asElement()) : -1;
                passed.add(k < 0 ? a : args.get(k));
            }
            List<TypeMirror> found = arguments((TypeElement) d.asElement(), passed, wanted);
            if (found != null) return found;
        }
        return null;
    }
}
