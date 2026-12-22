package dev.jpm.format.rules;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.TreeScanner;
import dev.jpm.format.api.Context;
import dev.jpm.format.api.Lint;

import javax.lang.model.element.Modifier;

/**
 * A class (or record) that overrides one of {@code equals(Object)} and {@code hashCode()} but not the other, so equal objects
 * may have different hash codes and break hash-based collections. Reported only.
 */
public final class EqualsAndHashcode implements Lint {
    @Override
    public String id() {
        return "EqualsAndHashcode";
    }

    @Override
    public String category() {
        return "correctness";
    }

    @Override
    public String docs() {
        return Builtins.docs(id());
    }

    @Override
    public void check(Context ctx) {
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitClass(ClassTree c, Void v) {
                if (c.getKind() == Tree.Kind.CLASS
                        || c.getKind() == Tree.Kind.ENUM
                        || c.getKind() == Tree.Kind.RECORD) {
                    MethodTree equals = null, hashCode = null;
                    for (Tree m : c.getMembers()) {
                        if (!(m instanceof MethodTree mt)
                                || mt.getBody() == null
                                || mt.getModifiers().getFlags().contains(Modifier.STATIC))
                            continue;
                        if (isEquals(mt)) equals = mt;
                        if (mt.getName().contentEquals("hashCode") && mt.getParameters().isEmpty()) hashCode = mt;
                    }
                    if (equals != null && hashCode == null) report(equals, "equals(Object)", "hashCode()");
                    if (hashCode != null && equals == null) report(hashCode, "hashCode()", "equals(Object)");
                }
                return super.visitClass(c, v);
            }

            private void report(MethodTree m, String has, String lacks) {
                int start = ctx.start(m);
                int[] name = MissingOverrideAnnotation.nameRange(ctx.source(), m.getName().toString(), start);
                ctx.report(name[0], name[1], "Class overrides '" + has + "' but not '" + lacks + "'", null);
            }
        }.scan(ctx.tree(), null);
    }

    private static boolean isEquals(MethodTree m) {
        if (!m.getName().contentEquals("equals") || m.getParameters().size() != 1) return false;
        String type = m.getParameters().getFirst().getType().toString();
        return type.equals("Object") || type.equals("java.lang.Object");
    }
}
