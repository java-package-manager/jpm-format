package dev.jpm.format.inspections;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BlockTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ModifiersTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.StatementTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import dev.jpm.format.Project;
import dev.jpm.format.api.Fix;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.NestingKind;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.TypeParameterElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Inspections of members that declare more than they need: exceptions, an outer instance, a field for a local value.
 */
final class Members {
    private static final Set<String> PLAIN_ANNOTATIONS = Set.of(
            "java.lang.Override", "java.lang.Deprecated", "java.lang.SuppressWarnings", "java.lang.SafeVarargs"
    );

    private Members() {
    }

    static List<Inspection> all() {
        return List.of(new RedundantThrows(), new InnerClassMayBeStatic(), new FieldCanBeLocal());
    }

    /**
     * True if only this file can use {@code e}: it is private or inside something that is, or in a method.
     */
    private static boolean inFile(Element e) {
        for (Element x = e; x != null; x = x.getEnclosingElement()) {
            if (x.getModifiers().contains(Modifier.PRIVATE)) return true;
            if (x instanceof TypeElement t
                    && (t.getNestingKind() == NestingKind.LOCAL || t.getNestingKind() == NestingKind.ANONYMOUS))
                return true;
        }
        return false;
    }

    /**
     * True if a framework may do something with {@code e}, as its annotations say.
     */
    private static boolean annotated(Element e) {
        for (AnnotationMirror a : e.getAnnotationMirrors())
            if (!PLAIN_ANNOTATIONS.contains(a.getAnnotationType().toString())) return true;
        return false;
    }

    static final class RedundantThrows extends Inspection {
        private static final Set<String> SERIAL = Set.of(
                "readObject", "writeObject", "readObjectNoData", "writeReplace", "readResolve"
        );

        RedundantThrows() {
            super(
                    "RedundantThrows",
                    "complexity",
                    Types.REQUIRED,
                    "A checked exception in a `throws` clause that nothing in the method throws. Only for methods and"
                            + " constructors that nothing outside the package uses and nothing overrides: private ones,"
                            + " those of private classes, and package-private ones that are static or final. The fix"
                            + " removes it from a method that only its file uses, if nothing there catches it."
            );
        }

