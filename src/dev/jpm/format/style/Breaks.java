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
 * The line breaks of the {@code jpm} style (ADR 0012, ADR 0014): what fits on a line is on one line. What does not keeps
 * the breaks the code has between its parts, as long as each line fits, and gets as few as it needs otherwise.
 *
 * <ul>
 *   <li>A chain of calls stays on the lines the code has it on, also when it would fit on one. One without line breaks that
 *       does not fit has every call on a line of its own.</li>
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
    /**
     * How much of the line width, in percent, the line of a record's {@code )} may take with the interfaces after it.
     */
    private static final int SHARED = 75;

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

    void run() {
        CompilationUnitTree cu = ctx.tree();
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
        if (in + flat(head, open - 1) + 2 <= width) return;
        int k = head;
        int paren = c.getKind() == Tree.Kind.RECORD ? next(head, "(") : -1;
        if (paren > 0 && paren < open) {
            List<VariableTree> components = new ArrayList<>();
            for (Tree m : c.getMembers()) {
                if (m instanceof VariableTree v && known(v) && first(v) > paren && last(v) < syn.match[paren])
                    components.add(v);
            }
            if (!components.isEmpty()) {
                parameters(components, paren, in + flat(head, paren), in, NEVER);
                interfaces(c.getImplementsClause(), syn.match[paren], open, in);
                return;
            }
            k = syn.match[paren];
            if (syn.match[paren] + 1 == open) return;
        }
        int column = in;
        for (; k < open; k++) {
            Tokens.Token t = toks.get(k);
            boolean parent = t.word("extends") && !inTypeArguments(k, head);
            if (parent && column + typeWidth(k, open) > width
                    || t.word("implements")
                    || t.word("permits") && k > head + 1) {
                line(k, in + continuation);
                column = in + continuation;
            } else if (k > head
                    && toks.get(k - 1).op(",")
                    && !inTypeArguments(k, head)
                    && column + typeWidth(k, open) > width) {
                line(k, in + 2 * continuation);
                column = in + 2 * continuation;
            } else column += space(k);
            column += t.text().length();
        }
    }

    /**
     * The breaks of what a record implements, after the {@code )} that starts a line: on that line while it ends within
     * {@link #SHARED} percent of the width, or if it is one that fits, else each on a line of its own.
     */
    private void interfaces(List<? extends Tree> all, int close, int open, int in) {
        int end = in + flat(close, open - 1) + 2;
        if (end <= (all.size() > 1 ? width * SHARED / 100 : width)) return;
        for (Tree t : all) line(first(t), in + continuation);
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
        if (i < 0 || j < i || !join(i, j) || in + flat(i, j) <= width) return;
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
        if (in + flat(head, code) + tail <= width) return;
        int name = m.getReturnType() == null || last(m.getReturnType()) < 0
                ? afterAnnotations(m.getModifiers(), head)
                : last(m.getReturnType());
        while (name < end && !(toks.get(name).op("(") && name > head)) name++;
        if (name >= end || syn.match[name] < 0) return;
        int close = syn.match[name];
        int rest = m.getThrows().isEmpty() ? flat(close, code) + tail : 1;
        parameters(m.getParameters(), name, in + flat(head, name), in, rest);
        if (m.getThrows().isEmpty()) return;
        int column = lines[close] == 0 ? in + flat(head, close) : in + 1;
        if (column + 1 + flat(close + 1, code) + tail > width) line(close + 1, in + continuation);
    }

    private void parameters(List<? extends Tree> items, int open, int column, int in, int rest) {
        if (items.isEmpty() || column + flat(open + 1, syn.match[open] - 1) + rest <= width) return;
        int next = in + continuation, room = width - next;
        boolean kept = items.stream().anyMatch(t -> written[first(t)] > 0);
        if (!kept) {
            int count = rows(items, room);
            while (count < items.size() && rows(items, room - 1) == count) room--;
        }
        int at = room;
        for (Tree t : items) {
            int w = flat(t) + 1;
            if (t == items.getFirst() || kept && written[first(t)] > 0 || at + 1 + w > room) {
                line(first(t), next);
                at = w;
            } else at += 1 + w;
        }
        line(syn.match[open], in);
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
                if (join(i, j) && in + flat(i, j) > width) {
                    if (a.getDetail() == null) expression(a.getCondition(), in + 7, in, 1);
                    else line(first(a.getDetail()) - 1, in + continuation);
                } else inside(a);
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
                if (from > 0 && close > from && join(i, close))
                    expression(f.getExpression(), in + flat(i, from - 1) + 1, in, 3);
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
            if (oneLine && in + flat(from, last(b)) <= width) {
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
        lines[i] = Math.max(1, lines[i]);
        statement(b, in + indent);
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
        if (in + flat(i, close) + 2 <= width) return;
        if (f.getCondition() != null && known(f.getCondition())) line(first(f.getCondition()), in + continuation);
        if (!f.getUpdate().isEmpty() && known(f.getUpdate().getFirst()))
            line(first(f.getUpdate().getFirst()), in + continuation);
    }

    private void resources(TryTree t, int i, int in) {
        if (t.getResources().isEmpty()) return;
        int open = first(t.getBlock());
        if (open <= i || !join(i, open)) {
            for (Tree r : t.getResources()) inside(r);
            return;
        }
        if (in + flat(i, open - 1) + 2 <= width) return;
        boolean several = t.getResources().size() > 1;
        for (Tree r : t.getResources()) {
            if (!known(r)) continue;
            if (several && r != t.getResources().getFirst()) line(first(r), in + continuation);
            if (r instanceof VariableTree v) value(v, first(v), in + 5, in + (several ? continuation : 0), 3);
            else if (r instanceof ExpressionTree e) expression(e, in + 5, in, 3);
        }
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
        if (in + flat(start, k) > width)
            for (int f : firsts) line(f, in + continuation);
        return true;
    }

    private void value(VariableTree v, int start, int at, int in, int rest) {
        ExpressionTree e = v.getInitializer();
        if (e == null || !known(e) || first(e) <= start) return;
        assigned(e, at + flat(start, first(e) - 1) + 1, in, rest);
    }

    /**
     * A value after a {@code =} that ends at {@code column - 1}: on the same line if a part of it can be, else on the next.
     */
    private void assigned(ExpressionTree e, int column, int in, int rest) {
        boolean chain = e instanceof MethodInvocationTree m && isSplit(chain(m));
        boolean whole = in + continuation + flat(e) + rest <= width && isWhole(e) && !chain && !isBroken(e);
        boolean tooLong = column + flat(e) + rest > width;
        if (tooLong && (whole || column + head(e, rest) > width) || (tooLong || chain) && written[first(e)] > 0) {
            line(first(e), in + continuation);
            expression(e, in + continuation, in + continuation, rest);
        } else expression(e, column, in, rest);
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

    private static boolean isWhole(ExpressionTree e) {
        return switch (e) {
            case NewClassTree n -> n.getClassBody() == null;
            case MethodInvocationTree _, BinaryTree _, ParenthesizedTree _, ConditionalExpressionTree _, TypeCastTree _ ->
                    true;
            default -> false;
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
                for (StatementTree s : c.getStatements()) statement(s, in + 2 * indent);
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
     * The breaks of {@code c} up to the token {@code end}, its {@code ->} or {@code :}: its guard goes on a line of its own, and
     * labels fill the lines.
     */
    private void label(CaseTree c, int end, int at) {
        int i = first(c), next = at + continuation;
        if (end <= i || !join(i, end) || at + flat(i, end) <= width) return;
        int column = at + 5;
        for (Tree l : c.getLabels()) {
            if (!known(l)) return;
            int w = flat(l) + 1;
            if (l != c.getLabels().getFirst() && column + w > width) {
                line(first(l), next);
                column = next;
            }
            column += w + 1;
        }
        ExpressionTree guard = c.getGuard();
        if (guard == null || !known(guard)) return;
        int when = first(guard) - 1;
        while (when > i && toks.get(when).op("(")) when--;
        line(when, next);
        expression(guard, next + 5, next, 3);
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
            if (column + flat(from, last(c)) > width && (written[from] > 0 || column + head(e, 1) > width)) {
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
        if (column + flat(e) + rest <= width && !hasSplit(e)) {
            deep(e, column, in, rest);
            return;
        }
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
            case NewArrayTree n -> array(n, in);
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
     * Breaks the chains in {@code e}, which fits on the line, that the code has on several.
     */
    private void deep(ExpressionTree e, int column, int in, int rest) {
        ExpressionTree x = switch (e) {
            case LambdaExpressionTree l when l.getBody() instanceof ExpressionTree b -> b;
            case AssignmentTree a -> a.getExpression();
            default -> null;
        };
        if (x != null && known(x)) expression(x, column + flat(first(e), first(x) - 1) + 1, in, rest);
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
            int sign = all.get(k - 1).to + 1;
            while (sign < all.get(k).from && toks.get(sign).op(")")) sign++;
            signs[k] = sign;
            kept |= written[sign] > 0 || written[sign + 1] > 0;
        }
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
            boolean own = written[sign] > 0 || written[sign + 1] > 0;
            boolean breaks = kept ? own && !flows : condition || splitsLabel(all, k, at + 1 + w, next + w);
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
            return in + continuation + last + (text == j ? 0 : before[j + 1] - before[text + 1]);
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

    private void conditional(ConditionalExpressionTree c, int column, int in, int rest) {
        int next = in + continuation;
        expression(c.getCondition(), column, in, 0);
        ExpressionTree yes = c.getTrueExpression(), no = c.getFalseExpression();
        if (!known(yes) || !known(no)) return;
        int question = first(yes) - 1, colon = first(no) - 1;
        boolean atColon = written[colon] > 0 || written[colon + 1] > 0;
        int at = end(c.getCondition(), column, in) + 1;
        if (atColon && written[question] == 0 && written[question + 1] == 0 && at + 2 + flat(yes) <= width) {
            expression(yes, at + 2, in, 0);
        } else {
            line(question, next);
            expression(yes, next + 2, next, 0);
        }
        line(colon, next);
        if (no instanceof ConditionalExpressionTree n && next + 2 + flat(n) + rest > width)
            conditional(n, next + 2, in, rest);
        else expression(no, next + 2, next, rest);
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
        int start = 0;
        if (isName(e) && !all.isEmpty()) {
            start = 1;
            for (int k = 0; k < all.size() && all.get(k).arguments.isEmpty(); k++) {
                if (STREAMS.contains(toks.get(all.get(k).name).text())) start = k + 1;
            }
        }
        return new Chain(e, all.subList(0, start), all.subList(start, all.size()), phrase);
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

    /**
     * True for a chain of several calls that the code has on several lines, which it stays on.
     */
    private boolean isSplit(Chain c) {
        return !c.phrase && c.calls.size() > 1 && c.all().stream().filter(s -> written[s.dot] > 0).count() > 1;
    }

    /**
     * Whether {@code e} is such a chain, or has one as an argument or as what a lambda returns.
     */
    private boolean hasSplit(ExpressionTree e) {
        return switch (e) {
            case MethodInvocationTree m -> isSplit(chain(m))
                    || m.getArguments().stream().anyMatch(this::hasSplit)
                    || m.getMethodSelect() instanceof MemberSelectTree s && hasSplit(s.getExpression());
            case NewClassTree n -> n.getArguments().stream().anyMatch(this::hasSplit);
            case LambdaExpressionTree l -> l.getBody() instanceof ExpressionTree x && hasSplit(x);
            default -> false;
        };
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
        for (Call s : c.all()) {
            int w = flat(s.dot, syn.match[s.open]);
            if (w >= NEVER) {
                if (at + flat(s.dot, s.open) + head(s.arguments.getFirst(), 1) > width) return false;
                at = in + 2;
                block = true;
            } else at += w;
            if (at > width) return false;
        }
        return block;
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
            boolean opens = !s.arguments.isEmpty()
                    && at + name + head(s.arguments.getFirst(), 1) <= width
                    && (w >= NEVER || next + w + after > width || s.arguments.stream().anyMatch(this::isListed));
            if (own && written[s.dot] > 0 || !fits && !opens && !c.start.contains(s)) {
                line(s.dot, next);
                at = next;
                from = next;
            }
            boolean goesOn = all.stream().anyMatch(o -> own && o.dot > s.dot && written[o.dot] > 0);
            int inner = goesOn && !s.arguments.isEmpty() && !isBlock(s.arguments.getLast()) ? next : from;
            if (at + w + after > width || s.arguments.stream().anyMatch(this::hasSplit))
                arguments(s.arguments, s.open, at + name, inner, after);
            else
                for (ExpressionTree a : s.arguments) deep(a, at + name, from, 1);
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
        if (!c.phrase && !c.all().isEmpty()) {
            boolean flows = !isSplit(c) && flows(c, column, in);
            if (flows || isWritten(c)) {
                keep(c, column, in, rest, !flows);
                return;
            }
        }
        if (c.calls.isEmpty() || c.phrase || !splits(c, column, in)) {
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
            if (at + w + flat(s.open + 1, syn.match[s.open]) > width) arguments(s.arguments, s.open, at + w, next, 0);
            at += flat(s.dot, syn.match[s.open]);
        }
        for (Call s : c.calls) {
            line(s.dot, next);
            boolean end = s == c.calls.getLast();
            int close = syn.match[s.open];
            int after = end ? rest : 0;
            int w = next + flat(s.dot, s.open);
            if (w + flat(s.open + 1, close) + after > width) arguments(s.arguments, s.open, w, next, after);
            else
                for (ExpressionTree a : s.arguments) deep(a, w, next, 1);
        }
    }

    /**
     * Whether a chain that does not fit on the line has each call on a line of its own: not if only the arguments of its last
     * call are too long and the calls before are short.
     */
    private boolean splits(Chain c, int column, int in) {
        Call last = c.calls.getLast();
        int before = flat(first(c.root), last.open);
        if (before >= NEVER) return c.calls.size() > 1 || flat(c.root) < NEVER;
        if (column + before > width) return true;
        if (last.arguments.isEmpty()) return true;
        if (holds(last.arguments)) return false;
        if (column + before + head(last.arguments.getFirst(), 1) > width) return true;
        int next = in + continuation;
        if (c.calls.stream().filter(s -> !s.arguments.isEmpty()).count() < 2) return false;
        return c.calls.size() > 2 || c.calls.stream().allMatch(s -> next + flat(s.dot, syn.match[s.open]) + 1 <= width);
    }

    private boolean holds(List<? extends ExpressionTree> arguments) {
        return !arguments.isEmpty() && arguments.stream().anyMatch(a -> flat(a) >= NEVER);
    }

    private void created(NewClassTree n, int column, int in, int rest) {
        int type = last(n.getIdentifier());
        int open = type < 0 ? -1 : next(type, "(");
        if (open < 0 || syn.match[open] < 0) return;
        ClassTree body = n.getClassBody();
        int close = syn.match[open];
        int w = column + flat(first(n), open);
        if (w + flat(open + 1, close) + (body == null ? rest : 2) > width)
            arguments(n.getArguments(), open, w, in, body == null ? rest : 2);
        if (body != null) members(body, in);
    }

    private void array(NewArrayTree n, int in) {
        if (n.getInitializers() == null || n.getInitializers().isEmpty()) return;
        int open = next(n.getType() == null || !known(n.getType()) ? first(n) : last(n.getType()), "{");
        if (open < 0 || syn.match[open] < 0) return;
        if (lines[open + 1] > 0) {
            for (ExpressionTree e : n.getInitializers())
                if (known(e) && lines[first(e)] > 0) single(e, in + array);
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

    private void lambda(LambdaExpressionTree l, int column, int in, int rest) {
        if (l.getBody() instanceof BlockTree b) block(b, in);
        else if (l.getBody() instanceof ExpressionTree e && known(e)) {
            int at = column + flat(first(l), first(e) - 1) + 1;
            boolean kept = written[first(e)] > 0 && at + flat(e) + rest > width;
            if (kept || at + head(e, rest) > width) {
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
        if (column + w + 1 + rest <= width && all.stream().noneMatch(this::hasSplit)) {
            int at = column;
            for (ExpressionTree a : all) {
                deep(a, at, in, 1 + rest);
                at += flat(a) + 2;
            }
            return;
        }
        boolean kept = isKept(all);
        ExpressionTree stays = kept ? null : staying(all, column, rest);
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
        if (stays != null) {
            int at = column + (stays == all.getFirst() ? 0 : flat(open + 1, first(stays) - 1) + 1);
            expression(stays, at, in, stays == all.getLast() ? 1 + rest : flat(last(stays) + 1, close));
            return;
        }
        if (fill(all, open, column, in, rest, kept, false)) return;
        join(open + 1, close - 1);
        fill(all, open, column, in, rest, kept, true);
    }

    /**
     * Whether the code starts a line with one of {@code all}. It does not count if that is the only one with a block, or the
     * one after it.
     */
    private boolean isKept(List<? extends ExpressionTree> all) {
        boolean block = false, one = all.stream().filter(a -> flat(a) >= NEVER).count() == 1;
        for (ExpressionTree a : all) {
            boolean opens = one && flat(a) >= NEVER && opens(a);
            if (written[first(a)] > 0 && !opens && !block) return true;
            block = opens;
        }
        return false;
    }

    /**
     * The breaks of arguments that share lines: before those the code starts a line with, if it is {@code kept}, and before
     * those that do not fit. The <code>)</code> is on a line of its own if the first argument starts one, else after the last.
     *
     * <p>An argument on the line of the call that goes on below it is indented further than those that start a line after it,
     * if it is known to be {@code followed} by one. False if that turns out only then.
     */
    private boolean fill(
            List<? extends ExpressionTree> all, int open, int column, int in, int rest, boolean kept, boolean followed
    ) {
        int close = syn.match[open], next = in + continuation;
        boolean closes = false;
        int format = kept ? -1 : format(all);
        if (format >= 0 && next + flat(first(all.get(format + 1)), close) + rest > width) format = -1;
        int at = column - 1, from = in;
        boolean broken = false, flows = false;
        for (int k = 0; k < all.size(); k++) {
            ExpressionTree a = all.get(k);
            int i = first(a), w = flat(a), after = k < all.size() - 1 ? 1 : closes ? 0 : 1 + rest;
            boolean fits = at + 1 + w + after <= width;
            int below = k == 0 && all.size() == 1 ? 0 : after;
            boolean opens = isText(i) && i == last(a) && k == 0 && next + w + below > width
                    || at + 1 + head(a, after) <= width
                            && (isBroken(a) || next + w + below > width && (k == 0 || k == all.size() - 1 || opens(a)));
            boolean own = kept && written[i] > 0 && !(flows && fits);
            if (own || format >= 0 && k == format + 1 || followed && broken || !fits && !opens) {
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
            if (at + 1 + w + after > width || hasSplit(a)) expression(a, at + 1, inner, after);
            else deep(a, at + 1, inner, after);
            broken |= from == in && (inner == in || followed) && !isBlock(a) && lineOf(last(a)) > i;
            at = end(a, at + 1, inner) + 1;
        }
        if (closes) line(close, in);
        return true;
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
     * The argument that stays on the line of the call and is broken itself, with the others on that line too; or null.
     */
    private ExpressionTree staying(List<? extends ExpressionTree> all, int column, int rest) {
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
            return column + before + head(block, 1 + rest) <= width ? block : null;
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
