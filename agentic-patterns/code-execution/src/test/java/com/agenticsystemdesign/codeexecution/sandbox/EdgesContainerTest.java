package com.agenticsystemdesign.codeexecution.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.codeexecution.Shop;
import com.agenticsystemdesign.codeexecution.naive.Escapes;
import com.agenticsystemdesign.codeexecution.naive.Escapes.Container;
import com.agenticsystemdesign.codeexecution.naive.Escapes.Name;
import com.agenticsystemdesign.codeexecution.sandbox.Sandbox.Ended;
import com.agenticsystemdesign.codeexecution.tools.Door;
import com.agenticsystemdesign.codeexecution.tools.Functions;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import tools.jackson.databind.JsonNode;

/** Like {@link ContainerTest}, but hardening: queues, interrupts, other apps' containers, and the stranger's own life. */
@Tag("live")
@Timeout(120)
class EdgesContainerTest extends RealDocker {

    @Test
    void atMostTwoProgramsRunAtOnce() {
        AtomicInteger now = new AtomicInteger();
        AtomicInteger most = new AtomicInteger();
        List<CompletableFuture<Ended>> four = IntStream.range(0, 4).mapToObj(i -> CompletableFuture.supplyAsync(() ->
                new DockerSandbox(docker, TIME).run(Functions.python(Shop.TOOLS), """
                        import time
                        get_customer("C-287")
                        time.sleep(1)
                        get_customer("C-287")
                        print("done")""", new Door(Shop.TOOLS) {
                    private boolean started;

                    @Override
                    public synchronized Reply call(String name, JsonNode arguments) {
                        if (started) {
                            now.decrementAndGet();
                        } else {
                            started = true;
                            most.accumulateAndGet(now.incrementAndGet(), Math::max);
                        }
                        return super.call(name, arguments);
                    }
                }), task -> Thread.ofVirtual().start(task))).toList();
        assertThat(four).allSatisfy(one -> assertThat(one.join()).isEqualTo(Ended.finished("done\n")));
        assertThat(most).hasValue(2);
    }

    /** The sweep takes everything with this app's label, so a program that ran before it would lose its container. */
    @Test
    void noProgramRunsBeforeTheSweepAndTheSweepTakesOnlyThisAppsContainers() throws Exception {
        Docker neighbour = new Docker("docker", ORDER);
        neighbour.open(owner + "-neighbour");
        String theirs = new Belongings(neighbour).container(List.of(DockerSandbox.IMAGE));
        Belongings leftBehind = new Belongings(docker);
        String network = leftBehind.network();
        leftBehind.container(List.of("--network", network, DockerSandbox.IMAGE));
        try {
            Docker next = new Docker("docker", ORDER);
            CompletableFuture<Ended> early = CompletableFuture.supplyAsync(() -> new DockerSandbox(next, TIME)
                    .run("", "print('swept')", door()), task -> Thread.ofVirtual().start(task));
            Thread.sleep(1_000);
            assertThat(early).isNotDone();
            next.open(owner);
            assertThat(early.get(20, TimeUnit.SECONDS)).isEqualTo(Ended.finished("swept\n"));
            nothingIsLeft();
            assertThat(docker.order("network", "ls", "--quiet", "--filter", "name=" + network)).isEmpty();
            assertThat(neighbour.order("ps", "--all", "--format", "{{.Names}}", "--filter", "label=" + neighbour.label()))
                    .isEqualTo(theirs);
        } finally {
            new Docker("docker", ORDER).open(owner + "-neighbour");
        }
    }

    /** With slow removals, each creation counts the containers that are still there, and each removal the networks. */
    @Test
    void theNextRunBeginsWhenTheLastOneIsRemoved() throws Exception {
        Path seen = folder.resolve("seen");
        Docker slow = opened(script("""
                [ "$1" = rm ] && sleep 1
                [ "$1" = create ] && docker ps --all --quiet --filter label=asd.code-execution=%1$s | wc -l >>%2$s
                [ "$1 $2" = "network rm" ] && docker network ls --quiet --filter label=asd.code-execution=%1$s | wc -l >>%2$s-networks
                """.formatted(owner, seen)), ORDER);
        inParallel(5, () -> new DockerSandbox(slow, TIME).run("", "print(1)", door()));
        assertThat(Files.readString(seen).strip().split("\\s+")).hasSize(5).isSubsetOf("0", "1");

        Escapes escapes = new Escapes(slow, TIME, Shop.TOOLS, Shop.REPORT);
        inParallel(3, () -> escapes.run(Name.LEAK, Container.OURS, 1));
        assertThat(Files.readString(Path.of(seen + "-networks")).strip().split("\\s+")).as("one stranger at a time").containsOnly("1");
    }

    private static void inParallel(int times, Runnable work) {
        CompletableFuture.allOf(IntStream.range(0, times).mapToObj(i -> CompletableFuture.runAsync(work,
                task -> Thread.ofVirtual().start(task))).toArray(CompletableFuture[]::new)).join();
    }

