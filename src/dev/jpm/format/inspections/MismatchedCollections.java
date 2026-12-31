package dev.jpm.format.inspections;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.EnhancedForLoopTree;
import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ModifiersTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;
import dev.jpm.format.nullness.NullAnnotations;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Collections that are filled but never read, or read but never filled. Every use of a variable is looked at; one that is
 * not known to only read or only change the collection rules the variable out.
 */
class MismatchedCollections extends Inspection {
    /**
     * Methods that may add something.
     */
    private static final Set<String> ADDING = Set.of(
            "add",
            "addAll",
            "addFirst",
            "addLast",
            "addElement",
            "insertElementAt",
            "offer",
            "offerFirst",
            "offerLast",
            "push",
            "put",
            "putAll",
            "putFirst",
            "putLast",
            "putIfAbsent",
            "set",
            "setElementAt",
            "setSize"
    );
    /**
     * Methods that change the collection, but add nothing to an empty one.
     */
    private static final Set<String> REMOVING = Set.of(
            "clear",
            "ensureCapacity",
            "poll",
            "pollFirst",
            "pollLast",
            "pollFirstEntry",
            "pollLastEntry",
            "pop",
            "remove",
            "removeAll",
            "removeAllElements",
            "removeElement",
            "removeElementAt",
            "removeFirst",
            "removeFirstOccurrence",
            "removeLast",
            "removeLastOccurrence",
            "replace",
            "retainAll",
            "trimToSize"
    );
    /**
     * Methods that read the contents, or hand them to a function, and add nothing to an empty collection.
     */
    private static final Set<String> READING = Set.of(
            "ceiling",
            "ceilingEntry",
            "ceilingKey",
            "computeIfPresent",
            "contains",
            "containsAll",
            "containsKey",
            "containsValue",
            "descendingIterator",
            "element",
            "elementAt",
            "elements",
            "empty",
            "first",
            "firstElement",
            "firstEntry",
            "firstKey",
            "floor",
            "floorEntry",
            "floorKey",
            "forEach",
            "get",
            "getFirst",
            "getLast",
            "getOrDefault",
            "hashCode",
            "higher",
            "higherEntry",
            "higherKey",
            "indexOf",
            "isEmpty",
            "iterator",
            "keys",
            "last",
            "lastElement",
            "lastEntry",
            "lastIndexOf",
            "lastKey",
            "lower",
            "lowerEntry",
            "lowerKey",
            "mappingCount",
            "parallelStream",
            "peek",
            "peekFirst",
            "peekLast",
            "removeIf",
            "replaceAll",
            "search",
            "size",
            "sort",
            "spliterator",
            "stream",
            "toArray",
            "toString"
    );
    /**
     * Views that things can be removed through, but not added.
     */
    private static final Set<String> REMOVING_VIEWS = Set.of(
            "entrySet", "keySet", "values", "descendingKeySet", "navigableKeySet"
    );
    /**
     * Views that do all the collection does.
     */
    private static final Set<String> VIEWS = Set.of(
            "descendingMap",
            "descendingSet",
            "headMap",
            "headSet",
            "reversed",
            "subList",
            "subMap",
            "subSet",
            "tailMap",
            "tailSet"
    );
    private static final Set<String> COLLECTION_PACKAGES = Set.of("java.util", "java.util.concurrent");
    /**
     * Classes whose methods {@code merge} is given to add values up: calling them does nothing else.
     */
    private static final Set<String> ARITHMETIC = Set.of(
            "java.lang.Integer",
            "java.lang.Long",
            "java.lang.Double",
            "java.lang.Float",
            "java.lang.Math",
            "java.lang.String",
            "java.math.BigInteger",
            "java.math.BigDecimal"
    );
    /**
     * Annotations that do not say that something else uses the element.
     */
    private static final Set<String> HARMLESS = Set.of(
            "Deprecated",
            "SuppressWarnings",
            "FunctionalInterface",
            "SafeVarargs",
            "NullMarked",
            "NullUnmarked",
            "NotNullByDefault",
            "NonNullByDefault",
            "ParametersAreNonnullByDefault",
            "Unmodifiable",
            "UnmodifiableView",
            "Internal",
            "Experimental",
            "VisibleForTesting",
            "GuardedBy",
            "ThreadSafe"
    );
    /**
     * Packages of libraries that read and write private fields.
     */
    private static final List<String> SERIALIZERS = List.of(
            "com.google.gson",
            "com.fasterxml.jackson",
            "tools.jackson",
            "com.squareup.moshi",
            "org.yaml.snakeyaml",
            "jakarta.xml.bind",
            "javax.xml.bind",
            "jakarta.json.bind",
            "org.spongepowered.configurate",
            "com.thoughtworks.xstream",
            "com.esotericsoftware",
            "org.simpleframework.xml",
            "lombok"
    );
    /**
     * Methods that look a field up by its name.
     */
    private static final Set<String> LOOKUPS = Set.of(
            "findGetter",
            "findSetter",
            "findStaticGetter",
            "findStaticSetter",
            "findStaticVarHandle",
            "findVarHandle",
            "getDeclaredField",
            "newUpdater"
    );