        @Override
        protected void run(Scan s) {
            Set<Element> overridden = new HashSet<>();
            boolean[] collected = {false};
            new Visitor(s) {
                @Override
                public Void visitMethod(MethodTree m, Void v) {
                    if (!m.getThrows().isEmpty()
                            && m.getBody() != null
                            && s.element(getCurrentPath()) instanceof ExecutableElement e
                            && !SERIAL.contains(m.getName().toString())
                            && closed(e))
                        check(m, e);
                    return super.visitMethod(m, v);
                }

                private boolean closed(ExecutableElement e) {
                    Set<Modifier> mods = e.getModifiers();
                    boolean fixed = e.getKind() == ElementKind.CONSTRUCTOR
                            || mods.contains(Modifier.STATIC)
                            || mods.contains(Modifier.FINAL)
                            || mods.contains(Modifier.PRIVATE)
                            || e.getEnclosingElement().getModifiers().contains(Modifier.FINAL);
                    if (inFile(e)) return fixed || !overridden(e);
                    return fixed && !mods.contains(Modifier.PUBLIC) && !mods.contains(Modifier.PROTECTED);
                }

                private boolean overridden(ExecutableElement e) {
                    if (!collected[0]) {
                        collected[0] = true;
                        Overrides.collect(s, overridden);
                    }
                    return overridden.contains(e);
                }

                private void check(MethodTree m, ExecutableElement e) {
                    List<Tree> code = new ArrayList<>();
                    code.add(m.getBody());
                    if (e.getKind() == ElementKind.CONSTRUCTOR && !construction(m, e, code)) return;
                    List<Thrown> thrown = Thrown.leaving(s, code);
                    if (thrown == null) return;
                    thrown.removeIf(t -> !checked(t.type()));
                    for (int k = 0; k < m.getThrows().size(); k++) {
                        ExpressionTree x = m.getThrows().get(k);
                        TypeMirror t = s.type(x);
                        if (t != null
                                && t.getKind() == TypeKind.DECLARED
                                && checked(t)
                                && thrown.stream().noneMatch(y -> y.reaches(s, t)))
                            s.report(
                                    x,
                                    "Nothing in this " + (m.getReturnType() == null ? "constructor" : "method")
                                            + " throws '" + Scan.simpleName(x) + "'",
                                    fix(m, e, k)
                            );
                    }
                }

                /**
                 * Adds what a constructor runs before its own code to {@code code}; false if that is not known.
                 */
                private boolean construction(MethodTree m, ExecutableElement e, List<Tree> code) {
                    String first = explicit(m.getBody());
                    if (first.equals("this")) return true;
                    if (getCurrentPath().getParentPath().getLeaf() instanceof ClassTree c)
                        for (Tree member : c.getMembers())
                            if (member instanceof BlockTree b && !b.isStatic()
                                    || member instanceof VariableTree f
                                            && !f.getModifiers().getFlags().contains(Modifier.STATIC))
                                code.add(member);
                    if (first.equals("super")) return true;
                    return ((TypeElement) e.getEnclosingElement()).getSuperclass() instanceof DeclaredType d
                            && ElementFilter.constructorsIn(d.asElement().getEnclosedElements())
                                    .stream()
                                    .allMatch(c -> c.getThrownTypes().isEmpty());
                }

                private boolean checked(TypeMirror t) {
                    return s.isA(t, "java.lang.Throwable")
                            && !s.isA(t, "java.lang.RuntimeException")
                            && !s.isA(t, "java.lang.Error");
                }

                private Fix fix(MethodTree m, ExecutableElement e, int k) {
                    if (!inFile(e)) return null;
                    String doc = s.elementUtils().getDocComment(e);
                    if (doc != null && (doc.contains("@throws") || doc.contains("@exception"))) return null;
                    List<? extends ExpressionTree> all = m.getThrows();
                    String src = s.source();
                    int from, to;
                    if (all.size() == 1) {
                        from = src.lastIndexOf("throws", s.start(all.getFirst()));
                        while (from > 0 && Character.isWhitespace(src.charAt(from - 1))) from--;
                        to = s.end(all.getFirst());
                    } else {
                        from = k == 0 ? s.start(all.getFirst()) : s.end(all.get(k - 1));
                        to = k == 0 ? s.start(all.get(1)) : s.end(all.get(k));
                    }
                    Fix fix = Fix.delete("Remove '" + s.text(all.get(k)) + "' from the throws clause", from, to);
                    return s.flows(fix.apply(src)) ? fix : null;
                }
            }.run();
        }
    }

    /**
     * {@code this} or {@code super} if the constructor's body {@code b} calls one, else "".
     */
    private static String explicit(BlockTree b) {
        for (StatementTree t : b.getStatements())
            if (Scan.expression(t) instanceof MethodInvocationTree m
                    && (Scan.name(m).equals("this") || Scan.name(m).equals("super")))
                return Scan.name(m);
        return "";
    }

    /**
     * The methods that others in the same file override.
     */
    private static final class Overrides {
        static void collect(Scan s, Set<Element> out) {
            List<ExecutableElement> methods = new ArrayList<>();
            new Inspection.Visitor(s) {
                @Override
                public Void visitMethod(MethodTree m, Void v) {
                    if (s.element(getCurrentPath()) instanceof ExecutableElement e
                            && e.getKind() == ElementKind.METHOD)
                        methods.add(e);
                    return super.visitMethod(m, v);
                }
            }.run();
            for (ExecutableElement a : methods)
                for (ExecutableElement b : methods)
                    if (a != b
                            && a.getSimpleName().equals(b.getSimpleName())
                            && s.elementUtils().overrides(a, b, (TypeElement) a.getEnclosingElement()))
                        out.add(b);
        }
    }

    static final class InnerClassMayBeStatic extends Inspection {
        private static final Pattern AFTER_ACCESS = Pattern.compile(
                "\\b(final|sealed|strictfp|class)\\b|\\bnon-sealed\\b"
        );

        InnerClassMayBeStatic() {
            super(
                    "InnerClassMayBeStatic",
                    "performance",
                    Types.REQUIRED,
                    "An inner class that does not use the object it is created in, which each of its objects still"
                            + " refers to and keeps in memory. Classes with an annotation, such as JUnit's `@Nested`, "
                            + "are"
                            + " left alone. The fix makes a class that only its file uses `static`."
            );
        }

