package dev.jpm.format.rules;

import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreeScanner;
import dev.jpm.format.FileContext;
import dev.jpm.format.api.Context;
import dev.jpm.format.api.Fix;
import dev.jpm.format.api.Lint;
import dev.jpm.format.api.Severity;
import dev.jpm.format.api.TypeInfo;

import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import java.util.function.Function;

/**
 * Java 21's {@code SequencedCollection} methods where a {@link java.util.List} is used by index:
 * {@code list.get(0)} and {@code list.get(list.size() - 1)} become {@code getFirst()} and {@code getLast()},
 * {@code list.remove(0)} and {@code list.remove(list.size() - 1)} become {@code removeFirst()} and
 * {@code removeLast()}, {@code list.add(0, x)} and {@code list.add(list.size(), x)} become {@code addFirst(x)} and
 * {@code addLast(x)}. Only the overloads that take an index count: {@code remove(Object)} is left alone. Needs
 * types. A warning by default; jpm-format does not know which Java release a project targets, so turn it off for
 * code that targets a release before Java 21. For the {@code Last} methods, the receiver of {@code size()} must be
 * the same text as the list's. The fix is offered, not applied unless the rule is in {@code linter.quickFix}: on an
 * empty list the new {@code get} and {@code remove} methods throw {@code NoSuchElementException}, not
 * {@code IndexOutOfBoundsException}.
 */
public final class SequencedCollectionMethodCanBeUsed implements Lint {
    @Override
    public String id() {
        return "SequencedCollectionMethodCanBeUsed";
    }

    @Override
    public String category() {
        return "style";
    }

    @Override
    public Severity severity() {
        return Severity.WARN;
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
        if (((FileContext) ctx).isBefore(21)) return;
        TypeInfo ti = ctx.types().orElse(null);
        if (ti == null) return;
        TypeElement list = ti.elements().getTypeElement("java.util.List");
        if (list == null || ti.elements().getTypeElement("java.util.SequencedCollection") == null) return;
        TypeMirror listType = ti.types().erasure(list.asType());
        SourcePositions pos = ti.trees().getSourcePositions();
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitMethodInvocation(MethodInvocationTree call, Void v) {
                if (call.getMethodSelect() instanceof MemberSelectTree select) {
                    String name = select.getIdentifier().toString();
                    int args = call.getArguments().size();
                    boolean add = name.equals("add") && args == 2;
                    if (add || (name.equals("get") || name.equals("remove")) && args == 1) {
                        ExpressionTree receiver = select.getExpression();
                        Function<Tree, String> text = t -> text(ctx, pos, ti, t);
                        String which = position(text, receiver, unparen(call.getArguments().getFirst()), add ? 0 : 1);
                        TypeMirror type = which == null ? null : ti.typeOf(receiver);
                        if (type != null
                                && ti.types().isSubtype(ti.types().erasure(type), listType)
                                && byIndex(ti.elementOf(call), args)) {
                            int start = (int) pos.getStartPosition(ti.tree(), call);
                            int end = (int) pos.getEndPosition(ti.tree(), call);
                            int receiverEnd = (int) pos.getEndPosition(ti.tree(), receiver);
                            String after =
                                    name + which + "(" + (add ? text.apply(call.getArguments().get(1)) : "") + ")";
                            String before = ctx.source().substring(start, end);
                            ctx.report(
                                    start,
                                    end,
                                    "'" + oneLine(before) + "' can be replaced with '" + oneLine(after) + "'",
                                    Fix.replace("Use " + name + which + "()", receiverEnd, end, "." + after)
                            );
                        }
                    }
                }
                return super.visitMethodInvocation(call, v);
            }
        }.scan(ti.tree(), null);
    }

    /**
     * True if {@code method} takes {@code args} parameters and an {@code int} index first, as {@code get(int)},
     * {@code remove(int)} and {@code add(int, E)} do, and {@code remove(Object)} does not.
     */
    private static boolean byIndex(Element method, int args) {
        return method instanceof ExecutableElement e
                && e.getParameters().size() == args
                && e.getParameters().getFirst().asType().getKind() == TypeKind.INT;
    }

    private static String oneLine(String s) {
        return s.replaceAll("\\s+", " ");
    }

    /**
     * {@code First} for an index of {@code 0}; {@code Last} for {@code receiver.size() - fromEnd}, where
     * {@code fromEnd} is {@code 1} for the last element and {@code 0} for the position after it; else null.
     */
    private static String position(
            Function<Tree, String> text,
            ExpressionTree receiver,
            ExpressionTree index,
            int fromEnd
    ) {
        if (index instanceof LiteralTree l && l.getValue() instanceof Integer i && i == 0) return "First";
        ExpressionTree size = index;
        if (fromEnd > 0) {
            if (!(index instanceof BinaryTree b
                    && b.getKind() == Tree.Kind.MINUS
                    && unparen(b.getRightOperand()) instanceof LiteralTree n
                    && n.getValue() instanceof Integer i
                    && i == fromEnd))
                return null;
            size = unparen(b.getLeftOperand());
        }
        boolean last = size instanceof MethodInvocationTree call
                && call.getArguments().isEmpty()
                && call.getMethodSelect() instanceof MemberSelectTree s
                && s.getIdentifier().contentEquals("size")
                && compact(text.apply(s.getExpression())).equals(compact(text.apply(receiver)));
        return last ? "Last" : null;
    }

    private static String text(Context ctx, SourcePositions pos, TypeInfo ti, Tree t) {
        return ctx.source().substring((int) pos.getStartPosition(ti.tree(), t), (int) pos.getEndPosition(ti.tree(), t));
    }

    private static ExpressionTree unparen(ExpressionTree e) {
        while (e instanceof ParenthesizedTree p) e = p.getExpression();
        return e;
    }

    private static String compact(String s) {
        return s.replaceAll("\\s+", "");
    }
}
