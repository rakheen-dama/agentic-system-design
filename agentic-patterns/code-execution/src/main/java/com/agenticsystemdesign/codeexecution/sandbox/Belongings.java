package com.agenticsystemdesign.codeexecution.sandbox;

import com.agenticsystemdesign.codeexecution.sandbox.Docker.DockerException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

/** What one run makes in Docker. When the run ends, all of it is removed, the last thing first, or named with a reason. */
public final class Belongings {

    /**
     * Something that may still be there.
     *
     * @param what such as "container asd-code-execution-..."
     * @param why  can be in Docker's words
     */
    public record LeftOver(String what, String why) { }

    private record Thing(String what, List<String> removal) { }

    private final Docker docker;
    private final Deque<Thing> made = new ArrayDeque<>();
    private final List<LeftOver> leftOvers = new ArrayList<>();

    public Belongings(Docker docker) {
        this.docker = docker;
    }

    /** @return its name; it doesn't run yet */
    public String container(List<String> settings) throws DockerException {
        String name = name();
        make(new Thing("container " + name, List.of("rm", "--force", name)),
                List.of("create", "--name", name, "--label", docker.label(), "--pull", "never"), settings);
        return name;
    }

    /** One with no way out: containers in it reach each other, and nothing else. */
    public String network() throws DockerException {
        String name = name();
        make(new Thing("network " + name, List.of("network", "rm", name)),
                List.of("network", "create", "--internal", "--label", docker.label()), List.of(name));
        return name;
    }

    /** Docker has answered before anybody uses the thing, so its removal can't overtake its creation. */
    private void make(Thing thing, List<String> order, List<String> settings) throws DockerException {
        try {
            docker.order(Stream.concat(order.stream(), settings.stream()).toArray(String[]::new));
            made.push(thing);
        } catch (DockerException e) {
            if (e.noAnswer) {
                leftOvers.add(new LeftOver(thing.what(), "nobody knows whether Docker made it"));
            }
            throw e;
        }
    }

    /** @return what may still be there */
    public List<LeftOver> removeAll() {
        boolean interrupted = Thread.interrupted(); // also when nobody waits for the run any more
        while (!made.isEmpty()) {
            Thing thing = made.pop();
            try {
                docker.order(thing.removal().toArray(String[]::new));
            } catch (DockerException e) {
                leftOvers.add(new LeftOver(thing.what(), e.getMessage()));
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
        return List.copyOf(leftOvers);
    }

    private static String name() {
        return "asd-code-execution-" + UUID.randomUUID();
    }
}
