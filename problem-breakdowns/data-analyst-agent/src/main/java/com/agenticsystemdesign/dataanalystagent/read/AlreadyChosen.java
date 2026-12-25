package com.agenticsystemdesign.dataanalystagent.read;

/** A second click, or a choice that this question never had. */
public class AlreadyChosen extends RuntimeException {

    AlreadyChosen() {
        super("this question has its choice already, or was never offered this one. Please ask it again");
    }
}
