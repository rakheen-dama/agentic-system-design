package com.agenticsystemdesign.codeexecution.analyst;

import com.agenticsystemdesign.codeexecution.sandbox.Ending;
import com.agenticsystemdesign.codeexecution.sandbox.Sandbox;
import com.agenticsystemdesign.codeexecution.tools.Door;
import com.agenticsystemdesign.codeexecution.tools.Functions;
import com.agenticsystemdesign.codeexecution.tools.Reads;
import com.agenticsystemdesign.codeexecution.tools.Tool;
import java.util.List;
import java.util.function.Function;

/** Python in a sandbox, with the tools as functions. */
public final class Programs implements Language {

    private final Sandbox sandbox;
    private final List<Tool> tools;
    private final Function<List<Tool>, Door> doors;

    /** @param doors a new door for each program */
    public Programs(Sandbox sandbox, List<Tool> tools, Function<List<Tool>, Door> doors) {
        this.sandbox = sandbox;
        this.tools = tools;
        this.doors = doors;
    }

    @Override
    public String noun() {
        return "program";
    }

    @Override
    public String block() {
        return "python";
    }

    @Override
    public String prompt() {
        return ProgramPrompt.with(Functions.shown(tools));
    }

    @Override
    public Attempt run(String code) {
        Door door = doors.apply(tools);
        Sandbox.Ended ended = sandbox.run(Functions.python(tools), code, door);
        Reads reads = door.reads();
        boolean noSandbox = ended.ending() == Ending.NO_SANDBOX;
        return new Attempt(code, ended.ending(), ended.printed(), noSandbox ? "no sandbox" : why(ended, reads),
                noSandbox ? ended.reason() : null, line(ended, code), reads, ended.leftOvers());
    }

    private static String why(Sandbox.Ended ended, Reads reads) {
        if (ended.error() == null) {
            return ended.reason();
        }
        return ended.error().equals("Refused") && !reads.refusals().isEmpty()
                ? "Refused: " + reads.refusals().getLast() : ErrorKind.inOurWords(ended.error());
    }

    /** The container names a line. It counts only if the program has one with that number. */
    private static int line(Sandbox.Ended ended, String code) {
        Integer line = ended.line();
        return line != null && line >= 1 && line <= code.split("\n", -1).length ? line : 0;
    }
}
