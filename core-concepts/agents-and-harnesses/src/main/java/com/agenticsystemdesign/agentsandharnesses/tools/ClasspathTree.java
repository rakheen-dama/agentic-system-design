package com.agenticsystemdesign.agentsandharnesses.tools;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.SortedMap;
import java.util.TreeMap;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/** A folder of the app's resources (a project template) as path to content, from a directory or a jar alike. */
public final class ClasspathTree {

    private ClasspathTree() {
    }

    public static SortedMap<String, String> load(String folder) {
        var tree = new TreeMap<String, String>();
        var resolver = new PathMatchingResourcePatternResolver();
        try {
            String root = resolver.getResource("classpath:" + folder + "/").getURL().toString();
            for (Resource resource : resolver.getResources("classpath:" + folder + "/**/*")) {
                if (!resource.isReadable()) {
                    continue; // a directory
                }
                String path = resource.getURL().toString().substring(root.length());
                tree.put(path, resource.getContentAsString(StandardCharsets.UTF_8));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("could not load " + folder + " from the classpath", e);
        }
        if (tree.isEmpty()) {
            throw new IllegalStateException("no files under classpath:" + folder);
        }
        return Collections.unmodifiableSortedMap(tree);
    }
}
