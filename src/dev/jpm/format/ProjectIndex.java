package dev.jpm.format;

import com.sun.source.tree.BlockTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.TreeScanner;

import javax.lang.model.element.Modifier;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * What the project-wide rules found out about each file ({@link ProjectRules.Facts}), kept between runs: in memory for the
 * language server, and in {@code .cache/format/project.bin}. An entry holds for a key made of all that javac's answer
 * depends on ({@link Keys}), so an entry whose key is still the same is never out of date.
 */
final class ProjectIndex {
    /**
     * What other files see of a file whose text has the hash {@code text}: the hash of its declarations, which is the
     * text without the bodies of methods and initializers, the names of its top-level types, and every name in its
     * declarations. {@code contracts} and {@code called} are the same hash and names with the bodies of the methods that
     * nothing can override, as {@link dev.jpm.format.nullness.Contracts} reads what these do for their callers.
     * {@code pack} is its package and {@code qualified} what {@link #qualified} gives for it: a name means a top-level type
     * of another package only if the file imports that package, a type of it, or writes the package's name before it.
     */
    record Outline(
            String text,
            String declarations,
            Set<String> types,
            Set<String> names,
            String contracts,
            Set<String> called,
            String pack,
            Set<String> qualified
    ) {
        private Outline withContracts() {
            return new Outline(text, contracts, types, called, contracts, called, pack, qualified);
        }
    }

    /**
     * A file attributed under {@code key}. {@code seen}: the simple names of the types javac met in it, written there or
     * not; {@code facts} is null if javac reported an error in it. Of the members {@code asked}, the file compiles with
     * those in {@code compiles} made {@code private}; both are null until that has been asked.
     */
    record Entry(String key, Set<String> seen, ProjectRules.Facts facts, Set<String> asked, Set<String> compiles) {
    }

    private static final int FORMAT = 4;

    private final Path file;
    private final Map<String, Outline> outlines = new ConcurrentHashMap<>();
    private final Map<String, Entry> entries = new ConcurrentHashMap<>();
    private volatile boolean dirty;

    /**
     * An index that is not kept on disk.
     */
    ProjectIndex() {
        this(null);
    }

    private ProjectIndex(Path file) {
        this.file = file;
    }

    /**
     * The index of the project at {@code root}, with what earlier runs of this build of jpm-format left there.
     */
    static ProjectIndex open(Path root) {
        ProjectIndex index = new ProjectIndex(root.resolve(".cache").resolve("format").resolve("project.bin"));
        index.load();
        return index;
    }

    Entry get(String rel) {
        return entries.get(rel);
    }

    void put(String rel, Entry e) {
        entries.put(rel, e);
        dirty = true;
    }

    /**
     * The keys of the files {@code texts}, all of the project's by path. {@code base} gives what a file's key starts with:
     * how javac is run for it. Null if a file does not parse. Entries of files that are gone are dropped.
     */
    Keys keys(Map<String, String> texts, Function<String, String> base) {
        if (outlines.keySet().retainAll(texts.keySet()) | entries.keySet().retainAll(texts.keySet())) dirty = true;
        boolean parsed = texts.entrySet().parallelStream().allMatch(e -> {
            String hash = Hashing.sha256(e.getValue());
            Outline known = outlines.get(e.getKey());
            if (known != null && known.text().equals(hash)) return true;
            Outline o = outline(e.getKey(), e.getValue(), hash);
            if (o == null) return false;
            outlines.put(e.getKey(), o);
            dirty = true;
            return true;
        });
        return parsed ? new Keys(texts, base, outlines) : null;
    }

