package com.agenticsystemdesign.parallelization.fanout;

import java.util.concurrent.Callable;

/**
 * One of several pieces of work that don't need each other.
 *
 * @param work must stop when its thread is interrupted: that is how a deadline ends it
 */
public record Branch<T>(String id, Callable<T> work) { }
