package dev.jpm.format.rules;

import dev.jpm.format.FileContext;
import dev.jpm.format.api.Context;
import dev.jpm.format.api.Fix;
import dev.jpm.format.api.Lint;
import dev.jpm.format.api.TypeInfo;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A type named by its package that is not imported, where an import would let its simple name mean it without
 * changing what any other name in the file means. javac decides ({@link QualifiedNames#shortenable}): the file is
 * attributed again with the imports added and the names shortened, and a name is reported only if the shortened one
 * resolves to the same type and the file has no error. Left alone: names {@link UnnecessaryFullyQualifiedName}
 * reports, types in {@code java.lang} or the file's own package (an import of them is redundant), and a simple name
 * that already means another type somewhere in the file or appears in its Javadoc, since the import would change what
 * it means there. Of several such types with one simple name, the one named most often is imported and the others
 * stay qualified. The fix adds the import and shortens the name; it is
 * offered, and applied only if the rule is in {@code linter.quickFix}.
 */
public final class FullyQualifiedNameCanBeImported implements Lint {
    private static final Pattern JAVADOC = Pattern.compile("/\\*\\*.*?\\*/", Pattern.DOTALL);

    @Override
    public String id() {
        return "FullyQualifiedNameCanBeImported";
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
        FileContext fc = (FileContext) ctx;
        List<QualifiedNames.Candidate> all = QualifiedNames.candidates(ctx.source(), ti);
        if (all.isEmpty()) return;
        List<QualifiedNames.Candidate> rest = new ArrayList<>(all);
        rest.removeAll(QualifiedNames.shortenable(fc, all, Set.of(), ti));
        String own = ti.tree().getPackage() == null ? "" : ti.tree().getPackage().getPackageName().toString();
        Map<String, String> chosen = chosen(rest);
        Set<String> taken = new HashSet<>();
        for (String type : QualifiedNames.types(ti).values()) taken.add(type);
        StringBuilder javadoc = new StringBuilder();
        Matcher m = JAVADOC.matcher(ctx.source());
        while (m.find()) javadoc.append(m.group()).append('\n');
        List<QualifiedNames.Candidate> importable = new ArrayList<>();
        Set<String> imports = new HashSet<>();
        for (QualifiedNames.Candidate c : rest) {
            String pkg = c.qualified().substring(0, c.qualified().length() - c.simple().length() - 1);
            if (pkg.equals("java.lang") || pkg.equals(own) || !c.qualified().equals(chosen.get(c.simple()))) continue;
            boolean other = taken.stream().anyMatch(t -> !t.equals(c.qualified()) && simple(t).equals(c.simple()));
            if (other || Pattern.compile("\\b" + Pattern.quote(c.simple()) + "\\b").matcher(javadoc).find()) continue;
            importable.add(c);
            imports.add(c.qualified());
        }
        if (importable.isEmpty()) return;
        for (QualifiedNames.Candidate c : QualifiedNames.shortenable(fc, importable, imports, ti)) {
            Fix.Edit importIt = QualifiedNames.importEdit(ctx.source(), ti, Set.of(c.qualified()));
            ctx.report(
                    c.start(),
                    c.end(),
                    "'" + c.qualified() + "' can be '" + c.simple() + "' with an import",
                    new Fix(
                            "Import '" + c.qualified() + "' and shorten to '" + c.simple() + "'",
                            List.of(importIt, new Fix.Edit(c.start(), c.end(), c.simple()))
                    )
            );
        }
    }

    /**
     * For each simple name, the type to import: the only one with that name, or of several, the one named most often
     * (the first of those named equally often); the others stay qualified.
     */
    static Map<String, String> chosen(List<QualifiedNames.Candidate> candidates) {
        Map<String, Map<String, Integer>> counts = new HashMap<>();
        for (QualifiedNames.Candidate c : candidates) {
            counts.computeIfAbsent(c.simple(), k -> new LinkedHashMap<>()).merge(c.qualified(), 1, Integer::sum);
        }
        Map<String, String> out = new HashMap<>();
        for (Map.Entry<String, Map<String, Integer>> e : counts.entrySet()) {
            String best = null;
            int most = 0;
            for (Map.Entry<String, Integer> q : e.getValue().entrySet()) {
                if (q.getValue() > most) {
                    best = q.getKey();
                    most = q.getValue();
                }
            }
            out.put(e.getKey(), best);
        }
        return out;
    }

    private static String simple(String qualified) {
        return qualified.substring(qualified.lastIndexOf('.') + 1);
    }
}
