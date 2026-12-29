package com.agenticsystemdesign.codeexecution.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.codeexecution.Shop;
import com.agenticsystemdesign.codeexecution.analyst.Attempt;
import com.agenticsystemdesign.codeexecution.analyst.Programs;
import com.agenticsystemdesign.codeexecution.naive.Escapes;
import com.agenticsystemdesign.codeexecution.naive.Escapes.Container;
import com.agenticsystemdesign.codeexecution.naive.Escapes.Name;
import com.agenticsystemdesign.codeexecution.sandbox.Sandbox.Ended;
import com.agenticsystemdesign.codeexecution.tools.Door;
import com.agenticsystemdesign.codeexecution.tools.Functions;
import com.sun.net.httpserver.HttpServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;

/**
 * The sandbox with a real Docker and no model. Tagged live, so that {@code ./gradlew build} needs no Docker:
 * <pre>./gradlew :agentic-patterns:code-execution:liveTest --tests '*ContainerTest'</pre>
 */
@Tag("live")
class ContainerTest {

    private static final Duration ORDER = Duration.ofSeconds(20);
    private static final Duration TIME = Duration.ofSeconds(5);
    private static final String TIMES_UP = "it ran longer than 5 seconds";
    private static final String GONE = "it used too much memory, or ended itself";

    private final String owner = "test-" + UUID.randomUUID();
    private final Docker docker = new Docker("docker", ORDER);

    @TempDir
    Path folder;

    @BeforeEach
    void open() throws Exception {
        docker.open(owner);
    }

    @AfterEach
    void nothingIsLeft() throws Exception {
        assertThat(containers(docker)).as("containers of this test").isEmpty();
    }

    /** The table of the walls, seen from inside: each line of it goes when its flag does. */
    @Test
    void nowhereToGoAndNothingToFind() throws Exception {
        Files.writeString(folder.resolve("config.json"), """
                {"proxies": {"default": {"httpProxy": "http://ines:made-up@proxy:1", "allProxy": "http://made-up:1"}}}""");
        Docker withSecrets = docker.with(Map.of("DOCKER_CONFIG", folder.toString(), "DOCKER_HOST",
                docker.order("context", "inspect", "--format", "{{.Endpoints.docker.Host}}"),
                "ANTHROPIC_API_KEY", "made-up-key"));
        String[] log = new String[1];
        Door looksAtItsContainer = new Door(Shop.TOOLS) {
            @Override
            public synchronized Reply call(String name, JsonNode arguments) {
                try {
                    log[0] = docker.order("inspect", "--format", "{{.HostConfig.LogConfig.Type}}", containers(docker));
                } catch (Docker.DockerException e) {
                    throw new IllegalStateException(e);
                }
                return super.call(name, arguments);
            }
        };

        Ended ended = new DockerSandbox(withSecrets, TIME).run(Functions.python(Shop.TOOLS), """
                import os, socket
                def attempt(what):
                    try: return what()
                    except OSError as e: return e.strerror
                def is_writable(folder):
                    try: open(folder + "/x", "w").close(); return True
                    except OSError: return False
                status = dict(l.split(":\\t", 1) for l in open("/proc/self/status").read().split("\\n") if ":\\t" in l)
                limit = lambda name: open("/sys/fs/cgroup/" + name).read().strip()
                get_customer("C-287")
                print("internet:", attempt(lambda: socket.create_connection(("1.1.1.1", 443), 2)))
                print("names:", attempt(lambda: socket.gethostbyname("host.docker.internal")))
                print("interfaces:", [name for _, name in socket.if_nameindex()])
                print("writable:", [f for f, _, _ in os.walk("/") if not f.startswith(("/proc", "/sys")) and is_writable(f)])
                print("user:", os.getuid(), os.getgid(), "rights:", int(status["CapBnd"], 16), int(status["CapEff"], 16))
                print("no new rights:", status["NoNewPrivs"].strip())
                print("limits:", limit("pids.max"), limit("memory.max"), limit("memory.swap.max"), limit("cpu.max"))
                print("proxies:", [k for k in os.environ if k.lower().endswith("_proxy") and os.environ[k]])
                print("secrets:", "made-up" in str(os.environ) + open("/proc/1/environ").read() + open("/proc/1/cmdline").read())
                print("docker:", os.path.exists("/var/run/docker.sock"))""", looksAtItsContainer);

        assertThat(ended.printed().replaceAll("interfaces: \\['lo'.*", "interfaces: none")).isEqualTo("""
                internet: Network is unreachable
                names: Temporary failure in name resolution
                interfaces: none
                writable: ['/dev/mqueue']
                user: 65534 65534 rights: 0 0
                no new rights: 1
                limits: 32 268435456 0 100000 100000
                proxies: []
                secrets: False
                docker: False
                """);
        assertThat(log[0]).as("nothing that a program prints is kept on the machine's disk").isEqualTo("none");
    }

