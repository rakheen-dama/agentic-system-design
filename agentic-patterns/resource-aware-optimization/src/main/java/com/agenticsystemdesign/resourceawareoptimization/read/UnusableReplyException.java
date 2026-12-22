package com.agenticsystemdesign.resourceawareoptimization.read;

/** The model answered, but there are no order lines in what it wrote. The message says why. */
class UnusableReplyException extends RuntimeException {

    UnusableReplyException(String message) {
        super(message);
    }
}