        @Override
        protected void run(Scan s) {
            Map<ClassTree, Fix.Edit> found = new LinkedHashMap<>();
            Set<ClassTree> closed = new HashSet<>();
            new Visitor(s) {
                @Override
                public Void visitClass(ClassTree c, Void v) {
                    if (c.getKind() == Tree.Kind.CLASS
                            && s.element(getCurrentPath()) instanceof TypeElement e
                            && e.getNestingKind() == NestingKind.MEMBER
                            && !e.getModifiers().contains(Modifier.STATIC)
                            && e.getEnclosingElement() instanceof TypeElement outer
                            && (outer.getNestingKind() == NestingKind.TOP_LEVEL
                                    || outer.getNestingKind() == NestingKind.MEMBER
                                            && outer.getModifiers().contains(Modifier.STATIC))
                            && !annotated(e)
                            && !inner(e.getSuperclass())
                            && !usesOuter(getCurrentPath(), e, outer)
                            && insertion(c) instanceof Fix.Edit edit) {
                        found.put(c, edit);
                        if (inFile(e)) closed.add(c);
                    }
                    return super.visitClass(c, v);
                }

                /**
                 * True if the class at {@code at} names a type parameter or an instance member of {@code outer}. What it
                 * misses, javac finds.
                 */
                private boolean usesOuter(TreePath at, TypeElement e, TypeElement outer) {
                    boolean[] uses = {false};
                    new TreePathScanner<Void, Void>() {
                        @Override
                        public Void scan(Tree t, Void v) {
                            return uses[0] ? null : super.scan(t, v);
                        }

                        @Override
                        public Void visitIdentifier(IdentifierTree i, Void v) {
                            Element x = s.element(getCurrentPath());
                            if (x instanceof TypeParameterElement p) uses[0] = p.getGenericElement() == outer;
                            else if (x != null
                                    && (x.getKind() == ElementKind.FIELD || x.getKind() == ElementKind.METHOD)
                                    && !x.getModifiers().contains(Modifier.STATIC)
                                    && x.getEnclosingElement() instanceof TypeElement owner)
                                uses[0] = isA(outer, owner) && !withinInner(owner);
                            return super.visitIdentifier(i, v);
                        }

                        private boolean withinInner(TypeElement owner) {
                            for (TreePath p = getCurrentPath(); p != null; p = p.getParentPath()) {
                                if (p.getLeaf() instanceof ClassTree
                                        && s.element(p) instanceof TypeElement c
                                        && isA(c, owner))
                                    return true;
                                if (s.element(p) == e) return false;
                            }
                            return false;
                        }

                        private boolean isA(TypeElement a, TypeElement b) {
                            return s.typeUtils()
                                    .isSubtype(s.typeUtils().erasure(a.asType()), s.typeUtils().erasure(b.asType()));
                        }
                    }.scan(at, null);
                    return uses[0];
                }

                private boolean inner(TypeMirror t) {
                    return t instanceof DeclaredType d && d.getEnclosingType().getKind() == TypeKind.DECLARED;
                }

                private Fix.Edit insertion(ClassTree c) {
                    ModifiersTree mods = c.getModifiers();
                    int from = s.start(c);
                    for (AnnotationTree a : mods.getAnnotations()) from = Math.max(from, s.end(a));
                    Matcher m = AFTER_ACCESS.matcher(s.source()).region(from, s.end(c));
                    return m.find() ? new Fix.Edit(m.start(), m.start(), "static ") : null;
                }
            }.run();
            if (found.isEmpty()) return;
            boolean together = compiles(s, List.copyOf(found.values()));
            int tries = 0;
            for (Map.Entry<ClassTree, Fix.Edit> f : found.entrySet()) {
                ClassTree c = f.getKey();
                boolean alone = found.size() == 1
                        ? together
                        : tries++ < Migrations.SINGLE_CHECKS && compiles(s, List.of(f.getValue()));
                if (!together && !alone) continue;
                int at = s.source().indexOf(c.getSimpleName().toString(), f.getValue().start());
                s.report(
                        at,
                        at + c.getSimpleName().length(),
                        "'" + c.getSimpleName() + "' does not use its outer object and can be static",
                        alone && closed.contains(c) ? new Fix("Make it static", List.of(f.getValue())) : null
                );
            }
        }

