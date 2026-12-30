package com.agenticsystemdesign.codeexecution.sandbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.agenticsystemdesign.codeexecution.Shop;
import com.agenticsystemdesign.codeexecution.sandbox.Sandbox.Ended;
import com.agenticsystemdesign.codeexecution.sandbox.ScriptedSandbox.Program;
import com.agenticsystemdesign.codeexecution.tools.Door;
import com.agenticsystemdesign.codeexecution.tools.Tool;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.SequenceInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.Test;

/** What a program can write into the pipe by hand, and a talk that is stuck. */
class ConversationTest {

    private static final String NOT_OURS = "it wrote into the pipe that its tools use";
    private static final String GONE = "it used too much memory, or ended itself";
    private static final String END = "{\"printed\": \"%s\", \"error\": null, \"line\": null}";

    private final Door door = new Door(Shop.TOOLS);

    @Test
    void whatIsNeitherACallNorAnEndEndsTheRun() {
        for (String message : new String[] {"7", "[1]", "null", "\"call\"", "{}", "", "{\"ready\": true}", "{broken",
                "{\"call\": \"get_customer\"}", "{\"call\": 7, \"arguments\": {}}",
                "{\"call\": \"get_customer\", \"arguments\": {}, \"more\": 1}",
                "{\"printed\": \"x\"}", "{\"printed\": 7, \"error\": null, \"line\": null}",
                "{\"printed\": \"x\", \"error\": 7, \"line\": null}", "{\"printed\": \"x\", \"error\": null, \"line\": \"6\"}",
                "{\"printed\": \"x\", \"error\": \"KeyError\", \"line\": 6.5}",
                "{\"printed\": \"x\", \"error\": \"KeyError\", \"line\": 99999999999}",
                "{\"printed\": \"x\", \"error\": null, \"line\": null, \"more\": 1}",
                "[".repeat(5_000) + "]".repeat(5_000), "{\"a\":".repeat(5_000)}) {
            assertThat(run(container -> container.sendRaw(message + "\n")).reason()).as(message).isEqualTo(NOT_OURS);
        }
        assertThat(run(container -> container.sendRaw((END.formatted("\u00c3") + "\n").getBytes(StandardCharsets.ISO_8859_1)))
                .reason()).as("not UTF-8").isEqualTo(NOT_OURS);
        assertThat(run(container -> container.sendRaw("{\0\"\0a\0\"\0:\0001\0}\0\n")).reason()).as("another encoding")
                .isEqualTo(NOT_OURS);
        assertThat(door.reads().calls()).as("none of it was a call").isZero();
    }

    @Test
    void aLineHasAtMost64KilobytesAndIsWhole() {
        String fits = "x".repeat(Lines.LIMIT - END.formatted("").length());
        assertThat(run(container -> container.sendRaw(END.formatted(fits) + "\n")).printed()).isEqualTo(fits);
        assertThat(run(container -> container.sendRaw(END.formatted(fits + "x") + "\n")).reason())
                .isEqualTo("it printed too much, or sent too much in one call");
        assertThat(run(container -> container.sendRaw(END.formatted("cut off"))).reason()).as("no line break")
                .isEqualTo(GONE);
    }

    @Test
    void afterTheEndNothingIsHeard() {
        Ended ended = run(container -> {
            container.sendRaw(END.formatted("done") + "\n{\"call\": \"list_deliveries\", \"arguments\": {}}\n");
            container.sleep();
        });
        assertThat(ended.printed()).isEqualTo("done");
        assertThat(door.reads().calls()).isZero();
    }

    @Test
    void theProgramsTimeBeginsWhenPythonIsReady() {
        ScriptedSandbox slow = new ScriptedSandbox().readyAfter(Duration.ofMillis(600))
                .within(Duration.ofSeconds(5), Duration.ofMillis(500)).then(container -> container.print("in time"));
        assertThat(slow.run("", "", door).printed()).isEqualTo("in time");
    }

