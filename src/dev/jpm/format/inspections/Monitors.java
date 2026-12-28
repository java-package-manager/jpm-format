package dev.jpm.format.inspections;

import com.sun.source.tree.CatchTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.SynchronizedTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TryTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import dev.jpm.format.api.Severity;

import javax.lang.model.element.Element;
import javax.lang.model.element.Modifier;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Inspections of locks and monitors: what is locked, for how long, and who waits for whom.
 */
final class Monitors {
    private static final String CONDITION = "java.util.concurrent.locks.Condition";

    private Monitors() {
    }

    static List<Inspection> all() {
        return List.of(
                new SynchronizedOnLiteralObject(),
                new SafeLock(),
                new AwaitNotInLoop(),
                new OnCondition("WaitCalledOnCondition", "wait", "await"),
                new OnCondition("NotifyCalledOnCondition", "notify", "signal"),
                new WaitNotifyNotInSynchronizedContext(),
                new SleepWhileHoldingLock(),
                new FieldAccessedSynchronizedAndUnsynchronized()
        );
    }

    static final class SynchronizedOnLiteralObject extends Inspection {
        SynchronizedOnLiteralObject() {
            super(
                    "SynchronizedOnLiteralObject",
                    "correctness",
                    Types.REQUIRED,
                    "`synchronized` on a string literal, or a variable declared with one. Equal literals are one "
                            + "object in the whole JVM, so unrelated code may hold the same lock. Use `new Object()`."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("synchronized")) return;
            new Visitor(s) {
                @Override
                public Void visitSynchronized(SynchronizedTree t, Void v) {
                    ExpressionTree lock = Scan.strip(t.getExpression());
                    if (s.is(lock, "java.lang.String")
                            && (Scan.string(lock) != null
                                    || Scan.string(Where.origin(s, getCurrentPath(), lock)) != null))
                        s.report(lock, "Synchronizing on a string literal, which other code may lock too");
                    return super.visitSynchronized(t, v);
                }
            }.run();
        }
    }

    static final class SafeLock extends Inspection {
        SafeLock() {
            super(
                    "SafeLock",
                    "suspicious",
                    Types.REQUIRED,
                    "`lock.lock()` whose `unlock()` is in the same method but not in a `finally`, with calls between "
                            + "them: an exception leaves it locked forever. A lock that another method unlocks, or "
                            + "that a `catch` unlocks, is not reported."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions(".lock()", ".lockInterruptibly()")) return;
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if ((Scan.calls(m, "lock", 0) || Scan.calls(m, "lockInterruptibly", 0))
                            && s.isA(Scan.receiver(m), "java.util.concurrent.locks.Lock"))
                        check(m, Scan.receiver(m));
                    return super.visitMethodInvocation(m, v);
                }

                private void check(MethodInvocationTree lock, ExpressionTree on) {
                    TreePath body = getCurrentPath();
                    while (body != null
                            && !(body.getLeaf() instanceof MethodTree)
                            && !(body.getLeaf() instanceof LambdaExpressionTree)
                            && !(body.getLeaf() instanceof ClassTree))
                        body = body.getParentPath();
                    if (body == null) return;
                    int[] unlocked = {-1};
                    boolean[] safe = {false};
                    new TreePathScanner<Void, Void>() {
                        @Override
                        public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                            if (Scan.calls(m, "unlock", 0) && Scan.same(Scan.receiver(m), on)) {
                                unlocked[0] = Math.max(unlocked[0], s.start(m));
                                safe[0] |= isHandler(getCurrentPath());
                            }
                            return super.visitMethodInvocation(m, v);
                        }
                    }.scan(body, null);
                    int from = s.end(lock), to = unlocked[0];
                    if (safe[0] || to < from || !Flow.contains(body.getLeaf(), t -> mayThrow(t, on, from, to))) return;
                    s.report(
                            lock,
                            "'" + s.text(on)
                                    + "' stays locked if the code before 'unlock()' throws: unlock it in a 'finally'"
                    );
                }

