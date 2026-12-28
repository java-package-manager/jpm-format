package dev.jpm.format.inspections;

import com.sun.source.tree.Tree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import dev.jpm.format.FileContext;
import dev.jpm.format.api.Context;
import dev.jpm.format.api.Lint;

import java.util.Locale;

/**
 * One of IntelliJ IDEA's Java inspections, reimplemented on javac's syntax tree: those that are on by default there, and
 * a few that are not. The id is
 * IntelliJ's short name, so {@code @SuppressWarnings("<id>")} and {@code //noinspection <id>} written for IntelliJ
 * suppress it here too. A few that IntelliJ does not have say so with {@link #own()}. Inspections that need types use them when the project's classpath is known; those that only
 * work with types say so with {@link Types#REQUIRED}.
 */
public abstract class Inspection implements Lint {
    /**
     * How an inspection uses type information.
     */
    public enum Types {
        /**
         * Works on the syntax tree alone.
         */
        NONE,
        /**
         * Works on the syntax tree, and more precisely with types.
         */
        OPTIONAL,
        /**
         * Needs types and is skipped without them.
         */
        REQUIRED
    }

    private final String id;
    private final String category;
    private final String summary;
    private final Types types;

    /**
     * @param summary what the inspection reports, for the documentation: sentences in Markdown
     */
    protected Inspection(String id, String category, Types types, String summary) {
        this.id = id;
        this.category = category;
        this.types = types;
        this.summary = summary;
    }

    @Override
    public final String id() {
        return id;
    }

    @Override
    public final String category() {
        return category;
    }

    /**
     * What the inspection reports, in Markdown, as docs/inspections.md shows it.
     */
    public final String summary() {
        return summary;
    }

    public final Types types() {
        return types;
    }

    /**
     * The first Java version that has what the inspection suggests; 0 if every one does. It is skipped in modules that are
     * compiled for an older one.
     */
    public int since() {
        return 0;
    }

    /**
     * True if IntelliJ has no such inspection, so that the id is jpm-format's own.
     */
    public boolean own() {
        return false;
    }

    @Override
    public final String docs() {
        return "https://github.com/java-package-manager/jpm-format/blob/main/docs/inspections.md#"
                + id.toLowerCase(Locale.ROOT);
    }

    @Override
    public final boolean typeAware() {
        return types == Types.REQUIRED;
    }

    @Override
    public final void check(Context ctx) {
        if (ctx instanceof FileContext f && f.isBefore(since())) return;
        Scan s = new Scan(ctx, types != Types.NONE);
        if (types == Types.REQUIRED && !s.typed()) return;
        run(s);
    }

    /**
     * Reports what this inspection finds in the file {@code s} reads.
     */
    protected abstract void run(Scan s);

    /**
     * A scanner over {@code s}'s tree with the path to each node, for inspections that look at parents.
     */
    protected abstract static class Visitor extends TreePathScanner<Void, Void> {
        protected final Scan s;

        protected Visitor(Scan s) {
            this.s = s;
        }

        /**
         * The parent of the node being visited, or null at the top.
         */
        protected Tree parent() {
            var p = getCurrentPath().getParentPath();
            return p == null ? null : p.getLeaf();
        }

        /**
         * Scans the whole file.
         */
        public final void run() {
            scan(new TreePath(s.root()), null);
        }
    }
}
