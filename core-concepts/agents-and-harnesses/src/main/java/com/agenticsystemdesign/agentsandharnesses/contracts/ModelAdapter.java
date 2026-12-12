package com.agenticsystemdesign.agentsandharnesses.contracts;

/**
 * Port: one model provider (scripted, Ollama, Anthropic). An adapter only translates the request and the reply;
 * budgets, retries, pricing and logging live in the gateway, once, for every provider.
 *
 * <p>{@link #complete} blocks until the reply arrives. It must stop promptly when its thread is interrupted (the
 * activity interrupts it when the run is cancelled), throwing {@link ModelCallException} or letting the interrupt
 * surface.
 */
public interface ModelAdapter {

    /** scripted | ollama | anthropic */
    String provider();

    /** The model tag priced and logged for each call. */
    String model();

    /** Input plus output tokens the harness budgets for (enforced by the app, not the provider). */
    int contextWindow();

    /** @throws ModelCallException when the provider fails; {@link ModelCallException#costsNothing()} says how to retry */
    ModelReply complete(ModelRequest request);
}
