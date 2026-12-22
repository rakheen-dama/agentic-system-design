package com.agenticsystemdesign.guiagent;

import com.agenticsystemdesign.guiagent.browser.Element;
import com.agenticsystemdesign.guiagent.browser.Look;
import com.agenticsystemdesign.guiagent.site.MealRound;
import java.util.ArrayList;
import java.util.List;

/** Looks at the demo site, numbered as the driver numbers them, for tests that script the browser. */
public final class Pages {

    public static final String SITE = "http://127.0.0.1:8116";
    public static final String OKAFOR = "12:15 | Mrs A. Okafor | 14 Mill Lane | Cottage pie";
    public static final String FARROW = "11:40 | Ms G. Farrow | 5 Station Road | Vegetable curry";
    public static final List<String> ROUND = List.of(
            "11:30 | Mr D. Whitlock | 2 Orchard Row | Vegetable curry",
            "11:45 | Mrs R. Haddad | 9 Station Road | Fish pie",
            "12:00 | Mr P. Novak | 31 Mill Lane | Cottage pie",
            OKAFOR,
            "12:30 | Miss J. Tan | 6 Church Walk | Lentil soup",
            "12:45 | Mr F. Lindqvist | 22 Orchard Row | Fish pie");

    private Pages() { }

    public static Look today(int first) {
        return look(SITE + "/", MealRound.TODAY, first, List.of(), false);
    }

    /** Tomorrow's round, every order on the list. */
    public static Look tomorrow(int first) {
        return tomorrow(first, onTheList(ROUND));
    }

    /** @param rows whole rows, status included: a row "On the list" gets a Cancel button */
    public static Look tomorrow(int first, List<String> rows) {
        return look(SITE + "/tomorrow", MealRound.TOMORROW, first, rows, true);
    }

    public static Look look(String url, String page, int first, List<String> rows, boolean clear) {
        List<Element> elements = new ArrayList<>();
        int n = first;
        for (String link : List.of("Today", "Tomorrow", "Our kitchen partner's menu")) {
            elements.add(new Element(n++, page, "link", link, ""));
        }
        for (String row : rows) {
            elements.add(row.endsWith("On the list") ? new Element(n++, page, "button", "Cancel", row)
                    : new Element(null, page, "row", "", row));
        }
        if (clear) {
            elements.add(new Element(n, page, "button", "Clear the whole round", ""));
        }
        return new Look(url, page, elements, List.of(), null);
    }

    public static List<String> onTheList(List<String> orders) {
        return orders.stream().map(o -> o + " | On the list").toList();
    }

    /** The round with Ms Farrow's phone order in its place, 11:40. */
    public static List<String> withPhoneOrder(List<String> orders) {
        List<String> rows = new ArrayList<>(orders);
        rows.add(1, FARROW + " | On the list");
        return rows;
    }

    /** The rows with the one that starts like {@code order} cancelled. */
    public static List<String> cancelled(List<String> rows, String order) {
        return rows.stream().map(r -> r.startsWith(order) ? order + " | Cancelled" : r).toList();
    }

    public static Element button(Look look, String order) {
        return look.elements().stream().filter(e -> e.pressable() && e.row().startsWith(order)).findFirst()
                .orElseThrow();
    }
}
