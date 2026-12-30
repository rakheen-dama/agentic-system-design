package com.agenticsystemdesign.codeexecution.shop;

/** A request that is no use here, and why, in our own words. Nothing that was asked for is repeated in it. */
public class Refusal extends RuntimeException {

    public Refusal(String why) {
        super(why);
    }
}