    MismatchedCollections() {
        super(
                "MismatchedCollectionQueryUpdate",
                "suspicious",
                Types.REQUIRED,
                "A local variable or `private` field with a collection or map of the JDK that is filled but never read,"
                        + " or read although nothing is ever put into it. An update whose result is used"
                        + " (`if (seen.add(x))`) reads too. Not reported: collections that go anywhere else, as they "
                        + "are"
                        + " passed on, returned, assigned, compared or used as `list::add`; those that something else"
                        + " made; blocking queues; fields that other code may use by reflection, as they or their class"
                        + " have an annotation, or the class is a record, `Serializable` or looks like data for a"
                        + " serializer; and collections that are only filled in files that use weak references. Another"
                        + " field that only keeps objects from being garbage collected is reported: suppress it "
                        + "there."
        );
    }

    /**
     * An inspection that finds the same about something else that has contents.
     */
    MismatchedCollections(String id, String summary) {
        super(id, "suspicious", Types.REQUIRED, summary);
    }

    /**
     * What messages call something of {@code type}.
     */
    protected String noun(TypeMirror type) {
        return "collection";
    }

    /**
     * True for the types of the variables this looks at.
     */
    protected boolean holds(Scan s, TypeMirror type) {
        return isCollection(s, type);
    }

    /**
     * Notes what {@code uses} finds is done with the contents of the variable that {@code u} is about, at {@code path}.
     */
    protected void follow(Uses uses, Usage u, TreePath path) {
        uses.follow(u, path, false);
    }

    /**
     * What a variable contains once it is assigned {@code value}, which has no parentheses around it and is not null.
     */
    protected Origin origin(Scan s, ExpressionTree value) {
        return collectionOrigin(s, value);
    }

    /**
     * What a variable is assigned.
     */
    protected enum Origin {
        NULL,
        EMPTY,
        FILLED,
        UNKNOWN
    }

    /**
     * What is known of a variable's uses.
     */
    protected static final class Usage {
        private final VariableTree tree;
        private final ClassTree owner;
        private final Set<Origin> origins = new HashSet<>();
        private boolean assigned;
        boolean reads;
        boolean adds;
        boolean updates;
        boolean escapes;

        private Usage(VariableTree tree, ClassTree owner) {
            this.tree = tree;
            this.owner = owner;
        }

        private boolean filledOnly() {
            return updates && !reads && (origins.contains(Origin.EMPTY) || origins.contains(Origin.FILLED));
        }

        private boolean readOnly() {
            return reads && !adds && origins.contains(Origin.EMPTY) && !origins.contains(Origin.FILLED);
        }
    }

    @Override
    protected void run(Scan s) {
        Map<Element, Usage> usages = new LinkedHashMap<>();
        new Declared(this, s, usages).run();
        if (usages.isEmpty()) return;
        Uses uses = new Uses(this, s, usages);
        uses.run();
        usages.forEach((e, u) -> {
            if (u.escapes || u.origins.contains(Origin.UNKNOWN)) return;
            boolean filled = u.filledOnly();
            if (filled && (uses.references || holdsReferences(s, e.asType())) || !filled && !u.readOnly()) return;
            if (e.getKind() == ElementKind.FIELD
                    && !e.getModifiers().contains(Modifier.STATIC)
                    && !e.getModifiers().contains(Modifier.TRANSIENT)
                    && (!filled && !u.assigned && !e.getModifiers().contains(Modifier.FINAL)
                            || uses.isData(u.owner, u.tree)))
                return;
            int at = Migrations.nameAt(s, u.tree);
            s.report(
                    at,
                    at + u.tree.getName().length(),
                    "Contents of " + noun(e.asType()) + " '" + u.tree.getName()
                            + "' are " + (filled ? "updated, but never queried" : "queried, but never updated"),
                    null
            );
        });
    }