    /**
     * What the findings of each of the files {@code texts} depend on besides its own text, by path: {@code shared}, and
     * the declarations and contracts of the files it reaches. A file that does not parse counts with all of its text.
     */
    Map<String, String> uses(Map<String, String> texts, String shared) {
        Map<String, Outline> all = new ConcurrentHashMap<>();
        texts.entrySet().parallelStream().forEach(e -> {
            String hash = Hashing.sha256(e.getValue());
            Outline o = outlines.get(e.getKey());
            if (o == null || !o.text().equals(hash)) {
                o = outline(e.getKey(), e.getValue(), hash);
                if (o != null) {
                    outlines.put(e.getKey(), o);
                    dirty = true;
                } else {
                    Set<String> names = new HashSet<>();
                    names(e.getValue(), names::add);
                    o = new Outline(hash, hash, names, names, hash, names, ANY, Set.of(ANY));
                }
            }
            all.put(e.getKey(), o.withContracts());
        });
        Keys keys = new Keys(texts, rel -> shared, all);
        Map<String, String> out = new ConcurrentHashMap<>();
        texts.keySet().parallelStream().forEach(rel -> out.put(rel, keys.uses(rel)));
        return out;
    }

    /**
     * What a file's facts depend on: how javac is run, the file's text, and the declarations of the files it reaches. A
     * file reaches those that declare a top-level type with a name that is in its text and that it can mean, or that javac
     * met in it, and from there those named in their declarations, and so on. A type javac looks at is either named on that way, or
     * comes from a class file. As it goes by names alone, a new file whose type hides another is reached, too.
     */
    final class Keys {
        private final BitSet everything = new BitSet();
        private final BitSet unparsed = new BitSet();
        private final Map<String, BitSet> byPackage = new HashMap<>();
        private final List<String> files;
        private final Map<String, String> texts;
        private final Function<String, String> base;
        private final Map<String, Outline> outlines;
        private final Map<String, BitSet> byName = new HashMap<>();
        private final List<BitSet> reach = new ArrayList<>();
        private final Map<BitSet, String> digests = new ConcurrentHashMap<>();

        private Keys(Map<String, String> texts, Function<String, String> base, Map<String, Outline> outlines) {
            this.outlines = outlines;
            this.texts = texts;
            this.base = base;
            files = texts.keySet().stream().sorted().toList();
            for (int i = 0; i < files.size(); i++)
                for (String t : outlines.get(files.get(i)).types()) byName.computeIfAbsent(t, k -> new BitSet()).set(i);
            for (int i = 0; i < files.size(); i++) {
                Outline o = outlines.get(files.get(i));
                everything.set(i);
                byPackage.computeIfAbsent(o.pack(), k -> new BitSet()).set(i);
                if (o.pack().equals(ANY)) unparsed.set(i);
            }
            for (int i = 0; i < files.size(); i++) {
                Outline o = outlines.get(files.get(i));
                BitSet direct = named(o.names());
                direct.and(visible(o));
                direct.set(i);
                reach.add(direct);
            }
            for (boolean grew = true; grew; ) {
                grew = false;
                for (BitSet b : reach) {
                    int before = b.cardinality();
                    for (int k = b.nextSetBit(0); k >= 0; k = b.nextSetBit(k + 1)) b.or(reach.get(k));
                    grew |= b.cardinality() != before;
                }
            }
        }

        private BitSet named(Collection<String> names) {
            BitSet out = new BitSet();
            for (String n : names)
                if (byName.get(n) instanceof BitSet b) out.or(b);
            return out;
        }

        /**
         * The files whose top-level types a name in the file {@code o} can mean.
         */
        private BitSet visible(Outline o) {
            if (o.qualified().contains(ANY)) return everything;
            BitSet out = new BitSet();
            if (byPackage.get(o.pack()) instanceof BitSet own) out.or(own);
            for (String q : o.qualified())
                if (byPackage.get(q) instanceof BitSet b) out.or(b);
            out.or(unparsed);
            return out;
        }

        /**
         * The simple names of the project's top-level types.
         */
        Set<String> types() {
            return byName.keySet();
        }

        /**
         * The key of {@code rel}, in which javac met the types {@code seen}.
         */
        String key(String rel, Set<String> seen) {
            return Hashing.sha256(
                    base.apply(rel) + "\n" + rel + "\n" + outlines.get(rel).text() + "\n" + reached(rel, seen)
            );
        }

