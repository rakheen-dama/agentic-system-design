package com.agenticsystemdesign.codeexecution.tools;

import com.agenticsystemdesign.codeexecution.shop.CustomersBook;
import com.agenticsystemdesign.codeexecution.shop.VanApp;
import com.agenticsystemdesign.codeexecution.tools.Tool.Format;
import com.agenticsystemdesign.codeexecution.tools.Tool.Parameter;
import java.time.LocalDate;
import java.util.List;

/** What the assistant may ask of the two systems. Both tools only read: what changes something isn't for programs. */
public final class ShopTools {

    private static final String DELIVERIES = """
            The van's app: all deliveries from first_day to last_day, both YYYY-MM-DD, in the order of the stops. \
            Each is {"id": 5001, "day": "2027-03-02", "round": "A", "customer": "C-214", "week": 1, "due": "10:30", \
            "minutes_late": -9, "late": False}. "week" is 1 to 4. "minutes_late" is 25 for a box that came 25 minutes \
            late, -9 for one that came 9 minutes early, and None if the box never came.""";
    private static final String CUSTOMER = """
            The customers' book: one customer, {"id": "C-214", "name": "Ada Quill", "village": "Stile End", \
            "box": "small" | "medium" | "large", "since": "2025-10-04", "note": "free text, such as an allergy"}.""";

    private ShopTools() { }

    public static List<Tool> over(VanApp van, CustomersBook book) {
        return List.of(
                new Tool("list_deliveries",
                        List.of(new Parameter("first_day", Format.DAY), new Parameter("last_day", Format.DAY)),
                        "list[dict]", DELIVERIES,
                        given -> van.between(LocalDate.parse(given.get("first_day")),
                                LocalDate.parse(given.get("last_day")))),
                new Tool("get_customer", List.of(new Parameter("customer", Format.CUSTOMER)), "dict", CUSTOMER,
                        given -> book.find(given.get("customer"))));
    }
}
