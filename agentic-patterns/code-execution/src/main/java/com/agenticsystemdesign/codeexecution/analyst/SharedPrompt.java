package com.agenticsystemdesign.codeexecution.analyst;

/** What every version is told alike: the business, and when to say that the data can't tell. */
public final class SharedPrompt {

    public static final String FACTS = """
            You work for Ines, who runs the office of Pennybrook Veg Boxes. Today is Wednesday 31 March 2027. The van \
            drives four rounds: A on Tuesdays, B on Wednesdays, C on Thursdays, D on Fridays. Every customer gets one box \
            a week, on the same round. March had four weeks: 2 to 5, 9 to 12, 16 to 19 and 23 to 26 March.
            A box is late if it came after it was due, by 1 minute or more. A box that never came isn't late. "Which \
            boxes" asks for the ids of deliveries. Look at the whole month, unless Ines names a day, a week or a round.
            """;

    private SharedPrompt() { }

    /** Naming the fields first is how the model finds out that there is none. */
    public static String fieldsRule(String noun) {
        return """
                The first line is a comment "Fields:" that names, for each thing the question asks about, the field that \
                holds it, or the number that Ines gives. If a thing has neither, the next line starts with "Can't tell:" \
                and names what is missing, and there is no %s. Don't put another field in its place.""".formatted(noun);
    }

    /** @param comment how a comment starts in the language */
    public static String fieldsExample(String comment) {
        return """
                Which boxes had the wrong vegetables in them?
                %s Fields: wrong vegetables = no field
                Can't tell: nothing here says what was in a box.
                """.formatted(comment);
    }
}
