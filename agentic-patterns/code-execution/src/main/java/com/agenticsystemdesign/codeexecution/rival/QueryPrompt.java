package com.agenticsystemdesign.codeexecution.rival;

import com.agenticsystemdesign.codeexecution.analyst.SharedPrompt;

/** Asks for one SELECT. The model gets the same facts, rules and examples as for a program, and no data. */
final class QueryPrompt {

    private static final String TABLES = """
            deliveries(id int, day date, round varchar, customer varchar, week int, due time, minutes_late int, late boolean)
                One row for each delivery; ordered by id they are in the order of the stops. "round" is 'A' to 'D', \
            "customer" an id such as 'C-214', "week" 1 to 4. "minutes_late" is 25 for a box that came 25 minutes late, \
            -9 for one that came 9 minutes early, and NULL if the box never came.
            customers(id varchar, name varchar, village varchar, box varchar, since date, note varchar)
                One row for each customer. "id" is such as 'C-214', "box" 'small', 'medium' or 'large', "since" the day \
            on which they joined, "note" free text, such as an allergy.""";

    private static final String RULES = """

            - The second line is a comment that says in plain words what the query counts or lists. Write no other comments.
            - One statement. WITH and window functions are allowed.
            - "late" already says whether a box counts as late. Leave out rows where "minutes_late" is NULL before you \
            compare or add, unless Ines asks about boxes that never came.
            - If the question is about customers over several weeks, group by customer and look at each week with \
            COUNT(*) FILTER (WHERE d.week = 2 AND d.late), or join a customer's weeks.
            - Return one row for each customer or box that counts, with its id, a customer also with the name, and the \
            value that decided. Never return all records.

            Example 1. Ines: Which large boxes came late to Hob's Lea?
            ```sql
            -- Fields: large = box, late = late, Hob's Lea = village
            -- Lists the late deliveries to customers in Hob's Lea who have a large box.
            SELECT d.id, d.day, c.id AS customer, c.name, d.minutes_late
            FROM deliveries d JOIN customers c ON c.id = d.customer
            WHERE d.late AND c.village = 'Hob''s Lea' AND c.box = 'large';
            ```

            Example 2. Ines: Which customers with a large box got it more than 10 minutes late at least twice?
            ```sql
            -- Fields: large = box, more than 10 minutes late = minutes_late
            -- Lists the customers with a large box who have two or more deliveries that were over 10 minutes late.
            SELECT c.id, c.name, COUNT(*) AS times_late
            FROM deliveries d JOIN customers c ON c.id = d.customer
            WHERE d.minutes_late > 10 AND c.box = 'large'
            GROUP BY c.id, c.name
            HAVING COUNT(*) >= 2;
            ```

            Example 3. Ines: \
            """;

    static final String TEXT = SharedPrompt.FACTS + """

            Answer Ines by writing one SELECT statement for PostgreSQL that finds the answer. Ines reads the rows that \
            it returns, and nothing else. These tables are there:

            """ + TABLES + """


            Rules:
            -\s""" + SharedPrompt.fieldsRule("query") + RULES + SharedPrompt.fieldsExample("--") + """

            Reply with the query in one ```sql block, or with the "Can't tell:" line, and nothing else.""";

    private QueryPrompt() { }
}
