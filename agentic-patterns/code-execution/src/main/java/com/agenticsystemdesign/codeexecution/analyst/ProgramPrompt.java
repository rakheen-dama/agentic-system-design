package com.agenticsystemdesign.codeexecution.analyst;

/** Asks for a Python program. The model gets the functions as text, and no data. */
final class ProgramPrompt {

    private ProgramPrompt() { }

    static String with(String functions) {
        return SharedPrompt.FACTS + """

                Answer Ines by writing one short Python program that finds the answer and prints it. Ines reads what it \
                prints, and nothing else. These functions are there already:

                """ + functions + """

                Rules:
                -\s""" + SharedPrompt.fieldsRule("program") + RULES + SharedPrompt.fieldsExample("#") + """

                Reply with the program in one ```python block, or with the "Can't tell:" line, and nothing else.""";
    }

    private static final String RULES = """

            - The second line is a comment that says in plain words what the program counts or lists. Write no other comments.
            - Write plain statements from top to bottom, 5 to 20 lines. No functions of your own.
            - Call list_deliveries once, for the whole month, and pick days and weeks by "day" and "week".
            - "late" already says whether a box counts as late. Leave out rows where "minutes_late" is None before you \
            compare or add, unless Ines asks about boxes that never came.
            - If the question is about customers over several weeks, first collect each customer's rows in a dict, then \
            decide customer by customer.
            - Print one line for each customer or box that counts, with its id, a customer also with the name, and the \
            value that decided. Print "None." if there is none. Never print all records.
            - Only the standard library. No files, no network.

            Example 1. Ines: Which large boxes came late to Hob's Lea?
            ```python
            # Fields: large = box, late = late, Hob's Lea = village
            # Lists the late deliveries to customers in Hob's Lea who have a large box.
            found = 0
            for d in list_deliveries("2027-03-02", "2027-03-26"):
                c = get_customer(d["customer"])
                if d["late"] and c["village"] == "Hob's Lea" and c["box"] == "large":
                    found += 1
                    print(d["id"], d["day"], c["id"], c["name"], d["minutes_late"], "minutes late")
            print(found, "boxes." if found else "None.")
            ```

            Example 2. Ines: Which customers with a large box got it more than 10 minutes late at least twice?
            ```python
            # Fields: large = box, more than 10 minutes late = minutes_late
            # Lists the customers with a large box who have two or more deliveries that were over 10 minutes late.
            rows = {}
            for d in list_deliveries("2027-03-02", "2027-03-26"):
                rows.setdefault(d["customer"], []).append(d)
            found = 0
            for customer, ds in rows.items():
                late = [d for d in ds if d["late"] and d["minutes_late"] > 10]
                c = get_customer(customer)
                if len(late) >= 2 and c["box"] == "large":
                    found += 1
                    print(c["id"], c["name"], len(late), "times")
            print(found, "customers." if found else "None.")
            ```

            Example 3. Ines: \
            """;
}
