package com.agenticsystemdesign.codeexecution.sandbox;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/** Reads what a container sends, a line at a time, and never holds more of it than one line may have. */
final class Lines {

    static final int LIMIT = 64 * 1024;

    static final class TooLong extends IOException { }

    private final InputStream in;

    Lines(InputStream in) {
        this.in = new BufferedInputStream(in);
    }

    /** @return null at the end; a last line that was cut off is no line. Fails on bytes that aren't UTF-8. */
    String next() throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        for (int b = in.read(); b != -1; b = in.read()) {
            if (b == '\n') {
                return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(line.toByteArray())).toString();
            }
            if (line.size() == LIMIT) {
                throw new TooLong();
            }
            line.write(b);
        }
        return null;
    }
}