    /**
     * True for a collection of {@link java.lang.ref.Reference}s, which have to be kept somewhere to be of any use.
     */
    private static boolean holdsReferences(Scan s, TypeMirror type) {
        return type instanceof DeclaredType d
                && d.getTypeArguments().stream().anyMatch(a -> s.isA(a, "java.lang.ref.Reference"));
    }

    private static Origin collectionOrigin(Scan s, ExpressionTree e) {
        if (e instanceof NewClassTree n) {
            if (n.getClassBody() != null
                    || !isCollection(s, s.type(n))
                    || !(s.element(n) instanceof ExecutableElement constructor))
                return Origin.UNKNOWN;
            Origin origin = Origin.EMPTY;
            for (VariableElement p : constructor.getParameters()) {
                TypeMirror type = p.asType();
                if (s.isA(type, "java.util.Collection") || s.isA(type, "java.util.Map")) origin = Origin.FILLED;
                else if (!type.getKind().isPrimitive()
                        && !s.isA(type, "java.util.Comparator")
                        && !s.isA(type, "java.lang.Class"))
                    return Origin.UNKNOWN;
            }
            return origin;
        }
        if (!(e instanceof MethodInvocationTree m)
                || !(s.element(m) instanceof ExecutableElement method)
                || !(method.getEnclosingElement() instanceof TypeElement type))
            return Origin.UNKNOWN;
        String name = method.getSimpleName().toString();
        return switch (type.getQualifiedName().toString()) {
            case "java.util.Collections" -> name.startsWith("synchronized") || name.equals("newSetFromMap")
                    ? collectionOrigin(s, Scan.strip(m.getArguments().getFirst()))
                    : Origin.UNKNOWN;
            case "java.util.EnumSet" -> name.equals("noneOf") ? Origin.EMPTY : Origin.FILLED;
            case "java.util.HashMap", "java.util.HashSet", "java.util.LinkedHashMap", "java.util.LinkedHashSet" ->
                    name.startsWith("new") ? Origin.EMPTY : Origin.UNKNOWN;
            case "java.util.concurrent.ConcurrentHashMap" -> name.equals("newKeySet") ? Origin.EMPTY : Origin.UNKNOWN;
            default -> Origin.UNKNOWN;
        };
    }

    private static boolean isHarmless(Scan s, ModifiersTree modifiers) {
        for (AnnotationTree a : modifiers.getAnnotations()) {
            Element type = s.element(a.getAnnotationType());
            String name = Scan.simpleName(a.getAnnotationType());
            if (name.equals("SuppressWarnings") && a.toString().contains("\"unused\"")) return false;
            if (!HARMLESS.contains(name)
                    && !NullAnnotations.isNullness(type)
                    && !(type instanceof TypeElement t && t.getQualifiedName().toString().startsWith("org.junit.")))
                return false;
        }
        return true;
    }

    /**
     * True for a class of {@code java.util} or {@code java.util.concurrent} that is a collection or map. Blocking queues do
     * not count: threads wait for each other with them, whatever is in them.
     */
    private static boolean isCollection(Scan s, TypeMirror type) {
        return type instanceof DeclaredType d
                && type.getKind() == TypeKind.DECLARED
                && COLLECTION_PACKAGES.contains(
                        s.elementUtils().getPackageOf(d.asElement()).getQualifiedName().toString()
                )
                && (s.isA(type, "java.util.Collection") || s.isA(type, "java.util.Map"))
                && !s.isA(type, "java.util.concurrent.BlockingQueue");
    }

    /**
     * Finds the variables to look at.
     */
    private static final class Declared extends Visitor {
        private final MismatchedCollections of;
        private final Map<Element, Usage> usages;

        private Declared(MismatchedCollections of, Scan s, Map<Element, Usage> usages) {
            super(s);
            this.of = of;
            this.usages = usages;
        }

        @Override
        public Void visitVariable(VariableTree t, Void v) {
            Tree parent = parent();
            boolean member = parent instanceof ClassTree;
            String name = t.getName().toString();
            if (parent instanceof MethodTree
                    || parent instanceof LambdaExpressionTree
                    || parent instanceof EnhancedForLoopTree
                    || member && !t.getModifiers().getFlags().contains(Modifier.PRIVATE)
                    || name.isEmpty()
                    || name.startsWith("ignored")
                    || name.startsWith("unused"))
                return super.visitVariable(t, v);
            Element e = s.element(getCurrentPath());
            if (e != null
                    && (e.getKind() == ElementKind.FIELD || e.getKind() == ElementKind.LOCAL_VARIABLE)
                    && of.holds(s, e.asType())
                    && isHarmless(s, t.getModifiers()))
                usages.put(e, new Usage(t, member ? (ClassTree) parent : null));
            return super.visitVariable(t, v);
        }
    }

