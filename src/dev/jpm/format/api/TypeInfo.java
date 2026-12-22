package dev.jpm.format.api;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.TreePath;
import com.sun.source.util.Trees;

import javax.lang.model.element.Element;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;

/**
 * An attributed view of a file: javac has resolved names and types against the project's classpath.
 * Positions in {@link #tree()} are the same as in {@link Context#source()}.
 */
public record TypeInfo(CompilationUnitTree tree, Trees trees, Types types, Elements elements) {
    /**
     * The type of {@code node} (a node of {@link #tree()}), or null if javac could not resolve it.
     */
    public TypeMirror typeOf(Tree node) {
        if (node == null) return null;
        TypeMirror t = trees.getTypeMirror(path(tree, node));
        return t == null || t.getKind() == TypeKind.ERROR ? null : t;
    }

    /**
     * The symbol {@code node} declares or refers to, or null.
     */
    public Element elementOf(Tree node) {
        return node == null ? null : trees.getElement(path(tree, node));
    }

    /**
     * A path from {@code unit} to {@code node} without what is between them: all that {@link Trees} needs for the symbol
     * and the type of a node, while {@link TreePath#getPath} searches the whole file for it.
     */
    public static TreePath path(CompilationUnitTree unit, Tree node) {
        TreePath root = new TreePath(unit);
        return node == unit ? root : new TreePath(root, node);
    }

    /**
     * The declaration of {@code element} in the project's sources, with its body attributed, or null if there is none. Only
     * the bodies of the file itself are attributed from the start; those of other files are when this is asked for them.
     */
    public TreePath attributed(Element element) {
        TreePath path = trees.getPath(element);
        for (TreePath p = path; p != null; p = p.getParentPath()) {
            if (p.getLeaf() instanceof ClassTree c) {
                trees.getElement(new TreePath(p, c.getModifiers()));
                break;
            }
        }
        return path;
    }

    /**
     * True if {@code t} is exactly the class {@code qualifiedName}.
     */
    public boolean is(TypeMirror t, String qualifiedName) {
        if (t == null || t.getKind() != TypeKind.DECLARED) return false;
        var e = elements.getTypeElement(qualifiedName);
        return e != null && types.isSameType(types.erasure(t), types.erasure(e.asType()));
    }
}
