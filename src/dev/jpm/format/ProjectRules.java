package dev.jpm.format;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ModifiersTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import dev.jpm.format.api.Fix;
import dev.jpm.format.api.TypeInfo;

import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.NestingKind;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the project-wide rules ({@code WeakerAccess}, {@code UnusedDeclaration}) need from every file of the project:
 * the methods and fields that are not private, and every use of a method or field, by a key that is the same in every
 * javac task ({@link #key}). A file's {@link Facts} come from its attributed tree alone, so the files can be attributed
 * in as many tasks, on as many threads, as the engine likes; {@link #judge} then joins them.
 */
final class ProjectRules {
    /**
     * The annotations that do not tell of a framework that finds a member by reflection.
     */
    private static final Set<String> PLAIN_ANNOTATIONS = Set.of(
            "java.lang.Override", "java.lang.Deprecated", "java.lang.SuppressWarnings", "java.lang.SafeVarargs");

    private static final Set<String> SERIAL = Set.of(
            "serialVersionUID", "serialPersistentFields", "writeObject", "readObject", "readObjectNoData",
            "writeReplace", "readResolve");

    /**
     * JUnit's annotations that name methods or fields in strings, by qualified name, and whether they name fields: the
     * factories of {@code @MethodSource} and {@code @FieldSource}, and the conditions of {@code @EnabledIf} and
     * {@code @DisabledIf}.
     */
    private static final Map<String, Boolean> JUNIT_REFERENCES = Map.of(
            "org.junit.jupiter.params.provider.MethodSource", false,
            "org.junit.jupiter.params.provider.FieldSource", true,
            "org.junit.jupiter.api.condition.EnabledIf", false,
            "org.junit.jupiter.api.condition.DisabledIf", false);

    private static final Pattern ACCESS = Pattern.compile("\\b(public|protected)\\b\\s*");

    private ProjectRules() {
    }

    enum Access {
        PRIVATE,
        PACKAGE,
        PROTECTED,
        PUBLIC
    }

    /**
     * A method or field that is not private. {@code start} and {@code end} are its name's; {@code from} and
     * {@code to} the whole declaration's, with its Javadoc; {@code modifiers} where its modifiers start, or its type
     * if it has none; {@code removable} if deleting it cannot drop an effect.
     */
    record Decl(String key, String rel, String name, boolean method, Access access, String topLevel, String pkg,
                int start, int end, int from, int to, int modifiers, boolean removable) {
    }

    /**
     * A use of {@code key} from the top-level class {@code topLevel} in the package {@code pkg}.
     */
    record Use(String key, String topLevel, String pkg) {
    }

    /**
     * One file's part: its declarations, its uses, the methods that override another (by their keys), those that
     * another overrides, and the members a framework finds by their name, such as JUnit's argument factories.
     */
    record Facts(List<Decl> decls, List<Use> uses, Set<String> overriding, Set<String> overridden,
                 Set<String> reflected) {
    }

    /**
     * What a declaration can become: {@code unused}, or the weaker {@code access}.
     */
    record Verdict(Decl decl, boolean unused, Access access) {
    }

    /**
     * The key of a method or field, the same in every javac task: its class's binary name, then {@code #name(params)}
     * with the erased parameter types, or {@code .name}.
     */
    static String key(TypeInfo ti, Element e) {
        if (!(e.getEnclosingElement() instanceof TypeElement owner)) return null;
        String type = ti.elements().getBinaryName(owner).toString();
        if (e instanceof ExecutableElement m) {
            StringBuilder sb = new StringBuilder(type).append('#').append(m.getSimpleName()).append('(');
            for (int i = 0; i < m.getParameters().size(); i++) {
                if (i > 0) sb.append(',');
                sb.append(ti.types().erasure(m.getParameters().get(i).asType()));
            }
            return sb.append(')').toString();
        }
        return type + "." + e.getSimpleName();
    }

    /**
     * The facts of the file {@code rel}, attributed as {@code ti}, whose text is {@code text}.
     */
    static Facts facts(TypeInfo ti, String rel, String text) {
        List<Decl> decls = new ArrayList<>();
        List<Use> uses = new ArrayList<>();
        Set<String> overriding = new HashSet<>(), overridden = new HashSet<>(), reflected = new HashSet<>();
        CompilationUnitTree cu = ti.tree();
        SourcePositions pos = ti.trees().getSourcePositions();
        String pkg = cu.getPackageName() == null ? "" : cu.getPackageName().toString();
        Deque<String> self = new ArrayDeque<>();
        new TreePathScanner<Void, Void>() {
            String topLevel;

            @Override
            public Void visitClass(ClassTree c, Void v) {
                Element e = ti.trees().getElement(getCurrentPath());
                String outer = topLevel;
                if (e instanceof TypeElement te) {
                    if (topLevel == null) topLevel = ti.elements().getBinaryName(te).toString();
                    overrides(ti, te, overriding, overridden);
                    junitReferences(ti, te, te, reflected);
                    if (declaresMembers(te)) declarations(c, te);
                }
                super.visitClass(c, v);
                topLevel = outer;
                return null;
            }

            @Override
            public Void visitMethod(MethodTree m, Void v) {
                if (ti.trees().getElement(getCurrentPath()) instanceof ExecutableElement x
                        && x.getEnclosingElement() instanceof TypeElement owner)
                    junitReferences(ti, x, owner, reflected);
                return within(ti.trees().getElement(getCurrentPath()), () -> super.visitMethod(m, v));
            }

            @Override
            public Void visitVariable(VariableTree var, Void v) {
                Element e = ti.trees().getElement(getCurrentPath());
                if (e != null && e.getKind() == ElementKind.FIELD)
                    return within(e, () -> super.visitVariable(var, v));
                return super.visitVariable(var, v);
            }

            @Override
            public Void visitIdentifier(IdentifierTree id, Void v) {
                use(ti.trees().getElement(getCurrentPath()));
                return super.visitIdentifier(id, v);
            }

            @Override
            public Void visitMemberSelect(MemberSelectTree s, Void v) {
                use(ti.trees().getElement(getCurrentPath()));
                return super.visitMemberSelect(s, v);
            }

            @Override
            public Void visitMemberReference(MemberReferenceTree r, Void v) {
                use(ti.trees().getElement(getCurrentPath()));
                return super.visitMemberReference(r, v);
            }

            private Void within(Element e, Supplier<Void> body) {
                String k = e == null ? null : key(ti, e);
                self.push(k == null ? "" : k);
                try {
                    return body.get();
                } finally {
                    self.pop();
                }
            }

            private void use(Element e) {
                if (e == null || topLevel == null) return;
                if (e.getKind() != ElementKind.METHOD && e.getKind() != ElementKind.FIELD) return;
                String k = key(ti, e);
                if (k == null || !self.isEmpty() && k.equals(self.peek())) return;
                uses.add(new Use(k, topLevel, pkg));
            }

            private void declarations(ClassTree c, TypeElement te) {
                for (Tree member : c.getMembers()) {
                    TreePath p = new TreePath(getCurrentPath(), member);
                    Element e = ti.trees().getElement(p);
                    if (e == null) continue;
                    Decl d = switch (member) {
                        case MethodTree m when e instanceof ExecutableElement x && candidate(te, x)
                                && !junit3Test(ti, te, x) ->
                                decl(member, m.getModifiers(), m.getName().toString(), true, x, m.getReturnType(), true);
                        case VariableTree f when e instanceof VariableElement x && x.getKind() == ElementKind.FIELD
                                && !SERIAL.contains(x.getSimpleName().toString()) ->
                                decl(member, f.getModifiers(), f.getName().toString(), false, x, f.getType(), pure(f.getInitializer()));
                        default -> null;
                    };
                    if (d != null) decls.add(d);
                }
            }

            private Decl decl(Tree member, ModifiersTree mods, String name, boolean method, Element e, Tree type,
                              boolean removable) {
                Set<Modifier> flags = e.getModifiers();
                if (flags.contains(Modifier.PRIVATE) || !plain(e)) return null;
                Access access = flags.contains(Modifier.PUBLIC) ? Access.PUBLIC
                        : flags.contains(Modifier.PROTECTED) ? Access.PROTECTED : Access.PACKAGE;
                int from = (int) pos.getStartPosition(cu, member), to = (int) pos.getEndPosition(cu, member);
                int nameAt = nameAt(text, name, type == null ? from : (int) pos.getEndPosition(cu, type), to);
                int modsAt = (int) pos.getStartPosition(cu, mods);
                if (modsAt < 0) modsAt = from;
                for (AnnotationTree a : mods.getAnnotations())
                    modsAt = Math.max(modsAt, (int) pos.getEndPosition(cu, a));
                while (modsAt < text.length() && Character.isWhitespace(text.charAt(modsAt))) modsAt++;
                String k = key(ti, e);
                if (k == null || nameAt < 0) return null;
                return new Decl(k, rel, name, method, access, topLevel, pkg, nameAt, nameAt + name.length(),
                        javadocStart(text, from), to, modsAt, removable);
            }
        }.scan(cu, null);
        return new Facts(decls, uses, overriding, overridden, reflected);
    }

    /**
     * True for a class whose members' access says something: a class, enum or record that is top-level or a member
     * of one, all the way out, and that no framework annotation marks.
     */
    private static boolean declaresMembers(TypeElement te) {
        for (Element e = te; e instanceof TypeElement t; e = t.getEnclosingElement()) {
            if (t.getKind() != ElementKind.CLASS && t.getKind() != ElementKind.ENUM && t.getKind() != ElementKind.RECORD)
                return false;
            if (t.getNestingKind().isNested() && t.getNestingKind() != NestingKind.MEMBER)
                return false;
        }
        return true;
    }

    /**
     * True for a method whose access and use say everything: not a constructor, abstract or native, not
     * {@code main}, not a serialization method, and not a record's accessor.
     */
    private static boolean candidate(TypeElement owner, ExecutableElement m) {
        if (m.getKind() != ElementKind.METHOD) return false;
        Set<Modifier> f = m.getModifiers();
        if (f.contains(Modifier.ABSTRACT) || f.contains(Modifier.NATIVE)) return false;
        String n = m.getSimpleName().toString();
        if (SERIAL.contains(n) || n.equals("main")) return false;
        if (owner.getKind() == ElementKind.RECORD && m.getParameters().isEmpty()
                && owner.getRecordComponents().stream().anyMatch(c -> c.getSimpleName().contentEquals(n))) return false;
        return !(owner.getKind() == ElementKind.ENUM && (n.equals("values") || n.equals("valueOf")));
    }

    /**
     * Adds to {@code out} the keys of the methods and fields that JUnit's annotations on {@code e} name in strings
     * ({@link #JUNIT_REFERENCES}): {@code "name"}, {@code "name(params)"} or {@code "com.acme.Type#name(params)"},
     * looked up in {@code owner} unless a type is given; every overload of the name counts. A
     * {@code @MethodSource} or {@code @FieldSource} without a value names the member of the test method's own name.
     */
    private static void junitReferences(TypeInfo ti, Element e, TypeElement owner, Set<String> out) {
        for (var a : e.getAnnotationMirrors()) {
            String type = ((TypeElement) a.getAnnotationType().asElement()).getQualifiedName().toString();
            Boolean fields = JUNIT_REFERENCES.get(type);
            if (fields == null) continue;
            List<String> names = new ArrayList<>();
            a.getElementValues().forEach((k, v) -> {
                if (!k.getSimpleName().contentEquals("value")) return;
                if (v.getValue() instanceof List<?> list) {
                    for (Object o : list) {
                        if (o instanceof AnnotationValue av && av.getValue() instanceof String str) names.add(str);
                    }
                } else if (v.getValue() instanceof String str) {
                    names.add(str);
                }
            });
            names.removeIf(String::isBlank);
            if (names.isEmpty() && e instanceof ExecutableElement && type.endsWith("Source"))
                names.add(e.getSimpleName().toString());
            for (String ref : names) {
                String name = ref.strip();
                int paren = name.indexOf('(');
                if (paren >= 0) name = name.substring(0, paren);
                TypeElement in = owner;
                int hash = name.indexOf('#');
                if (hash >= 0) {
                    String cls = name.substring(0, hash);
                    in = ti.elements().getTypeElement(cls);
                    if (in == null) in = ti.elements().getTypeElement(cls.replace('$', '.'));
                    name = name.substring(hash + 1);
                }
                if (in == null) continue;
                for (Element m : ti.elements().getAllMembers(in)) {
                    boolean kind = fields ? m.getKind() == ElementKind.FIELD : m.getKind() == ElementKind.METHOD;
                    if (!kind || !m.getSimpleName().contentEquals(name)) continue;
                    String k = key(ti, m);
                    if (k != null) out.add(k);
                }
            }
        }
    }

    /**
     * True for a JUnit 3 test method, which JUnit finds by its name: a public method named {@code test...} of a
     * subclass of {@code junit.framework.TestCase}.
     */
    private static boolean junit3Test(TypeInfo ti, TypeElement owner, ExecutableElement m) {
        if (!m.getSimpleName().toString().startsWith("test") || !m.getModifiers().contains(Modifier.PUBLIC))
            return false;
        for (TypeElement s : supertypes(ti, owner)) {
            if (s.getQualifiedName().contentEquals("junit.framework.TestCase")) return true;
        }
        return false;
    }

    /**
     * True if neither {@code e} nor a class around it has an annotation other than {@link #PLAIN_ANNOTATIONS}.
     */
    private static boolean plain(Element e) {
        for (Element x = e; x != null && !(x instanceof PackageElement); x = x.getEnclosingElement()) {
            for (var a : x.getAnnotationMirrors()) {
                TypeElement t = (TypeElement) a.getAnnotationType().asElement();
                if (!PLAIN_ANNOTATIONS.contains(t.getQualifiedName().toString())) return false;
            }
        }
        return true;
    }

    /**
     * Records, for every method {@code te} has (its own and those it inherits), which method of a supertype it
     * overrides or implements there.
     */
    private static void overrides(TypeInfo ti, TypeElement te, Set<String> overriding, Set<String> overridden) {
        Map<String, List<ExecutableElement>> above = new HashMap<>();
        for (TypeElement s : supertypes(ti, te)) {
            for (Element e : s.getEnclosedElements()) {
                if (e instanceof ExecutableElement m && m.getKind() == ElementKind.METHOD && !m.getModifiers().contains(Modifier.STATIC))
                    above.computeIfAbsent(m.getSimpleName().toString(), k -> new ArrayList<>()).add(m);
            }
        }
        for (Element e : ti.elements().getAllMembers(te)) {
            if (!(e instanceof ExecutableElement m) || m.getKind() != ElementKind.METHOD) continue;
            for (ExecutableElement s : above.getOrDefault(m.getSimpleName().toString(), List.of())) {
                if (s.equals(m) || !ti.elements().overrides(m, s, te)) continue;
                String a = key(ti, m), b = key(ti, s);
                if (a != null) overriding.add(a);
                if (b != null) overridden.add(b);
            }
        }
    }

    private static Set<TypeElement> supertypes(TypeInfo ti, TypeElement te) {
        Set<TypeElement> out = new HashSet<>();
        Deque<TypeMirror> todo = new ArrayDeque<>(ti.types().directSupertypes(te.asType()));
        while (!todo.isEmpty()) {
            TypeMirror t = todo.pop();
            if (t instanceof DeclaredType d && d.asElement() instanceof TypeElement s && out.add(s))
                todo.addAll(ti.types().directSupertypes(s.asType()));
        }
        return out;
    }

    /**
     * True if evaluating a field's initializer has no effect: none, a literal, or a name.
     */
    private static boolean pure(ExpressionTree init) {
        return init == null || init instanceof LiteralTree || init instanceof IdentifierTree || init instanceof MemberSelectTree;
    }

    private static int nameAt(String text, String name, int from, int to) {
        Matcher m = Pattern.compile("\\b" + Pattern.quote(name) + "\\b").matcher(text);
        return from >= 0 && m.find(from) && m.start() < to ? m.start() : -1;
    }

    /**
     * Where a declaration starting at {@code from} starts with the Javadoc right before it.
     */
    private static int javadocStart(String text, int from) {
        int k = from;
        while (k > 0 && Character.isWhitespace(text.charAt(k - 1))) k--;
        if (k >= 2 && text.startsWith("*/", k - 2)) {
            int open = text.lastIndexOf("/**", k - 2);
            if (open >= 0) return open;
        }
        return from;
    }

    /**
     * What each declaration of the files in {@code report} can become, from the facts of every file of the project:
     * unused if nothing uses it; {@code private} if every use is in its top-level class; package-private if every use
     * is in its package and it is {@code public} or {@code protected}. Methods that override another, or that another
     * overrides, and members a framework finds by their name, are left alone.
     */
    static List<Verdict> judge(List<Facts> all, Set<String> report) {
        Map<String, List<Use>> uses = new HashMap<>();
        Set<String> overriding = new HashSet<>(), overridden = new HashSet<>(), reflected = new HashSet<>();
        Map<String, Integer> declared = new HashMap<>();
        for (Facts f : all) {
            for (Use u : f.uses()) uses.computeIfAbsent(u.key(), k -> new ArrayList<>()).add(u);
            overriding.addAll(f.overriding());
            overridden.addAll(f.overridden());
            reflected.addAll(f.reflected());
            for (Decl d : f.decls()) declared.merge(d.key(), 1, Integer::sum);
        }
        List<Verdict> out = new ArrayList<>();
        for (Facts f : all) {
            for (Decl d : f.decls()) {
                if (!report.contains(d.rel()) || declared.get(d.key()) > 1 || reflected.contains(d.key())) continue;
                if (d.method() && (overriding.contains(d.key()) || overridden.contains(d.key()))) continue;
                List<Use> us = uses.getOrDefault(d.key(), List.of());
                if (us.isEmpty()) {
                    out.add(new Verdict(d, true, null));
                } else if (us.stream().allMatch(u -> u.topLevel().equals(d.topLevel()))) {
                    out.add(new Verdict(d, false, Access.PRIVATE));
                } else if (d.access() != Access.PACKAGE && us.stream().allMatch(u -> u.pkg().equals(d.pkg()))) {
                    out.add(new Verdict(d, false, Access.PACKAGE));
                }
            }
        }
        return out;
    }

    /**
     * The edits that give {@code d} the access {@code to}: its {@code public} or {@code protected} goes, and
     * {@code private} comes first among its modifiers.
     */
    static List<Fix.Edit> access(String text, Decl d, Access to) {
        List<Fix.Edit> edits = new ArrayList<>();
        Matcher m = ACCESS.matcher(text).region(d.modifiers(), d.start());
        if (m.find()) {
            edits.add(new Fix.Edit(m.start(), m.end(), to == Access.PRIVATE ? "private " : ""));
        } else if (to == Access.PRIVATE) {
            edits.add(new Fix.Edit(d.modifiers(), d.modifiers(), "private "));
        }
        return edits;
    }
}
