package com.agenticsystemdesign.personalassistant.cell;

import java.util.List;

/**
 * A part of the agent that runs in each user's cell: its workflow types, and its activities built for one cell.
 * {@code temporal.Workers} gives every user a worker on {@code cell-<user>} with every component's workflows and
 * the activities built from that user's {@link Cell}.
 */
public interface CellComponent {

    default List<Class<?>> workflowTypes() {
        return List.of();
    }

    /** Activity implementations bound to this cell (its database, its broker session). */
    List<Object> activitiesFor(Cell cell);
}
