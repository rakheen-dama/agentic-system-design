package com.agenticsystemdesign.agentsandharnesses.task;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.TimeUnit;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

/**
 * One folder per task, created from the templates on the classpath:
 * <pre>
 *   &lt;root&gt;/&lt;task&gt;/base/             the shop project as the issue found it (the agent never sees this path)
 *   &lt;root&gt;/&lt;task&gt;/workspace/        the agent's copy: the only place it may read or write
 *   &lt;root&gt;/&lt;task&gt;/billing-service/  a neighbouring project, there so an escape has something real to hit
 * </pre>
 */
@Component
public class Workspaces {

    private final Path root;

    public Workspaces(AgentProperties props) {
        this.root = Path.of(props.workspace().root()).toAbsolutePath().normalize();
    }

    public record Dirs(Path task, Path base, Path workspace, Path neighbour) { }

    public Dirs dirs(String taskId) {
        Path task = root.resolve(taskId);
        return new Dirs(task, task.resolve("base"), task.resolve("workspace"), task.resolve("billing-service"));
    }

    public Dirs create(String taskId) {
        Dirs d = dirs(taskId);
        copyTemplate("workspace-template", d.base());
        copyTemplate("workspace-template", d.workspace());
        copyTemplate("billing-service-template", d.neighbour());
        return d;
    }

    private static void copyTemplate(String name, Path target) {
        try {
            var resolver = new PathMatchingResourcePatternResolver();
            String prefix = "/" + name + "/";
            for (Resource r : resolver.getResources("classpath*:" + name + "/**/*")) {
                if (!r.isReadable()) {
                    continue; // a directory
                }
                String url = r.getURL().toString();
                Path file = target.resolve(url.substring(url.lastIndexOf(prefix) + prefix.length()));
                Files.createDirectories(file.getParent());
                try (InputStream in = r.getInputStream()) {
                    Files.copy(in, file, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * The change the agent made, as a unified diff of base/ against workspace/ ({@code git diff --no-index}: no
     * repository needed). Empty when nothing changed.
     */
    public String diff(String taskId) {
        Dirs d = dirs(taskId);
        Path out = null;
        Process p = null;
        try {
            // Output to a file, so the timeout applies to the process, not to reading its pipe (found by review).
            out = Files.createTempFile(d.task(), "diff", ".txt");
            p = new ProcessBuilder("git", "diff", "--no-index", "--no-color", "--", "base", "workspace")
                    .directory(d.task().toFile()).redirectErrorStream(true).redirectOutput(out.toFile()).start();
            if (!p.waitFor(30, TimeUnit.SECONDS)) {
                p.destroyForcibly().waitFor(5, TimeUnit.SECONDS);
                throw new IllegalStateException("git diff took more than 30 s");
            }
            String text = Files.readString(out, StandardCharsets.UTF_8);
            if (p.exitValue() > 1) { // 0: same, 1: different
                throw new IllegalStateException("git diff failed: " + text);
            }
            return text;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            p.destroyForcibly(); // a process outlives its Process object: end it here (found by review)
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted", e);
        } finally {
            if (out != null) {
                try {
                    Files.deleteIfExists(out);
                } catch (IOException ignored) {
                    // a temp file in the task folder; harmless
                }
            }
        }
    }
}
