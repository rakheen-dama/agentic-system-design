package com.agenticsystemdesign.guiagent;

import com.agenticsystemdesign.guiagent.browser.Browser;
import com.agenticsystemdesign.guiagent.browser.Look;
import com.agenticsystemdesign.guiagent.browser.Verdict;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A browser that answers from a script: its looks in turn (the last one repeats), and the verdicts of its presses in
 * turn (PRESSED when none is left). It records every open, look, press and close, in order.
 */
public final class ScriptedBrowser implements Browser {

    private final Deque<Look> looks = new ArrayDeque<>();
    private final Deque<Verdict> verdicts = new ArrayDeque<>();
    private final List<String> log = new CopyOnWriteArrayList<>();

    public ScriptedBrowser looks(Look... next) {
        Collections.addAll(looks, next);
        return this;
    }

    public ScriptedBrowser verdicts(Verdict... next) {
        Collections.addAll(verdicts, next);
        return this;
    }

    @Override
    public int open(String url) {
        log.add("open " + url);
        return 200;
    }

    @Override
    public synchronized Look look() {
        log.add("look");
        return looks.size() > 1 ? looks.poll() : looks.getFirst();
    }

    @Override
    public synchronized Pressed press(int number, boolean guarded) {
        log.add("press " + number + (guarded ? "" : " unguarded"));
        Verdict verdict = verdicts.poll();
        return new Pressed(verdict == null ? Verdict.PRESSED : verdict, "scripted");
    }

    @Override
    public void close() {
        log.add("close");
    }

    /** Everything this browser was asked, in order. */
    public List<String> log() {
        return List.copyOf(log);
    }

    /** Everything it was asked after the first {@code skip} entries. */
    public List<String> logAfter(int skip) {
        return log().subList(skip, log.size());
    }

    public List<String> presses() {
        return log.stream().filter(entry -> entry.startsWith("press ")).toList();
    }

    public boolean closed() {
        return log.contains("close");
    }
}
