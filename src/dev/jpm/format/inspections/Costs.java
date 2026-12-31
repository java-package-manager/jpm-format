package dev.jpm.format.inspections;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.ArrayAccessTree;
import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.BreakTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.ConditionalExpressionTree;
import com.sun.source.tree.ContinueTree;
import com.sun.source.tree.EnhancedForLoopTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IfTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.tree.WhileLoopTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreeScanner;
import dev.jpm.format.api.Severity;
import dev.jpm.format.nullness.Constants;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import java.util.List;
import java.util.Set;

/**
 * Inspections of single calls that cost more than they look like, most of them only where they run again and again.
 */
final class Costs {
    private Costs() {
    }

    static List<Inspection> all() {
        return List.of(
                new DynamicRegexReplaceableByCompiledPattern(),
                new KeySetIterationMayUseEntrySet(),
                new UrlHashCode(),
                new ObjectCreatedPerCall(),
                new UnbufferedIo(),
                new EnumValuesInLoop(),
                new QuadraticListAccess(),
                new EagerDefaultWithSideEffect(),
                new BlockingCallInEventHandler()
        );
    }

    static final class DynamicRegexReplaceableByCompiledPattern extends Inspection {
        private static final String META = ".$|()[{^?*+\\";

        DynamicRegexReplaceableByCompiledPattern() {
            super(
                    "DynamicRegexReplaceableByCompiledPattern",
                    "performance",
                    Types.REQUIRED,
                    "`matches`, `replaceAll`, `replaceFirst` or `split` of a `String`, or `Pattern.compile` or "
                            + "`Pattern.matches`, with a constant regular expression in a loop or in a lambda that a "
                            + "stream calls for each element: it is compiled each time. Keep a `Pattern` in a "
                            + "constant. Not reported: `split` by a single character, which needs none. Unlike "
                            + "IntelliJ, code that is not in a loop is not reported."
            );
        }

        @Override
        public Severity severity() {
            return Severity.OFF;
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions(".matches(", ".replaceAll(", ".replaceFirst(", ".split(", "Pattern.compile(")) return;
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (Scan.receiver(m) != null
                            && isRegex(m)
                            && Constants.of(s.types(), m.getArguments().getFirst()) instanceof String regex
                            && regex.chars().anyMatch(c -> META.indexOf(c) >= 0 || c == ']' || c == '}')
                            && !(Scan.name(m).equals("split") && isPlain(regex))
                            && Where.repeats(s, getCurrentPath()) != null)
                        s.report(m, "The regular expression is compiled each time: keep a 'Pattern' in a constant");
                    return super.visitMethodInvocation(m, v);
                }

                private boolean isRegex(MethodInvocationTree m) {
                    int args = m.getArguments().size();
                    boolean pattern = Calls.in(Calls.method(s, m), "java.util.regex.Pattern");
                    return switch (Scan.name(m)) {
                        case "compile" -> args > 0 && pattern;
                        case "matches" -> args == 1 && isString(m) || args == 2 && pattern;
                        case "replaceAll", "replaceFirst" -> args == 2 && isString(m);
                        case "split" -> args > 0 && isString(m);
                        default -> false;
                    };
                }