        private String uses(String rel) {
            return Hashing.sha256(base.apply(rel) + "\n" + reached(rel, Set.of()));
        }

        private String reached(String rel, Set<String> seen) {
            String text = texts.get(rel);
            BitSet first = new BitSet();
            names(text, n -> {
                if (byName.get(n) instanceof BitSet b) first.or(b);
            });
            first.and(visible(outlines.get(rel)));
            first.or(named(seen));
            BitSet all = new BitSet();
            for (int k = first.nextSetBit(0); k >= 0; k = first.nextSetBit(k + 1)) all.or(reach.get(k));
            return digests.computeIfAbsent(all, this::digest);
        }

        private String digest(BitSet reached) {
            StringBuilder sb = new StringBuilder();
            reached.stream().forEach(k -> sb.append(files.get(k))
                    .append('\0')
                    .append(outlines.get(files.get(k)).declarations())
                    .append('\n'));
            return Hashing.sha256(sb.toString());
        }

        /**
         * True if the entry of {@code rel} still holds.
         */
        boolean holds(String rel) {
            Entry e = entries.get(rel);
            return e != null && e.key().equals(key(rel, e.seen()));
        }
    }

    /**
     * The outline of a file, or null if it does not parse.
     */
    static Outline outline(String rel, String text, String hash) {
        Source src = new Source(rel, text);
        if (!src.errors().isEmpty()) return null;
        Set<String> types = new HashSet<>();
        for (Tree t : src.tree().getTypeDecls())
            if (t instanceof ClassTree c) types.add(c.getSimpleName().toString());
        String declarations = without(src, text, false), contracts = without(src, text, true);
        Set<String> names = new HashSet<>(), called = new HashSet<>();
        names(declarations, names::add);
        names(contracts, called::add);
        var pack = src.tree().getPackageName();
        return new Outline(
                hash,
                hash(declarations),
                types,
                names,
                hash(contracts),
                called,
                pack == null ? "" : pack.toString(),
                qualified(text)
        );
    }

    private static String hash(String declarations) {
        return Hashing.sha256(declarations.replaceAll("\\s+", " "));
    }

    /**
     * {@code text} without the bodies of initializers and methods; with those of methods nothing can override if
     * {@code fixed}.
     */
    private static String without(Source src, String text, boolean fixed) {
        StringBuilder declarations = new StringBuilder();
        int[] at = {0};
        new TreeScanner<Void, Void>() {
            private ClassTree in;

            @Override
            public Void visitClass(ClassTree c, Void v) {
                ClassTree outer = in;
                in = c;
                for (Tree m : c.getMembers()) {
                    if (m instanceof BlockTree b) leaveOut(b);
                    else scan(m, v);
                }
                in = outer;
                return null;
            }

            @Override
            public Void visitMethod(MethodTree m, Void v) {
                if (m.getBody() != null && !(fixed && isFixed(m))) leaveOut(m.getBody());
                return null;
            }

            private boolean isFixed(MethodTree m) {
                Set<Modifier> mods = m.getModifiers().getFlags();
                return m.getReturnType() == null
                        || mods.contains(Modifier.STATIC)
                        || mods.contains(Modifier.PRIVATE)
                        || mods.contains(Modifier.FINAL)
                        || in.getModifiers().getFlags().contains(Modifier.FINAL)
                        || in.getKind() == Tree.Kind.RECORD
                        || in.getKind() == Tree.Kind.ENUM;
            }

            private void leaveOut(BlockTree b) {
                int start = src.start(b), end = src.end(b);
                if (start < at[0] || end <= start) return;
                declarations.append(text, at[0], start).append("{}");
                at[0] = end;
            }
        }.scan(src.tree(), null);
        return declarations.append(text, at[0], text.length()).toString();
    }

    /**
     * In {@link Outline#qualified()} for a file whose names can mean the types of any package: one with a module import, a
     * comment in a dotted name, or one that does not parse, whose package has this name, too.
     */
    private static final String ANY = "*";

