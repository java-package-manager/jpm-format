package dev.jpm.format.style;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.ArrayAccessTree;
import com.sun.source.tree.AssertTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.BlockTree;
import com.sun.source.tree.CaseTree;
import com.sun.source.tree.CatchTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.CompoundAssignmentTree;
import com.sun.source.tree.ConditionalExpressionTree;
import com.sun.source.tree.DeconstructionPatternTree;
import com.sun.source.tree.DoWhileLoopTree;
import com.sun.source.tree.EnhancedForLoopTree;
import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.ForLoopTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.IfTree;
import com.sun.source.tree.InstanceOfTree;
import com.sun.source.tree.LabeledStatementTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ModifiersTree;
import com.sun.source.tree.NewArrayTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.StatementTree;
import com.sun.source.tree.SwitchExpressionTree;
import com.sun.source.tree.SwitchTree;
import com.sun.source.tree.SynchronizedTree;
import com.sun.source.tree.ThrowTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TryTree;
import com.sun.source.tree.TypeCastTree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.tree.WhileLoopTree;
import com.sun.source.tree.YieldTree;
import com.sun.source.util.TreeScanner;
import dev.jpm.format.api.Context;

import javax.lang.model.element.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntUnaryOperator;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The line breaks of the {@code jpm} style (ADR 0012, ADR 0014, ADR 0018): the breaks the code has between the parts of a
 * statement stay, as long as each line fits, and others are joined. What does not fit on a line gets as few more as it needs.
 *
 * <ul>
 *   <li>A chain of calls stays on the lines the code has it on. One without line breaks that does not fit has every call on a line of its own.</li>
 *   <li>A lambda, an anonymous class or a {@code switch} stays on the line of the call it is an argument of.</li>
 *   <li>Arguments, parameters and record components fill the lines. Those of a declaration start on the line after the
 *       {@code (}, and the {@code )} is on a line of its own, so that they stand apart from the body.</li>
 *   <li>A condition without line breaks is broken before every {@code &&} or {@code ||} of its outermost level, a
 *       {@code ? :} before both of its signs, and other operators where the line is full.</li>
 * </ul>
 *
 * <p>Kept as written: the lines of array initializers that start one after their <code>{</code>, those of enum constants, and
 * those of a statement with a comment in the middle. {@link Layout} indents the lines.
 */
final class Breaks {
    private static final int NEVER = 1_000_000;

    /**
     * The calls of a log statement of Flogger, which reads as one phrase up to its {@code log(}.
     */
    private static final Set<String> FLOGGER = Set.of(
            "at",
            "atConfig",
            "atDebug",
            "atFine",
            "atFiner",
            "atFinest",
            "atInfo",
            "atWarning",
            "atSevere",
            "atMostEvery",
            "every",
            "perUnique",
            "withCause",
            "withStackTrace",
            "log",
            "logVarargs"
    );
    /**
     * A place for a value in a format string: {@code %s}, {@code %,.2f} or {@code {}}.
     */
    private static final Pattern FORMAT = Pattern.compile("%[-#+ 0,(\\d.$]*[a-zA-Z]|\\{\\d*}");
    private static final Set<String> STREAMS = Set.of("stream", "parallelStream", "lines", "chars");

    private final Context ctx;
    private final Syntax syn;
    private final List<Tokens.Token> toks;
    private final int[] lines;
    /**
     * The line breaks before each token as the code has them.
     */
    private final int[] written;
    private final IntUnaryOperator gap;
    private final int width;
    private final int indent;
    private final int continuation;
    private final int array;
    private final int[] startAt;
    private final int[] endAt;
    /**
     * The width of the tokens before each, on one line, and how many before each cannot be on one line with others.
     */
    private final int[] before;
    private final int[] solid;
    /**
     * How many of the tokens before each start a line in the code at a place where that line break stays ({@link Kept}).
     */
    private final int[] kept;
    /**
     * For a token that starts a line here: the token whose line's indent it is indented {@link #by} from, else -1.
     */
    final int[] from;
    final int[] by;
    /**
     * The tokens whose line's indent as written the breaks after them depend on.
     */
    final List<Integer> asWritten = new ArrayList<>();
    /**
     * The first tokens of the declarations of several variables whose lines are set: each variable is a tree of its own, which
     * starts at the same modifiers.
     */
    private final Set<Integer> declared = new HashSet<>();
    private int unit;
    private int unitColumn;

    /**
     * {@code lines}: the line breaks before each token, which this changes; {@code written}: those the code has; {@code gap}: the spaces before one that has none.
     */
    Breaks(
            Context ctx, Syntax syn, int[] lines, int[] written, IntUnaryOperator gap,
            int width, int indent, int continuation, int array
    ) {
        this.ctx = ctx;
        this.syn = syn;
        toks = syn.tokens;
        this.lines = lines;
        this.written = written;
        this.gap = gap;
        this.width = width;
        this.indent = indent;
        this.continuation = continuation;
        this.array = array;
        int length = ctx.source().length();
        startAt = syn.index;
        endAt = new int[length + 1];
        from = new int[toks.size()];
        by = new int[toks.size()];
        Arrays.fill(from, -1);
        before = new int[toks.size() + 1];
        solid = new int[toks.size() + 1];
        kept = new int[toks.size() + 1];
        for (int i = 0; i < toks.size(); i++) {
            Tokens.Token t = toks.get(i);
            endAt[t.end()] = i + 1;
            before[i + 1] = before[i] + (i == 0 ? 0 : gap.applyAsInt(i)) + t.text().length();
            boolean body = t.op("{") && syn.match[i] > i + 1 && syn.brace[i] != Syntax.ARRAY;
            boolean table = t.op("{") && syn.brace[i] == Syntax.ARRAY && i + 1 < toks.size() && lines[i + 1] > 0;
            solid[i + 1] = solid[i]
                    + (body || table || t.kind() == Tokens.Kind.LINE_COMMENT || t.text().indexOf('\n') >= 0 ? 1 : 0);
        }
    }

    /**
     * Marks the tokens before which the code has a line break that stays: arguments, operators, the dots of chains, values
     * after {@code ->}, and the elements of arrays. Others, as after a <code>(</code> of a condition, are joined.
     */
    private final class Kept extends TreeScanner<Void, Void> {
        private final boolean[] marks = new boolean[toks.size() + 1];

        private void mark(int i) {
            if (i >= 0 && i < toks.size()) marks[i] |= written[i] > 0;
        }

        private void sign(int i) {
            if (i >= 0 && i + 1 < toks.size()) marks[i] |= isWritten(i);
        }

        private void signs(List<Operand> all) {
            for (int k = 1; k < all.size(); k++) sign(signBefore(all, k));
        }

        @Override
        public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
            if (m.getMethodSelect() instanceof MemberSelectTree s) mark(dotAfter(s.getExpression()));
            for (Tree a : m.getArguments()) mark(first(a));
            return super.visitMethodInvocation(m, v);
        }

        @Override
        public Void visitMemberSelect(MemberSelectTree s, Void v) {
            if (!isName(s)) mark(dotAfter(s.getExpression()));
            return super.visitMemberSelect(s, v);
        }

        @Override
        public Void visitNewClass(NewClassTree n, Void v) {
            for (Tree a : n.getArguments()) mark(first(a));
            return super.visitNewClass(n, v);
        }

        @Override
        public Void visitAnnotation(AnnotationTree a, Void v) {
            for (Tree x : a.getArguments()) mark(first(x));
            return super.visitAnnotation(a, v);
        }

        @Override
        public Void visitNewArray(NewArrayTree n, Void v) {
            if (n.getInitializers() != null)
                for (Tree a : n.getInitializers()) mark(first(a));
            return super.visitNewArray(n, v);
        }

        @Override
        public Void visitLambdaExpression(LambdaExpressionTree l, Void v) {
            if (l.getBody() instanceof ExpressionTree) mark(first(l.getBody()));
            return super.visitLambdaExpression(l, v);
        }

        @Override
        public Void visitConditionalExpression(ConditionalExpressionTree c, Void v) {
            sign(first(c.getTrueExpression()) - 1);
            sign(first(c.getFalseExpression()) - 1);
            return super.visitConditionalExpression(c, v);
        }

        @Override
        public Void visitBinary(BinaryTree b, Void v) {
            if (known(b)) signs(operands(b));
            return super.visitBinary(b, v);
        }

        @Override
        public Void visitLiteral(LiteralTree l, Void v) {
            if (isJoined(l)) signs(operands(l));
            return super.visitLiteral(l, v);
        }
    }

    /**
     * Whether the code has a line break before the operator {@code i} or after it.
     */
    private boolean isWritten(int i) {
        return written[i] > 0 || written[i + 1] > 0;
    }

    /**
     * Whether a line break between the tokens from {@code i} to {@code j} stays ({@link Kept}).
     */
    private boolean keeps(int i, int j) {
        return j > i && kept[j + 1] > kept[i + 1];
    }

    private boolean keeps(Tree t) {
        return keeps(first(t), last(t));
    }

    void run() {
        CompilationUnitTree cu = ctx.tree();
        Kept places = new Kept();
        places.scan(cu, null);
        for (int k = 0; k < toks.size(); k++) kept[k + 1] = kept[k] + (places.marks[k] ? 1 : 0);
        for (int k = 0; k + 1 < toks.size(); k++) {
            boolean type = syn.brace[k] == Syntax.SIMPLE_ENUM || syn.brace[k] == Syntax.ENUM;
            if (!toks.get(k).op("{") || syn.match[k] < 0 || syn.brace[k] == Syntax.ARRAY) continue;
            if (syn.match[k] == k + 1) lines[k + 1] = 0;
            else {
                lines[k + 1] = Math.min(1, lines[k + 1]);
                lines[syn.match[k]] = Math.min(1, lines[syn.match[k]]);
            }
            if (syn.match[k] > k + 1 && toks.get(k + 1).kind() == Tokens.Kind.BLOCK_COMMENT && lines[k + 1] == 0) {
                lines[k + 1] = 1;
                lines[k + 2] = Math.max(1, lines[k + 2]);
            }
            if (type && syn.match[k] > k + 1) {
                lines[k + 1] = Math.max(1, lines[k + 1]);
                lines[syn.match[k]] = Math.max(1, lines[syn.match[k]]);
            }
        }
        for (Tree t : cu.getTypeDecls())
            if (t instanceof ClassTree c && known(c)) in(first(c), 0, () -> type(c, 0));
    }

    private int first(Tree t) {
        int s = t == null ? -1 : ctx.start(t);
        return s < 0 ? -1 : startAt[s] - 1;
    }

    private int last(Tree t) {
        int e = t == null ? -1 : ctx.end(t);
        return e < 0 ? -1 : endAt[e] - 1;
    }

    /**
     * The width of the tokens from {@code i} to {@code j} on one line, or {@link #NEVER} if they cannot be.
     */
    private int flat(int i, int j) {
        if (i > j) return 0;
        if (solid[j + 1] > solid[i]) return NEVER;
        return before[j + 1] - before[i] - (i == 0 ? 0 : gap.applyAsInt(i));
    }

    private int flat(Tree t) {
        return flat(first(t), last(t));
    }

    private int space(int i) {
        return gap.applyAsInt(i);
    }

    private boolean known(Tree t) {
        return first(t) >= 0 && last(t) >= first(t);
    }

    private int next(int i, String op) {
        int k = i;
        while (k < toks.size() && !toks.get(k).op(op)) k++;
        return k < toks.size() ? k : -1;
    }

    /**
     * Joins the tokens after {@code i}, up to {@code j}, except in the blocks between them; false, and nothing is changed,
     * if a comment is among them that has to stay where it is.
     */
    private boolean join(int i, int j) {
        for (int pass = 0; pass < 2; pass++) {
            for (int k = i; k <= j; k++) {
                Tokens.Token t = toks.get(k);
                if (pass == 0
                        && t.comment()
                        && (t.kind() == Tokens.Kind.LINE_COMMENT
                                || lines[k] > 0
                                || k + 1 < toks.size() && lines[k + 1] > 0
                                || t.text().indexOf('\n') >= 0))
                    return false;
                if (pass == 1 && k > i) lines[k] = 0;
                if (t.op("{") && syn.match[k] > k + 1 && keeps(k)) {
                    k = syn.match[k];
                    if (pass == 1 && syn.brace[syn.match[k]] != Syntax.ARRAY) lines[k] = Math.max(1, lines[k]);
                }
            }
        }
        return true;
    }

    /**
     * True for a brace whose contents have lines of their own: a block, or an array that starts a line after it.
     */
    private boolean keeps(int brace) {
        return syn.brace[brace] != Syntax.ARRAY || lines[brace + 1] > 0;
    }

    /**
     * Starts a line at token {@code i}, {@code column} characters in, given what the statement it is in starts at.
     */
    private void line(int i, int column) {
        lines[i] = 1;
        from[i] = unit;
        by[i] = column - unitColumn;
    }

    /**
     * The first token of the line that {@code head}, after the annotations from {@code start} on, is on.
     */
    private int unit(int start, int head) {
        int k = head;
        while (k > start && lines[k] == 0) k--;
        return k;
    }

    private int typeWidth(int k, int open) {
        int depth = 0, end = k;
        for (; end < open; end++) {
            Tokens.Token t = toks.get(end);
            if (t.op("<")) depth++;
            else if (t.op(">")) depth--;
            else if (depth == 0 && end > k && (t.op(",") || t.word("implements") || t.word("permits"))) break;
        }
        return space(k) + flat(k, end - 1) + 2;
    }

    /**
     * Runs {@code breaks} with the lines they start indented from the line of token {@code i}, at column {@code in}.
     */
    private void in(int i, int in, Runnable breaks) {
        int before = unit, column = unitColumn;
        unit = i;
        unitColumn = in;
        breaks.run();
        unit = before;
        unitColumn = column;
    }

    private void type(ClassTree c, int in) {
        int start = first(c);
        if (start < 0) return;
        int open = brace(c, start);
        if (open < 0) return;
        annotations(c.getModifiers(), in);
        int head = afterAnnotations(c.getModifiers(), start);
        if (join(head, open)) header(c, unit(start, head), open, in);
        members(c, in);
    }

    private int brace(ClassTree c, int start) {
        int k = start;
        for (AnnotationTree a : c.getModifiers().getAnnotations())
            if (last(a) >= 0) k = Math.max(k, last(a) + 1);
        for (int depth = 0; k <= last(c); k++) {
            if (toks.get(k).op("(")) depth++;
            else if (toks.get(k).op(")")) depth--;
            else if (depth == 0 && toks.get(k).op("{")) return k;
        }
        return -1;
    }

    private void header(ClassTree c, int head, int open, int in) {
        boolean tooLong = in + flat(head, open - 1) + 2 > width;
        if (!tooLong && !isWrittenBelow(head, open - 1)) return;
        int k = head;
        int paren = c.getKind() == Tree.Kind.RECORD ? next(head, "(") : -1;
        if (paren > 0 && paren < open) {
            List<VariableTree> components = new ArrayList<>();
            for (Tree m : c.getMembers()) {
                if (m instanceof VariableTree v && known(v) && first(v) > paren && last(v) < syn.match[paren])
                    components.add(v);
            }
            int close = syn.match[paren];
            boolean one = components.size() == 1
                    && !isListed(components)
                    && in + flat(head, close) <= width
                    && (c.getImplementsClause().size() > 1 || !fitsAfter(close, open, in));
            if (!components.isEmpty() && !one && (tooLong || isListed(components))) {
                parameters(components, paren, in + flat(head, paren), in, NEVER);
                interfaces(close, open, in);
                return;
            }
            k = syn.match[paren];
            if (syn.match[paren] + 1 == open) return;
        }
        int column = in;
        for (; k < open; k++) {
            Tokens.Token t = toks.get(k);
            boolean parent = t.word("extends") && !inTypeArguments(k, head);
            boolean clause = t.word("implements") || t.word("permits") && k > head + 1;
            if (parent && (written[k] > 0 || column + typeWidth(k, open) > width)
                    || clause && (written[k] > 0 || tooLong)) {
                line(k, in + continuation);
                column = in + continuation;
            } else if (k > head
                    && toks.get(k - 1).op(",")
                    && !inTypeArguments(k, head)
                    && (written[k] > 0 || column + typeWidth(k, open) > width)) {
                line(k, in + continuation);
                column = in + continuation;
            } else if (k > head) column += space(k);
            column += t.text().length();
        }
    }

    /**
     * The breaks of what a record implements, after the {@code )} that starts a line: on that line if it fits, else they fill the
     * lines as those of a class do.
     */
    private void interfaces(int close, int open, int in) {
        if (fitsAfter(close, open, in)) return;
        int column = in;
        for (int k = close; k < open; k++) {
            if (toks.get(k - 1).op(",")
                    && !inTypeArguments(k, close)
                    && (written[k] > 0 || column + typeWidth(k, open) > width)) {
                line(k, in + continuation);
                column = in + continuation;
            } else if (k > close) column += space(k);
            column += toks.get(k).text().length();
        }
    }

    private boolean fitsAfter(int close, int open, int in) {
        return in + flat(close, open - 1) + 2 <= width;
    }

    private boolean inTypeArguments(int k, int from) {
        int depth = 0;
        for (int i = from; i < k; i++) {
            if (toks.get(i).op("<")) depth++;
            else if (toks.get(i).op(">")) depth--;
        }
        return depth > 0;
    }

    private int afterAnnotations(ModifiersTree mods, int start) {
        int k = start;
        for (AnnotationTree a : mods.getAnnotations())
            if (last(a) >= k) k = last(a) + 1;
        while (k > start && k < toks.size() - 1 && toks.get(k).comment()) k++;
        return k;
    }

    private void annotations(ModifiersTree mods, int in) {
        for (AnnotationTree a : mods.getAnnotations()) annotation(a, in);
    }

    private void annotation(AnnotationTree a, int in) {
        int i = first(a), j = last(a);
        if (i < 0 || j < i || !join(i, j) || in + flat(i, j) <= width && !keeps(i, j)) return;
        int open = next(i, "(");
        if (open > 0 && open < j) arguments(a.getArguments(), open, in + flat(i, open), in, 0);
    }

    private void members(ClassTree c, int in) {
        for (Tree m : c.getMembers()) {
            if (!known(m)) continue;
            int at = in + indent;
            switch (m) {
                case ClassTree t -> in(first(m), at, () -> type(t, at));
                case MethodTree t -> in(first(m), at, () -> method(t, at));
                case BlockTree b -> block(b, at);
                case VariableTree v when isConstant(v) -> in(first(m), at, () -> constant(v, at));
                case VariableTree v
                        when c.getKind() != Tree.Kind.RECORD || v.getModifiers().getFlags().contains(Modifier.STATIC) ->
                        in(first(m), at, () -> variable(v, at));
                default -> {
                }
            }
        }
    }

    private boolean isConstant(VariableTree v) {
        return syn.start[first(v)] == Syntax.ENUM_CONSTANT
                || v.getInitializer() instanceof NewClassTree n && ctx.start(n) == ctx.start(v);
    }

    private void constant(VariableTree v, int in) {
        if (!(v.getInitializer() instanceof NewClassTree n)) return;
        int start = afterAnnotations(v.getModifiers(), first(v)), open = start + 1, end = last(v);
        if (open < toks.size() && toks.get(open).op("(") && syn.match[open] > 0 && join(start, syn.match[open])) {
            arguments(n.getArguments(), open, in + flat(start, open), in, 1);
        }
        if (n.getClassBody() != null && end > start) members(n.getClassBody(), in);
    }

    private void method(MethodTree m, int in) {
        annotations(m.getModifiers(), in);
        int head = afterAnnotations(m.getModifiers(), first(m));
        int end = m.getBody() != null ? first(m.getBody()) : last(m);
        if (end > head && head >= 0 && join(head, end)) signature(m, unit(first(m), head), end, in);
        if (m.getBody() != null) block(m.getBody(), in);
    }

    private void signature(MethodTree m, int head, int end, int in) {
        boolean body = toks.get(end).op("{");
        int tail = body ? 2 : 1, code = body ? end - 1 : end - (toks.get(end).op(";") ? 1 : 0);
        int name = m.getReturnType() == null || last(m.getReturnType()) < 0
                ? afterAnnotations(m.getModifiers(), head)
                : last(m.getReturnType());
        while (name < end && !(toks.get(name).op("(") && name > head)) name++;
        if (name >= end || syn.match[name] < 0) return;
        int close = syn.match[name];
        int rest = m.getThrows().isEmpty() ? flat(close, code) + tail : 1;
        if (in + flat(head, code) + tail > width || isListed(m.getParameters()))
            parameters(m.getParameters(), name, in + flat(head, name), in, rest);
        if (m.getThrows().isEmpty()) return;
        int column = lines[close] == 0 ? in + flat(head, close) : in + 1;
        if (written[close + 1] > 0 || column + 1 + flat(close + 1, code) + tail > width)
            line(close + 1, in + continuation);
        for (Tree t : m.getThrows().subList(1, m.getThrows().size()))
            if (written[first(t)] > 0) line(first(t), in + continuation);
    }

    private void parameters(List<? extends Tree> items, int open, int column, int in, int rest) {
        boolean kept = isListed(items);
        if (items.isEmpty() || !kept && column + flat(open + 1, syn.match[open] - 1) + rest <= width) return;
        int next = in + continuation, room = width - next;
        if (!isListed(items.subList(1, items.size()))) {
            int count = rows(items, room);
            while (count < items.size() && rows(items, room - 1) == count) room--;
        }
        int at = room;
        boolean flows = false;
        for (Tree t : items) {
            int w = flat(t) + 1;
            boolean fits = at + 1 + w <= room, own = written[first(t)] > 0;
            if (t == items.getFirst() || own && !flows || !fits) {
                line(first(t), next);
                flows = kept && !own && t != items.getFirst();
                at = w;
            } else at += 1 + w;
        }
        line(syn.match[open], in);
    }

    /**
     * Whether the code starts a line with one of {@code items}.
     */
    private boolean isListed(List<? extends Tree> items) {
        return items.stream().anyMatch(t -> written[first(t)] > 0);
    }

    /**
     * How many lines {@code items} take that share lines of {@code room} characters; more than there are if one is longer.
     */
    private int rows(List<? extends Tree> items, int room) {
        int count = 1, at = -1;
        for (Tree t : items) {
            int w = flat(t) + 1;
            if (w > room) return items.size() + 1;
            if (at + 1 + w > room) {
                count++;
                at = -1;
            }
            at += 1 + w;
        }
        return count;
    }

    private void block(BlockTree b, int in) {
        for (StatementTree s : b.getStatements()) statement(s, in + indent);
    }

    /**
     * The breaks of a statement that starts at column {@code in}.
     */
    private void statement(StatementTree t, int in) {
        if (known(t)) in(first(t), in, () -> breaks(t, in));
    }

    private void breaks(StatementTree t, int in) {
        int i = first(t), j = last(t);
        switch (t) {
            case ExpressionStatementTree e -> alone(e.getExpression(), i, j, in);
            case ReturnTree r -> alone(r.getExpression(), i, j, in);
            case ThrowTree r -> alone(r.getExpression(), i, j, in);
            case YieldTree y -> alone(y.getValue(), i, j, in);
            case AssertTree a -> {
                if (!join(i, j)) inside(a);
                else if (a.getDetail() == null) expression(a.getCondition(), in + 7, in, 1);
                else {
                    int colon = first(a.getDetail()) - 1;
                    int next = in + continuation, at = in + flat(i, colon) + 1;
                    expression(a.getCondition(), in + 7, in, 0);
                    if (isWritten(colon) || in + flat(i, j) > width) {
                        line(colon, next);
                        expression(a.getDetail(), next + 2, next, 1);
                    } else expression(a.getDetail(), at, in, 1);
                }
            }
            case VariableTree v -> variable(v, in);
            case ClassTree c -> type(c, in);
            case BlockTree b -> block(b, in);
            case IfTree f -> {
                condition(f.getCondition(), i, in);
                body(f.getThenStatement(), i, in);
                StatementTree other = f.getElseStatement();
                if (other instanceof IfTree x && lines[first(x)] == 0) otherwise(x, first(x) - 1, in);
                else body(other, other == null ? -1 : first(other) - 1, in);
            }
            case WhileLoopTree w -> {
                condition(w.getCondition(), i, in);
                body(w.getStatement(), i, in);
            }
            case DoWhileLoopTree w -> {
                body(w.getStatement(), i, in);
                condition(w.getCondition(), first(w.getCondition()) - 1, in);
            }
            case ForLoopTree f -> {
                header(i, f.getStatement(), f, in);
                body(f.getStatement(), i, in);
            }
            case EnhancedForLoopTree f -> {
                int close = first(f.getStatement()) - 1;
                int from = first(f.getExpression());
                if (from > 0 && close > from && join(i, close)) {
                    int at = in + flat(i, from - 1) + 1;
                    if (isWritten(from - 1)) {
                        at = in + continuation;
                        line(from, at);
                    }
                    expression(f.getExpression(), at, in, 3);
                }
                body(f.getStatement(), i, in);
            }
            case SynchronizedTree s -> {
                condition(s.getExpression(), i, in);
                block(s.getBlock(), in);
            }
            case SwitchTree s -> {
                condition(s.getExpression(), i, in);
                cases(s.getCases(), in);
            }
            case TryTree r -> {
                resources(r, i, in);
                block(r.getBlock(), in);
                for (CatchTree c : r.getCatches()) block(c.getBlock(), in);
                if (r.getFinallyBlock() != null) block(r.getFinallyBlock(), in);
            }
            case LabeledStatementTree l -> statement(l.getStatement(), in);
            default -> inside(t);
        }
    }

    private void otherwise(IfTree f, int from, int in) {
        condition(f.getCondition(), from, in);
        body(f.getThenStatement(), first(f), in);
        StatementTree other = f.getElseStatement();
        if (other instanceof IfTree x && lines[first(x)] == 0) otherwise(x, first(x) - 1, in);
        else body(other, other == null ? -1 : first(other) - 1, in);
    }

    /**
     * The breaks of {@code e}, all of the statement from token {@code i} to {@code j} but a keyword and the {@code ;}.
     */
    private void alone(ExpressionTree e, int i, int j, int in) {
        if (e == null || !known(e)) return;
        if (!join(i, j)) {
            inside(e);
            return;
        }
        int from = first(e);
        expression(e, in + (from > i ? flat(i, from - 1) + space(from) : 0), in, 1);
    }

    private void body(StatementTree b, int from, int in) {
        if (b == null || !known(b)) return;
        if (b instanceof BlockTree block) {
            block(block, in);
            return;
        }
        int i = first(b);
        boolean comment = toks.get(i - 1).comment();
        if (!comment && isShort(b)) {
            boolean oneLine = true;
            for (int k = i - 1; k > from; k--) oneLine &= lines[k] == 0;
            if (oneLine && written[i] == 0 && in + flat(from, last(b)) <= width && !keeps(b)) {
                if (join(i, last(b))) lines[i] = 0;
                return;
            }
            if (oneLine && written[i] == 0 && staysAfter(b, from, in)) return;
        }
        if (!comment
                && b instanceof IfTree f
                && f.getElseStatement() == null
                && written[i] == 0
                && isOneLine(from, b, in))
            return;
        if (!comment && b instanceof SwitchTree s && follows(s, from, in)) {
            cases(s.getCases(), in);
            return;
        }
        if (!comment && written[i] == 0 && follows(b, from, in)) {
            statement(b, in);
            return;
        }
        lines[i] = Math.max(1, lines[i]);
        statement(b, in + indent);
    }

    /**
     * Whether {@code b}, a {@code try}, a loop or a {@code synchronized} with a block, fits up to its <code>{</code> on the line of the
     * {@code if}, {@code else} or loop at token {@code from}. If so, it is put there.
     */
    private boolean follows(StatementTree b, int from, int in) {
        StatementTree body = switch (b) {
            case TryTree t -> t.getBlock();
            case ForLoopTree f -> f.getStatement();
            case EnhancedForLoopTree f -> f.getStatement();
            case WhileLoopTree w -> w.getStatement();
            case SynchronizedTree y -> y.getBlock();
            default -> null;
        };
        return body instanceof BlockTree block && known(block) && follows(from, first(b), first(block), in);
    }

    /**
     * Whether {@code s} starts on the line of the {@code if}, {@code else} or loop at token {@code from}, wherever the code has
     * it: if that line fits up to its <code>{</code>. If so, it is put there.
     */
    private boolean follows(SwitchTree s, int from, int in) {
        return follows(from, first(s), last(s.getExpression()) + 1, in);
    }

    private boolean follows(int from, int start, int open, int in) {
        for (int k = from + 1; k < start; k++)
            if (lines[k] > 0) return false;
        int prefix = toks.get(from).word("else") && from > 0 && toks.get(from - 1).op("}") && lines[from] == 0 ? 2 : 0;
        return toks.get(open).op("{")
                && !keeps(from, open)
                && in + prefix + flat(from, open - 1) + 2 <= width
                && join(from, open);
    }

    /**
     * Whether {@code b} fits on the line of the loop or {@code if} at token {@code from}, where the code has it; if so, it is
     * put there.
     */
    private boolean isOneLine(int from, StatementTree b, int in) {
        if (in + flat(from, last(b)) > width || isWrittenBelow(from, last(b))) return false;
        return join(from + 1, last(b));
    }

    private boolean isWrittenBelow(int i, int j) {
        for (int k = i + 1; k <= j; k++)
            if (written[k] > 0) return true;
        return false;
    }

    /**
     * The breaks of {@code b}, written on the line of the {@code if}, {@code else} or loop at token {@code from} and going on
     * below it; false, and nothing is changed, if it starts a line instead.
     */
    private boolean staysAfter(StatementTree b, int from, int in) {
        ExpressionTree e = switch (b) {
            case ExpressionStatementTree s -> s.getExpression();
            case ReturnTree r -> r.getExpression();
            case ThrowTree t -> t.getExpression();
            case YieldTree y -> y.getValue();
            default -> null;
        };
        int i = first(b);
        if (e == null || !known(e) || flat(e) < NEVER && !isBroken(e)) return false;
        int prefix = toks.get(from).word("else") ? 2 : 0;
        int column = end(from, first(e) - 1, in + prefix, in) + space(first(e));
        int k = first(e);
        while (k < last(e) && written[k + 1] == 0 && solid[k + 2] == solid[k + 1]) k++;
        if (column + flat(first(e), k) + 2 > width || !join(i, last(b))) return false;
        expression(e, column, in, 1);
        return true;
    }

    private static boolean isShort(StatementTree b) {
        return b instanceof ExpressionStatementTree
                || b instanceof ReturnTree
                || b instanceof ThrowTree
                || b instanceof YieldTree
                || b.getKind() == Tree.Kind.BREAK
                || b.getKind() == Tree.Kind.CONTINUE
                || b.getKind() == Tree.Kind.EMPTY_STATEMENT;
    }

    private void condition(ExpressionTree c, int from, int in) {
        if (!known(c)) return;
        ExpressionTree e = c instanceof ParenthesizedTree p ? p.getExpression() : c;
        if (join(from, last(c)) && known(e)) {
            int prefix = toks.get(from).word("else") ? 2 : 0;
            expression(e, in + prefix + flat(from, first(e) - 1), in, 3);
        } else inside(c);
    }

    private void header(int i, StatementTree body, ForLoopTree f, int in) {
        int close = first(body) - 1;
        while (close > i && toks.get(close).comment()) close--;
        if (close <= i || !join(i, close)) return;
        ExpressionTree condition = f.getCondition();
        if (condition != null && !known(condition)) condition = null;
        Tree update = f.getUpdate().isEmpty() || !known(f.getUpdate().getFirst()) ? null : f.getUpdate().getFirst();
        boolean tooLong = in + flat(i, close) + 2 > width;
        boolean kept = condition != null && written[first(condition)] > 0
                || update != null && written[first(update)] > 0;
        int column = in + flat(i, next(i, "("));
        for (Tree part : Arrays.asList(condition, update))
            if (part != null && (kept ? written[first(part)] > 0 : tooLong)) line(first(part), column);
        if (condition == null) return;
        int start = first(condition);
        boolean own = lines[start] > 0;
        expression(condition, own ? column : in + flat(i, start - 1) + 1, own ? column : in, 1);
    }

    private void resources(TryTree t, int i, int in) {
        if (t.getResources().isEmpty()) return;
        int open = first(t.getBlock());
        if (open <= i || !join(i, open)) {
            for (Tree r : t.getResources()) inside(r);
            return;
        }
        List<? extends Tree> all = t.getResources();
        boolean kept = isListed(all), tooLong = in + flat(i, open - 1) + 2 > width, several = all.size() > 1;
        if (!kept && !tooLong && !keeps(i, open)) return;
        int paren = next(i, "(");
        boolean below = written[first(all.getFirst())] > 0;
        int column = below ? in + continuation : in + flat(i, paren), at = column;
        for (Tree r : all) {
            if (!known(r)) continue;
            int start = first(r), rest = r == all.getLast() && !below ? 3 : 1;
            if (r == all.getFirst() ? below : written[start] > 0 || !kept && tooLong || at + flat(r) + rest > width) {
                line(start, column);
                at = column;
            }
            int base = several || below ? column : in;
            if (r instanceof VariableTree v) value(v, start, at, base, rest);
            else if (r instanceof ExpressionTree e) expression(e, at, base, rest);
            at = end(start, last(r), at, base) + 2;
        }
        if (below) line(syn.match[paren], in);
    }

    private void variable(VariableTree v, int in) {
        annotations(v.getModifiers(), in);
        int start = afterAnnotations(v.getModifiers(), first(v));
        if (declared.contains(start)) return;
        int end = last(v);
        boolean several = !toks.get(end).op(";") || start > 0 && toks.get(start - 1).op(",");
        if (several && start > 0 && !toks.get(start - 1).op(",") && variables(start, end, in)) return;
        if (several || !join(start, end)) {
            inside(v.getInitializer());
            return;
        }
        int at = lines[start] > 0 || start == first(v) ? in : in + flat(first(v), start - 1) + 1;
        value(v, start, at, in, 1);
    }

    /**
     * The breaks of {@code int a = 1, b = 2;} from its token {@code start}, whose first variable ends at {@code end}: one per
     * line if they do not fit on one. False if they stay as written.
     */
    private boolean variables(int start, int end, int in) {
        List<Integer> firsts = new ArrayList<>();
        int k = end;
        while (k < toks.size() && !toks.get(k).op(";")) {
            if (toks.get(k).op("<") || toks.get(k).op("{") || toks.get(k).op("->")) return false;
            if (toks.get(k).op(",")) firsts.add(k + 1);
            k = toks.get(k).op("(") || toks.get(k).op("[") ? syn.match[k] + 1 : k + 1;
            if (k == 0) return false;
        }
        if (k >= toks.size() || flat(start, k) >= NEVER || !join(start, k)) return false;
        declared.add(start);
        boolean tooLong = in + flat(start, k) > width;
        for (int f : firsts)
            if (tooLong || written[f] > 0) line(f, in + continuation);
        return true;
    }

    private void value(VariableTree v, int start, int at, int in, int rest) {
        ExpressionTree e = v.getInitializer();
        if (e == null || !known(e) || first(e) <= start) return;
        assigned(e, at + flat(start, first(e) - 1) + 1, in, rest);
    }

    /**
     * A value after a {@code =} that ends at {@code column - 1}: on the same line, wherever the code has it, and on the next
     * only if not even its first part fits. A single call whose arguments fit on the next line has them there.
     */
    private void assigned(ExpressionTree e, int column, int in, int rest) {
        boolean tooLong = column + flat(e) + rest > width;
        int open = tooLong && !isBroken(e) ? argumentsOf(e) : -1;
        if (open >= 0
                && column + flat(first(e), open) <= width
                && in + continuation + flat(open + 1, syn.match[open] - 1) <= width) {
            line(open + 1, in + continuation);
            line(syn.match[open], in);
            return;
        }
        if (tooLong && column + start(e, rest) > width) {
            line(first(e), in + continuation);
            expression(e, in + continuation, in + continuation, rest);
        } else expression(e, column, in, rest);
    }

    /**
     * The <code>(</code> of the arguments of {@code e}, if it is a {@code new} or a call that is not part of a chain and has
     * any, none of which ends in a block, else -1.
     */
    private int argumentsOf(ExpressionTree e) {
        return switch (e) {
            case NewClassTree n
                    when n.getClassBody() == null && hasPlain(n.getArguments()) && known(n.getIdentifier()) ->
                    next(last(n.getIdentifier()), "(");
            case MethodInvocationTree m when hasPlain(m.getArguments()) && chain(m).calls.isEmpty() -> open(m);
            default -> -1;
        };
    }

    private static boolean hasPlain(List<? extends ExpressionTree> arguments) {
        return !arguments.isEmpty() && arguments.stream().noneMatch(Breaks::isBlock);
    }

    /**
     * Whether the code has {@code e} on several lines, apart from the lines of its blocks.
     */
    private boolean isBroken(ExpressionTree e) {
        for (int k = first(e) + 1; k <= last(e); k++) {
            if (written[k] > 0) return true;
            if (toks.get(k).op("{") && syn.match[k] > k) k = syn.match[k];
        }
        return false;
    }

    /**
     * How wide the first line of a value that does not fit on one is at least: as {@link #head}, but a chain of calls can also
     * be broken before the first of them that can start a line.
     */
    private int start(ExpressionTree e, int rest) {
        return switch (e) {
            case ParenthesizedTree p -> 1 + start(p.getExpression(), rest + 1);
            case TypeCastTree c -> flat(first(c), first(c.getExpression()) - 1) + 1 + start(c.getExpression(), rest);
            case UnaryTree u when first(u) < first(u.getExpression()) ->
                    flat(first(u), first(u.getExpression()) - 1) + start(u.getExpression(), rest);
            case ConditionalExpressionTree c -> start(c.getCondition(), 0);
            case BinaryTree b when operands(b).getFirst().tree != null -> start(operands(b).getFirst().tree, 0);
            case MethodInvocationTree m -> {
                Chain c = chain(m);
                int head = head(m, rest);
                yield c.phrase || c.calls.isEmpty() ? head : Math.min(head, flat(first(m), c.calls.getFirst().dot - 1));
            }
            default -> head(e, rest);
        };
    }

    /**
     * How wide the first line of {@code e} is at least.
     */
    private int head(ExpressionTree e, int rest) {
        return switch (e) {
            case MethodInvocationTree m -> {
                Chain c = chain(m);
                List<Call> all = c.all();
                int root = all.isEmpty() || isName(c.root) ? 0 : head(c.root, 0);
                if (!all.isEmpty() && root < flat(c.root) && !isName(c.root)) yield root;
                if (all.isEmpty()) yield m.getArguments().isEmpty() ? flat(m) + rest : flat(first(m), open(m));
                for (Call s : all) {
                    if (written[s.dot] > 0) yield flat(first(m), s.dot - 1);
                    if (!s.arguments.isEmpty()) yield flat(first(m), s.open);
                }
                yield flat(m) + rest;
            }
            case NewClassTree n -> {
                int open = next(last(n.getIdentifier()) < 0 ? first(n) : last(n.getIdentifier()), "(");
                boolean whole = open < 0 || n.getArguments().isEmpty() && n.getClassBody() == null;
                yield whole ? flat(n) + rest : flat(first(n), open);
            }
            case NewArrayTree n when n.getInitializers() != null -> {
                int open = next(first(n), "{");
                yield open < 0 ? flat(n) : flat(first(n), open - 1) + 2;
            }
            case BinaryTree b -> {
                Operand o = operands(b).getFirst();
                yield o.tree == null ? flat(o.from, o.to) : head(o.tree, 0);
            }
            case LiteralTree l when isJoined(l) -> flat(first(l), first(l));
            case UnaryTree u when first(u) < first(u.getExpression()) ->
                    flat(first(u), first(u.getExpression()) - 1) + head(u.getExpression(), rest);
            case MemberSelectTree s when !isName(s) -> head(s.getExpression(), 0);
            case ConditionalExpressionTree c -> head(c.getCondition(), 0);
            case ParenthesizedTree p -> 1 + head(p.getExpression(), rest + 1);
            case TypeCastTree c -> flat(first(c), first(c.getExpression()) - 1) + 1 + head(c.getExpression(), rest);
            case LambdaExpressionTree l -> flat(first(l), first(l.getBody()) - 1) + 1
                    + (!(l.getBody() instanceof ExpressionTree x) ? 1 : written[first(x)] > 0 ? 0 : head(x, rest));
            case SwitchExpressionTree s -> flat(s.getExpression()) + 9;
            default -> first(e) == last(e) && toks.get(first(e)).kind() == Tokens.Kind.TEXT_BLOCK ? 3 : flat(e) + rest;
        };
    }

    /**
     * The breaks of what is inside {@code t}, whose own lines stay as they are: the statements of its blocks.
     */
    private void inside(Tree t) {
        if (t == null) return;
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitLambdaExpression(LambdaExpressionTree l, Void v) {
                if (!(l.getBody() instanceof BlockTree b)) return super.visitLambdaExpression(l, v);
                block(b, written(first(b)));
                return null;
            }

            @Override
            public Void visitNewClass(NewClassTree n, Void v) {
                scan(n.getEnclosingExpression(), v);
                scan(n.getArguments(), v);
                if (n.getClassBody() != null) members(n.getClassBody(), written(last(n)));
                return null;
            }

            @Override
            public Void visitSwitchExpression(SwitchExpressionTree s, Void v) {
                cases(s.getCases(), written(last(s)));
                return null;
            }
        }.scan(t, null);
    }

    private int written(int i) {
        asWritten.add(i);
        return lineIndent(i);
    }

    /**
     * The indent, as written, of the line token {@code i} is on.
     */
    int lineIndent(int i) {
        int at = toks.get(i).start();
        String text = ctx.source();
        int k = text.lastIndexOf('\n', at - 1) + 1, n = 0;
        while (k < at && Character.isWhitespace(text.charAt(k))) {
            n += text.charAt(k++) == '\t' ? indent : 1;
        }
        return n;
    }

    private void cases(List<? extends CaseTree> all, int in) {
        for (CaseTree c : all) {
            if (!known(c)) continue;
            if (c.getCaseKind() != CaseTree.CaseKind.RULE) {
                in(first(c), in + indent, () -> label(c, colon(c), in + indent));
                boolean level = !c.getStatements().isEmpty() && c.getStatements().getFirst() instanceof BlockTree;
                for (StatementTree s : c.getStatements()) statement(s, in + (level ? 1 : 2) * indent);
                continue;
            }
            if (known(c.getBody())) in(first(c), in + indent, () -> rule(c, in + indent));
        }
    }

    /**
     * The {@code :} after the labels and the guard of {@code c}, or -1.
     */
    private int colon(CaseTree c) {
        Tree end = c.getGuard() != null ? c.getGuard() : c.getLabels().isEmpty() ? null : c.getLabels().getLast();
        return end == null || !known(end) ? -1 : next(last(end), ":");
    }

    /**
     * The breaks of {@code c} up to the token {@code end}, its {@code ->} or {@code :}: labels fill the lines, and
     * its guard goes on a line of its own if it does not fit after them, wherever the code has it. One that the code has
     * after them, with line breaks in it that make it fit, stays.
     */
    private void label(CaseTree c, int end, int at) {
        int i = first(c), next = at + continuation;
        if (end <= i || !join(i, end)) return;
        int tail = end + 1 < toks.size() && toks.get(end + 1).op("{") ? 2 : 0, column = at + 5;
        boolean tooLong = at + flat(i, end) + tail > width, flows = false;
        for (Tree l : c.getLabels()) {
            if (!known(l)) return;
            int w = flat(l) + 1;
            int rest = l == c.getLabels().getLast() && c.getGuard() == null
                    ? tail + (toks.get(end).op(":") ? 0 : 2)
                    : 0;
            boolean own = written[first(l)] > 0;
            if (l != c.getLabels().getFirst() && (own && !flows || column + w + rest > width)) {
                line(first(l), next);
                flows = !own;
                column = next;
            }
            column += w + 1;
        }
        ExpressionTree guard = c.getGuard();
        if (guard == null || !known(guard)) return;
        int when = first(guard) - 1;
        while (when > i && toks.get(when).op("(")) when--;
        int rest = tail + (toks.get(end).op(":") ? 1 : 3), start = first(guard), k = start;
        while (k < last(guard) && !keeps(k, k + 1)) k++;
        column += flat(when, start - 1);
        int open = tooLong ? lastPattern(guard) : -1;
        if (open > 0) {
            boolean after = column + flat(start, open) <= width;
            int from = after ? at : next;
            boolean opens = after || next + flat(when, open) <= width && next + flat(when, last(guard)) + rest > width;
            if (opens && from + continuation + flat(open + 1, last(guard) - 1) <= width) {
                if (!after) line(when, next);
                line(open + 1, from + continuation);
                line(last(guard), from);
                return;
            }
        }
        boolean stays = written[when] == 0 && k < last(guard) && column + flat(start, k) <= width;
        if (tooLong && !stays) {
            line(when, next);
            expression(guard, next + flat(when, start - 1) + 1, next, rest);
        } else expression(guard, column, at, rest);
    }

    /**
     * The {@code (} of the record pattern that {@code guard} ends with, or -1.
     */
    private int lastPattern(ExpressionTree guard) {
        ExpressionTree e = guard;
        while (e instanceof BinaryTree b) e = b.getRightOperand();
        if (!(e instanceof InstanceOfTree o)
                || !(o.getPattern() instanceof DeconstructionPatternTree p)
                || p.getNestedPatterns().isEmpty())
            return -1;
        return syn.match[last(guard)];
    }

    /**
     * Whether {@code e} is a call whose arguments do not start at {@code column} on, but that fits on the next line.
     */
    private boolean opensBelow(ExpressionTree e, int column, int in) {
        if (!(e instanceof MethodInvocationTree m) || m.getArguments().isEmpty() || isBroken(e)) return false;
        ExpressionTree a = m.getArguments().getFirst();
        return in + continuation + flat(e) + 1 <= width && column + flat(first(e), first(a) - 1) + head(a, 1) > width;
    }

    private void rule(CaseTree c, int at) {
        Tree b = c.getBody();
        int i = first(c), from = first(b);
        if (b instanceof BlockTree block) {
            label(c, from - 1, at);
            block(block, at);
            return;
        }
        boolean joined = join(i, last(c));
        ExpressionTree e = switch (b) {
            case ExpressionStatementTree s -> s.getExpression();
            case ExpressionTree x -> x;
            default -> null;
        };
        if (!joined) inside(b);
        else if (e == null) {
            label(c, from - 1, at);
            statement((StatementTree) b, at);
        } else {
            label(c, from - 1, at);
            int column = end(i, from - 1, at, at) + 1;
            if (column + flat(from, last(c)) > width
                    && (written[from] > 0 || column + head(e, 1) > width || opensBelow(e, column, at))) {
                line(from, at + continuation);
                expression(e, at + continuation, at + continuation, 1);
            } else expression(e, column, at, 1);
        }
    }

    /**
     * The breaks of {@code e}, which starts at {@code column} of a line that is indented by {@code in} and is followed on its
     * last line by {@code rest} characters.
     */
    private void expression(ExpressionTree e, int column, int in, int rest) {
        if (!known(e)) return;
        if (column + flat(e) + rest <= width && !keeps(e)) return;
        switch (e) {
            case ParenthesizedTree p -> expression(p.getExpression(), column + 1, in, rest + 1);
            case BinaryTree b -> binary(operands(b), level(b) <= 2, column, in, rest);
            case LiteralTree l when isJoined(l) -> binary(operands(l), false, column, in, rest);
            case ConditionalExpressionTree c -> conditional(c, column, in, rest);
            case MethodInvocationTree m -> calls(m, column, in, rest);
            case MemberSelectTree s -> expression(
                    s.getExpression(),
                    column,
                    in,
                    rest + flat(last(s.getExpression()) + 1, last(s))
            );
            case ArrayAccessTree a -> expression(
                    a.getExpression(),
                    column,
                    in,
                    rest + flat(last(a.getExpression()) + 1, last(a))
            );
            case NewClassTree n -> created(n, column, in, rest);
            case NewArrayTree n -> array(n, column, in, rest);
            case LambdaExpressionTree l -> lambda(l, column, in, rest);
            case SwitchExpressionTree s -> {
                condition(s.getExpression(), first(s), column);
                cases(s.getCases(), in);
            }
            case AssignmentTree a -> assigned(
                    a.getExpression(),
                    column + flat(first(a), first(a.getExpression()) - 1) + 1,
                    in,
                    rest
            );
            case CompoundAssignmentTree a -> assigned(
                    a.getExpression(),
                    column + flat(first(a), first(a.getExpression()) - 1) + 1,
                    in,
                    rest
            );
            case TypeCastTree c -> expression(
                    c.getExpression(),
                    column + flat(first(c), first(c.getExpression()) - 1) + 1,
                    in,
                    rest
            );
            case UnaryTree u -> expression(
                    u.getExpression(),
                    column + Math.max(0, first(u.getExpression()) - first(u)),
                    in,
                    rest
            );
            case InstanceOfTree o -> expression(
                    o.getExpression(),
                    column,
                    in,
                    rest + flat(last(o.getExpression()) + 1, last(o)) + 1
            );
            case MemberReferenceTree r -> expression(
                    r.getQualifierExpression(),
                    column,
                    in,
                    rest + flat(last(r.getQualifierExpression()) + 1, last(r))
            );
            case AnnotationTree a -> annotation(a, column);
            default -> {
            }
        }
    }

    /**
     * An operand from token {@code from} to {@code to}; javac makes one literal of {@code "a" + "b"}, whose parts have no
     * {@code tree}.
     */
    private record Operand(int from, int to, ExpressionTree tree) {
    }

    private List<Operand> operands(BinaryTree b) {
        List<Operand> out = new ArrayList<>();
        ExpressionTree e = b;
        int level = level(b);
        while (e instanceof BinaryTree x && level(x) == level) {
            out.addAll(0, operands(x.getRightOperand()));
            e = x.getLeftOperand();
        }
        out.addAll(0, operands(e));
        return out;
    }

    private List<Operand> operands(ExpressionTree e) {
        if (!isJoined(e)) return List.of(new Operand(first(e), last(e), e));
        List<Operand> out = new ArrayList<>();
        for (int k = first(e); k <= last(e); k++) {
            if (!toks.get(k).op("+") && !toks.get(k).comment()) out.add(new Operand(k, k, null));
        }
        return out;
    }

    /**
     * True for a literal that is written as several, with a {@code +} between them.
     */
    private boolean isJoined(ExpressionTree e) {
        if (!(e instanceof LiteralTree) || !known(e) || last(e) == first(e)) return false;
        for (int k = first(e); k <= last(e); k++)
            if (toks.get(k).op("(")) return false;
        return toks.get(first(e) + 1).op("+");
    }

    private static int level(BinaryTree b) {
        return switch (b.getKind()) {
            case CONDITIONAL_OR -> 1;
            case CONDITIONAL_AND -> 2;
            case OR -> 3;
            case XOR -> 4;
            case AND -> 5;
            case EQUAL_TO, NOT_EQUAL_TO -> 6;
            case LESS_THAN, LESS_THAN_EQUAL, GREATER_THAN, GREATER_THAN_EQUAL -> 7;
            case LEFT_SHIFT, RIGHT_SHIFT, UNSIGNED_RIGHT_SHIFT -> 8;
            case PLUS, MINUS -> 9;
            default -> 10;
        };
    }

    private void binary(List<Operand> all, boolean condition, int column, int in, int rest) {
        int next = in + continuation, at = column;
        int[] signs = new int[all.size()];
        boolean kept = false, flows = false;
        for (int k = 1; k < all.size(); k++) {
            signs[k] = signBefore(all, k);
            kept |= isWritten(signs[k]);
        }
        boolean every = condition
                && column + flat(all.getFirst().from, all.getLast().to) + rest > width
                && !opensSwitch(all, column);
        for (int k = 0; k < all.size(); k++) {
            Operand e = all.get(k);
            int after = k == all.size() - 1 ? rest : 0;
            if (k == 0) {
                operand(e, at, in, after);
                at = end(e.from, e.to, at, in);
                continue;
            }
            int sign = signs[k];
            int w = flat(sign, e.from - 1) + 1, flat = flat(e.from, e.to);
            boolean own = isWritten(sign);
            boolean breaks = kept ? own && !flows : every || splitsLabel(all, k, at + 1 + w, next + w);
            boolean fits = at + 1 + w + flat + after <= width;
            boolean opens = (flat >= NEVER || kept && e.tree != null && isBroken(e.tree))
                    && at + 1 + w + (e.tree == null ? flat : head(e.tree, 0)) <= width;
            if (!breaks && (fits || opens)) {
                operand(e, at + 1 + w, in, after);
                at = end(e.from, e.to, at + 1 + w, in);
            } else {
                line(sign, next);
                flows = kept && !own;
                operand(e, next + w, next, after);
                at = end(e.from, e.to, next + w, next);
            }
        }
    }

    /**
     * Whether {@code all} ends in a {@code switch} and fits on the line up to its <code>{</code>.
     */
    private boolean opensSwitch(List<Operand> all, int column) {
        ExpressionTree last = all.getLast().tree;
        while (last instanceof BinaryTree b) last = b.getRightOperand();
        if (!(last instanceof SwitchExpressionTree s)) return false;
        return column + flat(all.getFirst().from, first(s) - 1) + 1 + head(s, 0) <= width;
    }

    /**
     * The operator before the operand {@code k}.
     */
    private int signBefore(List<Operand> all, int k) {
        int sign = all.get(k - 1).to + 1;
        while (sign < all.get(k).from && toks.get(sign).op(")")) sign++;
        return sign;
    }

    /**
     * Whether the text {@code k} would be the last on its line and what it introduces, as in {@code ", name=" + name}, the
     * first on the next, where both fit on the next line.
     */
    private boolean splitsLabel(List<Operand> all, int k, int column, int next) {
        if (k + 1 >= all.size() || !isText(all.get(k).from) || isText(all.get(k + 1).from)) return false;
        int both = flat(all.get(k).from, all.get(k + 1).to);
        return column + both > width && next + both <= width;
    }

    private void operand(Operand e, int column, int in, int rest) {
        if (e.tree != null) expression(e.tree, column, in, rest);
    }

    private boolean isText(int k) {
        return toks.get(k).kind() == Tokens.Kind.STRING;
    }

    /**
     * The column {@code e} ends at, which starts at {@code column}, once its breaks are set.
     */
    private int end(ExpressionTree e, int column, int in) {
        return end(first(e), last(e), column, in);
    }

    private int end(int i, int j, int column, int in) {
        int k = lineOf(j), text = textBlock(Math.max(i, k), j);
        if (text >= 0) {
            String block = toks.get(text).text();
            int last = block.substring(block.lastIndexOf('\n') + 1).strip().length();
            return startOf(k, in) + continuation + last + (text == j ? 0 : before[j + 1] - before[text + 1]);
        }
        if (k <= i) return flat(i, j) >= NEVER ? width : column + flat(i, j);
        int w = flat(k, j);
        return w >= NEVER ? width : startOf(k, in) + w;
    }

    /**
     * The first token from {@code i} to {@code j} after which no other goes on over several lines, if that is a text block,
     * else -1.
     */
    private int textBlock(int i, int j) {
        int k = j;
        while (k >= i && solid[k + 1] == solid[k]) k--;
        return k >= i && toks.get(k).kind() == Tokens.Kind.TEXT_BLOCK ? k : -1;
    }

    /**
     * The first token of the line token {@code k} is on.
     */
    private int lineOf(int k) {
        int i = k;
        while (i > unit && lines[i] == 0) i--;
        return i;
    }

    /**
     * The column that token {@code k}, which starts a line of the statement at {@link #unit}, starts at.
     */
    private int startOf(int k, int in) {
        if (k == unit) return unitColumn;
        if (from[k] == unit) return unitColumn + by[k];
        boolean closes = (toks.get(k).op("}") || toks.get(k).op(")")) && syn.match[k] >= unit && syn.match[k] < k;
        return closes ? startOf(lineOf(syn.match[k]), in) : in + continuation;
    }

    /**
     * Whether the condition and the first value of {@code c}, which follows the {@code :} of another, fit on its line, so that
     * its own {@code :} lines up with that one; else both of its values are further in.
     */
    private boolean follows(ConditionalExpressionTree c, int column) {
        ExpressionTree yes = c.getTrueExpression();
        return known(yes)
                && !isWritten(first(yes) - 1)
                && column + flat(first(c), last(yes)) <= width;
    }

    private void conditional(ConditionalExpressionTree c, int column, int in, int rest) {
        conditional(c, column, in, rest, false);
    }

    private void conditional(ConditionalExpressionTree c, int column, int in, int rest, boolean chained) {
        int next = in + continuation;
        boolean tooLong = column + flat(c) + rest > width;
        expression(c.getCondition(), column, in, 0);
        ExpressionTree yes = c.getTrueExpression(), no = c.getFalseExpression();
        if (!known(yes) || !known(no)) return;
        int question = first(yes) - 1, colon = first(no) - 1;
        boolean atColon = isWritten(colon);
        int at = end(c.getCondition(), column, in) + 3, from = in;
        if (isWritten(question) || tooLong && !((atColon || chained) && at + flat(yes) <= width)) {
            line(question, next);
            at = next + 2;
            from = next;
        }
        expression(yes, at, from, 0);
        at = end(yes, at, from) + 3;
        if (atColon || tooLong || chained) {
            line(colon, next);
            at = next + 2;
            from = next;
        }
        boolean chain = from == next && lines[colon] > 0 && no instanceof ConditionalExpressionTree;
        boolean listed = chained
                || at + flat(no) + rest > width
                || keeps(no)
                || no instanceof ConditionalExpressionTree other
                        && other.getFalseExpression() instanceof ConditionalExpressionTree;
        if (chain && listed && follows((ConditionalExpressionTree) no, at))
            conditional((ConditionalExpressionTree) no, at, in, rest, true);
        else expression(no, at, from, rest);
    }

    /**
     * A call after a dot: the {@code .}, the name, and the arguments' <code>(</code>.
     */
    private record Call(int dot, int name, int open, List<? extends ExpressionTree> arguments) {
    }

    /**
     * {@code calls}: those that can start a line; the {@code head} before them ends right before the first one's dot.
     */
    private record Chain(ExpressionTree root, List<Call> start, List<Call> calls, boolean phrase) {
        List<Call> all() {
            return Stream.concat(start.stream(), calls.stream()).toList();
        }
    }

    private Chain chain(MethodInvocationTree m) {
        List<Call> all = new ArrayList<>();
        ExpressionTree e = m;
        int dot = -1;
        while (true) {
            if (e instanceof MethodInvocationTree call
                    && call.getMethodSelect() instanceof MemberSelectTree s
                    && known(s)) {
                int open = open(call);
                dot = dotAfter(s.getExpression());
                if (open < 0 || dot < 0) break;
                all.addFirst(new Call(dot, last(s), open, call.getArguments()));
                e = s.getExpression();
            } else if (e instanceof MemberSelectTree s && known(s) && !isName(s) && !all.isEmpty()) {
                dot = dotAfter(s.getExpression());
                if (dot < 0) break;
                Call c = all.removeFirst();
                all.addFirst(new Call(dot, c.name, c.open, c.arguments));
                e = s.getExpression();
            } else if (e instanceof ArrayAccessTree a
                    && !all.isEmpty()
                    && a.getExpression() instanceof MethodInvocationTree) {
                e = a.getExpression();
            } else break;
        }
        boolean phrase = e instanceof IdentifierTree
                && !all.isEmpty()
                && toks.get(all.getLast().name).word("log")
                && all.stream().allMatch(c -> FLOGGER.contains(toks.get(c.name).text()));
        int start = isName(e) && !all.isEmpty() ? 1 : 0;
        for (int k = 0; k < all.size() && all.get(k).arguments.isEmpty(); k++) {
            if (isStream(all.get(k))) start = k + 1;
        }
        return new Chain(e, all.subList(0, start), all.subList(start, all.size()), phrase);
    }

    private boolean isStream(Call c) {
        return c.arguments.isEmpty() && STREAMS.contains(toks.get(c.name).text());
    }

    private int open(MethodInvocationTree call) {
        int close = last(call);
        return close >= 0 && toks.get(close).op(")") ? syn.match[close] : -1;
    }

    private int dotAfter(ExpressionTree e) {
        int k = last(e);
        if (k < 0) return -1;
        k++;
        while (k < toks.size() && toks.get(k).comment()) k++;
        return k < toks.size() && toks.get(k).op(".") ? k : -1;
    }

    private static boolean isName(ExpressionTree e) {
        return e instanceof IdentifierTree || e instanceof MemberSelectTree s && isName(s.getExpression());
    }

    private boolean isWritten(Chain c) {
        return c.all().stream().anyMatch(s -> written[s.dot] > 0);
    }

    /**
     * Whether a chain with a block in it can stay on the line up to that block, and go on after it.
     */
    private boolean flows(Chain c, int column, int in) {
        if (flat(c.root) >= NEVER) return false;
        int at = column + flat(c.root);
        boolean block = false;
        if (closesBelow(c.root)) {
            if (column + head(c.root, 0) > width) return false;
            at = in + 1;
            block = true;
        }
        for (Call s : c.all()) {
            int w = flat(s.dot, syn.match[s.open]);
            if (w >= NEVER) {
                if (!opensAt(s, at + flat(s.dot, s.open))) return false;
                at = in + 2;
                block = true;
            } else if (closesBelow(s.arguments)) {
                if (at + flat(s.dot, s.open) > width) return false;
                at = in + 1;
                block = true;
            } else at += w;
            if (at > width) return false;
        }
        return block;
    }

    /**
     * Whether the code starts a line with the first argument of {@code e}, a {@code new} or a call that is not part of a chain, or of
     * its last argument, so that a line starts with its <code>)</code>.
     */
    private boolean closesBelow(ExpressionTree e) {
        return switch (e) {
            case NewClassTree n -> n.getClassBody() == null && closesBelow(n.getArguments());
            case MethodInvocationTree m -> chain(m).calls.isEmpty() && closesBelow(m.getArguments());
            default -> false;
        };
    }

    private boolean closesBelow(List<? extends ExpressionTree> arguments) {
        return !arguments.isEmpty()
                && (written[first(arguments.getFirst())] > 0 || closesBelow(arguments.getLast()));
    }

    /**
     * The breaks of a chain whose calls start a line where the code has them so, if that is its {@code own}, and where they do
     * not fit otherwise.
     */
    private void keep(Chain c, int column, int in, int rest, boolean own) {
        int next = in + continuation, from = in;
        expression(c.root, column, in, 0);
        int at = end(c.root, column, in);
        List<Call> all = c.all();
        for (Call s : all) {
            int close = syn.match[s.open], after = s == all.getLast() ? rest : 0;
            int name = flat(s.dot, s.open), w = flat(s.dot, close);
            boolean fits = at + w + after <= width;
            boolean below = !own && !s.arguments.isEmpty() && written[first(s.arguments.getFirst())] > 0;
            boolean opens = below && at + name <= width
                    || !s.arguments.isEmpty()
                            && at + name + head(s.arguments.getFirst(), 1) <= width
                            && (w >= NEVER
                                    || next + w + after > width
                                    || s.arguments.stream().anyMatch(this::isListed));
            if (own && written[s.dot] > 0 || !fits && !opens && !c.start.contains(s)) {
                line(s.dot, next);
                at = next;
                from = next;
            }
            boolean goesOn = all.stream().anyMatch(o -> own && o.dot > s.dot && written[o.dot] > 0);
            int inner = goesOn && !s.arguments.isEmpty() && !isBlock(s.arguments.getLast()) ? next : from;
            arguments(s.arguments, s.open, at + name, inner, after);
            at = end(s.dot, close, at, from);
        }
    }

    /**
     * Whether {@code e} ends in a block whose <code>}</code> lines up with the line {@code e} starts on.
     */
    private static boolean isBlock(ExpressionTree e) {
        return switch (e) {
            case LambdaExpressionTree l -> l.getBody() instanceof BlockTree
                    || l.getBody() instanceof ExpressionTree x && isBlock(x);
            case NewClassTree n -> n.getClassBody() != null;
            case SwitchExpressionTree _ -> true;
            default -> false;
        };
    }

    /**
     * Whether the code starts a line with {@code e} or has one in it.
     */
    private boolean isListed(ExpressionTree e) {
        return written[first(e)] > 0 || isBroken(e);
    }

    private void calls(MethodInvocationTree m, int column, int in, int rest) {
        Chain c = chain(m);
        int i = first(m);
        boolean overflows = false;
        if (!c.phrase && !c.all().isEmpty() && !isWasted(c, column, in, rest)) {
            boolean flows = !isWritten(c) && flows(c, column, in);
            if (flows || isWritten(c) || column + flat(m) + rest <= width) {
                keep(c, column, in, rest, !flows);
                overflows = flows && !c.calls.isEmpty() && c.all().stream().anyMatch(s -> lines[s.dot] > 0);
                if (!overflows) return;
                join(i, last(m));
            }
        }
        if (c.calls.isEmpty() || c.phrase || !overflows && !splits(c, column, in, rest)) {
            int open = open(m);
            if (open < 0) return;
            boolean before = flat(i, open) >= NEVER;
            if (before && m.getMethodSelect() instanceof MemberSelectTree s) {
                expression(s.getExpression(), column, in, 0);
                int at = end(s.getExpression(), column, in);
                arguments(m.getArguments(), open, at + flat(last(s.getExpression()) + 1, open), in, rest);
            } else arguments(m.getArguments(), open, column + flat(i, open), in, rest);
            return;
        }
        int next = in + continuation;
        int at = column;
        if (!isName(c.root)) {
            expression(c.root, column, in, 0);
            at = end(c.root, column, in);
        } else at += flat(c.root);
        for (Call s : c.start) {
            int w = flat(s.dot, s.open);
            arguments(s.arguments, s.open, at + w, next, 0);
            at += flat(s.dot, syn.match[s.open]);
        }
        Call last = c.calls.getLast();
        boolean only = movesWhole(c, next, rest);
        for (Call s : c.calls) {
            int w = flat(s.dot, syn.match[s.open]);
            boolean stays = s != last && (only || isStream(s) && at + w <= width);
            if (!stays) {
                line(s.dot, next);
                at = next;
            }
            arguments(s.arguments, s.open, at + flat(s.dot, s.open), next, s == last ? rest : 0);
            at = end(s.dot, syn.match[s.open], at, next);
        }
    }

    /**
     * Whether the code has a line break before the only call of a chain, and that does not help: its arguments still do not start
     * on that line.
     */
    private boolean isWasted(Chain c, int column, int in, int rest) {
        if (c.calls.size() != 1 || c.start.stream().anyMatch(s -> written[s.dot] > 0)) return false;
        Call only = c.calls.getFirst();
        int before = flat(first(c.root), only.open), next = in + continuation, own = next + flat(only.dot, only.open);
        if (written[only.dot] == 0 || only.arguments.isEmpty() || column + before > width) return false;
        ExpressionTree a = only.arguments.getFirst();
        if (isListed(a)) return false;
        boolean below = only.arguments.size() == 1
                && a instanceof LambdaExpressionTree
                && next + continuation + flat(a) <= width
                && own + flat(a) + 1 + rest > width;
        return below || own + head(a, 1) > width;
    }

    /**
     * Whether the arguments of {@code c} up to the start of the first with a block fit from {@code column} on.
     */
    private boolean opensAt(Call c, int column) {
        for (ExpressionTree a : c.arguments)
            if (written[first(a)] > 0) return true;
            else if (flat(a) >= NEVER) {
                int others = a == c.arguments.getFirst() ? 0 : flat(c.open + 1, first(a) - 1) + 1;
                return column + others + head(a, 1) <= width;
            }
        return true;
    }

    /**
     * Whether a chain that does not fit on the line has each call on a line of its own: not if only the arguments of its last
     * call are too long and the calls before are short, or if there is only one that does not fit on its own line either,
     * unless a lambda can start there.
     */
    private boolean splits(Chain c, int column, int in, int rest) {
        Call last = c.calls.getLast();
        int before = flat(first(c.root), last.open);
        if (before >= NEVER) return c.calls.size() > 1 || flat(c.root) < NEVER;
        if (column + before > width) return true;
        if (last.arguments.isEmpty()) return true;
        int next = in + continuation;
        if (holds(last.arguments)) {
            return !opensAt(last, column + before) && opensAt(last, next + flat(last.dot, last.open));
        }
        if (column + before + head(last.arguments.getFirst(), 1) > width) {
            int own = next + flat(last.dot, last.open);
            return c.calls.size() > 1
                    || next + flat(last.dot, syn.match[last.open]) + rest <= width
                    || last.arguments.getFirst() instanceof LambdaExpressionTree l && own + head(l, 1) <= width
                            && (isBroken(l) || next + flat(l) > width);
        }
        boolean fit = c.calls.stream().allMatch(s -> next + flat(s.dot, syn.match[s.open]) + 1 <= width);
        if (c.calls.stream().filter(s -> !s.arguments.isEmpty()).count() < 2) {
            return movesWhole(c, next, rest)
                    || fit
                            && c.start.stream().anyMatch(s -> !s.arguments.isEmpty())
                            && next + flat(last.dot, syn.match[last.open]) + rest <= width
                            && !keeps(last.open, syn.match[last.open]);
        }
        return fit || c.calls.size() > 2;
    }

    /**
     * Whether the last call of a chain, the only one with arguments, stays whole if it starts a line.
     */
    private boolean movesWhole(Chain c, int next, int rest) {
        Call last = c.calls.getLast();
        int close = syn.match[last.open];
        return !last.arguments.isEmpty()
                && c.all().stream().allMatch(s -> s == last || s.arguments.isEmpty())
                && next + flat(last.dot, close) + rest <= width
                && !keeps(last.open, close);
    }

    private boolean holds(List<? extends ExpressionTree> arguments) {
        return !arguments.isEmpty() && arguments.stream().anyMatch(a -> flat(a) >= NEVER);
    }

    private void created(NewClassTree n, int column, int in, int rest) {
        int type = last(n.getIdentifier());
        int open = type < 0 ? -1 : next(type, "(");
        if (open < 0 || syn.match[open] < 0) return;
        ClassTree body = n.getClassBody();
        int w = column + flat(first(n), open);
        arguments(n.getArguments(), open, w, in, body == null ? rest : 2);
        if (body != null) members(body, in);
    }

    private void array(NewArrayTree n, int column, int in, int rest) {
        if (n.getInitializers() == null || n.getInitializers().isEmpty()) return;
        int open = next(n.getType() == null || !known(n.getType()) ? first(n) : last(n.getType()), "{");
        if (open < 0 || syn.match[open] < 0) return;
        if (lines[open + 1] > 0) {
            for (ExpressionTree e : n.getInitializers())
                if (known(e) && lines[first(e)] > 0) single(e, in + array);
            return;
        }
        if (column + flat(n) + rest <= width) {
            int at = column + flat(first(n), open), from = in;
            for (ExpressionTree e : n.getInitializers()) {
                if (written[first(e)] > 0) {
                    line(first(e), in + array);
                    at = in + array;
                    from = at;
                }
                expression(e, at, from, 1);
                at = end(e, at, from) + 2;
            }
            return;
        }
        line(open + 1, in + array);
        line(syn.match[open], in);
        int at = in + array;
        for (ExpressionTree e : n.getInitializers()) {
            int w = flat(e);
            if (e != n.getInitializers().getFirst() && at + 1 + w + 1 > width) {
                line(first(e), in + array);
                at = in + array;
            }
            if (at + w + 1 > width) expression(e, at, in + array, 1);
            at += Math.min(w, width) + 2;
        }
    }

    /**
     * An element of a table that starts a line: laid out only if the line holds nothing else.
     */
    private void single(ExpressionTree e, int at) {
        int k = last(e) + 1;
        if (k < toks.size() && toks.get(k).op(",")) k++;
        if (k < toks.size() && lines[k] > 0 && join(first(e), last(e))) expression(e, at, at, 1);
    }

    /**
     * Whether the code has a line break before the body {@code e} of {@code l} that stays: not if the body does not fit on the
     * line after it either, or if the line goes on after the lambda.
     */
    private boolean staysBelow(LambdaExpressionTree l, ExpressionTree e, int next, int rest) {
        if (written[first(e)] == 0 || e instanceof SwitchExpressionTree) return false;
        int k = last(l) + 1;
        while (k < toks.size() && toks.get(k).op(")")) k++;
        if (k < toks.size() && written[k] == 0 && (toks.get(k).op(".") || syn.role[k] == Syntax.BIN)) return false;
        return isBroken(e) || next + flat(e) + rest <= width;
    }

    private void lambda(LambdaExpressionTree l, int column, int in, int rest) {
        if (l.getBody() instanceof BlockTree b) block(b, in);
        else if (l.getBody() instanceof ExpressionTree e && known(e)) {
            int at = column + flat(first(l), first(e) - 1) + 1;
            if (staysBelow(l, e, in + continuation, rest) || at + head(e, rest) > width) {
                line(first(e), in + continuation);
                expression(e, in + continuation, in + continuation, rest);
            } else expression(e, at, in, rest);
        }
    }

    /**
     * The breaks of the arguments after the <code>(</code> {@code open}, which ends at {@code column}.
     */
    private void arguments(List<? extends ExpressionTree> all, int open, int column, int in, int rest) {
        int close = syn.match[open];
        if (all.isEmpty() || close < 0 || all.stream().anyMatch(a -> !known(a))) return;
        int w = flat(open + 1, close - 1), next = in + continuation;
        if (column + w + 1 + rest <= width && !keeps(open, close)) return;
        boolean kept = isKept(all, next);
        ExpressionTree stays = kept ? null : staying(all, column, next, rest);
        boolean moves = stays instanceof LambdaExpressionTree
                || stays instanceof NewClassTree
                || stays instanceof BinaryTree
                || stays instanceof ParenthesizedTree
                || stays instanceof LiteralTree
                || stays instanceof MethodInvocationTree;
        if (moves
                && flat(stays) < NEVER
                && !isBroken(stays)
                && (next + w <= width || all.size() > 1 && all.stream().allMatch(a -> next + flat(a) + 1 <= width)))
            stays = null;
        int at = stays == null || stays == all.getFirst() ? column : column + flat(open + 1, first(stays) - 1) + 1;
        if (stays != null
                && (!isFollowed(stays, at, in, close, rest)
                        || startsBelow(stays, at, next)
                        || stays != all.getFirst() && opensOnlyBelow(stays, at, next)))
            stays = null;
        if (stays != null) {
            expression(stays, at, in, stays == all.getLast() ? 1 + rest : flat(last(stays) + 1, close));
            return;
        }
        if (fill(all, open, column, in, rest, kept, false, false)) return;
        ExpressionTree first = all.getFirst();
        boolean below = !isBlock(first) && lineOf(last(first)) > first(first);
        join(open + 1, close - 1);
        fill(all, open, column, in, rest, kept, true, below);
    }

    /**
     * Whether what comes after {@code e}, up to the <code>)</code> {@code close}, fits after a text block in {@code e}.
     */
    private boolean isFollowed(ExpressionTree e, int column, int in, int close, int rest) {
        return last(e) + 1 == close
                || textBlock(first(e), last(e)) < 0
                || end(e, column, in) + flat(last(e) + 1, close) + rest <= width;
    }

    /**
     * Whether the code starts a line with one of {@code all}. It does not count if that is the only one with a block, or the
     * one after it.
     */
    private boolean isKept(List<? extends ExpressionTree> all, int next) {
        boolean block = false, one = all.stream().filter(a -> isOpen(a, next)).count() == 1;
        for (ExpressionTree a : all) {
            boolean opens = one && isOpen(a, next) && opens(a);
            if (written[first(a)] > 0 && !opens && !block) return true;
            block = opens;
        }
        return false;
    }

    /**
     * Whether {@code e} has a block, or is an array that gets lines of its own as it does not fit on a line from {@code next}.
     */
    private boolean isOpen(ExpressionTree e, int next) {
        return flat(e) >= NEVER || e instanceof NewArrayTree && next + flat(e) + 1 > width;
    }

    /**
     * The breaks of arguments that share lines: before those the code starts a line with, if it is {@code kept}, and before
     * those that do not fit. The <code>)</code> is on a line of its own if the first argument starts one, else after the last.
     *
     * <p>An argument on the line of the call that goes on below it is indented further than those that start a line after it,
     * if it is known to be {@code followed} by one. False if that turns out only then. All of them start below the call if it
     * {@code startsNext}.
     */
    private boolean fill(
            List<? extends ExpressionTree> all, int open, int column, int in,
            int rest, boolean kept, boolean followed, boolean startsNext
    ) {
        int close = syn.match[open], next = in + continuation;
        boolean closes = false;
        boolean tooLong = column + flat(open + 1, close) + rest > width;
        boolean pairs = tooLong && all.size() > 2 && all.size() % 2 == 0 && isMap(open);
        int format = kept || !tooLong ? -1 : format(all);
        if (format >= 0 && next + flat(first(all.get(format + 1)), close) + rest > width) format = -1;
        if (!kept && format < 0 && tooLong && fitBelow(all, open, next)) {
            line(open + 1, next);
            line(close, in);
            return true;
        }
        int at = column - 1, from = in;
        boolean broken = false, flows = false, signed = false;
        for (int k = 0; k < all.size(); k++) {
            ExpressionTree a = all.get(k);
            int i = first(a), w = flat(a), after = k < all.size() - 1 ? 1 : closes ? 0 : 1 + rest;
            boolean fits = at + 1 + w + after <= width;
            int below = k == 0 && all.size() == 1 ? 0 : after;
            boolean opens = !startsBelow(a, at + 1, next)
                    && !(k > 0 && at >= next && opensOnlyBelow(a, at + 1, next))
                    && (isText(i) && i == last(a) && k == 0 && next + w + below > width
                            || at + 1 + head(a, after) <= width
                                    && (isBroken(a)
                                            || pairs && k % 2 == 1
                                            || next + w + below > width
                                                    && (k == 0 || k == all.size() - 1 || opens(a))));
            int both = pairs && k % 2 == 0 ? w + 2 + flat(all.get(k + 1)) + 1 : 0;
            boolean pair = at + 1 + both > width && (k > 0 || next + both <= width);
            boolean own = pair
                    || kept
                            && written[i] > 0
                            && !(flows && (fits || opens))
                            && !(pairs && k % 2 == 1 && (fits || opens));
            if (own
                    || startsNext && k == 0
                    || format >= 0 && k == format + 1
                    || followed && broken
                    || signed
                    || !fits && !opens) {
                flows = kept && k > 0 && written[i] == 0;
                if (broken && !followed) return false;
                line(i, next);
                at = next - 1;
                from = next;
                broken = false;
                after = below;
                closes |= k == 0;
            }
            boolean goesOn = kept && all.subList(k + 1, all.size()).stream().anyMatch(o -> written[first(o)] > 0);
            int inner = (goesOn || followed) && from == in && !isBlock(a) ? next : from;
            expression(a, at + 1, inner, after);
            broken |= from == in && (inner == in || followed) && !isBlock(a) && lineOf(last(a)) > i;
            signed = k < all.size() - 1 && (endsInPart(a) || startsNext && k == 0);
            boolean hangs = k == 0 && goesOn && !isBlock(a) && lineOf(last(a)) > i;
            if ((signed || hangs) && from == in && !followed) return false;
            at = end(a, at + 1, inner) + 1;
        }
        if (closes) line(close, in);
        return true;
    }

    /**
     * Whether all of {@code all}, more than one and none with line breaks in the code, fit together on the line after the call.
     */
    private boolean fitBelow(List<? extends ExpressionTree> all, int open, int next) {
        return all.size() > 1
                && all.stream().noneMatch(this::isBroken)
                && next + flat(open + 1, last(all.getLast())) <= width;
    }

    /**
     * Whether the {@code (} {@code open} is that of a {@code Map.of}, whose arguments are keys that each have their value after
     * them.
     */
    private boolean isMap(int open) {
        return open > 2
                && toks.get(open - 1).word("of")
                && toks.get(open - 2).op(".")
                && toks.get(open - 3).word("Map");
    }

    /**
     * Whether the last line of {@code e} starts with a part of it, as the {@code :} of a {@code ? :}, a call of a chain or an
     * argument, so that what follows would read as belonging to that part. Not if {@code e} is a text over several lines.
     */
    private boolean endsInPart(ExpressionTree e) {
        int k = lineOf(last(e));
        return k > first(e)
                && !(e instanceof BinaryTree)
                && !(e instanceof LiteralTree)
                && !toks.get(k).op(")")
                && !toks.get(k).op("}");
    }

    /**
     * Whether the first line of {@code e}, up to a line break before a call of its chain that stays, only fits on a line of
     * its own from {@code next}, and not at {@code column}.
     */
    private boolean startsBelow(ExpressionTree e, int column, int next) {
        int dot = brokenAt(e);
        if (dot < 0 || keeps(first(e), dot - 1)) return false;
        int w = flat(first(e), dot - 1);
        return column + w > width && next + w <= width;
    }

    /**
     * Whether {@code e} is a call with a lambda whose <code>{</code> only fits on the line of {@code e} if that starts at
     * {@code next}, and not at {@code column}.
     */
    private boolean opensOnlyBelow(ExpressionTree e, int column, int next) {
        BlockTree body = e instanceof MethodInvocationTree || e instanceof NewClassTree ? lambdaBlock(e) : null;
        if (body == null) return false;
        int w = flat(first(e), first(body) - 1) + 2;
        return column + w > width && next + w <= width;
    }

    /**
     * The block of the lambda that is {@code e}, or the only argument with a block in the call that it is, else null.
     */
    private BlockTree lambdaBlock(ExpressionTree e) {
        if (e instanceof LambdaExpressionTree l) return l.getBody() instanceof BlockTree b ? b : null;
        List<? extends ExpressionTree> arguments = switch (e) {
            case MethodInvocationTree m -> m.getArguments();
            case NewClassTree n when n.getClassBody() == null -> n.getArguments();
            default -> List.of();
        };
        List<? extends ExpressionTree> blocks = arguments.stream().filter(a -> flat(a) >= NEVER).toList();
        return blocks.size() == 1 ? lambdaBlock(blocks.getFirst()) : null;
    }

    /**
     * The first dot that starts a line in the chain that {@code e} is, or that is the body of the lambda or the only argument of
     * the call that it is, else -1.
     */
    private int brokenAt(ExpressionTree e) {
        return switch (e) {
            case LambdaExpressionTree l when l.getBody() instanceof ExpressionTree x && known(x) -> brokenAt(x);
            case MethodInvocationTree m -> {
                for (Call c : chain(m).all())
                    if (written[c.dot] > 0) yield c.dot;
                yield m.getArguments().size() == 1 ? brokenAt(m.getArguments().getFirst()) : -1;
            }
            case NewClassTree n when n.getArguments().size() == 1 -> brokenAt(n.getArguments().getFirst());
            default -> -1;
        };
    }

    /**
     * The index of the format string whose values follow it, one of the first two arguments, or -1.
     */
    private int format(List<? extends ExpressionTree> all) {
        for (int k = 0; k < Math.min(2, all.size() - 1); k++) {
            if (all.get(k) instanceof LiteralTree l && l.getValue() instanceof String s && FORMAT.matcher(s).find())
                return k;
        }
        return -1;
    }

    /**
     * The argument that stays on the line of the call and is broken itself, with the others on that line too; or null. Texts
     * whose first does not fit on the line from {@code next} either stay, too.
     */
    private ExpressionTree staying(List<? extends ExpressionTree> all, int column, int next, int rest) {
        ExpressionTree block = null;
        int others = 0;
        for (ExpressionTree a : all) {
            if (flat(a) >= NEVER) {
                if (block != null) return null;
                block = a;
            } else others += flat(a) + 2;
        }
        ExpressionTree last = all.getLast();
        if (block == null) {
            boolean only = all.size() == 1
                    && (last instanceof MethodInvocationTree m
                            && (!m.getArguments().isEmpty() || !chain(m).calls.isEmpty())
                            || last instanceof NewClassTree n && !n.getArguments().isEmpty()
                            || last instanceof BinaryTree b && level(b) > 2
                            || last instanceof LiteralTree l && isJoined(l)
                            || last instanceof ParenthesizedTree
                            || last instanceof SwitchExpressionTree
                            || last instanceof NewArrayTree a
                                    && a.getInitializers() != null
                                    && !a.getInitializers().isEmpty());
            if (!only && !(last instanceof LambdaExpressionTree)) return null;
            block = last;
            int before = 0;
            for (ExpressionTree a : all)
                if (a != last) before += flat(a) + 2;
            int head = head(block, 1 + rest);
            boolean helps = !(all.size() == 1 && isText(first(block)) && next + head > width);
            return column + before + head <= width || !helps ? block : null;
        }
        if (!opens(block)) return null;
        int before = 0;
        for (ExpressionTree a : all) {
            if (a == block) break;
            before += flat(a) + 2;
        }
        return column + before + head(block, 1) <= width && others <= width ? block : null;
    }

    /**
     * True for an argument with a block that reads well from the line of its call on: a lambda, a class, a text block, or a
     * call that ends in one.
     */
    private boolean opens(ExpressionTree e) {
        return switch (e) {
            case LambdaExpressionTree l -> true;
            case NewClassTree n -> n.getClassBody() != null
                    || n.getArguments().isEmpty()
                    || opens(n.getArguments().getLast());
            case MethodInvocationTree m when !chain(m).all().isEmpty() && flat(chain(m).root) >= NEVER ->
                    opens(chain(m).root);
            case MethodInvocationTree m -> chain(m).calls.isEmpty()
                    && !m.getArguments().isEmpty()
                    && opens(m.getArguments().getLast());
            case SwitchExpressionTree s -> true;
            case NewArrayTree n -> true;
            case LiteralTree l -> true;
            default -> false;
        };
    }
}
