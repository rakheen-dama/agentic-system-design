package com.agenticsystemdesign.guiagent.browser;

/** Starts a fresh browser for one run. Tests pass a scripted one. */
@FunctionalInterface
public interface Browsers {

    /** @param name what the run's screenshots are called after */
    Browser start(String name);
}