                private boolean mayThrow(Tree t, ExpressionTree on, int from, int to) {
                    if (!(t instanceof NewClassTree) && !(t instanceof MethodInvocationTree)) return false;
                    return !(t instanceof MethodInvocationTree m
                            && Scan.receiver(m) != null
                            && Scan.same(Scan.receiver(m), on))
                            && s.start(t) >= from
                            && s.end(t) <= to;
                }
            }.run();
        }

        /**
         * True if the code at {@code path} is in a {@code finally} or {@code catch}, or in a lambda that may run in one.
         */
        private static boolean isHandler(TreePath path) {
            Tree from = path.getLeaf();
            for (TreePath p = path; p != null; p = p.getParentPath()) {
                Tree t = p.getLeaf();
                if (t instanceof MethodTree) return false;
                if (t instanceof CatchTree
                        || t instanceof LambdaExpressionTree
                        || t instanceof TryTree x && x.getFinallyBlock() == from)
                    return true;
                from = t;
            }
            return false;
        }
    }

    static final class AwaitNotInLoop extends Inspection {
        AwaitNotInLoop() {
            super(
                    "AwaitNotInLoop",
                    "suspicious",
                    Types.REQUIRED,
                    "`Condition.await()` outside a loop. As with `wait()`, a thread may wake up without a signal, so "
                            + "what it waits for must be checked again: `while (queue.isEmpty()) notEmpty.await();`. "
                            + "With a timeout, returning early is expected."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("Condition")) return;
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if ((Scan.calls(m, "await", 0) || Scan.calls(m, "awaitUninterruptibly", 0))
                            && s.isA(Scan.receiver(m), CONDITION)
                            && !Where.inLoop(getCurrentPath()))
                        s.report(m, "'" + Scan.name(m) + "()' may return early: check the condition again in a loop");
                    return super.visitMethodInvocation(m, v);
                }
            }.run();
        }
    }

    /**
     * {@code wait()} or {@code notify()} of {@code Object} called on a {@code Condition}, which has its own methods for that.
     */
    static final class OnCondition extends Inspection {
        private final String wrong;
        private final String right;

        OnCondition(String id, String wrong, String right) {
            super(
                    id,
                    "correctness",
                    Types.REQUIRED,
                    "`condition." + wrong
                            + "()` on a `java.util.concurrent.locks.Condition`, which is a mistyped `" + right
                            + "()`: it is about the object's monitor, not the lock, and throws "
                            + "`IllegalMonitorStateException`."
            );
            this.wrong = wrong;
            this.right = right;
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("Condition")) return;
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    String n = Scan.name(m);
                    if ((n.equals(wrong) || n.equals(wrong + "All"))
                            && s.isA(Scan.receiver(m), CONDITION)
                            && Calls.in(Calls.method(s, m), "java.lang.Object"))
                        s.report(
                                m,
                                "'" + n + "()' on a 'Condition', which should be '" + n.replace(wrong, right) + "()'"
                        );
                    return super.visitMethodInvocation(m, v);
                }
            }.run();
        }
    }

    static final class WaitNotifyNotInSynchronizedContext extends Inspection {
        WaitNotifyNotInSynchronizedContext() {
            super(
                    "WaitNotifyNotInSynchronizedContext",
                    "correctness",
                    Types.REQUIRED,
                    "`wait()`, `notify()` or `notifyAll()` in a `public` method that is not `synchronized` and has no "
                            + "`synchronized` block around it, which throws `IllegalMonitorStateException`. Unlike "
                            + "IntelliJ, other methods are not reported: they may be called with the lock held."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("wait(", "notify(", "notifyAll(")) return;
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    String n = Scan.name(m);
                    if ((n.equals("wait") || n.equals("notify") || n.equals("notifyAll"))
                            && !s.isA(Scan.receiver(m), CONDITION)
                            && Where.method(getCurrentPath()) instanceof MethodTree in
                            && in.getModifiers().getFlags().contains(Modifier.PUBLIC)
                            && !Where.locked(getCurrentPath())
                            && Calls.in(Calls.method(s, m), "java.lang.Object"))
                        s.report(m, "'" + n + "()' without holding the monitor in a 'synchronized' block");
                    return super.visitMethodInvocation(m, v);
                }
            }.run();
        }
    }

    static final class SleepWhileHoldingLock extends Inspection {
        SleepWhileHoldingLock() {
            super(
                    "SleepWhileHoldingLock",
                    "performance",
                    Types.NONE,
                    "`Thread.sleep()` in a `synchronized` block or method: every other thread that needs the lock "
                            + "waits too. `wait(millis)` releases it."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("synchronized")) return;
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (Scan.callsStatic(m, "Thread", "sleep") && Where.isSynchronized(getCurrentPath()))
                        s.report(m, "'Thread.sleep()' while holding a lock");
                    return super.visitMethodInvocation(m, v);
                }
            }.run();
        }
    }

    static final class FieldAccessedSynchronizedAndUnsynchronized extends Inspection {
        FieldAccessedSynchronizedAndUnsynchronized() {
            super(
                    "FieldAccessedSynchronizedAndUnsynchronized",
                    "suspicious",
                    Types.REQUIRED,
                    "A private field that is assigned in a `synchronized` block or method, and used without one in a "
                            + "method that is not private: it may see an old value. `final` and `volatile` fields, "
                            + "constructors, lambdas and methods that use a `Lock` are left alone."
            );
        }

        @Override
        public Severity severity() {
            return Severity.OFF;
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("synchronized")) return;
            Set<Element> guarded = new HashSet<>();
            Map<Element, Tree> open = new LinkedHashMap<>();
            new Visitor(s) {
                @Override
                public Void visitIdentifier(IdentifierTree i, Void v) {
                    use(i);
                    return super.visitIdentifier(i, v);
                }

                @Override
                public Void visitMemberSelect(MemberSelectTree m, Void v) {
                    if (m.getExpression().toString().equals("this")) use(m);
                    return super.visitMemberSelect(m, v);
                }

                private void use(ExpressionTree t) {
                    Element e = s.element(getCurrentPath());
                    if (!Where.isField(e)
                            || !e.getModifiers().contains(Modifier.PRIVATE)
                            || e.getModifiers().contains(Modifier.FINAL)
                            || e.getModifiers().contains(Modifier.VOLATILE))
                        return;
                    MethodTree in = Where.method(getCurrentPath());
                    if (in == null || in.getReturnType() == null) return;
                    if (Where.isSynchronized(getCurrentPath())) {
                        if (Contents.assigned(s, parent()).contains(e)) guarded.add(e);
                    } else if (!in.getModifiers().getFlags().contains(Modifier.PRIVATE)
                            && !Where.locked(getCurrentPath())) {
                        open.putIfAbsent(e, t);
                    }
                }
            }.run();
            open.forEach((field, use) -> {
                if (guarded.contains(field))
                    s.report(
                            use,
                            "Field '" + field.getSimpleName() + "' is assigned under a lock, but used here without it"
                    );
            });
        }
    }
}
