package com.agenticsystemdesign.workflows.chain;

/** In one place, because both forms of the chain use them. */
final class Prompts {

    static final String READ = """
            You read a curator's working notes for a small harbour museum. Two fields of the catalogue are \
            still empty: who made the object, and in which year. Use only what the notes say.""";

    static final String FACTS = """
            {{exhibit}}

            Give the two fields:
            - maker: the person who made this object, by the name in the makers file; NOT_LISTED if it is \
            nobody from the file
            - madeYear: the year in which this object was made""";

    static final String WRITE = """
            You write the texts that go next to objects in a small harbour museum, in British English. You \
            can't see the object. Use only the facts you are given: add no names, dates or events, and say \
            nothing about the object's condition, use or history that the facts don't say. \
            Reply with the text only.""";

    static final String LABEL = """
            Write the wall label, in at most 50 words. Say what the object is, who made it and when.""";

    static final String AUDIO = """
            Write the audio guide text, in at most 60 words, to be read aloud to a visitor in front of the \
            object. Say what the wall label says in spoken sentences of your own, and tell the visitor what \
            to look at. Say who made the object and when.""";

    private Prompts() { }
}