    /** The model would mend a program that has no fault. */
    @Test
    void aToolOfOursThatFailsIsNotTheProgramsFault() {
        Door broken = new Door(List.of(new Tool("broken", List.of(), "str", "", given -> {
            throw new ArithmeticException("ours");
        })));
        assertThatIllegalStateException().isThrownBy(() -> new ScriptedSandbox().then(container -> container.call("broken", Map.of()))
                .run("", "", broken)).withMessage("a tool failed").withCauseInstanceOf(ArithmeticException.class);
    }

    @Test
    void theFiveHundredthCallIsAnsweredAndNoMore() {
        Ended ended = run(container -> {
            for (int i = 0; i < 500; i++) {
                container.call("get_customer", Map.of("customer", "C-287"));
            }
            container.print("500");
        });
        assertThat(ended.printed()).isEqualTo("500");
    }

    /** Python that never gets ready is no program's fault, and a late "ready" doesn't start one any more. */
    @Test
    void withoutReadyThereWasNoSandbox() throws Exception {
        for (String first : new String[] {"", "{\"ready\": false}\n", END.formatted("x") + "\n"}) {
            long start = System.nanoTime();
            Ended ended = new Conversation(new ByteArrayInputStream(first.getBytes(StandardCharsets.UTF_8)),
                    new ByteArrayOutputStream()).hold("", "", door, Duration.ofSeconds(5), Duration.ofSeconds(5));
            assertThat(ended.ending()).as(first).isEqualTo(Ending.NO_SANDBOX);
            assertThat(Duration.ofNanos(System.nanoTime() - start)).as("nobody waits for what is gone")
                    .isLessThan(Duration.ofSeconds(3));
        }

        Stuck late = new Stuck("{\"ready\": true}\n");
        ByteArrayOutputStream job = new ByteArrayOutputStream();
        Ended ended = new Conversation(late, job).hold("", "", door, Duration.ofMillis(50), Duration.ofSeconds(5));
        assertThat(ended.ending()).isEqualTo(Ending.NO_SANDBOX);
        late.letGo.countDown();
        assertThat(late.reader.join(Duration.ofSeconds(5))).isTrue();
        assertThat(job.size()).as("the program was never sent").isZero();
    }

    /** A program that never reads, or never writes: we stop waiting, and closing the pipes ends the talk's thread. */
    @Test
    void aTalkThatIsStuckInAPipeEndsWithIt() throws Exception {
        Stuck reading = new Stuck("");
        InputStream readyFirst = new SequenceInputStream(new ByteArrayInputStream("{\"ready\": true}\n".getBytes()), reading);
        Ended ended = new Conversation(readyFirst, new ByteArrayOutputStream())
                .hold("", "", door, Duration.ofSeconds(5), Duration.ofMillis(100));
        assertThat(ended.ending()).isEqualTo(Ending.STOPPED);
        assertThat(reading.reader).isNotNull();
        reading.letGo.countDown();
        reading.reader.join(Duration.ofSeconds(5));
        assertThat(reading.reader.isAlive()).isFalse();

        CountDownLatch letGo = new CountDownLatch(1);
        Thread[] writer = new Thread[1];
        OutputStream full = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                writer[0] = Thread.currentThread();
                try {
                    letGo.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                throw new IOException("closed");
            }
        };
        ended = new Conversation(new ByteArrayInputStream("{\"ready\": true}\n".getBytes()), full)
                .hold("", "", door, Duration.ofSeconds(5), Duration.ofMillis(100));
        assertThat(ended.reason()).startsWith("it ran longer than");
        letGo.countDown();
        writer[0].join(Duration.ofSeconds(5));
        assertThat(writer[0].isAlive()).isFalse();
    }

    /** Says nothing until it may; then its text, and the end. */
    private static final class Stuck extends InputStream {

        final CountDownLatch letGo = new CountDownLatch(1);
        volatile Thread reader;
        private final InputStream text;

        Stuck(String text) {
            this.text = new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
        }

        @Override
        public int read() throws IOException {
            reader = Thread.currentThread();
            try {
                letGo.await();
            } catch (InterruptedException e) {
                throw new IOException(e);
            }
            return text.read();
        }
    }

    private Ended run(Program program) {
        return new ScriptedSandbox().then(program).run("", "", door);
    }
}
