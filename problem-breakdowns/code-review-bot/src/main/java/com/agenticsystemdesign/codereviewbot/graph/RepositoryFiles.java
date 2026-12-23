package com.agenticsystemdesign.codereviewbot.graph;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.tools.FileObject;
import javax.tools.ForwardingJavaFileManager;
import javax.tools.JavaFileManager;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.StandardLocation;

/**
 * Shows the compiler one revision's sources, held in memory. The compiler sees the JDK's classes and these files, and
 * nothing on this machine: the class path is hidden from it and it has nowhere to write.
 */
final class RepositoryFiles extends ForwardingJavaFileManager<StandardJavaFileManager> {

    private static final List<String> ROOTS = List.of("src/main/java/", "src/test/java/");

    private static final class Source extends SimpleJavaFileObject {

        private final String path;
        private final String text;

        Source(String path, String text) {
            super(uri(path), Kind.SOURCE);
            this.path = path;
            this.text = text;
        }

        /** Quoted part by part: git allows names that a URI doesn't. */
        private static URI uri(String path) {
            try {
                return new URI("repo", null, "/" + path, null);
            } catch (URISyntaxException e) {
                throw new IllegalArgumentException("no such path can come from git: " + path, e);
            }
        }

        @Override
        public CharSequence getCharContent(boolean ignoreEncodingErrors) {
            return text;
        }
    }

    private final Map<String, Source> byPath = new HashMap<>();
    private final Map<String, Source> byType = new HashMap<>();

    RepositoryFiles(StandardJavaFileManager jdk, Map<String, String> sources) {
        super(jdk);
        sources.forEach((path, text) -> {
            var source = new Source(path, text);
            byPath.put(path, source);
            byType.putIfAbsent(typeOf(path), source);
        });
    }

    JavaFileObject source(String path) {
        Source source = byPath.get(path);
        if (source == null) {
            throw new IllegalArgumentException("not in this revision: " + path);
        }
        return source;
    }

    /** By URI: the compiler hands files back inside a wrapper of its own. */
    static String pathOf(JavaFileObject file) {
        return file.toUri().getPath().substring(1);
    }

    String pathOfType(String qualifiedName) {
        Source source = byType.get(qualifiedName);
        return source == null ? null : source.path;
    }

    /** {@code src/main/java/a/B.java} is {@code a.B}, in any module of the repository. */
    static String typeOf(String path) {
        String relative = path;
        for (String root : ROOTS) {
            int at = ("/" + path).indexOf("/" + root);
            if (at >= 0) {
                relative = path.substring(at + root.length());
                break;
            }
        }
        return relative.substring(0, relative.length() - ".java".length()).replace('/', '.');
    }

    @Override
    public boolean hasLocation(Location location) {
        return location == StandardLocation.SOURCE_PATH || super.hasLocation(location);
    }

    @Override
    public Iterable<JavaFileObject> list(Location location, String packageName, Set<JavaFileObject.Kind> kinds,
                                         boolean recurse) throws IOException {
        if (location == StandardLocation.CLASS_PATH) {
            return List.of();
        }
        if (location != StandardLocation.SOURCE_PATH) {
            return super.list(location, packageName, kinds, recurse);
        }
        List<JavaFileObject> found = new ArrayList<>();
        byType.forEach((type, source) -> {
            int dot = type.lastIndexOf('.');
            String home = dot < 0 ? "" : type.substring(0, dot);
            if (home.equals(packageName) || (recurse && (packageName.isEmpty() || home.startsWith(packageName + ".")))) {
                found.add(source);
            }
        });
        return found;
    }

    @Override
    public String inferBinaryName(Location location, JavaFileObject file) {
        return file instanceof Source source ? typeOf(source.path) : super.inferBinaryName(location, file);
    }

    @Override
    public boolean isSameFile(FileObject a, FileObject b) {
        return a instanceof Source || b instanceof Source ? a == b : super.isSameFile(a, b);
    }

    @Override
    public JavaFileObject getJavaFileForOutput(JavaFileManager.Location location, String className,
                                               JavaFileObject.Kind kind, FileObject sibling) {
        throw new UnsupportedOperationException("indexing writes nothing");
    }
}