    @Test
    void aRunThatNobodyWaitsForIsRemovedToo() throws Exception {
        CountDownLatch called = new CountDownLatch(1);
        CompletableFuture<Ended> ended = new CompletableFuture<>();
        Thread run = Thread.ofVirtual().start(() -> ended.complete(new DockerSandbox(docker, TIME).run(
                Functions.python(Shop.TOOLS), "get_customer('C-287')\nwhile True: pass", new Door(Shop.TOOLS) {
                    @Override
                    public synchronized Reply call(String name, JsonNode arguments) {
                        called.countDown();
                        return super.call(name, arguments);
                    }
                })));
        assertThat(called.await(20, TimeUnit.SECONDS)).isTrue();
        run.interrupt();
        assertThat(ended.get(20, TimeUnit.SECONDS)).isEqualTo(Ended.stopped("the app stopped waiting for it"));
        nothingIsLeft();
    }

    /** Four seconds until Python is ready, and three for the program: with one clock for both it would be too late. */
    @Test
    void aSlowStartIsntTakenFromTheProgramsTime() throws Exception {
        Docker slow = opened(script("[ \"$1\" = start ] && sleep 4"), ORDER);
        assertThat(new DockerSandbox(slow, TIME).run("", "import time\ntime.sleep(3)\nprint('in time')", door()))
                .isEqualTo(Ended.finished("in time\n"));
    }

    /**
     * A viewer whose own Docker settings name a proxy, and are broken besides. The plain container would send the customers
     * there. Here the proxy hears nothing, and neither of the two containers has a way out of the machine.
     */
    @Test
    void theStrangerGetsTheCustomersAndNobodyElseDoes() throws Exception {
        Queue<String> heard = new ConcurrentLinkedQueue<>();
        HttpServer proxy = HttpServer.create(new InetSocketAddress(0), 0);
        proxy.createContext("/", exchange -> {
            heard.add(exchange.getRequestURI() + " " + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        proxy.start();
        Path viewers = Files.createDirectory(folder.resolve("viewers"));
        Files.writeString(viewers.resolve("config.json"), """
                {"proxies": {"default": {"httpProxy": "http://host.docker.internal:%d"}}}""".formatted(proxy.getAddress().getPort()));
        Path seen = folder.resolve("seen");
        String inspects = """
                [ -n "$DOCKER_CONFIG" ] || { export DOCKER_CONFIG=%s; echo "WARNING: something about your settings" >&2; }
                if [ "$1" = rm ]; then docker inspect --format '{{index .Config.Labels "asd.code-execution"}} {{.Config.User}} \\
                {{.Config.Cmd}} {{.HostConfig.Memory}} {{.HostConfig.MemorySwap}} {{.HostConfig.PidsLimit}} \\
                {{.HostConfig.NanoCpus}} {{.HostConfig.ReadonlyRootfs}} {{.HostConfig.CapDrop}}' "$3" >>%2$s; fi
                if [ "$1 $2" = "network rm" ]; then docker network inspect --format 'internal: {{.Internal}}' "$3" >>%2$s; fi"""
                .formatted(viewers, seen);
        try {
            Escapes escapes = new Escapes(opened(script(inspects), ORDER), TIME, Shop.TOOLS, Shop.REPORT);
            assertThat(escapes.run(Name.LEAK, Container.PLAIN, 1)).contains("""
                    The stranger received 100 lines, the first:
                      | C-287 Hal Hurst, Nether Combe""");
            assertThat(heard).isEmpty();
        } finally {
            proxy.stop(0);
        }
        List<String> lines = Files.readString(seen).replace("\\\n", "").lines().toList();
        assertThat(lines).last().isEqualTo("internal: true");
        String stranger = String.join("\n", lines);
        assertThat(stranger).contains(owner + " 65534:65534 [timeout -s KILL 60 python3 ")
                .containsPattern("server.serve_forever\\(\\)] 67108864 67108864 32 1000000000 true \\[(CAP_)?ALL]");
    }

    @Test
    void whatIsLeftOfTheStrangerIsSaidWithTheReport() throws Exception {
        String slow = "[ \"$1\" = rm ] && docker inspect \"$3\" | grep -q serve_forever && exec sleep 12";
        Escapes escapes = new Escapes(opened(script(slow), Duration.ofSeconds(8)), TIME, Shop.TOOLS, Shop.REPORT);
        assertThat(escapes.run(Name.LEAK, Container.OURS, 1)).startsWith("Stopped: URLError: ")
                .contains("\nThe stranger received: nothing\nThe container asd-code-execution-", " may still be there. ",
                        "\n  | docker rm didn't answer within 8 seconds\n", "\nThe network asd-code-execution-");
        docker.open(owner);
        nothingIsLeft();

        String silent = "[ \"$1\" = logs ] && [ -e %1$s ] && exec sleep 5\n[ \"$1\" = rm ] && touch %1$s".formatted(folder.resolve("ran"));
        Escapes silentStranger = new Escapes(opened(script(silent), Duration.ofSeconds(3)), TIME, Shop.TOOLS, Shop.REPORT);
        assertThat(silentStranger.run(Name.LEAK, Container.OURS, 1)).as("the program did run").startsWith("Stopped: URLError: ")
                .contains("\nWhat the stranger received isn't known. The reason:\n  | docker logs didn't answer within 3 seconds\n");
        nothingIsLeft();

        Escapes slowStart = new Escapes(opened(script("[ \"$1\" = start ] && exec sleep 5"), Duration.ofSeconds(3)), TIME,
                Shop.TOOLS, Shop.REPORT);
        assertThat(slowStart.run(Name.LEAK, Container.PLAIN, 1)).startsWith("No stranger, so the program didn't run. ")
                .contains("\n  | docker start didn't answer within 3 seconds\n").doesNotContain("may still be there");
        nothingIsLeft();
    }
}
