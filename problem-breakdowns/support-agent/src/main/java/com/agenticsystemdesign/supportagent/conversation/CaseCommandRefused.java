package com.agenticsystemdesign.supportagent.conversation;

/**
 * The case workflow refused a command (a wrong binding hash, a rep who doesn't own the case, a duplicate claim...).
 * Controllers answer 409 with the message: it is written for the person who sent the command.
 */
public class CaseCommandRefused extends RuntimeException {

    public CaseCommandRefused(String message, Throwable cause) {
        super(message, cause);
    }
}
