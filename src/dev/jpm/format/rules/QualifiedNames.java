package dev.jpm.format.rules;

import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.ModuleTree;
import com.sun.source.tree.PackageTree;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import dev.jpm.format.FileContext;
import dev.jpm.format.Project;
import dev.jpm.format.api.Fix;
import dev.jpm.format.api.TypeInfo;

import javax.lang.model.element.Element;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Package-qualified type names in code, and which of them javac resolves the same when shortened, for
 * {@link UnnecessaryFullyQualifiedName} and {@link FullyQualifiedNameCanBeImported}.
 */
final class QualifiedNames {
    static final int ROUNDS = 3;

    /**
     * A package-qualified name of a type: where it is, its simple name and the type's qualified name.
     */
    record Candidate(int start, int end, String simple, String qualified) {
    }

    private QualifiedNames() {
    }

    /**
     * The package-qualified type names in code, in order, written without spaces or comments in them; a name javac
     * repeats in a tree it generates counts once. Imports, the package declaration and a module's directives are
     * left alone.
     */
    static List<Candidate> candidates(String source, TypeInfo ti) {
        List<Candidate> out = new ArrayList<>();
        SourcePositions pos = ti.trees().getSourcePositions();
        new TreePathScanner<Void, Void>() {
            @Override
            public Void visitImport(ImportTree node, Void v) {
                return null;
            }

            @Override
            public Void visitPackage(PackageTree node, Void v) {
                return null;
            }

            @Override
            public Void visitModule(ModuleTree node, Void v) {
                return null;
            }

            @Override
            public Void visitMemberSelect(MemberSelectTree m, Void v) {
                Element type = ti.trees().getElement(getCurrentPath());
                Element owner = ti.trees().getElement(new TreePath(getCurrentPath(), m.getExpression()));
                if (type instanceof TypeElement t && owner instanceof PackageElement) {
                    int start = (int) pos.getStartPosition(ti.tree(), m);
                    int end = (int) pos.getEndPosition(ti.tree(), m);
                    if (start >= 0
                            && end > start
                            && end <= source.length()
                            && source.substring(start, end).equals(m.toString())) {
                        out.add(
                                new Candidate(start, end, m.getIdentifier().toString(), t.getQualifiedName().toString())
                        );
                    }
                    return null;
                }
                return super.visitMemberSelect(m, v);
            }
        }.scan(ti.tree(), null);
        out.sort(Comparator.comparingInt(Candidate::start));
        List<Candidate> distinct = new ArrayList<>();
        for (Candidate c : out) {
            if (distinct.isEmpty() || c.start() >= distinct.getLast().end()) distinct.add(c);
        }
        return distinct;
    }

    /**
     * The candidates whose simple names mean the same types once {@code imports} are added and all of {@code left}
     * are shortened, in a file javac attributes without errors. Names that resolve to something else are dropped
     * and the rest tried again, at most {@value #ROUNDS} times; empty if that never gives a file without errors.
     */
    static List<Candidate> shortenable(FileContext ctx, List<Candidate> all, Set<String> imports, TypeInfo ti) {
        List<Candidate> left = all.stream()
                .filter(c -> imports.contains(c.qualified()) || visible(c, ti))
                .toList();
        for (int round = 0; round < ROUNDS && !left.isEmpty(); round++) {
            List<Fix.Edit> edits = new ArrayList<>();
            Set<String> wanted = new TreeSet<>();
            for (Candidate c : left)
                if (imports.contains(c.qualified())) wanted.add(c.qualified());
            if (!wanted.isEmpty()) edits.add(importEdit(ctx.source(), ti, wanted));
            for (Candidate c : left) edits.add(new Fix.Edit(c.start(), c.end(), c.simple()));
            Map<Candidate, Integer> moved = new HashMap<>();
            for (Candidate c : left) moved.put(c, shifted(edits, c.start()));
            Project.Checked checked = ctx.check(Fix.apply(ctx.source(), edits));
            if (checked == null) return List.of();
            Map<Long, String> resolved = types(checked.types());
            List<Candidate> same = new ArrayList<>();
            for (Candidate c : left)
                if (c.qualified().equals(resolved.get((long) moved.get(c)))) same.add(c);
            if (same.size() == left.size()) return checked.errors() ? List.of() : left;
            left = same;
        }
        return List.of();
    }

