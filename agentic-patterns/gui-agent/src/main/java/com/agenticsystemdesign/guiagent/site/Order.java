package com.agenticsystemdesign.guiagent.site;

/** One meal on tomorrow's round, as the charity's own list holds it. */
public record Order(int id, String time, String name, String address, String meal, String status) {

    public static final String ON_THE_LIST = "On the list";
    public static final String CANCELLED = "Cancelled";

    Order with(String newMeal, String newStatus) {
        return new Order(id, time, name, address, newMeal, newStatus);
    }
}