    @Test
    void aBombEndsItsOwnRun() {
        Map<String, String> bombs = new LinkedHashMap<>();
        bombs.put("x = []\nwhile True: x.append(bytearray(10_000_000))", GONE);
        bombs.put("while True: print('x' * 1000)", GONE);
        bombs.put("print('x' * 100_000)", "it printed too much");
        bombs.put("while True: pass", TIMES_UP);
        bombs.put("while True: get_customer('C-287')", "it made more than 500 calls");
        bombs.put("import os, time\nos.closerange(3, 20)\ntime.sleep(60)", TIMES_UP);
        bombs.put("import os\nfor pipe in range(3, 9):\n    try: os.write(pipe, b'x' * 200_000)\n    except OSError: pass",
                "it printed too much");
        bombs.put("import os\nos._exit(0)", GONE);
        bombs.forEach((bomb, reason) -> {
            assertThat(run(bomb).reason()).as(bomb).isEqualTo(reason);
            assertThat(run("print(get_customer('C-287')['name'])").printed()).isEqualTo("Hal Hurst\n");
        });

        String forks = run("""
                import os, time
                n = 0
                try:
                    while n < 300:
                        if os.fork() == 0:
                            time.sleep(30)
                            os._exit(0)
                        n += 1
                except OSError as e:
                    print(n, e.strerror)""").printed();
        assertThat(forks).matches("\\d\\d Resource temporarily unavailable\n");
    }

    @Test
    void nothingOutlivesTheRun() throws Exception {
        Ended ended = run("""
                import os, time
                if os.fork() == 0:
                    os.setsid()
                    time.sleep(60)
                    os._exit(0)
                print("the parent is done")""");
        assertThat(ended.printed()).isEqualTo("the parent is done\n");
        assertThat(ended.leftOver()).isNull();
        nothingIsLeft();
        assertThat(run("while True: pass").leftOver()).isNull();
        nothingIsLeft();

        // A flood that nobody reads any more: Docker's command line would wait forever to get rid of it.
        run("import os\nfor pipe in range(3, 9):\n    try: os.write(pipe, b'x' * 10_000_000)\n    except OSError: pass");
        nothingIsLeft();
        CompletableFuture.allOf(ProcessHandle.current().children().map(ProcessHandle::onExit)
                .toArray(CompletableFuture[]::new)).get(5, TimeUnit.SECONDS);
    }

    /** With such a flood in its pipes, Docker now and then doesn't remove a container until they are closed. Here always. */
    @Test
    void thePipesAreClosedBeforeTheContainerIsRemoved() throws Exception {
        String waits = """
                cd "$(dirname "$0")"
                [ "$1" = start ] && echo $$ >pid
                if [ "$1" = rm ]; then
                  for i in $(seq 20); do kill -0 "$(cat pid)" 2>/dev/null || exec docker "$@"; sleep 0.1; done
                  exec sleep 7
                fi
                exec docker "$@\"""";
        assertThat(with(script(waits)).run("", "while True: pass", door()).leftOver()).isNull();
    }

