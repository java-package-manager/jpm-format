package dev.jpm.format.rules;

import dev.jpm.format.FileContext;
import dev.jpm.format.api.Context;
import dev.jpm.format.api.Fix;
import dev.jpm.format.api.Lint;
import dev.jpm.format.api.TypeInfo;

import java.util.Set;

/**
 * A type named by its package where its simple name already means the same type: it is imported, in
 * {@code java.lang} or in the same package, and nothing closer has the name. javac decides
 * ({@link QualifiedNames#shortenable}): the file is attributed again with the names shortened, and a name is reported
 * only if the shortened one resolves to the same type there and the shortened file has no error. Imports, the package
 * declaration and Javadoc are left alone, and so is {@code java.util} in {@code java.util.Map.Entry} unless
 * {@code Map} alone means {@code java.util.Map}. The fix shortens the name; it cannot change what the code means, so
 * {@code jpm format} applies it by default. A name that would need an import is
 * {@link FullyQualifiedNameCanBeImported}'s.
 */
public final class UnnecessaryFullyQualifiedName implements Lint {
    @Override
    public String id() {
        return "UnnecessaryFullyQualifiedName";
    }

    @Override
    public String category() {
        return "style";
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
        var candidates = QualifiedNames.candidates(ctx.source(), ti);
        if (candidates.isEmpty()) return;
        for (var c : QualifiedNames.shortenable((FileContext) ctx, candidates, Set.of(), ti)) {
            ctx.report(
                    c.start(),
                    c.end(),
                    "'" + c.qualified() + "' can be '" + c.simple() + "'",
                    Fix.replace("Shorten to '" + c.simple() + "'", c.start(), c.end(), c.simple())
            );
        }
    }
}
