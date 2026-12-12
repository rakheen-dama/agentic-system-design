package com.agenticsystemdesign.agentsandharnesses.sandbox;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * A process's output, collected as it arrives and up to a limit. A container killed at its time limit still shows
 * what it printed (first build: read only after exit, a killed run's output was lost), and a test that prints
 * forever can't fill the harness's memory: past the limit the stream is drained and dropped.
 */
final class BoundedOutput {

    private final int limitBytes;
    private final ByteArrayOutputStream kept = new ByteArrayOutputStream();
    private long dropped;

    BoundedOutput(int limitBytes) {
        this.limitBytes = limitBytes;
    }

    /** Reads until the stream ends (the process exited or was killed). */
    void drain(InputStream in) {
        byte[] chunk = new byte[8192];
        try (in) {
            for (int n; (n = in.read(chunk)) >= 0; ) {
                append(chunk, n);
            }
        } catch (IOException e) {
            // the pipe closed under us: keep what arrived
        }
    }

    private synchronized void append(byte[] chunk, int n) {
        int room = Math.max(0, limitBytes - kept.size());
        kept.write(chunk, 0, Math.min(n, room));
        dropped += Math.max(0, n - room);
    }

    synchronized String text() {
        String text = kept.toString(StandardCharsets.UTF_8);
        return dropped == 0 ? text : text + "\n[output truncated: " + dropped + " more bytes]";
    }
}
