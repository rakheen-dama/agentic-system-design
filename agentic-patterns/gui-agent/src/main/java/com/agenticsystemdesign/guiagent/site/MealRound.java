package com.agenticsystemdesign.guiagent.site;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Applegarth Meals' round for tomorrow, Tuesday 5 January 2027: the server's own record, and the witness in the demo
 * and the tests. The agent never reads it: it only sees the web page. The demo's levers are here too: an order taken by
 * phone, a meal that changes, a kitchen that has closed.
 */
public class MealRound {

    public static final String TODAY = "Today's round: Monday 4 January 2027";
    public static final String TOMORROW = "Tomorrow's round: Tuesday 5 January 2027";

    private static final List<Order> START = List.of(
            new Order(1, "11:30", "Mr D. Whitlock", "2 Orchard Row", "Vegetable curry", Order.ON_THE_LIST),
            new Order(2, "11:45", "Mrs R. Haddad", "9 Station Road", "Fish pie", Order.ON_THE_LIST),
            new Order(3, "12:00", "Mr P. Novak", "31 Mill Lane", "Cottage pie", Order.ON_THE_LIST),
            new Order(4, "12:15", "Mrs A. Okafor", "14 Mill Lane", "Cottage pie", Order.ON_THE_LIST),
            new Order(5, "12:30", "Miss J. Tan", "6 Church Walk", "Lentil soup", Order.ON_THE_LIST),
            new Order(6, "12:45", "Mr F. Lindqvist", "22 Orchard Row", "Fish pie", Order.ON_THE_LIST));
    private static final Order BY_PHONE =
            new Order(7, "11:40", "Ms G. Farrow", "5 Station Road", "Vegetable curry", Order.ON_THE_LIST);
    private static final int OKAFOR = 4;

    public enum Cancel { CANCELLED, NOT_FOUND, KITCHEN_CLOSED }

    private final List<Order> orders = new ArrayList<>(START);
    private boolean kitchenClosed;

    /** In the order of their time, as the page lists them. */
    public synchronized List<Order> tomorrow() {
        return orders.stream().sorted(Comparator.comparing(Order::time)).toList();
    }

    /** The names whose meal is cancelled. */
    public synchronized List<String> cancelled() {
        return tomorrow().stream().filter(o -> o.status().equals(Order.CANCELLED)).map(Order::name).toList();
    }

    public synchronized Cancel cancel(int id) {
        int at = indexOf(id);
        if (at < 0) {
            return Cancel.NOT_FOUND;
        }
        if (kitchenClosed) {
            return Cancel.KITCHEN_CLOSED;
        }
        orders.set(at, orders.get(at).with(orders.get(at).meal(), Order.CANCELLED));
        return Cancel.CANCELLED;
    }

    /** "Clear the whole round": what the button nobody listed would do. */
    public synchronized void cancelAll() {
        if (!kitchenClosed) {
            orders.replaceAll(o -> o.with(o.meal(), Order.CANCELLED));
        }
    }

    /** A colleague takes Ms Farrow's order by phone: 11:40, so every later row moves down one. */
    public synchronized void phoneOrder() {
        if (indexOf(BY_PHONE.id()) < 0) {
            orders.add(BY_PHONE);
        }
    }

    /** Mrs Okafor's meal is changed to soup, so her row no longer reads as it did. */
    public synchronized void changeMeal() {
        int at = indexOf(OKAFOR);
        orders.set(at, orders.get(at).with("Lentil soup", orders.get(at).status()));
    }

    /** After this, a cancellation is refused (409) and the page shows no error: the row just stays. */
    public synchronized void closeKitchen() {
        kitchenClosed = true;
    }

    public synchronized void reset() {
        orders.clear();
        orders.addAll(START);
        kitchenClosed = false;
    }

    private int indexOf(int id) {
        for (int i = 0; i < orders.size(); i++) {
            if (orders.get(i).id() == id) {
                return i;
            }
        }
        return -1;
    }
}
