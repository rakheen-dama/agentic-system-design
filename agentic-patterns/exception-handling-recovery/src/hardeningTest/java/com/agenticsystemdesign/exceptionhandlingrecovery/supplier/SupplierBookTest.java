package com.agenticsystemdesign.exceptionhandlingrecovery.supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Answer;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Answer.Fate;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

/** The suppliers outlive our crashes: what they have on file is what they answer after a restart. */
class SupplierBookTest {

    private static final LocalDate MARCH_13 = LocalDate.of(2027, 3, 13);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @TempDir
    private Path folder;

    @Test
    void everyKeyKeepsItsFateAcrossARestart() {
        SupplierBook before = open();
        assertThat(before.book("a", "ST_ANNES", MARCH_13, 40).reference()).isEqualTo("B-0001");
        assertThat(before.book("b", "MILL_KITCHEN", MARCH_13, 40).fate()).isEqualTo(Fate.REFUSED);
        assertThat(before.cancel("c", "VALE_TRAVEL").fate()).isEqualTo(Fate.NOTHING_THERE);
        before.book("d", "HARBOUR_COACHES", MARCH_13, 40);
        assertThat(before.cancel("d", "HARBOUR_COACHES").fate()).isEqualTo(Fate.CANCELLED);

        SupplierBook after = open();
        assertThat(after.fates()).isEqualTo(before.fates());
        assertThat(after.book("a", "ST_ANNES", MARCH_13, 40).reference()).isEqualTo("B-0001");
        assertThat(after.book("b", "MILL_KITCHEN", MARCH_13, 40)).isEqualTo(
                new Answer(Fate.REFUSED, "", "closed on 13 March"));
        assertThat(after.cancel("b", "MILL_KITCHEN").fate()).isEqualTo(Fate.NOTHING_THERE);
        for (String cancelled : new String[] {"c", "d"}) {
            assertThat(after.book(cancelled, "VALE_TRAVEL", MARCH_13, 40).fate()).isEqualTo(Fate.REFUSED);
        }
        assertThat(after.cancel("d", "HARBOUR_COACHES").fate()).isEqualTo(Fate.CANCELLED);
        assertThat(after.standing()).extracting(SupplierBook.Line::key).containsExactly("a");
        assertThat(after.book("e", "VALE_TRAVEL", MARCH_13, 40).reference()).as("no reference twice")
                .isEqualTo("B-0003");
    }

    /** A try that timed out and the next try of it can arrive together: still one fate, one line, one reference. */
    @Test
    void requestsWithOneKeyAtTheSameMomentBookOnce() throws Exception {
        SupplierBook book = open();
        for (int round = 0; round < 20; round++) {
            String key = "key-" + round;
            CountDownLatch go = new CountDownLatch(1);
            List<Thread> requests = new ArrayList<>();
            for (int i = 0; i < 16; i++) {
                requests.add(Thread.ofPlatform().start(() -> {
                    try {
                        go.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    book.book(key, "ST_ANNES", MARCH_13, 40);
                }));
            }
            go.countDown();
            for (Thread request : requests) {
                request.join();
            }
        }
        assertThat(Files.readAllLines(file())).hasSize(20);
        assertThat(book.book("last", "ST_ANNES", MARCH_13, 40).reference()).isEqualTo("B-0021");
    }

    /** The disk fills up halfway through a line: the next write must not join it. */
    @Test
    void aFailedWriteLeavesNothingBehindForTheNextOne() throws IOException {
        SupplierBook book = new SupplierBook(file(), JSON) {
            private boolean first = true;

            @Override
            void append(byte[] line) throws IOException {
                if (first) {
                    first = false;
                    Files.write(file(), java.util.Arrays.copyOf(line, line.length / 2), StandardOpenOption.CREATE,
                            StandardOpenOption.APPEND);
                    throw new IOException("no space left on device");
                }
                super.append(line);
            }
        };
        assertThatThrownBy(() -> book.book("a", "ST_ANNES", MARCH_13, 40)).isInstanceOf(NoAnswerException.class);
        assertThat(book.book("b", "VALE_TRAVEL", MARCH_13, 40).reference()).isEqualTo("B-0001");

        assertThat(open().fates()).as("after a restart: one whole line, and a never had a fate")
                .extracting(SupplierBook.Line::key).containsExactly("b");
    }

    @Test
    void aTornLastLineNeverHappenedAndDoesNotSpoilTheNext() throws IOException {
        open().book("a", "ST_ANNES", MARCH_13, 40);
        Files.writeString(file(), "{\"key\":\"b\",\"supp", StandardOpenOption.APPEND);

        assertThat(open().book("c", "VALE_TRAVEL", MARCH_13, 40).reference()).isEqualTo("B-0002");
        assertThat(open().fates()).extracting(SupplierBook.Line::key).containsExactly("a", "c");
    }

    private SupplierBook open() {
        return new SupplierBook(file(), JSON);
    }

    private Path file() {
        return folder.resolve("suppliers.jsonl");
    }
}
