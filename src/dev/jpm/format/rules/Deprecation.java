package dev.jpm.format.rules;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.ConstantCaseLabelTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import dev.jpm.format.FileContext;
import dev.jpm.format.api.Context;
import dev.jpm.format.api.Lint;
import dev.jpm.format.api.TypeInfo;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * A use of a deprecated class, method, constructor or field, or a method that overrides a deprecated one that is not
 * abstract. Needs types.
 * What is reported is a subset of javac's {@code deprecation} and {@code removal} warnings, so that a
 * {@code @SuppressWarnings} this rule needs is never redundant to {@link RedundantSuppression}: nothing in the
 * outermost class that declares the element, in code that is deprecated itself, in imports, or for the enum constant of
 * a {@code case}. The two keys are read here and are not {@link #aliases()}: each suppresses only its own kind of
 * deprecation, and a rule with the alias {@code deprecation} would stop {@link RedundantSuppression} from judging it.
 */
public final class Deprecation implements Lint {
    @Override
    public String id() {
        return "Deprecation";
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

    /**
     * The uses of the elements that {@link #matches}: here the deprecated ones, in {@link ObsoleteApiUsage} others.
     */
    static class Uses extends TreePathScanner<Void, Void> {
        /**
         * Where an element is used: javac's tree may have one use twice, as a record's components are also the
         * parameters of its constructor.
         */
        private record Use(int start, Element element) {
        }

        private final Context ctx;
        final TypeInfo ti;
        private final SourcePositions positions;
        private final Set<Use> seen = new HashSet<>();

        Uses(Context ctx, TypeInfo ti) {
            this.ctx = ctx;
            this.ti = ti;
            this.positions = ti.trees().getSourcePositions();
        }

        @Override
        public Void visitImport(ImportTree t, Void v) {
            return null;
        }

        /**
         * The names an annotation gives its elements are left alone: javac warns about them or not depending on whether
         * the annotation comes from a class file or a source file.
         */
        @Override
        public Void visitAssignment(AssignmentTree t, Void v) {
            if (getCurrentPath().getParentPath().getLeaf() instanceof AnnotationTree) return scan(t.getExpression(), v);
            return super.visitAssignment(t, v);
        }

        /**
         * javac does not warn about the enum constant a {@code case} names.
         */
        @Override
        public Void visitConstantCaseLabel(ConstantCaseLabelTree t, Void v) {
            if (t.getConstantExpression() instanceof IdentifierTree id) {
                Element e = ti.trees().getElement(new TreePath(getCurrentPath(), id));
                if (e != null && e.getKind() == ElementKind.ENUM_CONSTANT) return null;
            }
            return super.visitConstantCaseLabel(t, v);
        }

        @Override
        public Void visitIdentifier(IdentifierTree t, Void v) {
            Element e = ti.trees().getElement(getCurrentPath());
            if (matches(e)) {
                int start = start(t);
                String name = t.getName().toString();
                if (written(start, name)) used(e, start, start + name.length());
                else if (e.getKind() == ElementKind.CONSTRUCTOR) implicitSuper(e);
            }
            return null;
        }

        @Override
        public Void visitMemberSelect(MemberSelectTree t, Void v) {
            Element e = ti.trees().getElement(getCurrentPath());
            if (matches(e)) lastName(e, t, t.getIdentifier().toString());
            return super.visitMemberSelect(t, v);
        }

        @Override
        public Void visitMemberReference(MemberReferenceTree t, Void v) {
            Element e = ti.trees().getElement(getCurrentPath());
            if (matches(e)) {
                lastName(e, t, t.getMode() == MemberReferenceTree.ReferenceMode.NEW ? "new" : t.getName().toString());
            }
            return super.visitMemberReference(t, v);
        }

        @Override
        public Void visitNewClass(NewClassTree t, Void v) {
            Element e = ti.trees().getElement(getCurrentPath());
            if (matches(e)) used(e, start(t.getIdentifier()), end(t.getIdentifier()));
            return super.visitNewClass(t, v);
        }

        @Override
        public Void visitMethod(MethodTree t, Void v) {
            if (ti.trees().getElement(getCurrentPath()) instanceof ExecutableElement m
                    && m.getKind() == ElementKind.METHOD
                    && !m.getModifiers().contains(Modifier.STATIC)
                    && !m.getModifiers().contains(Modifier.PRIVATE)
                    && ti.elements().getOrigin(m) == Elements.Origin.EXPLICIT) {
                for (ExecutableElement other : reportsOverrides() ? overridden(m) : List.<ExecutableElement>of()) {
                    int[] name = declaredName(t, t.getName().toString());
                    report(
                            other,
                            name[0],
                            name[1],
                            "Overrides '" + other.getEnclosingElement().getSimpleName() + "." + label(other)
                                    + "', which is deprecated"
                    );
                }
            }
            return super.visitMethod(t, v);
        }

        boolean reportsOverrides() {
            return true;
        }

        /**
         * The deprecated methods {@code m} overrides that javac warns about at {@code m}, without the abstract ones: a
         * class has to implement those, so there is nothing its author could do instead. One that a superclass has
         * overridden already is that class's matter, unless this class names its interface again.
         */
        private List<ExecutableElement> overridden(ExecutableElement m) {
            if (!(m.getEnclosingElement() instanceof TypeElement owner)) return List.of();
            Set<TypeElement> direct = supertypes(owner);
            List<ExecutableElement> out = new ArrayList<>();
            Deque<TypeElement> todo = new ArrayDeque<>(direct);
            Set<TypeElement> done = new HashSet<>();
            while (!todo.isEmpty()) {
                TypeElement type = todo.poll();
                if (!done.add(type)) continue;
                todo.addAll(supertypes(type));
                for (ExecutableElement other : ElementFilter.methodsIn(type.getEnclosedElements())) {
                    if (!other.getSimpleName().equals(m.getSimpleName())
                            || other.getModifiers().contains(Modifier.ABSTRACT)
                            || !matches(other)
                            || !ti.elements().overrides(m, other, owner))
                        continue;
                    ExecutableElement inherited = implementation(other, owner);
                    if (type.getKind().isInterface()
                            ? direct.contains(type) || inherited == null
                            : other.equals(inherited)) {
                        out.add(other);
                    }
                }
            }
            return out;
        }

        /**
         * The superclass and the interfaces {@code c} names.
         */
        private static Set<TypeElement> supertypes(TypeElement c) {
            Set<TypeElement> out = new LinkedHashSet<>();
            if (superclass(c) instanceof TypeElement s) out.add(s);
            for (TypeMirror i : c.getInterfaces())
                if (element(i) instanceof TypeElement e) out.add(e);
            return out;
        }

        /**
         * The method the superclass of {@code owner} has for {@code m}, {@code m} itself included, or null.
         */
        private ExecutableElement implementation(ExecutableElement m, TypeElement owner) {
            TypeElement base = owner.getKind().isInterface()
                    ? ti.elements().getTypeElement("java.lang.Object")
                    : superclass(owner);
            for (TypeElement c = base; c != null; c = superclass(c)) {
                for (ExecutableElement e : ElementFilter.methodsIn(c.getEnclosedElements())) {
                    if (e.equals(m)
                            || e.getSimpleName().equals(m.getSimpleName()) && ti.elements().overrides(e, m, base)) {
                        return e;
                    }
                }
            }
            return null;
        }

        private static TypeElement superclass(TypeElement c) {
            return element(c.getSuperclass());
        }

        private static TypeElement element(TypeMirror t) {
            return t instanceof DeclaredType d && d.asElement() instanceof TypeElement e ? e : null;
        }

        /**
         * Reports a deprecated superclass constructor that a constructor calls without saying so, at its name; at the
         * class's name if the class has no constructor, and at the superclass's in an anonymous class.
         */
        private void implicitSuper(Element e) {
            MethodTree constructor = null;
            for (TreePath p = getCurrentPath(); p != null; p = p.getParentPath()) {
                if (p.getLeaf() instanceof MethodTree m) constructor = m;
                if (!(p.getLeaf() instanceof ClassTree c)) continue;
                String name = c.getSimpleName().toString();
                int[] at = null;
                if (name.isEmpty()) {
                    if (p.getParentPath().getLeaf() instanceof NewClassTree n) {
                        at = new int[]{start(n.getIdentifier()), end(n.getIdentifier())};
                    }
                } else if (constructor != null) {
                    Element declared = ti.trees().getElement(TreePath.getPath(p, constructor));
                    boolean explicit = declared != null
                            && ti.elements().getOrigin(declared) == Elements.Origin.EXPLICIT;
                    at = explicit ? declaredName(constructor, name) : declaredName(c, name);
                }
                if (at != null) used(e, at[0], at[1]);
                return;
            }
        }

        /**
         * The name in the declaration {@code t}, after its modifiers and annotations.
         */
        private int[] declaredName(Tree t, String name) {
            int from = Math.max(0, start(t));
            int modifiers = switch (t) {
                case ClassTree c -> end(c.getModifiers());
                case MethodTree m -> end(m.getModifiers());
                default -> -1;
            };
            String pattern = "\\b" + Pattern.quote(name) + (t instanceof MethodTree ? "\\s*\\(" : "\\b");
            Matcher m = Pattern.compile(pattern).matcher(ctx.source());
            return m.find(Math.max(from, modifiers))
                    ? new int[]{m.start(), m.start() + name.length()}
                    : new int[]{from, from};
        }

        /**
         * Reports a use whose name is the last thing in {@code t}.
         */
        private void lastName(Element e, Tree t, String name) {
            int end = end(t);
            if (written(end - name.length(), name)) used(e, end - name.length(), end);
        }

        private void used(Element e, int start, int end) {
            report(e, start, end, "'" + label(e) + "' is " + state());
        }

        private void report(Element e, int start, int end, String message) {
            if (start < 0 || end < start || silent(e) || !seen.add(new Use(start, e))) return;
            ctx.report(start, end, message + details(e), null);
        }

        /**
         * What the messages call an element that {@link #matches}.
         */
        String state() {
            return "deprecated";
        }

        /**
         * What the annotation of {@code e} and its Javadoc say, for the end of the message.
         */
        String details(Element e) {
            String reason = DeprecationReason.of(
                    ctx instanceof FileContext f ? f.javadoc(e) : ti.elements().getDocComment(e)
            );
            return since(argument(e, "since"))
                    + (forRemoval(e) ? " and marked for removal" : "")
                    + (reason.isEmpty() ? "" : ": " + reason);
        }

        static String since(Object version) {
            return version instanceof String s && !s.isBlank() ? " since " + s.strip() : "";
        }

        /**
         * Whether uses of {@code e} in the declaration {@code d} are left alone; {@code member} is false for a local variable,
         * a parameter and the like.
         */
        boolean exempt(Element d, boolean member, Element e) {
            return member && ti.elements().isDeprecated(d) || suppresses(d, forRemoval(e) ? "removal" : "deprecation");
        }

        /**
         * True where a use of {@code e} is not reported: outside a class, in the outermost class that declares it, and
         * in a declaration that is {@link #exempt}.
         */
        private boolean silent(Element e) {
            Element outermost = null;
            for (TreePath p = getCurrentPath(); p != null; p = p.getParentPath()) {
                Tree t = p.getLeaf();
                if (!(t instanceof ClassTree || t instanceof MethodTree || t instanceof VariableTree)) continue;
                Element d = ti.trees().getElement(p);
                if (d == null) return true;
                if (t instanceof ClassTree) outermost = d;
                boolean member = t instanceof ClassTree || t instanceof MethodTree || d.getKind().isField();
                if (exempt(d, member, e)) return true;
            }
            return outermost == null || outermost.equals(outermost(e));
        }

        private static Element outermost(Element e) {
            Element out = e;
            while (out.getEnclosingElement() != null && out.getEnclosingElement().getKind() != ElementKind.PACKAGE) {
                out = out.getEnclosingElement();
            }
            return out;
        }

        private static boolean suppresses(Element declaration, String key) {
            return argument(declaration, "java.lang.SuppressWarnings", "value") instanceof List<?> keys
                    && keys.stream().anyMatch(k -> k instanceof AnnotationValue a && key.equals(a.getValue()));
        }

        /**
         * True for a class, method, constructor or field that javac knows is deprecated, by its annotation or by its
         * Javadoc.
         */
        boolean matches(Element e) {
            return isApi(e) && ti.elements().isDeprecated(e);
        }

        static boolean isApi(Element e) {
            if (e == null) return false;
            ElementKind k = e.getKind();
            return k.isDeclaredType() || k.isField() || k == ElementKind.METHOD || k == ElementKind.CONSTRUCTOR;
        }

        private static boolean forRemoval(Element e) {
            return Boolean.TRUE.equals(argument(e, "forRemoval"));
        }

        private static Object argument(Element e, String name) {
            return argument(e, "java.lang.Deprecated", name);
        }

        /**
         * The value an annotation of {@code e} gives its element {@code name}, or null.
         */
        private static Object argument(Element e, String annotation, String name) {
            for (AnnotationMirror a : e.getAnnotationMirrors()) {
                if (!(a.getAnnotationType().asElement() instanceof TypeElement t)
                        || !t.getQualifiedName().contentEquals(annotation))
                    continue;
                for (var v : a.getElementValues().entrySet()) {
                    if (v.getKey().getSimpleName().contentEquals(name)) return v.getValue().getValue();
                }
            }
            return null;
        }

        private String label(Element e) {
            if (!(e instanceof ExecutableElement m)) return e.getSimpleName().toString();
            Element named = m.getKind() == ElementKind.CONSTRUCTOR ? m.getEnclosingElement() : m;
            return named.getSimpleName()
                    + m.getParameters().stream()
                            .map(p -> ti.types().erasure(p.asType()).toString().replaceAll("[\\w$]+\\.", ""))
                            .collect(Collectors.joining(", ", "(", ")"));
        }

        /**
         * True if the source has {@code name} at {@code start}: javac's tree also has names nobody wrote, such as the
         * type of a {@code var}.
         */
        private boolean written(int start, String name) {
            String src = ctx.source();
            int end = start + name.length();
            return start >= 0
                    && src.startsWith(name, start)
                    && (end >= src.length() || !Character.isJavaIdentifierPart(src.charAt(end)));
        }

        private int start(Tree t) {
            return (int) positions.getStartPosition(ti.tree(), t);
        }

        private int end(Tree t) {
            return (int) positions.getEndPosition(ti.tree(), t);
        }
    }
}
