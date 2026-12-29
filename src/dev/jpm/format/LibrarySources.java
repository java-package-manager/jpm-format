package dev.jpm.format;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import dev.jpm.format.rules.DeprecatedWithoutJavadoc;

import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.util.Elements;
import javax.tools.JavaFileObject;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * The Javadoc of what comes from a class file, which does not have it: from the sources jar or folder jpm knows for the
 * library's jar, and from the {@code src.zip} of the JDK. Nothing is downloaded; without sources there is none.
 */
final class LibrarySources {
    /**
     * The sources by jar.
     */
    final Map<Path, Path> byJar;
    private final Map<String, Map<String, String>> read = new ConcurrentHashMap<>();

    LibrarySources(Map<Path, Path> byJar) {
        this.byJar = Map.copyOf(byJar);
    }

    /**
     * The text of {@code e}'s Javadoc without its delimiters, or null if it has none or its source is not known.
     */
    String javadoc(Element e, Elements elements) {
        Element outer = e;
        while (outer.getEnclosingElement() != null && !(outer.getEnclosingElement() instanceof PackageElement))
            outer = outer.getEnclosingElement();
        if (!(outer instanceof TypeElement top)) return null;
        String file = top.getQualifiedName().toString().replace('.', '/') + ".java";
        Path sources;
        try {
            JavaFileObject from = elements.getFileObjectOf(top);
            URI uri = from == null ? null : from.toUri();
            if (uri == null) return null;
            if (uri.getScheme().equals("jrt")) {
                sources = Path.of(System.getProperty("java.home"), "lib", "src.zip");
                file = elements.getModuleOf(top).getQualifiedName() + "/" + file;
            } else {
                String jar = uri.toString();
                int end = jar.indexOf("!/");
                if (!jar.startsWith("jar:file:") || end < 0) return null;
                sources = byJar.get(Path.of(URI.create(jar.substring("jar:".length(), end))));
            }
        } catch (IllegalArgumentException | UnsupportedOperationException x) {
            return null;
        }
        if (sources == null) return null;
        String name = file;
        Path in = sources;
        return read.computeIfAbsent(in + "!/" + name, k -> javadocs(name, text(in, name))).get(key(e));
    }

    private static String text(Path sources, String file) {
        try {
            if (Files.isDirectory(sources)) {
                Path f = sources.resolve(file);
                return Files.isRegularFile(f) ? Files.readString(f) : "";
            }
            if (!Files.isRegularFile(sources)) return "";
            try (ZipFile zip = new ZipFile(sources.toFile())) {
                ZipEntry entry = zip.getEntry(file);
                return entry == null
                        ? ""
                        : new String(zip.getInputStream(entry).readAllBytes(), StandardCharsets.UTF_8);
            }
        } catch (IOException e) {
            return "";
        }
    }

    /**
     * The Javadoc of every class and member in {@code text}, by {@link #key}.
     */
    private static Map<String, String> javadocs(String file, String text) {
        Map<String, String> out = new HashMap<>();
        if (text.isEmpty()) return out;
        Source src = new Source(file, text);
        for (Tree t : src.tree().getTypeDecls())
            if (t instanceof ClassTree c) add(src, c, "", out);
        return out;
    }

    private static void add(Source src, ClassTree c, String outer, Map<String, String> out) {
        String type = outer + "." + c.getSimpleName();
        put(src, c, type, out);
        for (Tree t : c.getMembers()) {
            switch (t) {
                case ClassTree nested -> add(src, nested, type, out);
                case MethodTree m -> put(src, m, type + "." + m.getName()
                        + m.getParameters().stream()
                                .map(p -> simple(p.getType().toString()))
                                .collect(Collectors.joining(",", "(", ")")), out);
                case VariableTree f -> put(src, f, type + "." + f.getName(), out);
                default -> {
                }
            }
        }
    }

    private static void put(Source src, Tree t, String key, Map<String, String> out) {
        Comments.Comment doc = DeprecatedWithoutJavadoc.javadoc(src.text, src.comments(), src.start(t));
        if (doc != null) out.put(key, doc.body().replaceAll("(?m)^[ \\t]*\\*+", ""));
    }

    /**
     * What {@code e} is called in its file: the names of the classes around it and its own, with the simple names of a
     * method's parameter types as they are written.
     */
    private static String key(Element e) {
        if (e instanceof PackageElement) return "";
        String name = key(e.getEnclosingElement()) + "." + e.getSimpleName();
        if (!(e instanceof ExecutableElement m)) return name;
        List<String> types = m.getParameters().stream().map(p -> simple(p.asType().toString())).toList();
        return name + "(" + String.join(",", types) + ")";
    }

    /**
     * {@code type} without annotations, type arguments and the packages and classes its name starts with.
     */
    private static String simple(String type) {
        String s = type.replaceAll("@[\\w.$]+(\\([^)]*\\))?", "");
        for (String before = ""; !before.equals(s); ) {
            before = s;
            s = s.replaceAll("<[^<>]*>", "");
        }
        return s.replace("...", "[]").replaceAll("\\s+", "").replaceAll("[\\w$]+\\.", "");
    }
}
