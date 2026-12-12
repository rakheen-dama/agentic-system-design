package com.agenticsystemdesign.agentsandharnesses.sandbox;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.tools.ToolException;
import com.agenticsystemdesign.agentsandharnesses.task.Workspaces;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Compiles the workspace and runs its tests in the sandbox. The command is the harness's, not the model's: the
 * model may only pass a test-name prefix, which is checked and handed over as an argument, never spliced into the
 * shell string.
 */
@Component
public class TestRunner {

    private static final Pattern PREFIX = Pattern.compile("[A-Za-z0-9_.]{0,80}");
    private static final String SCRIPT = "javac -d /tmp/out $(find src test -name '*.java') "
            + "&& exec java -XX:-UsePerfData -XX:TieredStopAtLevel=1 -cp /tmp/out shop.Tests \"$1\"";

    private final Sandbox sandbox;
    private final AgentProperties.Sandbox config;

    public TestRunner(Sandbox sandbox, AgentProperties props) {
        this.sandbox = sandbox;
        this.config = props.sandbox();
    }

    /**
     * The agent's source against the tests as the issue found them. The model can edit any file in its workspace,
     * tests included; a check that ran the workspace's own tests would accept a weakened test as a fix (found by
     * code review). The verifier and the approval request both use this.
     */
    public Sandbox.Result runOriginalTests(Workspaces.Dirs dirs, String prefix) {
        Path check = dirs.task().resolve("check");
        try {
            deleteTree(check);
            copyTree(dirs.workspace().resolve("src"), check.resolve("src"));
            copyTree(dirs.base().resolve("test"), check.resolve("test"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return run(check, prefix);
    }

    private static void copyTree(Path from, Path to) throws IOException {
        try (Stream<Path> files = Files.walk(from)) {
            for (Path f : files.toList()) {
                Path target = to.resolve(from.relativize(f).toString());
                if (Files.isDirectory(f, LinkOption.NOFOLLOW_LINKS)) {
                    Files.createDirectories(target);
                } else if (Files.isRegularFile(f, LinkOption.NOFOLLOW_LINKS)) { // links are not copied
                    Files.copy(f, target);
                }
            }
        }
    }

    private static void deleteTree(Path dir) throws IOException {
        if (!Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try (Stream<Path> files = Files.walk(dir)) {
            for (Path f : files.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(f);
            }
        }
    }

    public Sandbox.Result run(Path workspace, String prefix) {
        String p = prefix == null ? "" : prefix.strip();
        if (!PREFIX.matcher(p).matches()) {
            throw new ToolException("name_prefix may only contain letters, digits, '_' and '.', e.g. checkout.");
        }
        return sandbox.run(workspace, List.of("sh", "-c", SCRIPT, "sh", p), config.timeout());
    }
}