    /**
     * Every part of a dotted name in {@code text} up to one of its dots, which may be the name of a package: {@code a} and
     * {@code a.b} for {@code a.b.C}. The file's own package statement does not count.
     */
    static Set<String> qualified(String text) {
        String s = text.contains("\\u") ? unescaped(text) : text;
        Set<String> out = new HashSet<>();
        String before = "";
        int i = 0;
        while (i < s.length()) {
            if (!Character.isJavaIdentifierStart(s.charAt(i)) && !Character.isSurrogate(s.charAt(i))) {
                i++;
                continue;
            }
            StringBuilder name = new StringBuilder();
            List<String> parts = new ArrayList<>();
            while (true) {
                int start = i;
                while (i < s.length()
                        && (Character.isJavaIdentifierPart(s.charAt(i)) || Character.isSurrogate(s.charAt(i))))
                    i++;
                name.append(s, start, i);
                int dot = blank(s, i);
                if (comment(s, dot)) return Set.of(ANY);
                if (dot >= s.length() || s.charAt(dot) != '.') break;
                parts.add(name.toString());
                i = blank(s, dot + 1);
                if (comment(s, i)) return Set.of(ANY);
                name.append('.');
                if (i >= s.length()
                        || !Character.isJavaIdentifierStart(s.charAt(i)) && !Character.isSurrogate(s.charAt(i)))
                    break;
            }
            if (before.equals("import") && name.toString().equals("module")) out.add(ANY);
            if (!before.equals("package")) out.addAll(parts);
            before = name.toString();
        }
        return out;
    }

    private static int blank(String s, int i) {
        int k = i;
        while (k < s.length() && Character.isWhitespace(s.charAt(k))) k++;
        return k;
    }

    /**
     * Whether a comment starts at {@code i} that a {@code .} or the rest of a dotted name follows.
     */
    private static boolean comment(String s, int i) {
        int k = i;
        while (s.startsWith("//", k) || s.startsWith("/*", k)) {
            boolean line = s.charAt(k + 1) == '/';
            int end = s.indexOf(line ? "\n" : "*/", k + 2);
            if (end < 0) return false;
            k = blank(s, end + (line ? 1 : 2));
        }
        if (k == i || k >= s.length()) return false;
        int before = i - 1;
        while (before >= 0 && Character.isWhitespace(s.charAt(before))) before--;
        return s.charAt(k) == '.'
                || before >= 0 && s.charAt(before) == '.' && Character.isJavaIdentifierStart(s.charAt(k));
    }

