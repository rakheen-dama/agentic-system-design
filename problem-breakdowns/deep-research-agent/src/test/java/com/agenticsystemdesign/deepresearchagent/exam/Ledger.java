package com.agenticsystemdesign.deepresearchagent.exam;

import com.agenticsystemdesign.deepresearchagent.gateway.ModelAdapter;
import com.agenticsystemdesign.deepresearchagent.run.LimitException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import tools.jackson.databind.json.JsonMapper;

/**
 * What the exam's calls cost, over every start, every set of questions and every change of the code. Before a call is sent, a line
 * says what it can cost at most; as soon as it is known, before anybody looks at the answer, a second one says what it did cost.
 * The last line of a call counts. So a call that failed, or that a stop cut off, counts in full.
 *
 * <p>Nothing here ever begins a new ledger beside an old one: a person does, who moves the file away. It is locked while it is
 * open, so there is one exam at a time.
 */
final class Ledger implements AutoCloseable {

    private static final JsonMapper JSON = JsonMapper.shared();

    /** @param of which question, who answers, and which call; null in a call's second line */
    private record Line(int call, String of, double usd) { }

    private final Path path;
    private final FileChannel file;
    private final double capUsd;
    /** What each call counts, by its number less one. */
    private final List<Double> calls = new ArrayList<>();
    private boolean full;

    private Ledger(Path path, FileChannel file, double capUsd) {
        this.path = path;
        this.file = file;
        this.capUsd = capUsd;
    }

    /** Not in build/: a clean must not forget what was paid. */
    static Path pathOf(ModelAdapter model) {
        return Path.of("exam/ledger", model.dollars() + ".jsonl");
    }

    /** @throws IllegalStateException if another exam has it open */
    static Ledger open(Path path, double capUsd) throws IOException {
        Files.createDirectories(path.getParent());
        FileChannel file = FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.READ, StandardOpenOption.WRITE);
        if (!locked(file)) {
            file.close();
            throw new IllegalStateException("another exam is running: it has " + path + " open");
        }
        Ledger ledger = new Ledger(path, file, capUsd);
        ByteBuffer all = ByteBuffer.allocate((int) file.size()); // not through Files: closing that would end the lock
        while (all.hasRemaining() && file.read(all) >= 0) { }
        String saved = new String(all.array(), StandardCharsets.UTF_8);
        String whole = saved.substring(0, saved.lastIndexOf('\n') + 1); // a stop can leave half a line
        whole.lines().map(line -> JSON.readValue(line, Line.class)).forEach(ledger::count);
        file.truncate(whole.getBytes(StandardCharsets.UTF_8).length);
        file.position(file.size());
        return ledger;
    }

    private static boolean locked(FileChannel file) throws IOException {
        try {
            return file.tryLock() != null; // it ends with the file, or with the program
        } catch (OverlappingFileLockException here) { // this very program has it
            return false;
        }
    }

    private void count(Line line) {
        if (line.call > calls.size()) {
            calls.add(line.usd);
        } else {
            calls.set(line.call - 1, line.usd);
        }
    }

    /**
     * To be asked before each call, also when several go side by side: what they can cost counts from here on.
     *
     * @return the call's number, for {@link #settle}
     * @throws LimitException if the call could go over the cap. From then on no call is let through: a cheaper one behind it
     *                        would only begin what can't be finished
     */
    synchronized int reserve(String of, double worstUsd) {
        full = full || !(spentUsd() + worstUsd <= capUsd);
        if (full) {
            throw new LimitException(LimitException.Limit.BUDGET, toString());
        }
        write(new Line(calls.size() + 1, of, worstUsd));
        return calls.size();
    }

    synchronized void settle(int call, double usd) {
        write(new Line(call, null, usd));
    }

    private void write(Line line) {
        try {
            ByteBuffer bytes = ByteBuffer.wrap((JSON.writeValueAsString(line) + "\n").getBytes(StandardCharsets.UTF_8));
            while (bytes.hasRemaining()) {
                file.write(bytes);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        count(line);
    }

    /** Calls that are still out count what they can cost at most. */
    synchronized double spentUsd() {
        return calls.stream().mapToDouble(Double::doubleValue).sum();
    }

    synchronized boolean isFull() {
        return full;
    }

    @Override
    public synchronized String toString() {
        return String.format(Locale.ROOT, "$%.4f of the exam's $%.2f are spent or promised, by %d calls (%s)", spentUsd(), capUsd,
                calls.size(), path.getFileName());
    }

    @Override
    public void close() throws IOException {
        file.close();
    }
}