    /**
     * False if no import and no package makes the simple name of {@code c} mean its type, so that javac need not be asked.
     */
    private static boolean visible(Candidate c, TypeInfo ti) {
        String pkg = c.qualified().substring(0, Math.max(0, c.qualified().length() - c.simple().length() - 1));
        if (pkg.equals("java.lang")
                || ti.tree().getPackage() == null
                || ti.tree().getPackage().getPackageName().toString().equals(pkg))
            return true;
        for (ImportTree i : ti.tree().getImports()) {
            String name = i.getQualifiedIdentifier().toString();
            if (i.isModule() || !i.isStatic() && (name.equals(c.qualified()) || name.equals(pkg + ".*"))) return true;
        }
        return false;
    }

    /**
     * An edit that adds a single-type import for each of {@code names}: after the last import, else after the
     * package declaration, else at the top. The formatter's import order puts them in their groups.
     */
    static Fix.Edit importEdit(String source, TypeInfo ti, Set<String> names) {
        SourcePositions pos = ti.trees().getSourcePositions();
        StringBuilder lines = new StringBuilder();
        for (String n : names) lines.append("import ").append(n).append(";\n");
        List<? extends ImportTree> imports = ti.tree().getImports();
        if (!imports.isEmpty()) {
            int end = (int) pos.getEndPosition(ti.tree(), imports.getLast());
            return new Fix.Edit(end, end, "\n" + lines.toString().stripTrailing());
        }
        if (ti.tree().getPackage() != null) {
            int end = (int) pos.getEndPosition(ti.tree(), ti.tree().getPackage());
            return new Fix.Edit(end, end, "\n\n" + lines.toString().stripTrailing());
        }
        return new Fix.Edit(0, 0, lines + "\n");
    }

    /**
     * How the class {@code qualified} is written in {@code ti}: by its simple name, for which an import is added to
     * {@code edits} if there is none, or as it is if the file imports another class of that name.
     */
    static String imported(String source, TypeInfo ti, String qualified, List<Fix.Edit> edits) {
        String pkg = qualified.substring(0, qualified.lastIndexOf('.')), simple = qualified.substring(pkg.length() + 1);
        boolean imported = false;
        for (ImportTree i : ti.tree().getImports()) {
            String n = i.getQualifiedIdentifier().toString();
            if (i.isStatic()) continue;
            if (n.endsWith("." + simple) && !n.equals(qualified)) return qualified;
            imported |= n.equals(qualified) || n.equals(pkg + ".*");
        }
        if (!imported) edits.add(importEdit(source, ti, Set.of(qualified)));
        return simple;
    }

    /**
     * Where {@code offset} of the source is once {@code edits} are applied; those that end at or before it move it.
     */
    private static int shifted(List<Fix.Edit> edits, int offset) {
        int delta = 0;
        for (Fix.Edit e : edits)
            if (e.end() <= offset) delta += e.replacement().length() - (e.end() - e.start());
        return offset + delta;
    }

    /**
     * The qualified name of the type each simple name in {@code ti} means, by where the name starts.
     */
    static Map<Long, String> types(TypeInfo ti) {
        Map<Long, String> out = new HashMap<>();
        SourcePositions pos = ti.trees().getSourcePositions();
        new TreePathScanner<Void, Void>() {
            @Override
            public Void visitIdentifier(IdentifierTree id, Void v) {
                if (ti.trees().getElement(getCurrentPath()) instanceof TypeElement t) {
                    out.put(pos.getStartPosition(ti.tree(), id), t.getQualifiedName().toString());
                }
                return null;
            }
        }.scan(ti.tree(), null);
        return out;
    }
}
