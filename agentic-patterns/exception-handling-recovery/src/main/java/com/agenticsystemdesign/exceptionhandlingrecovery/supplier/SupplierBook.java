package com.agenticsystemdesign.exceptionhandlingrecovery.supplier;

import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Answer;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Answer.Fate;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * What the suppliers have on record: <b>one fate per key, and the first one stays</b>.
 * <pre>
 *   the key's fate   book                                cancel
 *   none yet         BOOKED, or REFUSED on a bad day     writes NOTHING_THERE: a mark
 *   BOOKED           the same answer, same reference     writes CANCELLED
 *   REFUSED          the same answer                     NOTHING_THERE
 *   CANCELLED        REFUSED: "was cancelled"            CANCELLED again
 *   NOTHING_THERE    REFUSED: "was cancelled"            NOTHING_THERE again
 * </pre>
 * The mark is what makes undoing safe while the booking may still be on its way: a late request finds its key used,
 * and is refused.
 *
 * <p><b>A supplier has to promise this, and many real APIs don't.</b>
 * <ul>
 *   <li>It takes a key on booking, but cancelling an unknown key leaves no mark: ask again under the same key until it
 *       answers, then cancel what it names. That holds only while the supplier remembers the key.</li>
 *   <li>It takes no key, or has forgotten it: a late request can still book. You need a known bound on how late, so
 *       that you can wait it out and then read back; or a person.</li>
 * </ul>
 *
 * <p>The suppliers are other companies, so they outlive our crashes: every change is a line in a file before it is
 * answered. One object stands for all seven, under one lock.
 */
@Component
public class SupplierBook implements Suppliers {

    /** One change, and one line of the file. The last line with a key is that key's fate. */
    public record Line(String key, String supplier, Fate fate, String reference, String text) { }

    private static final Answer USED_UP = new Answer(Fate.REFUSED, "", "this request was cancelled");

    private final Path file;
    private final JsonMapper json;
    private final Map<String, Line> fates = new LinkedHashMap<>();
    private int references;
    /** The file's length after its last whole line: anything past it is a write that failed halfway. */
    private long goodLength;

    public SupplierBook(@Value("${outside.file}") Path file, JsonMapper json) {
        this.file = file.toAbsolutePath();
        this.json = json;
        try {
            Files.createDirectories(this.file.getParent());
            for (String line : wholeLines()) {
                remember(json.readValue(line, Line.class));
            }
            goodLength = Files.exists(this.file) ? Files.size(this.file) : 0;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public synchronized Answer book(String key, String supplier, LocalDate day, int people) {
        Line known = fates.get(key);
        if (known == null) {
            String no = Catalogue.supplier(supplier).saysNoOn().get(day);
            return no != null ? write(key, supplier, Fate.REFUSED, "", no)
                    : write(key, supplier, Fate.BOOKED, "B-%04d".formatted(references + 1),
                            people + " people on " + day);
        }
        return known.fate() == Fate.BOOKED || known.fate() == Fate.REFUSED ? answer(known) : USED_UP;
    }

    @Override
    public synchronized Answer cancel(String key, String supplier) {
        Line known = fates.get(key);
        if (known == null) {
            return write(key, supplier, Fate.NOTHING_THERE, "", "cancelled before it arrived");
        }
        return switch (known.fate()) {
            case BOOKED -> write(key, supplier, Fate.CANCELLED, known.reference(), "cancelled");
            case REFUSED -> new Answer(Fate.NOTHING_THERE, "", "");
            case CANCELLED, NOTHING_THERE -> answer(known);
        };
    }

    /** Every key's fate, oldest key first. */
    public synchronized List<Line> fates() {
        return List.copyOf(fates.values());
    }

    /** Every booking that stands. */
    public synchronized List<Line> standing() {
        return fates.values().stream().filter(line -> line.fate() == Fate.BOOKED).toList();
    }

    public synchronized void reset() {
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        fates.clear();
        references = 0;
        goodLength = 0;
    }

    /** On file first, then in memory, then the answer. */
    private Answer write(String key, String supplier, Fate fate, String reference, String text) {
        Line line = new Line(key, supplier, fate, reference, text);
        byte[] bytes = (json.writeValueAsString(line) + "\n").getBytes(StandardCharsets.UTF_8);
        try {
            cutOffAFailedWrite();
            append(bytes);
            goodLength += bytes.length;
        } catch (IOException e) {
            throw new NoAnswerException(supplier);
        }
        remember(line);
        return answer(line);
    }

    /** A write that failed may have left part of its line: the next line must not join it. */
    private void cutOffAFailedWrite() throws IOException {
        if (Files.exists(file) && Files.size(file) > goodLength) {
            try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
                channel.truncate(goodLength);
            }
        }
    }

    /** One line at the end of the file. A test replaces it to make a write fail halfway. */
    void append(byte[] bytes) throws IOException {
        Files.write(file, bytes, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    private void remember(Line line) {
        fates.put(line.key(), line);
        references += line.fate() == Fate.BOOKED ? 1 : 0;
    }

    private static Answer answer(Line line) {
        return new Answer(line.fate(), line.reference(), line.text());
    }

    /** A last line without its end is a change that was never answered: cut it off, or the next one would join it. */
    private List<String> wholeLines() throws IOException {
        if (!Files.exists(file)) {
            return List.of();
        }
        byte[] all = Files.readAllBytes(file);
        int end = all.length;
        while (end > 0 && all[end - 1] != '\n') {
            end--;
        }
        if (end < all.length) {
            try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
                channel.truncate(end);
            }
        }
        return new String(all, 0, end, StandardCharsets.UTF_8).lines().toList();
    }
}
