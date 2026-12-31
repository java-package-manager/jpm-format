package dev.jpm.format.inspections;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BlockTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreeScanner;
import dev.jpm.format.nullness.Contracts;
import dev.jpm.format.nullness.Null;
import dev.jpm.format.nullness.NullAnnotations;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Non-null fields that are null once a constructor is done.
 */
final class Uninitialized extends Inspection {
    /**
     * Annotations of classes whose fields a framework or a generated constructor sets.
     */
    private static final Pattern FILLED = Pattern.compile(
            "Entity|Embeddable|MappedSuperclass|Document|Data|Value|Builder|\\w*Constructor|\\w*Properties|\\w*Config\\w*"
    );
    private static final Set<String> SAYS_NOTHING = Set.of(
            "Override", "SuppressWarnings", "Deprecated", "Contract", "ApiStatus"
    );

    Uninitialized() {
        super(
                "NotNullFieldNotInitialized",
                "correctness",
                Types.REQUIRED,
                "A field that is non-null, by an annotation or a default such as `@NullMarked`, and that a constructor "
                        + "leaves"
                        + " `null`: neither its initializer, an initializer block, the constructor nor a method these "
                        + "call"
                        + " assigns it. Not reported: static fields; fields with another annotation, which a framework "
                        + "may set"
                        + " (`@Inject`, `@Mock`); those that a method assigns which is called from outside, as it "
                        + "overrides"
                        + " one (`onEnable()`) or has an annotation (`@BeforeEach`); and constructors that pass `this` "
                        + "on."
        );
    }

    @Override
    protected void run(Scan s) {
        new Visitor(s) {
            @Override
            public Void visitClass(ClassTree c, Void v) {
                if ((c.getKind() == Tree.Kind.CLASS || c.getKind() == Tree.Kind.ENUM)
                        && s.element(getCurrentPath()) instanceof Element e
                        && e.getAnnotationMirrors().stream()
                                .noneMatch(a -> FILLED.matcher(NullAnnotations.name(a)).matches()))
                    fields(c);
                return super.visitClass(c, v);
            }

            private void fields(ClassTree c) {
                Map<Element, VariableTree> fields = new HashMap<>();
                for (Tree t : c.getMembers())
                    if (t instanceof VariableTree x && isOpen(x)) fields.put(s.element(x), x);
                if (fields.isEmpty()) return;
                Map<Element, MethodTree> methods = new HashMap<>();
                List<Tree> always = new ArrayList<>();
                List<MethodTree> constructors = new ArrayList<>();
                for (Tree t : c.getMembers()) {
                    if (t instanceof BlockTree b && !b.isStatic()) always.add(b);
                    if (t instanceof VariableTree x && x.getInitializer() != null) always.add(x.getInitializer());
                    if (!(t instanceof MethodTree m)
                            || m.getBody() == null
                            || !(s.element(m) instanceof ExecutableElement e))
                        continue;
                    if (e.getKind() == ElementKind.CONSTRUCTOR) {
                        if (!delegates(m)) constructors.add(m);
                        continue;
                    }
                    methods.put(e, m);
                    if (isCalledFromOutside(e)) always.add(m.getBody());
                }
                for (Map.Entry<Element, VariableTree> f : fields.entrySet()) {
                    for (MethodTree m : constructors) {
                        List<Tree> code = new ArrayList<>(always);
                        code.add(m.getBody());
                        if (mayAssign(code, f.getKey(), methods)) continue;
                        s.report(
                                f.getValue(),
                                "'" + f.getValue().getName() + "' is " + NullAnnotations.of(f.getKey()).why() + ", but "
                                        + (s.start(m) < 0
                                                || s.start(m) == s.start(c)
                                                || m.getParameters().isEmpty() && constructors.size() == 1
                                                ? "is never initialized"
                                                : "a constructor does not initialize it")
                        );
                        break;
                    }
                }
            }

            /**
             * True for a non-null field without an initializer that javac does not check itself.
             */
            private boolean isOpen(VariableTree t) {
                Element e = s.element(t);
                if (t.getInitializer() != null
                        || e == null
                        || e.getKind() != ElementKind.FIELD
                        || e.getModifiers().contains(Modifier.FINAL)
                        || e.getModifiers().contains(Modifier.STATIC))
                    return false;
                for (AnnotationTree a : t.getModifiers().getAnnotations())
                    if (!NullAnnotations.isNullness(s.element(a.getAnnotationType()))
                            && !SAYS_NOTHING.contains(Scan.simpleName(a.getAnnotationType())))
                        return false;
                return NullAnnotations.of(e).value() == Null.NON_NULL;
            }

            private boolean isCalledFromOutside(ExecutableElement e) {
                for (AnnotationMirror a : e.getAnnotationMirrors())
                    if (!SAYS_NOTHING.contains(NullAnnotations.name(a)) && NullAnnotations.meaning(a) == null)
                        return true;
                return !Contracts.overridden(s.types(), e).isEmpty();
            }

            private static boolean delegates(MethodTree m) {
                boolean[] found = {false};
                new TreeScanner<Void, Void>() {
                    @Override
                    public Void visitMethodInvocation(MethodInvocationTree t, Void v) {
                        found[0] |= t.getMethodSelect() instanceof IdentifierTree i
                                && i.getName().contentEquals("this");
                        return super.visitMethodInvocation(t, v);
                    }
                }.scan(m.getBody(), null);
                return found[0];
            }

            /**
             * True if {@code code} or a method of the class it calls assigns {@code field}, or hands {@code this} to other code.
             */
            private boolean mayAssign(List<Tree> code, Element field, Map<Element, MethodTree> methods) {
                boolean[] found = {false};
                Set<Element> done = new HashSet<>();
                TreeScanner<Void, Void> scanner = new TreeScanner<>() {
                    @Override
                    public Void scan(Tree t, Void v) {
                        return found[0] ? null : super.scan(t, v);
                    }

                    @Override
                    public Void visitAssignment(AssignmentTree a, Void v) {
                        found[0] |= field.equals(s.element(Scan.strip(a.getVariable())));
                        return super.visitAssignment(a, v);
                    }

                    @Override
                    public Void visitMethodInvocation(MethodInvocationTree t, Void v) {
                        passed(t.getArguments());
                        called(s.element(t));
                        return super.visitMethodInvocation(t, v);
                    }

                    @Override
                    public Void visitNewClass(NewClassTree t, Void v) {
                        passed(t.getArguments());
                        return super.visitNewClass(t, v);
                    }

                    @Override
                    public Void visitMemberReference(MemberReferenceTree t, Void v) {
                        called(s.element(t));
                        return super.visitMemberReference(t, v);
                    }

                    private void passed(List<? extends ExpressionTree> args) {
                        for (ExpressionTree a : args) {
                            ExpressionTree x = Scan.strip(a);
                            found[0] |= x instanceof IdentifierTree i && i.getName().contentEquals("this")
                                    || x instanceof MemberSelectTree m && m.getIdentifier().contentEquals("this");
                        }
                    }

                    private void called(Element e) {
                        MethodTree m = e == null ? null : methods.get(e);
                        if (m != null && done.add(e)) scan(m.getBody(), null);
                    }
                };
                for (Tree t : code) scanner.scan(t, null);
                return found[0];
            }
        }.scan(new TreePath(s.root()), null);
    }
}
