package dev.jpm.format.rules;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ModifiersTree;
import com.sun.source.tree.NewArrayTree;
import com.sun.source.tree.ParameterizedTypeTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.TreeScanner;
import dev.jpm.format.FileContext;
import dev.jpm.format.api.Context;
import dev.jpm.format.api.Fix;
import dev.jpm.format.api.Lint;
import dev.jpm.format.api.TypeInfo;

import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * A {@code @SuppressWarnings} key of javac's ({@code "unchecked"}, {@code "deprecation"}, {@code "removal"},
 * {@code "cast"}, {@code "fallthrough"}, {@code "serial"}, {@code "rawtypes"}) with no such warning to suppress. javac decides: for each key,
 * the file is attributed again with every use of the key in its {@code @SuppressWarnings} turned into one that
 * suppresses nothing and only that lint category on, and a suppression is redundant when no warning javac then reports
 * is inside the declaration it annotates. A warning inside nested suppressions keeps all of them, so removing any
 * number of the ones reported adds no warning. Nothing is reported when that is not certain: javac reports an error
 * or a warning without a position, a {@code @SuppressWarnings} value is not a string literal, one has no place in the
 * source (javac copies a record component's annotations to the members it generates), or a rule of the run reads
 * the key itself. {@code "rawtypes"} is also IntelliJ's key for raw types, and IntelliJ reports some that javac does not, such as
 * those in casts: it is kept wherever a generic type is named without type arguments. The fix removes the key, or the annotation if it is its only one.
 */
public final class RedundantSuppression implements Lint {
    /**
     * javac's lint categories whose suppressions are judged.
     */
    static final List<String> KEYS = List.of(
            "unchecked", "deprecation", "removal", "cast", "fallthrough", "serial", "rawtypes"
    );

    /**
     * One use of a key: the literal, the values of its annotation and the declaration the annotation is on.
     */
    private record Use(AnnotationTree annotation, List<ExpressionTree> values, LiteralTree literal, Tree declaration) {
    }

    @Override
    public String id() {
        return "RedundantSuppression";
    }

    @Override
    public String category() {
        return "complexity";
    }

    @Override
    public String docs() {
        return Builtins.docs(id());
    }

    @Override
    public boolean typeAware() {
        return true;
    }

    @Override
    public void check(Context ctx) {
        TypeInfo ti = ctx.types().orElse(null);
        if (ti == null) return;
        for (String key : KEYS) check(ctx, ti, key);
    }

    private static void check(Context ctx, TypeInfo ti, String key) {
        String literal = "\"" + key + "\"";
        if (!ctx.source().contains(literal)) return;
        List<Use> uses = uses(ctx, ti, key);
        if (uses == null || uses.isEmpty()) return;
        String inertLiteral = "\"" + "x".repeat(key.length()) + "\"";
        StringBuilder inert = new StringBuilder(ctx.source());
        for (Use u : uses) inert.replace(start(ti, u.literal()), end(ti, u.literal()), inertLiteral);
        List<Long> warnings = ((FileContext) ctx).javacWarnings(inert.toString(), key);
        if (warnings == null || warnings.contains(-1L)) return;
        for (Use u : uses) {
            int start = start(ti, u.declaration()), end = end(ti, u.declaration());
            if (warnings.stream().anyMatch(w -> w >= start && w < end)) continue;
            if (key.equals("rawtypes") && namesRawType(ti, u.declaration())) continue;
            ctx.report(
                    start(ti, u.literal()),
                    end(ti, u.literal()),
                    "Redundant suppression: javac reports no " + key + " warning here",
                    fix(ctx, ti, u, key)
            );
        }
    }

    /**
     * Whether a generic type is named without type arguments anywhere in {@code declaration}, other than to reach a static
     * member or its class.
     */
    private static boolean namesRawType(TypeInfo ti, Tree declaration) {
        boolean[] found = {false};
        new TreeScanner<Void, Void>() {
            private void name(Tree t) {
                Element e = ti.elementOf(t);
                if (e == null || e instanceof TypeElement type && generic(type.asType())) found[0] = true;
            }

            @Override
            public Void visitIdentifier(IdentifierTree t, Void v) {
                name(t);
                return null;
            }

            @Override
            public Void visitMemberSelect(MemberSelectTree t, Void v) {
                name(t);
                return qualifier(t.getExpression());
            }

            @Override
            public Void visitParameterizedType(ParameterizedTypeTree t, Void v) {
                if (t.getType() instanceof MemberSelectTree m) qualifier(m.getExpression());
                return scan(t.getTypeArguments(), v);
            }

            private Void qualifier(Tree t) {
                if (t instanceof IdentifierTree) return null;
                return t instanceof MemberSelectTree m ? qualifier(m.getExpression()) : scan(t, null);
            }
        }.scan(declaration, null);
        return found[0];
    }

    private static boolean generic(TypeMirror type) {
        return type instanceof DeclaredType d && (!d.getTypeArguments().isEmpty() || generic(d.getEnclosingType()));
    }

    /**
     * Every {@code key} in the file's {@code @SuppressWarnings}, or null if one of them may suppress it in a way this
     * rule does not follow.
     */
    private static List<Use> uses(Context ctx, TypeInfo ti, String key) {
        List<Use> out = new ArrayList<>();
        boolean[] unsure = {false};
        new TreePathScanner<Void, Void>() {
            @Override
            public Void visitAnnotation(AnnotationTree a, Void v) {
                Element type = ti.elementOf(a.getAnnotationType());
                boolean suppress = type instanceof TypeElement t
                        && t.getQualifiedName().contentEquals("java.lang.SuppressWarnings");
                if (!suppress) {
                    if (a.getAnnotationType().toString().endsWith("SuppressWarnings") && type == null) unsure[0] = true;
                    return super.visitAnnotation(a, v);
                }
                List<ExpressionTree> values = values(a);
                if (values == null) {
                    unsure[0] = true;
                    return null;
                }
                Tree parent = getCurrentPath().getParentPath().getLeaf();
                Tree declaration = getCurrentPath().getParentPath().getParentPath().getLeaf();
                for (ExpressionTree e : values) {
                    if (!(e instanceof LiteralTree l) || !(l.getValue() instanceof String s)) {
                        unsure[0] = true;
                        continue;
                    }
                    if (!s.equals(key)) continue;
                    boolean declared = parent instanceof ModifiersTree
                            && (declaration instanceof ClassTree
                                    || declaration instanceof MethodTree
                                    || declaration instanceof VariableTree);
                    int from = start(ti, l), to = end(ti, l);
                    boolean written = from >= 0
                            && to > from
                            && to <= ctx.source().length()
                            && ctx.source().substring(from, to).equals("\"" + key + "\"");
                    if (!declared || !written) {
                        unsure[0] = true;
                        continue;
                    }
                    out.add(new Use(a, values, l, declaration));
                }
                return null;
            }
        }.scan(ti.tree(), null);
        return unsure[0] ? null : out;
    }

    /**
     * The values of a {@code @SuppressWarnings}, or null if it is not written as one value or one array of them.
     */
    private static List<ExpressionTree> values(AnnotationTree a) {
        if (a.getArguments().size() != 1) return null;
        ExpressionTree arg = a.getArguments().getFirst();
        if (arg instanceof AssignmentTree as) {
            if (!as.getVariable().toString().equals("value")) return null;
            arg = as.getExpression();
        }
        if (arg instanceof NewArrayTree na) {
            return na.getInitializers() == null ? null : List.copyOf(na.getInitializers());
        }
        return List.of(arg);
    }

    private static int start(TypeInfo ti, Tree node) {
        return (int) ti.trees().getSourcePositions().getStartPosition(ti.tree(), node);
    }

    private static int end(TypeInfo ti, Tree node) {
        return (int) ti.trees().getSourcePositions().getEndPosition(ti.tree(), node);
    }

    private static final Set<Character> BLANK = Set.of(' ', '\t');

    /**
     * Removes the key from its annotation's values, or the annotation, and its line if nothing else is on it.
     */
    private static Fix fix(Context ctx, TypeInfo ti, Use u, String key) {
        String text = ctx.source();
        List<ExpressionTree> values = u.values();
        if (values.size() == 1) {
            int start = start(ti, u.annotation()), end = end(ti, u.annotation());
            while (end < text.length() && BLANK.contains(text.charAt(end))) end++;
            int lineStart = text.lastIndexOf('\n', start - 1) + 1;
            if (text.substring(lineStart, start).isBlank() && end < text.length() && text.charAt(end) == '\n') {
                return Fix.delete("Remove @SuppressWarnings", lineStart, end + 1);
            }
            return Fix.delete("Remove @SuppressWarnings", start, end);
        }
        int i = values.indexOf(u.literal());
        if (i + 1 < values.size()) {
            return Fix.delete("Remove \"" + key + "\"", start(ti, u.literal()), start(ti, values.get(i + 1)));
        }
        return Fix.delete("Remove \"" + key + "\"", end(ti, values.get(i - 1)), end(ti, u.literal()));
    }
}
