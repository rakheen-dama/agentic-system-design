package com.agenticsystemdesign.agentsandharnesses.contracts;

import java.util.List;

/**
 * Port: the definitions the model is offered for a scope, in the scope's order, identical on every call (they are
 * the start of the stable prompt prefix). Built by the tools package, read by the context builder.
 */
public interface ToolDefinitions {

    List<ToolDefinition> offered(ToolScope scope);
}
