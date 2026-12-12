package com.agenticsystemdesign.agentsandharnesses.contracts;

/** The sandbox couldn't run anything (Docker down, image missing). A verifier that sees it says UNVERIFIED. */
public class SandboxUnavailableException extends RuntimeException {

    public SandboxUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
