package dev.jpm.format.rules;

import dev.jpm.format.api.Context;
import dev.jpm.format.api.Lint;
import dev.jpm.format.api.TypeInfo;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;

/**
 * A use of a class, method, constructor or field with an annotation named {@code @Obsolete}, such as JetBrains'
 * {@code @ApiStatus.Obsolete}: there is something better, but it is not deprecated yet. Needs types. Uses are found as
 * {@link Deprecation} finds them, and what is deprecated too is left to that rule. Overriding an obsolete method is no
 * use of it: an abstract one has to be implemented.
 */
public final class ObsoleteApiUsage implements Lint {
    static final String ID = "ObsoleteApiUsage";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String category() {
        return "suspicious";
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
        if (ti != null) new Uses(ctx, ti).scan(ti.tree(), null);
    }

    private static final class Uses extends Deprecation.Uses {
        Uses(Context ctx, TypeInfo ti) {
            super(ctx, ti);
        }

        @Override
        boolean matches(Element e) {
            return isApi(e) && obsolete(e) != null && !ti.elements().isDeprecated(e);
        }

        @Override
        boolean reportsOverrides() {
            return false;
        }

        @Override
        String state() {
            return "obsolete";
        }

        @Override
        String details(Element e) {
            for (var v : obsolete(e).getElementValues().entrySet())
                if (v.getKey().getSimpleName().contentEquals("since")) return since(v.getValue().getValue());
            return "";
        }

        @Override
        boolean exempt(Element d, boolean member, Element e) {
            return member && (obsolete(d) != null || ti.elements().isDeprecated(d));
        }

        /**
         * The annotation of {@code e}, or null. A library's annotation whose class is not on the classpath has only its binary
         * name, with a {@code $}.
         */
        private static AnnotationMirror obsolete(Element e) {
            for (AnnotationMirror a : e.getAnnotationMirrors()) {
                String name = a.getAnnotationType().asElement().toString();
                if (name.substring(Math.max(name.lastIndexOf('.'), name.lastIndexOf('$')) + 1).equals("Obsolete"))
                    return a;
            }
            return null;
        }
    }
}