        private static boolean compiles(Scan s, List<Fix.Edit> edits) {
            Project.Checked checked = s.check(Fix.apply(s.source(), edits));
            return checked != null && !checked.errors();
        }
    }

    static final class FieldCanBeLocal extends Inspection {
        FieldCanBeLocal() {
            super(
                    "FieldCanBeLocal",
                    "complexity",
                    Types.REQUIRED,
                    "A private field that every method assigns before it reads it, so that it never keeps a value from "
                            + "one"
                            + " call to the next and can be a local variable. Fields with an annotation, those of a "
                            + "class"
                            + " with one, `volatile` and `transient` ones, and those that lambdas or inner classes use "
                            + "are"
                            + " left alone. The fix moves a field that one method uses."
            );
        }

        /**
         * A field, and where the code of each method uses it.
         */
        private record Field(VariableTree tree, Element element, Map<MethodTree, List<Use>> uses) {
        }

        /**
         * One use: {@code x} or {@code this.x}.
         *
         * @param write     true if it is only assigned
         * @param statement true if that is a statement of its own at the top of the method's body
         */
        private record Use(ExpressionTree tree, boolean write, boolean statement) {
        }

        @Override
        protected void run(Scan s) {
            Map<Element, Field> fields = new LinkedHashMap<>();
            new Visitor(s) {
                @Override
                public Void visitVariable(VariableTree x, Void v) {
                    if (parent() instanceof ClassTree
                            && s.element(getCurrentPath()) instanceof Element e
                            && e.getKind() == ElementKind.FIELD
                            && e.getModifiers().contains(Modifier.PRIVATE)
                            && !e.getModifiers().contains(Modifier.VOLATILE)
                            && !e.getModifiers().contains(Modifier.TRANSIENT)
                            && !annotated(e)
                            && !annotated(e.getEnclosingElement())
                            && (x.getInitializer() == null || Scan.pure(x.getInitializer())))
                        fields.put(e, new Field(x, e, new LinkedHashMap<>()));
                    return super.visitVariable(x, v);
                }
            }.run();
            if (fields.isEmpty()) return;
            Map<Element, Set<Element>> calls = new HashMap<>();
            collect(s, fields, calls);
            int tries = 0;
            for (Field f : fields.values())
                if (worthChecking(s, f, calls) && tries++ < Migrations.SINGLE_CHECKS && local(s, f)) report(s, f);
        }

        /**
         * Notes the uses of {@code fields} and which methods of the file each method calls. A field that is used in another
         * way than in the methods of its class is removed.
         */
        private static void collect(Scan s, Map<Element, Field> fields, Map<Element, Set<Element>> calls) {
            new Visitor(s) {
                @Override
                public Void visitIdentifier(IdentifierTree i, Void v) {
                    use(i, true);
                    return super.visitIdentifier(i, v);
                }

                @Override
                public Void visitMemberSelect(MemberSelectTree m, Void v) {
                    use(m, m.getExpression().toString().equals("this"));
                    return super.visitMemberSelect(m, v);
                }

                private void use(ExpressionTree t, boolean own) {
                    if (!fields.containsKey(s.element(getCurrentPath()))) return;
                    Element e = s.element(getCurrentPath());
                    MethodTree in = own ? method(e) : null;
                    if (in == null) {
                        fields.remove(e);
                        return;
                    }
                    TreePath up = getCurrentPath().getParentPath();
                    boolean write = up.getLeaf() instanceof AssignmentTree a
                            && a.getVariable() == t
                            && Scan.expression(up.getParentPath().getLeaf() instanceof StatementTree x ? x : null) == a;
                    boolean top = write && up.getParentPath().getParentPath().getLeaf() == in.getBody();
                    fields.get(e).uses().computeIfAbsent(in, k -> new ArrayList<>()).add(new Use(t, write, top));
                }

                /**
                 * The method of the class of {@code field} whose own code is being visited, or null.
                 */
                private MethodTree method(Element field) {
                    for (TreePath p = getCurrentPath(); p != null; p = p.getParentPath()) {
                        if (p.getLeaf() instanceof ClassTree || p.getLeaf() instanceof LambdaExpressionTree)
                            return null;
                        if (p.getLeaf() instanceof MethodTree m)
                            return s.element(p.getParentPath()) == field.getEnclosingElement() ? m : null;
                    }
                    return null;
                }

                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    call(s.element(m));
                    return super.visitMethodInvocation(m, v);
                }

                @Override
                public Void visitNewClass(NewClassTree n, Void v) {
                    call(s.element(n));
                    return super.visitNewClass(n, v);
                }

                private void call(Element to) {
                    if (to == null) return;
                    for (TreePath p = getCurrentPath(); p != null; p = p.getParentPath())
                        if (p.getLeaf() instanceof MethodTree)
                            calls.computeIfAbsent(s.element(p), k -> new HashSet<>()).add(to);
                }
            }.run();
        }