    /**
     * Gives {@code out} every name and word in {@code text}, those in strings and comments too.
     */
    static void names(CharSequence text, Consumer<String> out) {
        String s = text.toString();
        if (s.contains("\\u")) s = unescaped(s);
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isJavaIdentifierStart(s.charAt(i)) && !Character.isSurrogate(s.charAt(i))) continue;
            int start = i;
            while (i < s.length()
                    && (Character.isJavaIdentifierPart(s.charAt(i)) || Character.isSurrogate(s.charAt(i))))
                i++;
            out.accept(s.substring(start, i));
        }
    }

    private static String unescaped(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            int k = i + 1;
            while (s.charAt(i) == '\\' && k < s.length() && s.charAt(k) == 'u') k++;
            if (k == i + 1 || k + 4 > s.length()) {
                sb.append(s.charAt(i));
                continue;
            }
            try {
                sb.append((char) Integer.parseInt(s.substring(k, k + 4), 16));
                i = k + 3;
            } catch (NumberFormatException e) {
                sb.append(s.charAt(i));
            }
        }
        return sb.toString();
    }

    /**
     * Writes the index to disk if it changed; that it cannot be written does not matter.
     */
    void save() {
        if (file == null || !dirty) return;
        dirty = false;
        try {
            Files.createDirectories(file.getParent());
            Path tmp = Files.createTempFile(file.getParent(), "project", ".tmp");
            try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(tmp)))) {
                write(out);
            }
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException ignored) {
        }
    }

    /**
     * The first line of the file: the format, jpm-format's version and its code, so that another build starts afresh.
     */
    private static String header() {
        return FORMAT + " " + Main.VERSION + " " + Workspace.CODE;
    }

    private void write(DataOutputStream out) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        Writer w = new Writer(new DataOutputStream(body));
        w.out.writeInt(outlines.size());
        for (Map.Entry<String, Outline> e : new TreeMap<>(outlines).entrySet()) {
            Outline o = e.getValue();
            w.string(e.getKey());
            w.string(o.text());
            w.string(o.declarations());
            w.strings(o.types());
            w.strings(o.names());
            w.string(o.contracts());
            w.strings(o.called());
            w.string(o.pack());
            w.strings(o.qualified());
        }
        w.out.writeInt(entries.size());
        for (Map.Entry<String, Entry> e : new TreeMap<>(entries).entrySet()) {
            w.string(e.getKey());
            w.entry(e.getValue());
        }
        out.writeUTF(header());
        out.writeInt(w.pool.size());
        for (String s : w.pool.keySet()) {
            byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
            out.writeInt(bytes.length);
            out.write(bytes);
        }
        body.writeTo(out);
    }

    private void load() {
        if (!Files.isRegularFile(file)) return;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            if (!in.readUTF().equals(header())) return;
            List<String> pool = new ArrayList<>();
            for (int n = in.readInt(); n > 0; n--)
                pool.add(new String(in.readNBytes(in.readInt()), StandardCharsets.UTF_8));
            Reader r = new Reader(in, pool);
            for (int n = in.readInt(); n > 0; n--)
                outlines.put(
                        r.string(),
                        new Outline(
                                r.string(),
                                r.string(),
                                r.strings(),
                                r.strings(),
                                r.string(),
                                r.strings(),
                                r.string(),
                                r.strings()
                        )
                );
            for (int n = in.readInt(); n > 0; n--) entries.put(r.string(), r.entry());
        } catch (IOException | RuntimeException e) {
            outlines.clear();
            entries.clear();
        }
    }

    /**
     * Writes entries, with each string as its number in {@code pool}.
     */
    private record Writer(DataOutputStream out, Map<String, Integer> pool) {
        Writer(DataOutputStream out) {
            this(out, new LinkedHashMap<>());
        }

        void string(String s) throws IOException {
            Integer known = pool.putIfAbsent(s, pool.size());
            out.writeInt(known != null ? known : pool.size() - 1);
        }

        void strings(Collection<String> all) throws IOException {
            out.writeInt(all.size());
            for (String s : all) string(s);
        }

        void entry(Entry e) throws IOException {
            string(e.key());
            strings(e.seen());
            out.writeBoolean(e.facts() != null);
            if (e.facts() != null) facts(e.facts());
            out.writeBoolean(e.asked() != null);
            if (e.asked() == null) return;
            strings(e.asked());
            strings(e.compiles());
        }

        private void facts(ProjectRules.Facts f) throws IOException {
            out.writeInt(f.decls().size());
            for (ProjectRules.Decl d : f.decls()) {
                for (String s : List.of(d.key(), d.rel(), d.name(), d.topLevel(), d.pkg())) string(s);
                out.writeBoolean(d.method());
                out.writeByte(d.access().ordinal());
                for (int i : new int[]{d.start(), d.end(), d.from(), d.to(), d.modifiers()}) out.writeInt(i);
                out.writeBoolean(d.removable());
            }
            out.writeInt(f.uses().size());
            for (ProjectRules.Use u : f.uses()) {
                string(u.key());
                string(u.topLevel());
                string(u.pkg());
            }
            strings(f.overriding());
            strings(f.overridden());
            strings(f.reflected());
            out.writeInt(f.methods().size());
            for (ProjectRules.Method m : f.methods()) {
                for (String s : List.of(m.key(), m.rel(), m.name(), m.above())) string(s);
                out.writeByte(m.access().ordinal());
                out.writeInt(m.start());
                out.writeInt(m.end());
                out.writeBoolean(m.result());
                out.writeByte(m.body().ordinal());
                out.writeBoolean(m.overrides());
                out.writeInt(m.params().size());
                for (ProjectRules.Param p : m.params()) {
                    string(p.name());
                    out.writeInt(p.start());
                    out.writeInt(p.end());
                }
            }
            out.writeInt(f.calls().size());
            for (ProjectRules.Calls c : f.calls()) {
                string(c.key());
                out.writeInt(c.count());
                out.writeBoolean(c.used());
                out.writeBoolean(c.referenced());
                strings(c.arguments());
            }
        }
    }

    private record Reader(DataInputStream in, List<String> pool) {
        private static final ProjectRules.Access[] ACCESS = ProjectRules.Access.values();
        private static final ProjectRules.Body[] BODIES = ProjectRules.Body.values();

        String string() throws IOException {
            return pool.get(in.readInt());
        }

        Set<String> strings() throws IOException {
            Set<String> out = new HashSet<>();
            for (int n = in.readInt(); n > 0; n--) out.add(string());
            return out;
        }

        Entry entry() throws IOException {
            String key = string();
            Set<String> seen = strings();
            ProjectRules.Facts facts = in.readBoolean() ? facts() : null;
            boolean asked = in.readBoolean();
            return new Entry(key, seen, facts, asked ? strings() : null, asked ? strings() : null);
        }

        private ProjectRules.Facts facts() throws IOException {
            List<ProjectRules.Decl> decls = new ArrayList<>();
            for (int n = in.readInt(); n > 0; n--) {
                String key = string(), rel = string(), name = string(), topLevel = string(), pkg = string();
                boolean method = in.readBoolean();
                ProjectRules.Access access = ACCESS[in.readByte()];
                decls.add(new ProjectRules.Decl(
                        key,
                        rel,
                        name,
                        method,
                        access,
                        topLevel,
                        pkg,
                        in.readInt(),
                        in.readInt(),
                        in.readInt(),
                        in.readInt(),
                        in.readInt(),
                        in.readBoolean()
                ));
            }
            Set<ProjectRules.Use> uses = new HashSet<>();
            for (int n = in.readInt(); n > 0; n--) uses.add(new ProjectRules.Use(string(), string(), string()));
            return new ProjectRules.Facts(decls, uses, strings(), strings(), strings(), methods(), calls());
        }

        private List<ProjectRules.Method> methods() throws IOException {
            List<ProjectRules.Method> out = new ArrayList<>();
            for (int n = in.readInt(); n > 0; n--) {
                String key = string(), rel = string(), name = string(), above = string();
                ProjectRules.Access access = ACCESS[in.readByte()];
                int start = in.readInt(), end = in.readInt();
                boolean result = in.readBoolean();
                ProjectRules.Body body = BODIES[in.readByte()];
                boolean overrides = in.readBoolean();
                List<ProjectRules.Param> params = new ArrayList<>();
                for (int p = in.readInt(); p > 0; p--)
                    params.add(new ProjectRules.Param(string(), in.readInt(), in.readInt()));
                out.add(new ProjectRules.Method(
                        key,
                        rel,
                        name,
                        access,
                        start,
                        end,
                        result,
                        body,
                        params,
                        above,
                        overrides
                ));
            }
            return out;
        }

        private List<ProjectRules.Calls> calls() throws IOException {
            List<ProjectRules.Calls> out = new ArrayList<>();
            for (int n = in.readInt(); n > 0; n--) {
                String key = string();
                int count = in.readInt();
                boolean used = in.readBoolean(), referenced = in.readBoolean();
                List<String> arguments = new ArrayList<>();
                for (int a = in.readInt(); a > 0; a--) arguments.add(string());
                out.add(new ProjectRules.Calls(key, count, used, referenced, arguments));
            }
            return out;
        }
    }
}
