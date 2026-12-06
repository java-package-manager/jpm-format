package dev.jpm.format.rules;

import com.sun.source.tree.ImportTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.util.SourcePositions;
import dev.jpm.format.FileContext;
import dev.jpm.format.Project;
import dev.jpm.format.api.Context;
import dev.jpm.format.api.Fix;
import dev.jpm.format.api.Lint;
import dev.jpm.format.api.Severity;
import dev.jpm.format.api.TypeInfo;

import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An on-demand ({@code *}) import, as IntelliJ's inspection of the same name reports; off by default, as there. With
 * types, the fix of a non-static one replaces it with a single-type import for each type of the package (or class)
 * the file names: in code, and in Javadoc, where an unresolved name would break a link. It is offered only if javac
 * attributes the file with the replacement without errors and every type name in it means the same type as before.
 * It is offered, and applied only if the rule is in {@code linter.quickFix}. {@code imports.wildcardThreshold}
 * makes such imports, so the two cannot be on together.
 */
public final class OnDemandImport implements Lint {
    public static final String ID = "OnDemandImport";
    private static final Pattern JAVADOC = Pattern.compile("/\\*\\*.*?\\*/", Pattern.DOTALL);
    private static final Pattern WORD = Pattern.compile("\\b[A-Z][A-Za-z0-9_$]*\\b");

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String category() {
        return "style";
    }

    @Override
    public Severity severity() {
        return Severity.OFF;
    }

    @Override
    public String docs() {
        return Builtins.docs(id());
    }

    @Override
    public void check(Context ctx) {
        TypeInfo ti = ctx.types().orElse(null);
        for (ImportTree imp : ctx.tree().getImports()) {
            if (!(imp.getQualifiedIdentifier() instanceof MemberSelectTree m) || !m.getIdentifier().contentEquals("*")) {
                continue;
            }
            String name = m.getExpression().toString();
            Fix fix = imp.isStatic() || ti == null ? null : fix(ctx, ti, name);
            ctx.report(imp, "Wildcard import '" + name + ".*'", fix);
        }
    }

    /**
     * Replaces {@code import name.*;} with the single-type imports the file needs, or null if javac does not confirm
     * that the file means the same with them.
     */
    private static Fix fix(Context ctx, TypeInfo ti, String name) {
        ImportTree imp = null;
        for (ImportTree i : ti.tree().getImports()) {
            if (!i.isStatic() && i.getQualifiedIdentifier().toString().equals(name + ".*")) imp = i;
        }
        Element owner = ti.elements().getPackageElement(name);
        if (owner == null) owner = ti.elements().getTypeElement(name);
        if (imp == null || owner == null) return null;
        Set<String> used = new TreeSet<>();
        Map<Long, String> before = QualifiedNames.types(ti);
        for (String q : before.values()) {
            int dot = q.lastIndexOf('.');
            if (dot > 0 && q.substring(0, dot).equals(name)) used.add(q);
        }
        Set<String> members = new TreeSet<>();
        for (Element e : owner.getEnclosedElements()) {
            if (e instanceof TypeElement t) members.add(t.getSimpleName().toString());
        }
        Matcher doc = JAVADOC.matcher(ctx.source());
        while (doc.find()) {
            Matcher w = WORD.matcher(doc.group());
            while (w.find()) if (members.contains(w.group())) used.add(name + "." + w.group());
        }
        SourcePositions pos = ti.trees().getSourcePositions();
        int start = (int) pos.getStartPosition(ti.tree(), imp), end = (int) pos.getEndPosition(ti.tree(), imp);
        if (start < 0 || end <= start) return null;
        StringBuilder lines = new StringBuilder();
        for (String q : used) lines.append(lines.isEmpty() ? "" : "\n").append("import ").append(q).append(';');
        Fix.Edit edit = lines.isEmpty() ? lineDeletion(ctx.source(), start, end) : new Fix.Edit(start, end, lines.toString());
        String text = Fix.apply(ctx.source(), List.of(edit));
        Project.Checked checked = ((FileContext) ctx).check(text);
        if (checked == null || checked.errors()) return null;
        int delta = edit.replacement().length() - (edit.end() - edit.start());
        Map<Long, String> after = QualifiedNames.types(checked.types());
        for (Map.Entry<Long, String> e : before.entrySet()) {
            if (e.getKey() > end && !e.getValue().equals(after.get(e.getKey() + delta))) return null;
        }
        return new Fix(used.isEmpty() ? "Remove the unused import" : "Replace with single-type imports",
                List.of(edit));
    }

    private static Fix.Edit lineDeletion(String source, int start, int end) {
        int lineStart = source.lastIndexOf('\n', start - 1) + 1;
        int lineEnd = end < source.length() && source.charAt(end) == '\n' ? end + 1 : end;
        return source.substring(lineStart, start).isBlank() ? new Fix.Edit(lineStart, lineEnd, "") : new Fix.Edit(start, end, "");
    }
}