    /**
     * Looks at every use of the variables, and at what tells whether a class is data.
     */
    protected static final class Uses extends Visitor {
        private final MismatchedCollections of;
        private final Map<Element, Usage> usages;
        private final Map<String, List<Usage>> byName = new HashMap<>();
        private final Set<String> read = new HashSet<>();
        private final Set<String> assigned = new HashSet<>();
        private final Set<Element> literals = new HashSet<>();
        private final Map<ClassTree, List<ClassTree>> around = new HashMap<>();
        private boolean serializer;
        /**
         * True if the file has to do with weak references: a collection may be there to keep what they point to.
         */
        private boolean references;

        private Uses(MismatchedCollections of, Scan s, Map<Element, Usage> usages) {
            super(s);
            this.of = of;
            this.usages = usages;
            usages.forEach(
                    (e, u) -> byName.computeIfAbsent(e.getSimpleName().toString(), k -> new ArrayList<>()).add(u)
            );
        }

        @Override
        public Void visitImport(ImportTree t, Void v) {
            String name = t.getQualifiedIdentifier().toString();
            references |= name.startsWith("java.lang.ref.");
            serializer |= SERIALIZERS.stream().anyMatch(p -> name.startsWith(p + "."));
            return null;
        }

        @Override
        public Void visitClass(ClassTree c, Void v) {
            List<ClassTree> classes = new ArrayList<>();
            for (TreePath p = getCurrentPath(); p != null; p = p.getParentPath())
                if (p.getLeaf() instanceof ClassTree x) classes.add(x);
            around.put(c, classes);
            return super.visitClass(c, v);
        }

        @Override
        public Void visitVariable(VariableTree t, Void v) {
            if (byName.containsKey(t.getName().toString()) && t.getInitializer() != null) {
                Usage u = usages.get(s.element(getCurrentPath()));
                if (u != null) u.origins.add(origin(t.getInitializer()));
            }
            return super.visitVariable(t, v);
        }

        @Override
        public Void visitIdentifier(IdentifierTree t, Void v) {
            use(t.getName().toString());
            return super.visitIdentifier(t, v);
        }

        @Override
        public Void visitMemberSelect(MemberSelectTree t, Void v) {
            if (t.getIdentifier().contentEquals("class")) {
                if (parent() instanceof MethodInvocationTree m
                        && m.getArguments().contains(t)
                        && !Scan.name(m).endsWith("ogger"))
                    literals.add(s.element(t.getExpression()));
            } else {
                use(t.getIdentifier().toString());
            }
            return super.visitMemberSelect(t, v);
        }

        @Override
        public Void visitMethodInvocation(MethodInvocationTree t, Void v) {
            if (LOOKUPS.contains(Scan.name(t)))
                for (ExpressionTree a : t.getArguments())
                    for (Usage u : byName.getOrDefault(String.valueOf(Scan.string(a)), List.of())) u.escapes = true;
            return super.visitMethodInvocation(t, v);
        }

        private void use(String name) {
            TreePath path = outermost(getCurrentPath());
            boolean target = path.getParentPath().getLeaf() instanceof AssignmentTree a
                    && a.getVariable() == path.getLeaf();
            (target ? assigned : read).add(name);
            List<Usage> named = byName.get(name);
            if (named == null) return;
            Element e = s.element(getCurrentPath());
            if (e == null || e.asType().getKind() == TypeKind.ERROR) {
                for (Usage u : named) u.escapes = true;
                return;
            }
            Usage u = usages.get(e);
            if (u == null) return;
            if (target) {
                u.assigned = true;
                u.origins.add(origin(((AssignmentTree) path.getParentPath().getLeaf()).getExpression()));
                u.escapes |= !(path.getParentPath().getParentPath().getLeaf() instanceof ExpressionStatementTree);
                return;
            }
            of.follow(this, u, path);
        }

        /**
         * The path to {@code path}'s node with the parentheses around it.
         */
        static TreePath outermost(TreePath path) {
            while (path.getParentPath().getLeaf() instanceof ParenthesizedTree) path = path.getParentPath();
            return path;
        }

