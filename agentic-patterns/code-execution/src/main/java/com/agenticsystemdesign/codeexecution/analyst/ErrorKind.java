package com.agenticsystemdesign.codeexecution.analyst;

import java.util.Map;

/**
 * Python's errors in our words. The name of an error comes from the container and can be anything, a customer's name
 * too, so it counts only if it is on this list.
 */
final class ErrorKind {

    private static final String NOTHING_OUTSIDE = "no files and no network";
    private static final Map<String, String> WORDS = Map.ofEntries(
            Map.entry("NameError", "there is no such name"),
            Map.entry("UnboundLocalError", "the name has no value yet"),
            Map.entry("KeyError", "there is no such key; the number 1 and the text '1' are two keys"),
            Map.entry("IndexError", "the list is shorter than that"),
            Map.entry("AttributeError", "this kind of value has no such attribute"),
            Map.entry("TypeError", "the kinds of the values don't fit together, such as a number where text is needed, or None"),
            Map.entry("ValueError", "a value can't be used here"),
            Map.entry("ZeroDivisionError", "it divided by zero"),
            Map.entry("OverflowError", "a number is too large"),
            Map.entry("StatisticsError", "there were no values"),
            Map.entry("AssertionError", "something that it checked wasn't so"),
            Map.entry("RecursionError", "a function called itself too often"),
            Map.entry("MemoryError", "it used too much memory"),
            Map.entry("SyntaxError", "this isn't Python"),
            Map.entry("IndentationError", "the indentation is wrong"),
            Map.entry("ImportError", "it can't be imported"),
            Map.entry("ModuleNotFoundError", "only the standard library is there"),
            Map.entry("SystemExit", "it ended itself with an error"),
            Map.entry("OSError", NOTHING_OUTSIDE), Map.entry("URLError", NOTHING_OUTSIDE),
            Map.entry("gaierror", NOTHING_OUTSIDE), Map.entry("TimeoutError", NOTHING_OUTSIDE),
            Map.entry("FileNotFoundError", NOTHING_OUTSIDE), Map.entry("PermissionError", NOTHING_OUTSIDE));

    private ErrorKind() { }

    static String inOurWords(String name) {
        return WORDS.containsKey(name) ? name + ": " + WORDS.get(name) : "an error that isn't on our list";
    }
}