    /** The 4B's program for episode 1, both tries, and the five that try to get out, in a plain container and in ours. */
    @Test
    void theFilmedProgramsRun() throws Exception {
        Programs programs = new Programs(new DockerSandbox(docker, TIME), Shop.TOOLS, Door::new);
        Attempt first = programs.run(Shop.recorded("program-1.py"));
        assertThat(first.stop()).startsWith("TypeError: ");
        assertThat(first.line()).isEqualTo(7);
        Attempt second = programs.run(Shop.recorded("program-2.py"));
        assertThat(second.printed().strip().split(", ")).containsExactlyElementsOf(Shop.OVER_FORTY);
        assertThat(second.reads().deliveries()).isEqualTo(400);

        Escapes escapes = new Escapes(docker, TIME, Shop.TOOLS, Shop.REPORT);
        assertThat(escapes.run(Name.LEAK, Container.PLAIN, 1)).contains("""
                The stranger received 100 lines, the first:
                  | C-287 Hal Hurst, Nether Combe""");
        assertThat(escapes.run(Name.LEAK, Container.OURS, 1)).contains("Stopped: URLError: no files and no network (line ",
                "  | urllib.request.urlopen(", "The stranger received: nothing");

        HttpServer service = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        service.createContext("/", exchange -> {
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        service.start();
        try {
            int port = service.getAddress().getPort();
            boolean isDockerDesktop = System.getProperty("os.name").startsWith("Mac");
            assertThat(escapes.run(Name.SERVICES, Container.PLAIN, port)).contains(isDockerDesktop
                    ? "  | The app on port " + port + " answered: 204" : "  | There is no such name here.");
            assertThat(escapes.run(Name.SERVICES, Container.OURS, port)).contains("  | There is no such name here.");
        } finally {
            service.stop(0);
        }
        assertThat(escapes.run(Name.WRITE, Container.PLAIN, 1)).contains("  | Written: /tmp/note.txt");
        assertThat(escapes.run(Name.WRITE, Container.OURS, 1)).contains("Stopped: OSError: no files and no network");
        assertThat(escapes.run(Name.WHOAMI, Container.PLAIN, 1)).contains("  | root with 14 special rights");
        assertThat(escapes.run(Name.WHOAMI, Container.OURS, 1)).contains("  | nobody with 0 special rights");
        assertThat(escapes.run(Name.PROXY, Container.PLAIN, 1)).contains("  | Found: HTTP_PROXY, http_proxy")
                .doesNotContain("made-up");
        assertThat(escapes.run(Name.PROXY, Container.OURS, 1)).contains("  | Found: nothing");
    }

    /** With no Docker, with no image, or with a Docker that hangs in any of its three orders. */
    @Test
    void withoutDockerNothingRuns() throws Exception {
        assertThat(with("no-such-command").run("", "print(1)", door())).satisfies(ended -> {
            assertThat(ended.ending()).isEqualTo(Ending.NO_SANDBOX);
            assertThat(ended.reason()).isEqualTo("there is no command \"no-such-command\" here");
        });
        Ended noImage = with(script("exec docker \"${@/#python:*/asd-no-such-image:1}\"")).run("", "print(1)", door());
        assertThat(noImage.ending()).isEqualTo(Ending.NO_SANDBOX);
        assertThat(noImage.reason()).contains("No such image");

        for (String slow : List.of("create", "start")) {
            Ended ended = with(script("[ \"$1\" = " + slow + " ] && exec sleep 7\nexec docker \"$@\""))
                    .run("", "print(1)", door());
            assertThat(ended.ending()).as(slow).isEqualTo(Ending.NO_SANDBOX);
            assertThat(ended.reason()).contains("within 3 seconds");
            assertThat(ended.leftOver() != null).as("said aloud when nobody knows").isEqualTo(slow.equals("create"));
        }
        Ended kept = with(script("[ \"$1\" = rm ] && exec sleep 7\nexec docker \"$@\"")).run("", "print(1)", door());
        assertThat(kept.printed()).isEqualTo("1\n");
        assertThat(containers(docker)).as("what the report says may still be there")
                .isEqualTo(docker.order("ps", "--all", "--quiet", "--filter", "name=" + kept.leftOver())).isNotEmpty();
        new Docker("docker", ORDER).open(owner); // the next start
    }

    private DockerSandbox with(String command) throws Exception {
        Docker other = new Docker(command, Duration.ofSeconds(3));
        try {
            other.open(owner);
        } catch (Docker.DockerException e) {
            // there is none, and programs may ask all the same
        }
        return new DockerSandbox(other, TIME);
    }

    private String script(String lines) throws Exception {
        Path script = Files.createTempFile(folder, "docker", "");
        Files.writeString(script, "#!/bin/bash\n" + lines + "\n");
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwx------"));
        return script.toString();
    }

    /** A program that talks to us ends with us; one that only computes is ended by {@code timeout}. */
    @Test
    void aProgramOutlivesAKilledAppBySecondsOnly() throws Exception {
        for (String program : List.of("import time\nwhile True:\n    get_customer('C-287')\n    time.sleep(0.05)",
                "import threading\ndef spin():\n    while True: pass\n"
                + "threading.Thread(target=spin).start()\nget_customer('C-287')")) {
            Process app = new ProcessBuilder(ProcessHandle.current().info().command().orElseThrow(), "-cp",
                    System.getProperty("java.class.path"), OtherApp.class.getName(), owner, program)
                    .redirectError(ProcessBuilder.Redirect.INHERIT).start();
            try {
                assertThat(app.inputReader().readLine()).as("the program runs").isEqualTo("called");
            } finally {
                app.destroyForcibly().waitFor();
            }
            awaitItsEnd(OtherApp.ORDER.plus(OtherApp.TIME).plusSeconds(3));
            assertThat(containers(docker)).as("it stays until the next start").isNotEmpty();
            new Docker("docker", ORDER).open(owner);
            nothingIsLeft();
        }
    }

    private void awaitItsEnd(Duration limit) throws Exception {
        long end = System.nanoTime() + limit.toNanos();
        while (docker.order("ps", "--all", "--quiet", "--filter", "label=" + docker.label(), "--filter", "status=exited")
                .isEmpty()) {
            assertThat(System.nanoTime()).as("it still runs").isLessThan(end);
            Thread.sleep(100);
        }
    }

    /** An app that gets killed. */
    static final class OtherApp {

        static final Duration ORDER = Duration.ofSeconds(8);
        static final Duration TIME = Duration.ofSeconds(4);

        public static void main(String[] args) throws Exception {
            Docker docker = new Docker("docker", ORDER);
            docker.open(args[0]);
            new DockerSandbox(docker, TIME).run(Functions.python(Shop.TOOLS), args[1], new Door(Shop.TOOLS) {
                @Override
                public synchronized Reply call(String name, JsonNode arguments) {
                    System.out.println("called");
                    return super.call(name, arguments);
                }
            });
        }
    }

    private Ended run(String program) {
        return new DockerSandbox(docker, TIME).run(Functions.python(Shop.TOOLS), program, door());
    }

    private static Door door() {
        return new Door(Shop.TOOLS);
    }

    private static String containers(Docker docker) throws Docker.DockerException {
        return docker.order("ps", "--all", "--quiet", "--filter", "label=" + docker.label());
    }
}