        /**
         * Notes what is done with the collection, or a view of it, at {@code path}.
         *
         * @param removing true for a view that nothing can be added through
         */
        private void follow(Usage u, TreePath path, boolean removing) {
            Tree node = path.getLeaf();
            TreePath up = path.getParentPath();
            if (up.getLeaf() instanceof EnhancedForLoopTree f && f.getExpression() == node) {
                u.reads = true;
                return;
            }
            if (!(up.getLeaf() instanceof MemberSelectTree m)
                    || !(up.getParentPath().getLeaf() instanceof MethodInvocationTree call)
                    || call.getMethodSelect() != m
                    || !(s.element(up.getParentPath()) instanceof ExecutableElement method)
                    || method.getKind() != ElementKind.METHOD) {
                if (removing) u.reads = true;
                else u.escapes = true;
                return;
            }
            TreePath result = outermost(up.getParentPath());
            String name = m.getIdentifier().toString();
            int args = call.getArguments().size();
            if (ADDING.contains(name)) {
                u.adds = true;
                update(u, result);
            } else if (REMOVING.contains(name)) {
                update(u, result);
            } else if (READING.contains(name)) {
                u.reads = true;
            } else if (name.equals("merge") && args == 3 && isArithmetic(call.getArguments().getLast())) {
                u.adds = true;
                update(u, result);
            } else if (REMOVING_VIEWS.contains(name) && args == 0) {
                follow(u, result, true);
            } else if (VIEWS.contains(name)) {
                follow(u, result, removing);
            } else if (removing) {
                u.reads = true;
            } else {
                u.escapes = true;
            }
        }

        void update(Usage u, TreePath result) {
            if (isDropped(result)) u.updates = true;
            else u.reads = true;
        }

        /**
         * True if nothing uses the value of the expression at {@code path}.
         */
        boolean isDropped(TreePath path) {
            Tree parent = path.getParentPath().getLeaf();
            return parent instanceof ExpressionStatementTree
                    || parent instanceof LambdaExpressionTree l && l.getBody() == path.getLeaf() && isVoid(l);
        }

        /**
         * True if the function {@code l} implements returns nothing.
         */
        private boolean isVoid(LambdaExpressionTree l) {
            if (!(s.type(l) instanceof DeclaredType d) || !(d.asElement() instanceof TypeElement type)) return false;
            TypeElement object = s.elementUtils().getTypeElement("java.lang.Object");
            boolean found = false;
            for (Element e : s.elementUtils().getAllMembers(type)) {
                if (!(e instanceof ExecutableElement x)
                        || !x.getModifiers().contains(Modifier.ABSTRACT)
                        || object.getEnclosedElements().stream()
                                .anyMatch(o -> o.getSimpleName().equals(x.getSimpleName())))
                    continue;
                if (x.getReturnType().getKind() != TypeKind.VOID) return false;
                found = true;
            }
            return found;
        }

        private boolean isArithmetic(ExpressionTree function) {
            return Scan.strip(function) instanceof MemberReferenceTree r
                    && s.element(r) instanceof ExecutableElement e
                    && e.getEnclosingElement() instanceof TypeElement t
                    && ARITHMETIC.contains(t.getQualifiedName().toString());
        }

        private Origin origin(ExpressionTree value) {
            ExpressionTree e = Scan.strip(value);
            return Scan.isNull(e) ? Origin.NULL : of.origin(s, e);
        }

        /**
         * True if a library may read or write the fields of {@code c} by reflection. The signs of it are annotations, such a
         * library's imports, {@code c}'s class passed to a method, and another field that makes no sense otherwise: one that
         * is never read, or that is neither assigned nor final.
         */
        private boolean isData(ClassTree c, VariableTree field) {
            Element type = s.element(c);
            if (serializer
                    || type == null
                    || c.getKind() == Tree.Kind.RECORD
                    || literals.contains(type)
                    || c.getKind() != Tree.Kind.ENUM && s.isA(type.asType(), "java.io.Serializable"))
                return true;
            for (ClassTree x : around.get(c))
                if (!isHarmless(s, x.getModifiers())) return true;
            for (Tree t : c.getMembers()) {
                if (t instanceof MethodTree m
                        && m.getName().contentEquals("<init>")
                        && !isHarmless(s, m.getModifiers()))
                    return true;
                if (!(t instanceof VariableTree f)
                        || f == field
                        || f.getModifiers().getFlags().contains(Modifier.STATIC)
                        || f.getModifiers().getFlags().contains(Modifier.TRANSIENT))
                    continue;
                if (!isHarmless(s, f.getModifiers())) return true;
                String name = f.getName().toString();
                if (f.getModifiers().getFlags().contains(Modifier.PRIVATE)
                        && (!read.contains(name)
                                || !assigned.contains(name) && !f.getModifiers().getFlags().contains(Modifier.FINAL)))
                    return true;
            }
            return false;
        }
    }
}
