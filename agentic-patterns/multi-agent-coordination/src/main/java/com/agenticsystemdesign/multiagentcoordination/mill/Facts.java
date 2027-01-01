package com.agenticsystemdesign.multiagentcoordination.mill;

/** What code knows of an entry, and a customer may ask for. {@code toString} is how a model reads it. */
public sealed interface Facts {

    record Music(boolean loud, boolean dance, String style) implements Facts {
        @Override
        public String toString() {
            return "%s, %s, %s".formatted(style, loud ? "loud" : "not loud", dance ? "for dancing" : "for listening");
        }
    }

    record Supper(boolean vegan, boolean nutFree, boolean glutenFree, boolean hot, boolean seated) implements Facts {
        @Override
        public String toString() {
            return String.join(", ", hot ? "hot" : "cold", seated ? "sitting at tables" : "standing",
                    vegan ? "has vegan dishes" : "nothing vegan", nutFree ? "no nuts" : "has nuts",
                    glutenFree ? "no gluten" : "has gluten");
        }
    }

    record Games(int youngest, int oldest, boolean quiet) implements Facts {
        @Override
        public String toString() {
            return "ages %d to %d, %s".formatted(youngest, oldest, quiet ? "quiet" : "noisy");
        }
    }
}
