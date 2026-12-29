package dev.jpm.format;

import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.Tree;
import dev.jpm.format.api.Context;
import dev.jpm.format.api.Finding;
import dev.jpm.format.api.Fix;
import dev.jpm.format.api.Lint;
import dev.jpm.format.api.Severity;
import dev.jpm.format.api.TypeInfo;

import javax.lang.model.element.Element;
import javax.lang.model.util.Elements;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * The {@link Context} of one rule on one version of a file.
 */
public final class FileContext implements Context {
    /**
     * What built-in rules can ask javac about other versions of the file.
     */
    interface Javac {
        List<Long> warnings(String text, String lint);

        Project.Checked check(String text);

        List<Project.Error> flowErrors(String text);

        /**
         * The Javadoc of {@code e}, which a class file has, from the library's sources, or null.
         */
        String javadoc(Element e, Elements elements);

        /**
         * The Java version the file is compiled for, or null if that is not known.
         */
        Integer release();
    }

    private final Source src;
    private final Lint rule;
    private final Severity level;
    private final Config.Settings settings;
    private final Supplier<TypeInfo> types;
    private final List<Finding> sink;
    private final Javac javac;
    private final boolean everywhere;
    private Source layoutInput;

    FileContext(
            Source src,
            Lint rule,
            Severity level,
            Config.Settings settings,
            Supplier<TypeInfo> types,
            List<Finding> sink
    ) {
        this(src, rule, level, settings, types, sink, null, false);
    }

    FileContext(
            Source src,
            Lint rule,
            Severity level,
            Config.Settings settings,
            Supplier<TypeInfo> types,
            List<Finding> sink,
            Javac javac,
            boolean everywhere
    ) {
        this.javac = javac;
        this.everywhere = everywhere;
        this.src = src;
        this.rule = rule;
        this.level = level;
        this.settings = settings;
        this.types = types;
        this.sink = sink;
    }

    /**
     * This context for another version of the file.
     */
    public FileContext with(String text) {
        return new FileContext(new Source(src.path, text), rule, level, settings, types, sink, javac, everywhere)
                .layoutInput(layoutInput);
    }

    /**
     * Sets what {@link #layoutInput()} gives; null if the layout engine has not run.
     */
    FileContext layoutInput(Source input) {
        layoutInput = input;
        return this;
    }

    /**
     * The file as the layout engine ({@code JavaFormat}) received it, for the rules that put back a part of it; the
     * current source if the layout engine has not run.
     */
    public Source layoutInput() {
        return layoutInput != null ? layoutInput : src;
    }

    /**
     * True with {@code --all}: a rule that by default only looks at some code looks at all of it.
     */
    public boolean everywhere() {
        return everywhere;
    }

    /**
     * True if the file is known to be compiled for a Java version older than {@code version}.
     */
    public boolean isBefore(int version) {
        Integer release = javac == null ? null : javac.release();
        return release != null && release < version;
    }

    /**
     * The file's settings, for built-in rules.
     */
    public Config.Settings settings() {
        return settings;
    }

    /**
     * The offsets of javac's warnings in {@code text}, a version of this file, with only the lint category
     * {@code lint} on ({@link Project#warnings}), for built-in rules. Null when they may be incomplete: the file has
     * no types, javac reports an error, or a rule of the run is named {@code lint}, so that it reads
     * {@code @SuppressWarnings(lint)} too.
     */
    public List<Long> javacWarnings(String text, String lint) {
        return javac == null ? null : javac.warnings(text, lint);
    }

    /**
     * {@code text}, a version of this file, attributed on its own ({@link Project#check}), for built-in rules; null
     * when the file has no types.
     */
    public Project.Checked check(String text) {
        return javac == null ? null : javac.check(text);
    }

    /**
     * The errors of {@code text}, a version of this file, attributed and flow-analyzed on its own
     * ({@link Project#flowErrors}), for built-in rules; null when the file has no types or that fails.
     */
    public List<Project.Error> flowErrors(String text) {
        return javac == null ? null : javac.flowErrors(text);
    }

    /**
     * The text of {@code e}'s Javadoc, from the project's sources, those of the library it is in or the JDK's, for
     * built-in rules; null if it has none, or its sources are not there.
     */
    public String javadoc(Element e) {
        TypeInfo ti = types().orElse(null);
        if (ti == null) return null;
        String own = ti.elements().getDocComment(e);
        return own != null || javac == null ? own : javac.javadoc(e, ti.elements());
    }

    /**
     * The parsed source, for built-in rules.
     */
    public Source parsed() {
        return src;
    }

    @Override
    public String path() {
        return src.path;
    }

    @Override
    public String source() {
        return src.text;
    }

    @Override
    public CompilationUnitTree tree() {
        return src.tree();
    }

    @Override
    public int start(Tree node) {
        return src.start(node);
    }

    @Override
    public int end(Tree node) {
        return src.end(node);
    }

    @Override
    public int line(int offset) {
        return src.line(offset);
    }

    @Override
    public int column(int offset) {
        return src.column(offset);
    }

    @Override
    public int lineStart(int line) {
        return src.lineStart(line);
    }

    @Override
    public Optional<TypeInfo> types() {
        return Optional.ofNullable(types == null ? null : types.get());
    }

    @Override
    public Map<String, Object> options() {
        return settings.options(rule.id());
    }

    @Override
    public void report(int start, int end, String message, Fix fix) {
        int s = clamp(start), e = Math.max(s, clamp(end));
        synchronized (sink) {
            sink.add(finding(src, rule.id(), rule.category(), level, s, e, message, fix));
        }
    }

    private int clamp(int o) {
        return Math.max(0, Math.min(o, src.text.length()));
    }

    static Finding finding(
            Source src,
            String rule,
            String category,
            Severity level,
            int s,
            int e,
            String message,
            Fix fix
    ) {
        return new Finding(
                rule,
                category,
                level,
                src.path,
                s,
                e,
                src.line(s),
                src.column(s),
                src.line(e),
                src.column(e),
                message,
                fix
        );
    }
}
