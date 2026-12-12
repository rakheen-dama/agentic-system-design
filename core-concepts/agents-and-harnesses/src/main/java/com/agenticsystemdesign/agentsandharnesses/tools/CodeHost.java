package com.agenticsystemdesign.agentsandharnesses.tools;

import com.agenticsystemdesign.agentsandharnesses.Faults;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.MalformedInputException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/**
 * The service that serves the repository's files: here the local workspace, with the latency and failures a real
 * code host has (both injected by {@link Faults} for the demo). Reads go through it; writes don't.
 */
@Component
public class CodeHost {

    private final Faults faults;

    public CodeHost(Faults faults) {
        this.faults = faults;
    }

    public String read(Path file) {
        call();
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Lines containing {@code query} (case-insensitive), as path:line: text, at most {@code max}. */
    public List<String> search(Path workspace, String query, int max) {
        call();
        String needle = query.toLowerCase(Locale.ROOT);
        List<String> hits = new ArrayList<>();
        try (Stream<Path> files = Files.walk(workspace)) {
            // NOFOLLOW_LINKS: a link planted in the workspace (a test can create one) must not lead the search to a
            // file outside it. Files.walk doesn't follow directory links either. Found by code review.
            for (Path f : files.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)).sorted().toList()) {
                List<String> lines;
                try {
                    lines = Files.readAllLines(f, StandardCharsets.UTF_8);
                } catch (MalformedInputException e) {
                    continue; // not text
                }
                for (int i = 0; i < lines.size() && hits.size() < max; i++) {
                    if (lines.get(i).toLowerCase(Locale.ROOT).contains(needle)) {
                        hits.add(WorkspacePaths.display(workspace, f) + ":" + (i + 1) + ": " + lines.get(i).strip());
                    }
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return hits;
    }

    private void call() {
        long latency = faults.codeHostLatencyMs();
        if (latency > 0) {
            try {
                Thread.sleep(latency);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new TransientToolException("interrupted");
            }
        }
        if (faults.takeCodeHostFailure()) {
            throw new TransientToolException("code host returned 503 Service Unavailable");
        }
    }
}