                private boolean isString(MethodInvocationTree m) {
                    return s.is(Scan.receiver(m), "java.lang.String");
                }
            }.run();
        }

        /**
         * True if {@code String.split} takes {@code regex} for one character, without a {@code Pattern}.
         */
        private static boolean isPlain(String regex) {
            return regex.length() == 1 && META.indexOf(regex.charAt(0)) < 0
                    || regex.length() == 2 && regex.charAt(0) == '\\' && !Character.isLetterOrDigit(regex.charAt(1));
        }
    }

    static final class KeySetIterationMayUseEntrySet extends Inspection {
        private static final Set<String> READS = Set.of(
                "containsKey", "get", "getOrDefault", "isEmpty", "keySet", "size"
        );

        KeySetIterationMayUseEntrySet() {
            super(
                    "KeySetIterationMayUseEntrySet",
                    "performance",
                    Types.REQUIRED,
                    "`for (K key : map.keySet())` whose body calls `map.get(key)`: `map.entrySet()` has both, without "
                            + "looking each key up. Not reported if the body changes the map, or calls `get` only "
                            + "under a condition."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions(".keySet()")) return;
            new Visitor(s) {
                @Override
                public Void visitEnhancedForLoop(EnhancedForLoopTree f, Void v) {
                    if (Scan.strip(f.getExpression()) instanceof MethodInvocationTree m
                            && Scan.calls(m, "keySet", 0)
                            && Scan.receiver(m) != null
                            && Scan.pure(Scan.receiver(m))
                            && s.isA(Scan.receiver(m), "java.util.Map"))
                        check(f, Scan.receiver(m));
                    return super.visitEnhancedForLoop(f, v);
                }

                private void check(EnhancedForLoopTree f, ExpressionTree map) {
                    String key = f.getVariable().getName().toString();
                    if (!reads(f.getStatement(), map, key)
                            || Flow.contains(
                                    f.getStatement(),
                                    t -> on(t, map) instanceof MethodInvocationTree m && !READS.contains(Scan.name(m))
                            )
                            || Contents.assigned(s, f.getStatement()).contains(s.element(Scan.strip(map))))
                        return;
                    s.report(
                            f.getExpression(),
                            "The loop looks up each key of '" + s.text(map) + "': 'entrySet()' has the value too"
                    );
                }

                /**
                 * True if {@code body} looks up {@code key} in {@code map} each time, not only if some condition holds or
                 * nothing went on with the next round before.
                 */
                private boolean reads(Tree body, ExpressionTree map, String key) {
                    boolean[] found = {false}, left = {false};
                    new TreeScanner<Void, Void>() {
                        @Override
                        public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                            found[0] |= !left[0]
                                    && on(m, map) != null
                                    && Scan.calls(m, "get", 1)
                                    && Scan.strip(m.getArguments().getFirst()).toString().equals(key);
                            return super.visitMethodInvocation(m, v);
                        }

                        @Override
                        public Void visitIf(IfTree i, Void v) {
                            scan(i.getCondition(), v);
                            left[0] |= Flow.contains(
                                    i,
                                    t -> t instanceof ContinueTree || t instanceof BreakTree || t instanceof ReturnTree
                            );
                            return null;
                        }

                        @Override
                        public Void visitConditionalExpression(ConditionalExpressionTree c, Void v) {
                            return scan(c.getCondition(), v);
                        }

                        @Override
                        public Void visitBinary(BinaryTree b, Void v) {
                            boolean shortens = b.getKind() == Tree.Kind.CONDITIONAL_AND
                                    || b.getKind() == Tree.Kind.CONDITIONAL_OR;
                            return shortens ? scan(b.getLeftOperand(), v) : super.visitBinary(b, v);
                        }

                        @Override
                        public Void visitLambdaExpression(LambdaExpressionTree l, Void v) {
                            return null;
                        }

                        @Override
                        public Void visitClass(ClassTree c, Void v) {
                            return null;
                        }
                    }.scan(body, null);
                    return found[0];
                }

                private MethodInvocationTree on(Tree t, ExpressionTree map) {
                    return t instanceof MethodInvocationTree m
                            && Scan.receiver(m) != null
                            && Scan.same(Scan.receiver(m), map)
                            ? m
                            : null;
                }
            }.run();
        }
    }

    static final class UrlHashCode extends Inspection {
        UrlHashCode() {
            super(
                    "UrlHashCode",
                    "performance",
                    Types.REQUIRED,
                    "`equals()` or `hashCode()` of a `java.net.URL`, or a hash map or set created with `URL`s as its "
                            + "keys or elements, which calls them: they ask the DNS for the address of the host, and "
                            + "take two hosts at one address for equal. Use `URI`."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("URL")) return;
            new Visitor(s) {
                @Override
                public Void visitNewClass(NewClassTree n, Void v) {
                    String name = Scan.simpleName(n.getIdentifier());
                    if (name.contains("Hash")
                            && s.type(n) instanceof DeclaredType t
                            && !t.getTypeArguments().isEmpty()
                            && s.types().is(t.getTypeArguments().getFirst(), "java.net.URL")
                            && (s.isA(t, "java.util.Map") || s.isA(t, "java.util.Set")))
                        s.report(n, "A '" + name + "' of 'URL's asks the DNS for each of them: use 'URI'");
                    return super.visitNewClass(n, v);
                }

                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if ((Scan.calls(m, "equals", 1) || Scan.calls(m, "hashCode", 0))
                            && s.is(Scan.receiver(m), "java.net.URL"))
                        s.report(m, "'" + Scan.name(m) + "()' of a 'URL' asks the DNS for its host: use 'URI'");
                    return super.visitMethodInvocation(m, v);
                }
            }.run();
        }
    }

    static final class ObjectCreatedPerCall extends Inspection {
        ObjectCreatedPerCall() {
            super(
                    "ObjectCreatedPerCall",
                    "performance",
                    Types.REQUIRED,
                    "An object that is meant to be kept, created for a single call or in a loop: `new "
                            + "Random().nextInt()` (`ThreadLocalRandom.current()`), `new SecureRandom()`, `new "
                            + "ObjectMapper().readValue(...)` and `new Gson().toJson(...)`, which look at each class "
                            + "again, and `HttpClient.newHttpClient().send(...)`, which starts threads and shares no "
                            + "connections. Not reported in `main`, initializers and tests."
            );
        }

        @Override
        public boolean own() {
            return true;
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("Random()", "new ObjectMapper()", "new Gson()", "newHttpClient()")
                    || Library.framework(s) != null)
                return;
            new Visitor(s) {
                @Override
                public Void visitNewClass(NewClassTree n, Void v) {
                    if (n.getArguments().isEmpty() && n.getClassBody() == null)
                        switch (Scan.simpleName(n.getIdentifier())) {
                            case "Random" -> check(n, "java.util.Random", "use 'ThreadLocalRandom.current()'");
                            case "SecureRandom" -> check(n, "java.security.SecureRandom", "keep one in a constant");
                            case "ObjectMapper" -> check(
                                    n,
                                    "com.fasterxml.jackson.databind.ObjectMapper",
                                    "keep one in a constant"
                            );
                            case "Gson" -> check(n, "com.google.gson.Gson", "keep one in a constant");
                            default -> {
                            }
                        }
                    return super.visitNewClass(n, v);
                }

                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (Scan.callsStatic(m, "HttpClient", "newHttpClient"))
                        check(m, "java.net.http.HttpClient", "keep one in a constant");
                    return super.visitMethodInvocation(m, v);
                }

                private void check(ExpressionTree created, String type, String instead) {
                    TreePath up = getCurrentPath().getParentPath();
                    while (up.getLeaf().getKind() == Tree.Kind.PARENTHESIZED) up = up.getParentPath();
                    boolean once = up.getLeaf() instanceof MemberSelectTree
                            && up.getParentPath().getLeaf() instanceof MethodInvocationTree;
                    boolean again = up.getLeaf() instanceof VariableTree && Where.repeats(s, getCurrentPath()) != null;
                    if (!once && !again || !runsOften(getCurrentPath()) || !s.is(created, type)) return;
                    s.report(
                            created,
                            "A new '" + type.substring(type.lastIndexOf('.') + 1)
                                    + "' " + (once ? "for a single call" : "in each round") + ": " + instead
                    );
                }

                private boolean runsOften(TreePath path) {
                    for (TreePath p = path; p != null; p = p.getParentPath())
                        if (p.getLeaf() instanceof MethodTree m) return !m.getName().contentEquals("main");
                    return false;
                }
            }.run();
        }
    }

    static final class UnbufferedIo extends Inspection {
        private static final List<String> RAW = List.of(
                "java.io.FileInputStream", "java.io.FileOutputStream", "java.io.RandomAccessFile"
        );

        UnbufferedIo() {
            super(
                    "UnbufferedIo",
                    "performance",
                    Types.REQUIRED,
                    "`read()` or `write(b)` of a single byte in a loop, on a local file stream without a buffer: each "
                            + "one is a call to the operating system. Wrap it in a `BufferedInputStream` or "
                            + "`BufferedOutputStream`, or read many bytes at once."
            );
        }

        @Override
        public boolean own() {
            return true;
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions(".read()", ".write(")) return;
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if ((Scan.calls(m, "read", 0) || Scan.calls(m, "write", 1) && isByte(m.getArguments().getFirst()))
                            && Scan.receiver(m) != null
                            && isRaw(Where.origin(s, getCurrentPath(), Scan.receiver(m)))
                            && Where.repeats(s, getCurrentPath()) != null)
                        s.report(
                                m,
                                "Each byte is a call to the operating system: buffer '" + s.text(Scan.receiver(m)) + "'"
                        );
                    return super.visitMethodInvocation(m, v);
                }

                private boolean isByte(ExpressionTree e) {
                    TypeKind k = s.primitive(e);
                    return k == TypeKind.INT || k == TypeKind.BYTE || k == TypeKind.CHAR;
                }

                private boolean isRaw(ExpressionTree from) {
                    return from instanceof NewClassTree n && RAW.stream().anyMatch(t -> s.is(n, t))
                            || Scan.callsStatic(from, "Files", "newInputStream")
                            || Scan.callsStatic(from, "Files", "newOutputStream");
                }
            }.run();
        }
    }

    static final class EnumValuesInLoop extends Inspection {
        EnumValuesInLoop() {
            super(
                    "EnumValuesInLoop",
                    "performance",
                    Types.REQUIRED,
                    "`Color.values()[i]` or `Color.values().length` of an enum in a loop: `values()` copies the array "
                            + "each time. Keep it in a variable or constant."
            );
        }

        @Override
        public boolean own() {
            return true;
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("values()[", "values().length")) return;
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (Scan.calls(m, "values", 0)
                            && (parent() instanceof ArrayAccessTree a && a.getExpression() == m
                                    || parent() instanceof MemberSelectTree l
                                            && l.getIdentifier().contentEquals("length"))
                            && Calls.method(s, m) instanceof ExecutableElement e
                            && e.getModifiers().contains(Modifier.STATIC)
                            && e.getEnclosingElement().getKind() == ElementKind.ENUM
                            && Where.repeats(s, getCurrentPath()) != null)
                        s.report(m, "'values()' copies the array in each round: keep it in a variable");
                    return super.visitMethodInvocation(m, v);
                }
            }.run();
        }
    }

    static final class QuadraticListAccess extends Inspection {
        QuadraticListAccess() {
            super(
                    "QuadraticListAccess",
                    "performance",
                    Types.REQUIRED,
                    "`list.get(i)` of a `LinkedList` in a loop, which walks there from the end of the list each time, "
                            + "and `while (!list.isEmpty()) list.remove(0)` or `removeFirst()` on an `ArrayList`, "
                            + "which "
                            + "moves all other elements each time. The time grows with the square of the size: use an "
                            + "iterator or an `ArrayDeque`."
            );
        }

        @Override
        public boolean own() {
            return true;
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("LinkedList", "ArrayList")) return;
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    ExpressionTree on = Scan.receiver(m);
                    if (on != null) {
                        if (Scan.calls(m, "get", 1)
                                && Scan.integer(m.getArguments().getFirst()) == null
                                && s.primitive(m.getArguments().getFirst()) == TypeKind.INT)
                            check(m, on, "java.util.LinkedList", "walks through the 'LinkedList'");
                        else if (isFirst(m)
                                && Where.repeats(s, getCurrentPath()) instanceof WhileLoopTree w
                                && Migrations.mentions(w.getCondition(), Scan.strip(on).toString()))
                            check(m, on, "java.util.ArrayList", "moves all other elements of the 'ArrayList'");
                    }
                    return super.visitMethodInvocation(m, v);
                }

                private boolean isFirst(MethodInvocationTree m) {
                    return Scan.calls(m, "removeFirst", 0)
                            || Scan.calls(m, "remove", 1)
                                    && Long.valueOf(0).equals(Scan.integer(m.getArguments().getFirst()));
                }

                private void check(MethodInvocationTree m, ExpressionTree on, String type, String what) {
                    Tree loop = Where.repeats(s, getCurrentPath());
                    if (loop == null || !Where.holds(s, getCurrentPath(), on, type)) return;
                    VariableTree list = Where.declaration(s, getCurrentPath(), on);
                    if (list == null || Flow.contains(loop, t -> t == list)) return;
                    s.report(m, "'" + Scan.name(m) + "()' " + what + " in each round");
                }
            }.run();
        }
    }

    static final class EagerDefaultWithSideEffect extends Inspection {
        private static final Set<String> FILES = Set.of(
                "copy",
                "createDirectories",
                "createDirectory",
                "createFile",
                "createTempDirectory",
                "createTempFile",
                "delete",
                "deleteIfExists",
                "move",
                "write",
                "writeString"
        );

        EagerDefaultWithSideEffect() {
            super(
                    "EagerDefaultWithSideEffect",
                    "suspicious",
                    Types.REQUIRED,
                    "A default that changes something, although it may not be needed: `user.orElse(create())` calls "
                            + "`create()` also when there is a user. The same with `map.getOrDefault(key, create())` "
                            + "and `Objects.requireNonNullElse(x, create())`. Reported if the method of the project "
                            + "that is called assigns a field, or if it is one of `Files` that writes. Use "
                            + "`orElseGet`, `computeIfAbsent` or `requireNonNullElseGet`."
            );
        }

        @Override
        public boolean own() {
            return true;
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("orElse(", "getOrDefault(", "requireNonNullElse(")) return;
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (isDefault(m)) {
                        Tree[] change = {null};
                        Flow.contains(m.getArguments().getLast(), t -> {
                            if (change[0] == null && t instanceof MethodInvocationTree c && changes(c)) change[0] = c;
                            return false;
                        });
                        if (change[0] instanceof MethodInvocationTree c)
                            s.report(
                                    c,
                                    "'" + Scan.name(c)
                                            + "()' changes something, and runs also when the default is not needed"
                            );
                    }
                    return super.visitMethodInvocation(m, v);
                }

                private boolean isDefault(MethodInvocationTree m) {
                    return Scan.calls(m, "orElse", 1) && s.isA(Scan.receiver(m), "java.util.Optional")
                            || Scan.calls(m, "getOrDefault", 2) && s.isA(Scan.receiver(m), "java.util.Map")
                            || Scan.calls(m, "requireNonNullElse", 2)
                                    && Calls.in(Calls.method(s, m), "java.util.Objects");
                }

                private boolean changes(MethodInvocationTree c) {
                    ExecutableElement e = Calls.method(s, c);
                    if (e == null) return false;
                    if (Calls.in(e, "java.nio.file.Files")) return FILES.contains(Scan.name(c));
                    if (e.getModifiers().contains(Modifier.ABSTRACT)) return false;
                    TreePath at = s.types().attributed(e);
                    return at != null
                            && at.getLeaf() instanceof MethodTree m
                            && m.getBody() != null
                            && !Effects.of(s, m, e).isEmpty();
                }
            }.run();
        }
    }

    static final class BlockingCallInEventHandler extends Inspection {
        BlockingCallInEventHandler() {
            super(
                    "BlockingCallInEventHandler",
                    "performance",
                    Types.REQUIRED,
                    "A call that waits in a Bukkit `@EventHandler`: `Thread.sleep()`, `join()` or `get()` of a "
                            + "`CompletableFuture`, `HttpClient.send()`, `URL.openStream()` or a JDBC statement. "
                            + "Handlers run on the server's main thread, so everybody waits. Handlers of events named "
                            + "`Async...` and methods that ask `isDone()` are not reported."
            );
        }

        @Override
        public boolean own() {
            return true;
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("@EventHandler")) return;
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (blocks(m) && Where.method(getCurrentPath()) instanceof MethodTree in && isHandler(in))
                        s.report(m, "'" + Scan.name(m) + "()' makes the server's main thread wait");
                    return super.visitMethodInvocation(m, v);
                }

                private boolean isHandler(MethodTree m) {
                    return m.getModifiers().getAnnotations().stream().anyMatch(this::isHandler)
                            && m.getParameters().size() == 1
                            && !Scan.simpleName(m.getParameters().getFirst().getType()).startsWith("Async")
                            && !Flow.contains(
                                    m.getBody(),
                                    t -> Scan.calls(t, "isDone", 0) || Scan.calls(t, "isAsynchronous", 0)
                            );
                }

                private boolean isHandler(AnnotationTree a) {
                    return s.element(a.getAnnotationType()) instanceof Element e
                            && e.toString().equals("org.bukkit.event.EventHandler");
                }

                private boolean blocks(MethodInvocationTree m) {
                    ExpressionTree on = Scan.receiver(m);
                    if (on == null) return false;
                    return switch (Scan.name(m)) {
                        case "sleep" -> Scan.callsStatic(m, "Thread", "sleep");
                        case "join", "get" -> m.getArguments().isEmpty()
                                && s.isA(on, "java.util.concurrent.CompletableFuture");
                        case "send" -> s.isA(on, "java.net.http.HttpClient");
                        case "openStream" -> s.is(on, "java.net.URL");
                        case "execute", "executeBatch", "executeQuery", "executeUpdate" -> s.isA(
                                on,
                                "java.sql.Statement"
                        );
                        default -> false;
                    };
                }
            }.run();
        }
    }
}