        /**
         * True if each method writes the field first and it is read at all, and no method that uses it can run while another
         * one, or itself, is between the two.
         */
        private static boolean worthChecking(Scan s, Field f, Map<Element, Set<Element>> calls) {
            boolean read = false;
            for (List<Use> uses : f.uses().values()) {
                if (!uses.getFirst().write()) return false;
                read |= uses.stream().anyMatch(u -> !u.write());
            }
            if (!read) return false;
            Set<Element> using = new LinkedHashSet<>();
            for (MethodTree m : f.uses().keySet()) using.add(s.element(m));
            for (Element m : using) {
                Set<Element> seen = new HashSet<>();
                Deque<Element> open = new ArrayDeque<>(calls.getOrDefault(m, Set.of()));
                while (!open.isEmpty()) {
                    Element x = open.pop();
                    if (using.contains(x)) return false;
                    if (seen.add(x)) open.addAll(calls.getOrDefault(x, Set.of()));
                }
            }
            return true;
        }

        /**
         * True if javac accepts a local variable in each method in place of the field: it is assigned before each read.
         */
        private static boolean local(Scan s, Field f) {
            String name = f.element().getSimpleName() + "$local";
            List<Fix.Edit> edits = new ArrayList<>();
            Fix unfinal = Declarations.removeFinal(s, f.tree().getModifiers());
            if (unfinal != null) edits.addAll(unfinal.edits());
            for (Map.Entry<MethodTree, List<Use>> m : f.uses().entrySet()) {
                int at = s.start(m.getKey().getBody()) + 1;
                for (StatementTree t : m.getKey().getBody().getStatements())
                    if (Scan.expression(t) instanceof MethodInvocationTree c
                            && (Scan.name(c).equals("this") || Scan.name(c).equals("super"))
                            && Scan.receiver(c) == null
                            && s.end(t) > at)
                        at = s.end(t);
                edits.add(new Fix.Edit(at, at, " " + s.text(f.tree().getType()) + " " + name + ";"));
                for (Use u : m.getValue()) edits.add(new Fix.Edit(s.start(u.tree()), s.end(u.tree()), name));
            }
            return s.flows(Fix.apply(s.source(), edits));
        }

        private static void report(Scan s, Field f) {
            int at = Migrations.nameAt(s, f.tree());
            s.report(
                    at,
                    at + f.tree().getName().length(),
                    "'" + f.tree().getName() + "' is assigned before each use and can be a local variable",
                    fix(s, f)
            );
        }

        /**
         * A fix that declares the variable where its only method first assigns it, or null if that is not possible.
         */
        private static Fix fix(Scan s, Field f) {
            if (f.uses().size() != 1
                    || s.hasComment(f.tree())
                    || s.elementUtils().getDocComment(f.element()) != null
                    || s.end(f.tree().getType()) < 0)
                return null;
            List<Use> uses = f.uses().values().iterator().next();
            if (!uses.getFirst().statement()) return null;
            List<Fix.Edit> edits = new ArrayList<>();
            edits.add(Migrations.deleteLine(s.source(), s.start(f.tree()), s.end(f.tree())));
            String name = f.tree().getName().toString();
            for (Use u : uses)
                edits.add(new Fix.Edit(
                        s.start(u.tree()),
                        s.end(u.tree()),
                        u == uses.getFirst() ? s.text(f.tree().getType()) + " " + name : name
                ));
            Fix fix = new Fix("Move it into the method", edits);
            return s.flows(fix.apply(s.source())) ? fix : null;
        }
    }
}
