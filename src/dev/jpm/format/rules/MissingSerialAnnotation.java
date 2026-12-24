package dev.jpm.format.rules;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ModifiersTree;
import com.sun.source.tree.PrimitiveTypeTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import dev.jpm.format.FileContext;
import dev.jpm.format.api.Context;
import dev.jpm.format.api.Fix;
import dev.jpm.format.api.Lint;
import dev.jpm.format.api.Severity;
import dev.jpm.format.api.TypeInfo;
import dev.jpm.format.inspections.Scan;

import javax.lang.model.element.Element;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeKind;
import java.util.ArrayList;
import java.util.List;

/**
 * A member of a serializable class that serialization calls by its name, without {@code @java.io.Serial} (Java 14):
 * {@code serialVersionUID}, {@code serialPersistentFields}, {@code writeObject}, {@code readObject},
 * {@code readObjectNoData}, {@code writeReplace} and {@code readResolve}, with the signatures serialization looks for.
 * The annotation lets javac check them. A class is serializable if, with types, it is a {@code Serializable}; without,
 * if it names {@code Serializable} or {@code Externalizable} after {@code implements}. Enums and records are left
 * alone, as serialization ignores these members of enums, and so is code for a Java version before 14. The fix adds
 * {@code @Serial} and its import.
 */
public final class MissingSerialAnnotation implements Lint {
    @Override
    public String id() {
        return "MissingSerialAnnotation";
    }

    @Override
    public String category() {
        return "style";
    }

    @Override
    public Severity severity() {
        return Severity.WARN;
    }

    @Override
    public String docs() {
        return Builtins.docs(id());
    }

    @Override
    public void check(Context ctx) {
        if (((FileContext) ctx).isBefore(14)) return;
        TypeInfo ti = ctx.types().orElse(null);
        List<Tree> missing = new ArrayList<>();
        new TreePathScanner<Void, Void>() {
            @Override
            public Void visitClass(ClassTree c, Void v) {
                if (c.getKind() == Tree.Kind.CLASS && serializable(ctx, ti, c)) {
                    for (Tree m : c.getMembers()) {
                        if (serialMember(m) && !annotated(m)) missing.add(m);
                    }
                }
                return super.visitClass(c, v);
            }
        }.scan(new TreePath(ctx.tree()), null);
        if (missing.isEmpty()) return;
        Fix.Edit imp = importEdit(ctx);
        if (imp == null && !imported(ctx)) return;
        for (Tree m : missing) {
            ModifiersTree mods = m instanceof MethodTree mt ? mt.getModifiers() : ((VariableTree) m).getModifiers();
            int at = ctx.start(m);
            String indent = Trees2.indentAt(ctx.source(), at);
            String annotation = indent == null ? "@Serial " : "@Serial\n" + indent;
            List<Fix.Edit> edits = new ArrayList<>();
            edits.add(new Fix.Edit(at, at, annotation));
            if (imp != null) edits.add(imp);
            String name = m instanceof MethodTree mt ? mt.getName() + "()" : ((VariableTree) m).getName().toString();
            ctx.report(
                    at,
                    Math.max(at, ctx.end(mods)) == at ? at + 1 : ctx.end(mods),
                    "'" + name + "' is a serialization member without @Serial",
                    new Fix("Add @Serial", edits)
            );
        }
    }

    private static boolean serializable(Context ctx, TypeInfo ti, ClassTree c) {
        if (ti != null) {
            Element e = elementAt(ti, ctx.start(c));
            TypeElement s = ti.elements().getTypeElement("java.io.Serializable");
            if (e instanceof TypeElement te && s != null)
                return ti.types().isSubtype(te.asType(), ti.types().erasure(s.asType()));
        }
        for (Tree i : c.getImplementsClause()) {
            String n = Scan.simpleName(i);
            if (n.equals("Serializable") || n.equals("Externalizable")) return true;
        }
        return false;
    }

    private static Element elementAt(TypeInfo ti, long start) {
        Element[] found = {null};
        new TreePathScanner<Void, Void>() {
            @Override
            public Void visitClass(ClassTree c, Void v) {
                if (ti.trees().getSourcePositions().getStartPosition(ti.tree(), c) == start) {
                    found[0] = ti.trees().getElement(getCurrentPath());
                }
                return super.visitClass(c, v);
            }
        }.scan(new TreePath(ti.tree()), null);
        return found[0];
    }

    /**
     * True if {@code m} has the name and signature serialization looks for.
     */
    static boolean serialMember(Tree m) {
        if (m instanceof VariableTree f) {
            var flags = f.getModifiers().getFlags();
            if (!flags.contains(Modifier.STATIC) || !flags.contains(Modifier.FINAL)) return false;
            String n = f.getName().toString();
            return n.equals("serialVersionUID")
                    && f.getType() instanceof PrimitiveTypeTree p
                    && p.getPrimitiveTypeKind() == TypeKind.LONG
                    || n.equals("serialPersistentFields") && f.getType().toString().endsWith("ObjectStreamField[]");
        }
        if (!(m instanceof MethodTree mt) || mt.getModifiers().getFlags().contains(Modifier.STATIC)) return false;
        String n = mt.getName().toString();
        int params = mt.getParameters().size();
        String ret = mt.getReturnType() == null ? "" : mt.getReturnType().toString();
        boolean priv = mt.getModifiers().getFlags().contains(Modifier.PRIVATE);
        return switch (n) {
            case "writeObject" -> priv
                    && ret.equals("void")
                    && params == 1
                    && Scan.simpleName(mt.getParameters().getFirst().getType()).equals("ObjectOutputStream");
            case "readObject" -> priv
                    && ret.equals("void")
                    && params == 1
                    && Scan.simpleName(mt.getParameters().getFirst().getType()).equals("ObjectInputStream");
            case "readObjectNoData" -> priv && ret.equals("void") && params == 0;
            case "writeReplace", "readResolve" -> params == 0 && Scan.simpleName(mt.getReturnType()).equals("Object");
            default -> false;
        };
    }

    private static boolean annotated(Tree m) {
        ModifiersTree mods = m instanceof MethodTree mt ? mt.getModifiers() : ((VariableTree) m).getModifiers();
        return Trees2.hasAnnotation(mods, "Serial");
    }

    private static boolean imported(Context ctx) {
        for (ImportTree i : ctx.tree().getImports()) {
            String n = i.getQualifiedIdentifier().toString();
            if (!i.isStatic() && (n.equals("java.io.Serial") || n.equals("java.io.*"))) return true;
        }
        return false;
    }

    /**
     * The edit that imports {@code java.io.Serial}, or null if it is imported or another {@code Serial} is.
     */
    private static Fix.Edit importEdit(Context ctx) {
        if (imported(ctx)) return null;
        for (ImportTree i : ctx.tree().getImports()) {
            if (!i.isStatic() && i.getQualifiedIdentifier().toString().endsWith(".Serial")) return null;
        }
        List<? extends ImportTree> imports = ctx.tree().getImports();
        if (!imports.isEmpty()) {
            return new Fix.Edit(
                    ctx.start(imports.getFirst()),
                    ctx.start(imports.getFirst()),
                    "import java.io.Serial;\n"
            );
        }
        if (ctx.tree().getPackage() != null) {
            int end = ctx.end(ctx.tree().getPackage());
            return new Fix.Edit(end, end, "\n\nimport java.io.Serial;");
        }
        return new Fix.Edit(0, 0, "import java.io.Serial;\n\n");
    }
}
