package dev.jpm.format;

import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.TreePath;
import dev.jpm.format.api.TypeInfo;

import javax.lang.model.element.Element;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.ModuleElement;
import javax.lang.model.element.PackageElement;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * What the {@code module-info.java} beside a file's package lets other modules use.
 */
public final class ModuleApi {
    private ModuleApi() {
    }

    /**
     * The module whose {@code module-info.java} is in the source folder of the file {@code ti}, or null. Tests have none: they
     * join the module, but are not part of what it exports.
     */
    public static ModuleElement of(TypeInfo ti) {
        CompilationUnitTree unit = ti.tree();
        URI uri = unit.getSourceFile().toUri();
        if (!"file".equals(uri.getScheme())) return null;
        Path root = Path.of(uri).getParent();
        Tree declaration = unit.getModule() != null ? unit.getModule() : unit.getPackage();
        if (declaration == null) return null;
        if (unit.getModule() == null)
            for (int k = unit.getPackageName().toString().split("\\.").length; k > 0 && root != null; k--)
                root = root.getParent();
        if (root == null || !Files.isRegularFile(root.resolve("module-info.java"))) return null;
        Element e = ti.trees().getElement(new TreePath(new TreePath(unit), declaration));
        ModuleElement module = e instanceof ModuleElement m ? m : e == null ? null : ti.elements().getModuleOf(e);
        return module == null || module.isUnnamed() ? null : module;
    }

    /**
     * True if the rule {@code id}, which by default is about what a module exports, looks at all of a file: with {@code --all},
     * and if the config turns it on where there is no {@code module}.
     */
    public static boolean everything(FileContext ctx, ModuleElement module, String id) {
        return ctx.everywhere() || module == null && ctx.settings().rules().containsKey(id);
    }

    /**
     * True if every module can use {@code e}: {@code module}, which may be null, exports its package, and it is {@code public}
     * or {@code protected}, as are the classes around it.
     */
    public static boolean isExported(TypeInfo ti, ModuleElement module, Element e) {
        for (Element x = e; x != null && !(x instanceof PackageElement); x = x.getEnclosingElement())
            if (!x.getModifiers().contains(Modifier.PUBLIC) && !x.getModifiers().contains(Modifier.PROTECTED))
                return false;
        return module != null && exports(module, ti.elements().getPackageOf(e).getQualifiedName().toString());
    }

    /**
     * True if {@code module} exports the package {@code name} to every module.
     */
    public static boolean exports(ModuleElement module, String name) {
        return module.getDirectives().stream().anyMatch(d -> d instanceof ModuleElement.ExportsDirective e
                && e.getTargetModules() == null
                && e.getPackage().getQualifiedName().contentEquals(name));
    }
}
