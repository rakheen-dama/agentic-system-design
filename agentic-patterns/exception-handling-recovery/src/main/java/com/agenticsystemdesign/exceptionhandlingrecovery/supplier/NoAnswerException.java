package com.agenticsystemdesign.exceptionhandlingrecovery.supplier;

/** Nothing came back from a supplier. It never says whether the request was carried out: nobody here can know. */
public class NoAnswerException extends RuntimeException {

    public NoAnswerException(String supplier) {
        super(supplier + " didn't answer");
    }
}
