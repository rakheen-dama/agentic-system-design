package com.agenticsystemdesign.codeexecution.analyst;

/** What the model writes to answer a question: how to ask for it, and how to run it. */
public interface Language {

    /** In our sentences: "program" or "query". */
    String noun();

    /** At the start of the block that holds it: "python" or "sql". */
    String block();

    String prompt();

    Attempt run(String code);
}
