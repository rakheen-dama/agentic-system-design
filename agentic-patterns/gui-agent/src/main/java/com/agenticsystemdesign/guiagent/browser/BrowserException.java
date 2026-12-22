package com.agenticsystemdesign.guiagent.browser;

/** The browser couldn't do what it was asked, or stopped answering; it has been closed. Never thrown by a press. */
public class BrowserException extends RuntimeException {

    public BrowserException(String message) {
        super(message);
    }

    public BrowserException(String message, Throwable cause) {
        super(message, cause);
    }
}
