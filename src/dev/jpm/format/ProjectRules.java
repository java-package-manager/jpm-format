package dev.jpm.format;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ModifiersTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.StatementTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.TreeScanner;
import dev.jpm.format.api.Fix;
import dev.jpm.format.api.TypeInfo;
import dev.jpm.format.inspections.ProjectWide;

import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.ModuleElement;
import javax.lang.model.element.NestingKind;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.IntersectionType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import javax.lang.model.type.WildcardType;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the project-wide rules ({@code WeakerAccess}, {@code UnusedDeclaration} and those of
 * {@link ProjectWide}) need from every file of the project:
 * the methods and fields that are not private, and every use of a method or field, by a key that is the same in every
 * javac task ({@link #key}). A file's {@link Facts} come from its attributed tree alone, so the files can be attributed
 * in as many tasks, on as many threads, as the engine likes; {@link #judge} then joins them.
 */
final class ProjectRules {
    /**
     * The annotations that do not tell of a framework that finds a member by reflection.
     */
    private static final Set<String> PLAIN_ANNOTATIONS =
            Set.of("java.lang.Override", "java.lang.Deprecated", "java.lang.SuppressWarnings", "java.lang.SafeVarargs");

    private static final Set<String> SERIAL = Set.of(
            "serialVersionUID",
            "serialPersistentFields",
            "writeObject",
            "readObject",
            "readObjectNoData",
            "writeReplace",
            "readResolve"
    );

    /**
     * JUnit's annotations that name methods or fields in strings, by qualified name, and whether they name fields: the
     * factories of {@code @MethodSource} and {@code @FieldSource}, and the conditions of {@code @EnabledIf} and
     * {@code @DisabledIf}.
     */
    private static final Map<String, Boolean> JUNIT_REFERENCES = Map.of(
            "org.junit.jupiter.params.provider.MethodSource",
            false,
            "org.junit.jupiter.params.provider.FieldSource",
            true,
            "org.junit.jupiter.api.condition.EnabledIf",
            false,
            "org.junit.jupiter.api.condition.DisabledIf",
            false
    );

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
    record Decl(
            String key,
            String rel,
            String name,
            boolean method,
            Access access,
            String topLevel,
            String pkg,
            int start,
            int end,
            int from,
            int to,
            int modifiers,
            boolean removable
    ) {
        /**
         * This declaration, not removable.
         */
        Decl kept() {
            return new Decl(key, rel, name, method, access, topLevel, pkg, start, end, from, to, modifiers, false);
        }
    }

    /**
     * A use of {@code key} from the top-level class {@code topLevel} in the package {@code pkg}.
     */
    record Use(String key, String topLevel, String pkg) {
    }

    /**
     * One file's part: its declarations, its uses, the methods that override another (by their keys), those that
     * another overrides, and the members a framework finds by their name, such as JUnit's argument factories. Only members
     * of types that are named like one of the project's count. {@code methods} and {@code calls} are for the rules of
     * {@link ProjectWide}.
     */
    record Facts(
            List<Decl> decls,
            Set<Use> uses,
            Set<String> overriding,
            Set<String> overridden,
            Set<String> reflected,
            List<Method> methods,
            List<Calls> calls
    ) {
    }

    /**
     * What a method's body does: nothing, only calls the method it overrides with its own parameters, or anything else.
     */
    enum Body {
        EMPTY,
        ONLY_SUPER,
        CODE
    }

    /**
     * A parameter, by its name and where that is.
     */
    record Param(String name, int start, int end) {
    }

    /**
     * A method, private or not, that {@code SameParameterValue}, {@code UnusedReturnValue} and {@code EmptyMethod} judge.
     * {@code start} and {@code end} are its name's; {@code result} if it returns something other than an object of its
     * own class; {@code params} without a variable-arity one; {@code above} the key of the method of the nearest superclass
     * it overrides, or "" for none; {@code overrides} if it overrides or implements any.
     */
    record Method(
            String key,
            String rel,
            String name,
            Access access,
            int start,
            int end,
            boolean result,
            Body body,
            List<Param> params,
            String above,
            boolean overrides
    ) {
    }

    /**
     * What one file's calls of the method {@code key} have in common: how many there are, whether one of them uses the
     * result, whether a method reference names it, and what all of them pass for each argument, "" if that differs or is
     * not known.
     */
    record Calls(String key, int count, boolean used, boolean referenced, List<String> arguments) {
        /**
         * These calls and {@code o}, of the same method.
         */
        Calls and(Calls o) {
            List<String> both = new ArrayList<>();
            for (int i = 0; i < Math.min(arguments.size(), o.arguments.size()); i++)
                both.add(arguments.get(i).equals(o.arguments.get(i)) ? arguments.get(i) : "");
            return new Calls(key, count + o.count, used || o.used, referenced || o.referenced, both);
        }
    }

    /**
     * A finding of the rule {@code rule} at {@code [start, end)} of the file {@code rel}.
     */
    record Problem(String rule, String rel, int start, int end, String message) {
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
            StringBuilder sb = new StringBuilder(type)
                    .append('#')
                    .append(m.getSimpleName())
                    .append('(');
            for (int i = 0; i < m.getParameters().size(); i++) {
                if (i > 0) sb.append(',');
                sb.append(ti.types().erasure(m.getParameters().get(i).asType()));
            }
            return sb.append(')').toString();
        }
        return type + "." + e.getSimpleName();
    }

    /**
     * The top-level type {@code e} is or is in, or null.
     */
    private static TypeElement topLevel(Element e) {
        TypeElement out = null;
        for (Element x = e; x != null && !(x instanceof PackageElement); x = x.getEnclosingElement())
            if (x instanceof TypeElement t) out = t;
        return out;
    }

    /**
     * The simple names of the top-level types javac met in the file {@code ti}, written there or not: those that declare
     * what it uses, and those in the types of its expressions.
     */
    static Set<String> seen(TypeInfo ti) {
        Set<String> out = new HashSet<>();
        Set<Element> done = Collections.newSetFromMap(new IdentityHashMap<>());
        new TreeScanner<Void, Void>() {
            @Override
            public Void scan(Tree t, Void v) {
                if (t instanceof ExpressionTree) {
                    add(ti.elementOf(t));
                    add(ti.typeOf(t), 0);
                }
                return super.scan(t, v);
            }

            private void add(Element e) {
                if (e == null || !done.add(e)) return;
                if (topLevel(e) instanceof TypeElement t) out.add(t.getSimpleName().toString());
            }

            private void add(TypeMirror t, int depth) {
                if (depth > 8) return;
                switch (t) {
                    case DeclaredType d -> {
                        add(d.asElement());
                        for (TypeMirror a : d.getTypeArguments()) add(a, depth + 1);
                    }
                    case ArrayType a -> add(a.getComponentType(), depth + 1);
                    case ExecutableType x -> {
                        add(x.getReturnType(), depth + 1);
                        for (TypeMirror a : x.getParameterTypes()) add(a, depth + 1);
                    }
                    case TypeVariable x -> add(x.getUpperBound(), depth + 1);
                    case WildcardType w -> {
                        add(w.getExtendsBound(), depth + 1);
                        add(w.getSuperBound(), depth + 1);
                    }
                    case IntersectionType i -> i.getBounds().forEach(b -> add(b, depth + 1));
                    case null, default -> {
                    }
                }
            }
        }.scan(ti.tree(), null);
        return out;
    }

    /**
     * The facts of the file {@code rel}, attributed as {@code ti}, whose text is {@code text}; {@code ours}: the simple
     * names of the project's top-level types.
     */
    static Facts facts(TypeInfo ti, String rel, String text, Set<String> ours) {
        List<Decl> decls = new ArrayList<>();
        Set<Use> uses = new HashSet<>();
        Set<String> overriding = new HashSet<>(), overridden = new HashSet<>(), reflected = new HashSet<>();
        CompilationUnitTree cu = ti.tree();
        SourcePositions pos = ti.trees().getSourcePositions();
        String pkg = cu.getPackageName() == null ? "" : cu.getPackageName().toString();
        List<Method> methods = new ArrayList<>();
        Map<String, Calls> calls = new LinkedHashMap<>();
        Deque<String> self = new ArrayDeque<>();
        new TreePathScanner<Void, Void>() {
            String topLevel;

            @Override
            public Void visitClass(ClassTree c, Void v) {
                Element e = ti.trees().getElement(getCurrentPath());
                String outer = topLevel;
                if (e instanceof TypeElement te) {
                    if (topLevel == null) topLevel = ti.elements().getBinaryName(te).toString();
                    overrides(ti, te, ours, overriding, overridden);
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
                if (e != null && e.getKind() == ElementKind.FIELD) return within(e, () -> super.visitVariable(var, v));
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
                Element e = ti.trees().getElement(getCurrentPath());
                use(e);
                if (e instanceof ExecutableElement x) call(x, true, true, List.of());
                return super.visitMemberReference(r, v);
            }

            @Override
            public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                if (ti.trees().getElement(getCurrentPath()) instanceof ExecutableElement x) {
                    boolean used = !(getCurrentPath().getParentPath().getLeaf() instanceof ExpressionStatementTree);
                    List<String> arguments = new ArrayList<>();
                    for (ExpressionTree a : m.getArguments()) arguments.add(constant(a));
                    call(x, used, false, arguments);
                }
                return super.visitMethodInvocation(m, v);
            }

            private void call(ExecutableElement x, boolean used, boolean referenced, List<String> arguments) {
                if (x.getKind() != ElementKind.METHOD || !named(x, ours)) return;
                String k = key(ti, x);
                if (k != null) calls.merge(k, new Calls(k, 1, used, referenced, arguments), Calls::and);
            }

            /**
             * A literal as it is written, or a {@code static final} field by its name and key; "" for anything else.
             */
            private String constant(ExpressionTree a) {
                ExpressionTree e = a;
                while (e instanceof ParenthesizedTree p) e = p.getExpression();
                if (e instanceof LiteralTree
                        || e instanceof UnaryTree u
                                && u.getKind() == Tree.Kind.UNARY_MINUS
                                && u.getExpression() instanceof LiteralTree)
                    return text.substring((int) pos.getStartPosition(cu, e), (int) pos.getEndPosition(cu, e));
                if ((e instanceof IdentifierTree || e instanceof MemberSelectTree)
                        && ti.elementOf(e) instanceof VariableElement f
                        && (f.getKind() == ElementKind.ENUM_CONSTANT
                                || f.getKind() == ElementKind.FIELD
                                        && f.getModifiers().containsAll(Set.of(Modifier.STATIC, Modifier.FINAL)))
                        && key(ti, f) instanceof String k)
                    return f.getEnclosingElement().getSimpleName() + "." + f.getSimpleName() + "\n" + k;
                return "";
            }

            private void method(MethodTree m, TypeElement te, ExecutableElement x, boolean api) {
                Access access = accessOf(x);
                if (!candidate(te, x)
                        || !plain(x)
                        || junit3Test(ti, te, x)
                        || api && access.compareTo(Access.PROTECTED) >= 0
                        || m.getReturnType() == null)
                    return;
                String k = key(ti, x), name = m.getName().toString();
                int end = (int) pos.getEndPosition(cu, m);
                int at = nameAt(text, name, (int) pos.getEndPosition(cu, m.getReturnType()), end);
                if (k == null || at < 0) return;
                List<Param> params = new ArrayList<>();
                for (VariableTree p : m.getParameters()) {
                    String n = p.getName().toString();
                    int from = (int) pos.getEndPosition(cu, p.getType()), to = (int) pos.getEndPosition(cu, p);
                    int s = nameAt(text, n, from, to);
                    params.add(new Param(n, s, s + n.length()));
                }
                if (x.isVarArgs()) params.removeLast();
                TypeMirror result = x.getReturnType();
                boolean value = result.getKind() != TypeKind.VOID
                        && !(result instanceof DeclaredType d
                                && ti.types().isSameType(ti.types().erasure(d), ti.types().erasure(te.asType())))
                        && !(result instanceof TypeVariable);
                ExecutableElement above = above(ti, te, x);
                methods.add(new Method(
                        k,
                        rel,
                        name,
                        access,
                        at,
                        at + name.length(),
                        value,
                        body(m, x, above),
                        params,
                        above != null && named(above, ours) && key(ti, above) instanceof String a ? a : "",
                        overridesAny(ti, te, x)
                ));
            }

            private Body body(MethodTree m, ExecutableElement x, ExecutableElement above) {
                List<? extends StatementTree> all = m.getBody().getStatements();
                int open = (int) pos.getStartPosition(cu, m.getBody()),
                        close = (int) pos.getEndPosition(cu, m.getBody());
                if (all.isEmpty()) return text.substring(open + 1, close - 1).isBlank() ? Body.EMPTY : Body.CODE;
                if (all.size() > 1 || above == null || !replaces(x, above)) return Body.CODE;
                ExpressionTree e = all.getFirst() instanceof ReturnTree r
                        ? r.getExpression()
                        : all.getFirst() instanceof ExpressionStatementTree s ? s.getExpression() : null;
                if (!(e instanceof MethodInvocationTree c)
                        || !(c.getMethodSelect() instanceof MemberSelectTree s)
                        || !(s.getExpression() instanceof IdentifierTree id)
                        || !id.getName().contentEquals("super")
                        || !above.equals(ti.elementOf(c))
                        || c.getArguments().size() != m.getParameters().size()
                        || !text.substring(open + 1, (int) pos.getStartPosition(cu, all.getFirst())).isBlank()
                        || !text.substring((int) pos.getEndPosition(cu, all.getFirst()), close - 1).isBlank())
                    return Body.CODE;
                for (int i = 0; i < c.getArguments().size(); i++) {
                    if (!(c.getArguments().get(i) instanceof IdentifierTree a)
                            || !a.getName().contentEquals(m.getParameters().get(i).getName()))
                        return Body.CODE;
                }
                return javadocStart(text, (int) pos.getStartPosition(cu, m)) < pos.getStartPosition(cu, m)
                        ? Body.CODE
                        : Body.ONLY_SUPER;
            }

            /**
             * True if a class has the same method without {@code x} as with it: {@code above} is as accessible, from the
             * same places, returns the same and throws the same.
             */
            private boolean replaces(ExecutableElement x, ExecutableElement above) {
                Set<Modifier> own = new HashSet<>(x.getModifiers()), other = new HashSet<>(above.getModifiers());
                return own.equals(other)
                        && !own.contains(Modifier.SYNCHRONIZED)
                        && (own.contains(Modifier.PUBLIC)
                                || ti.elements().getPackageOf(x).equals(ti.elements().getPackageOf(above)))
                        && x.isVarArgs() == above.isVarArgs()
                        && above.getAnnotationMirrors().isEmpty()
                        && ti.types().isSameType(x.getReturnType(), above.getReturnType())
                        && x.getThrownTypes().size() == above.getThrownTypes().size();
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
                if (e.getKind() != ElementKind.METHOD && e.getKind() != ElementKind.FIELD || !named(e, ours)) return;
                String k = key(ti, e);
                if (k == null || !self.isEmpty() && k.equals(self.peek())) return;
                uses.add(new Use(k, topLevel, pkg));
            }

            private void declarations(ClassTree c, TypeElement te) {
                boolean api = isApi(ti, te);
                for (Tree member : c.getMembers()) {
                    TreePath p = new TreePath(getCurrentPath(), member);
                    Element e = ti.trees().getElement(p);
                    if (e == null) continue;
                    if (member instanceof MethodTree m && e instanceof ExecutableElement x) method(m, te, x, api);
                    Decl d = switch (member) {
                        case MethodTree m
                                when e instanceof ExecutableElement x && candidate(te, x) && !junit3Test(ti, te, x) ->
                                decl(
                                        member,
                                        m.getModifiers(),
                                        m.getName().toString(),
                                        true,
                                        x,
                                        m.getReturnType(),
                                        true
                                );
                        case VariableTree f
                                when e instanceof VariableElement x
                                        && x.getKind() == ElementKind.FIELD
                                        && !SERIAL.contains(x.getSimpleName().toString()) -> decl(
                                member,
                                f.getModifiers(),
                                f.getName().toString(),
                                false,
                                x,
                                f.getType(),
                                pure(f.getInitializer())
                        );
                        default -> null;
                    };
                    if (d != null && !(api && d.access().compareTo(Access.PROTECTED) >= 0)) decls.add(d);
                }
            }

            private Decl decl(
                    Tree member,
                    ModifiersTree mods,
                    String name,
                    boolean method,
                    Element e,
                    Tree type,
                    boolean removable
            ) {
                Set<Modifier> flags = e.getModifiers();
                if (flags.contains(Modifier.PRIVATE) || !plain(e)) return null;
                Access access = accessOf(e);
                int from = (int) pos.getStartPosition(cu, member), to = (int) pos.getEndPosition(cu, member);
                int nameAt = nameAt(text, name, type == null ? from : (int) pos.getEndPosition(cu, type), to);
                int modsAt = (int) pos.getStartPosition(cu, mods);
                if (modsAt < 0) modsAt = from;
                for (AnnotationTree a : mods.getAnnotations())
                    modsAt = Math.max(modsAt, (int) pos.getEndPosition(cu, a));
                while (modsAt < text.length() && Character.isWhitespace(text.charAt(modsAt))) modsAt++;
                String k = key(ti, e);
                if (k == null || nameAt < 0) return null;
                return new Decl(
                        k,
                        rel,
                        name,
                        method,
                        access,
                        topLevel,
                        pkg,
                        nameAt,
                        nameAt + name.length(),
                        javadocStart(text, from),
                        to,
                        modsAt,
                        removable
                );
            }
        }.scan(cu, null);
        return new Facts(decls, uses, overriding, overridden, reflected, methods, List.copyOf(calls.values()));
    }

    private static Access accessOf(Element e) {
        Set<Modifier> flags = e.getModifiers();
        if (flags.contains(Modifier.PRIVATE)) return Access.PRIVATE;
        if (flags.contains(Modifier.PUBLIC)) return Access.PUBLIC;
        return flags.contains(Modifier.PROTECTED) ? Access.PROTECTED : Access.PACKAGE;
    }

    /**
     * The method of the nearest superclass that {@code m} of {@code te} overrides, if it has a body; else null.
     */
    private static ExecutableElement above(TypeInfo ti, TypeElement te, ExecutableElement m) {
        TypeElement s = te;
        while (s.getSuperclass() instanceof DeclaredType d && d.asElement() instanceof TypeElement next) {
            s = next;
            for (Element e : s.getEnclosedElements())
                if (e instanceof ExecutableElement x && ti.elements().overrides(m, x, te))
                    return x.getModifiers().contains(Modifier.ABSTRACT) ? null : x;
        }
        return null;
    }

    private static boolean overridesAny(TypeInfo ti, TypeElement te, ExecutableElement m) {
        for (TypeElement s : supertypes(ti, te))
            for (Element e : s.getEnclosedElements())
                if (e instanceof ExecutableElement x && ti.elements().overrides(m, x, te)) return true;
        return false;
    }

    /**
     * True for a class whose members' access says something: a class, enum or record that is top-level or a member
     * of one, all the way out, and that no framework annotation marks.
     */
    private static boolean declaresMembers(TypeElement te) {
        for (Element e = te; e instanceof TypeElement t; e = t.getEnclosingElement()) {
            if (t.getKind() != ElementKind.CLASS
                    && t.getKind() != ElementKind.ENUM
                    && t.getKind() != ElementKind.RECORD)
                return false;
            if (t.getNestingKind().isNested() && t.getNestingKind() != NestingKind.MEMBER) return false;
        }
        return true;
    }

    /**
     * True for a class that code outside the project can use: its module exports or opens its package, and it is
     * {@code public} or {@code protected}, as are the classes around it.
     */
    private static boolean isApi(TypeInfo ti, TypeElement te) {
        for (Element e = te; e instanceof TypeElement; e = e.getEnclosingElement())
            if (!e.getModifiers().contains(Modifier.PUBLIC) && !e.getModifiers().contains(Modifier.PROTECTED))
                return false;
        ModuleElement module = ModuleApi.of(ti);
        if (module == null) return false;
        PackageElement pkg = ti.elements().getPackageOf(te);
        return module.isOpen()
                || module.getDirectives().stream().anyMatch(d -> d instanceof ModuleElement.ExportsDirective e
                        && e.getPackage().equals(pkg)
                        || d instanceof ModuleElement.OpensDirective o && o.getPackage().equals(pkg));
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
        if (owner.getKind() == ElementKind.RECORD
                && m.getParameters().isEmpty()
                && owner.getRecordComponents().stream().anyMatch(c -> c.getSimpleName().contentEquals(n)))
            return false;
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
            String type = ((TypeElement) a.getAnnotationType().asElement())
                    .getQualifiedName()
                    .toString();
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

    private static boolean named(Element e, Set<String> ours) {
        return topLevel(e) instanceof TypeElement t && ours.contains(t.getSimpleName().toString());
    }

    /**
     * Records, for every method {@code te} has (its own and those it inherits), which method of a supertype it
     * overrides or implements there.
     */
    private static void overrides(
            TypeInfo ti,
            TypeElement te,
            Set<String> ours,
            Set<String> overriding,
            Set<String> overridden
    ) {
        Map<String, List<ExecutableElement>> above = new HashMap<>();
        for (TypeElement s : supertypes(ti, te)) {
            for (Element e : s.getEnclosedElements()) {
                if (e instanceof ExecutableElement m
                        && m.getKind() == ElementKind.METHOD
                        && !m.getModifiers().contains(Modifier.STATIC))
                    above.computeIfAbsent(m.getSimpleName().toString(), k -> new ArrayList<>()).add(m);
            }
        }
        for (Element e : ti.elements().getAllMembers(te)) {
            if (!(e instanceof ExecutableElement m) || m.getKind() != ElementKind.METHOD) continue;
            for (ExecutableElement s : above.getOrDefault(m.getSimpleName().toString(), List.of())) {
                if (s.equals(m) || !ti.elements().overrides(m, s, te)) continue;
                String a = named(m, ours) ? key(ti, m) : null, b = named(s, ours) ? key(ti, s) : null;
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
        return init == null
                || init instanceof LiteralTree
                || init instanceof IdentifierTree
                || init instanceof MemberSelectTree;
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
     * overrides, and members a framework finds by their name, are left alone. Fields declared together
     * ({@code public int a, b;}) have one access, so what one of them can become is what all can, and none is deleted alone.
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
        Function<Decl, Access> needed = d -> {
            if (declared.get(d.key()) > 1 || reflected.contains(d.key())) return d.access();
            List<Use> us = uses.getOrDefault(d.key(), List.of());
            if (us.stream().allMatch(u -> u.topLevel().equals(d.topLevel()))) return Access.PRIVATE;
            return us.stream().allMatch(u -> u.pkg().equals(d.pkg())) ? Access.PACKAGE : d.access();
        };
        List<Verdict> out = new ArrayList<>();
        for (Facts f : all) {
            Map<Integer, List<Decl>> together = new HashMap<>();
            for (Decl d : f.decls())
                if (!d.method()) together.computeIfAbsent(d.modifiers(), k -> new ArrayList<>()).add(d);
            for (Decl d : f.decls()) {
                if (!report.contains(d.rel()) || declared.get(d.key()) > 1 || reflected.contains(d.key())) continue;
                if (d.method() && (overriding.contains(d.key()) || overridden.contains(d.key()))) continue;
                List<Decl> same = together.getOrDefault(d.modifiers(), List.of(d));
                if (!uses.containsKey(d.key())) {
                    out.add(new Verdict(same.size() > 1 ? d.kept() : d, true, null));
                    continue;
                }
                Access access = same.stream().map(needed).max(Comparator.naturalOrder()).orElseThrow();
                if (access.compareTo(d.access()) < 0) out.add(new Verdict(d, false, access));
            }
        }
        return out;
    }

    /**
     * What {@code SameParameterValue}, {@code UnusedReturnValue} and {@code EmptyMethod} report in the files
     * {@code report}, from the facts of every file of the project. A parameter's value and a result are only judged where
     * every call names the method itself: not for methods that override another or that another overrides.
     */
    static List<Problem> problems(List<Facts> all, Set<String> report) {
        Map<String, Calls> calls = new HashMap<>();
        Map<String, Method> methods = new HashMap<>();
        Set<String> twice = new HashSet<>(), overridden = new HashSet<>(), reflected = new HashSet<>();
        for (Facts f : all) {
            for (Calls c : f.calls()) calls.merge(c.key(), c, Calls::and);
            for (Method m : f.methods())
                if (methods.put(m.key(), m) != null) twice.add(m.key());
            overridden.addAll(f.overridden());
            reflected.addAll(f.reflected());
        }
        List<Problem> out = new ArrayList<>();
        for (Facts f : all) {
            for (Method m : f.methods()) {
                String k = m.key();
                if (!report.contains(m.rel()) || twice.contains(k) || reflected.contains(k)) continue;
                Calls c = calls.get(k);
                if (c != null && c.referenced()) continue;
                boolean alone = !m.overrides() && !overridden.contains(k);
                String empty = null;
                if (m.body() == Body.ONLY_SUPER)
                    empty = "Method '" + m.name() + "()' only calls the method it overrides";
                else if (m.body() == Body.EMPTY && alone && c != null) empty = "Method '" + m.name() + "()' is empty";
                else if (m.body() == Body.EMPTY
                        && methods.get(m.above()) instanceof Method a
                        && a.body() == Body.EMPTY
                        && a.access() == m.access()
                        && !twice.contains(a.key())
                        && !overridden.contains(k))
                    empty = "Empty method '" + m.name() + "()' overrides an empty method";
                if (empty != null) out.add(new Problem(ProjectWide.EMPTY_METHOD, m.rel(), m.start(), m.end(), empty));
                if (!alone || c == null) continue;
                if (m.result() && !c.used())
                    out.add(new Problem(
                            ProjectWide.UNUSED_RETURN_VALUE,
                            m.rel(),
                            m.start(),
                            m.end(),
                            "Return value of '" + m.name() + "()' is never used"
                    ));
                if (c.count() < 2 || m.access() == Access.PUBLIC) continue;
                for (int i = 0; i < Math.min(m.params().size(), c.arguments().size()); i++) {
                    String value = c.arguments().get(i);
                    Param p = m.params().get(i);
                    if (value.isEmpty() || p.start() < 0) continue;
                    out.add(new Problem(
                            ProjectWide.SAME_PARAMETER_VALUE,
                            m.rel(),
                            p.start(),
                            p.end(),
                            "Value of parameter '" + p.name() + "' is always '" + value.lines().findFirst().orElse("")
                                    + "'"
                    ));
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
