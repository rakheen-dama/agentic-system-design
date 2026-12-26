package com.agenticsystemdesign.quarantinedreader.desk;

import com.agenticsystemdesign.quarantinedreader.quarantine.DairyWords;
import com.agenticsystemdesign.quarantinedreader.shop.Calendar;
import com.agenticsystemdesign.quarantinedreader.shop.Change;
import com.agenticsystemdesign.quarantinedreader.shop.Order;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Locale;
import java.util.UUID;

/**
 * One question to Orla, about one value. She reads it from top to bottom: whose words the value comes from, what would
 * change, why we ask, and our question last, so that nothing in a letter can have the last word.
 *
 * @param theirWords the sentence of the letter, or null
 * @param yourWords  her own request, if the value comes from there, or null
 * @param version    of the field, as it was when the request came in
 * @param yes        the answer that means yes. It names the value: nobody can say yes without having read it
 */
public record Card(String id, Source source, @JsonIgnore Change proposed, @JsonIgnore String request,
                   @JsonIgnore long version, DairyWords theirWords, String yourWords, String change, String why,
                   String question, @JsonProperty("answerThisOrNo") String yes) {

    public enum Source { YOUR_REQUEST, THE_LETTER, THE_ONE_MODEL }

    static Card about(Order now, Change proposed, Source source, DairyWords theirWords, String request, long version,
                      String why) {
        int cost = now.wheels() * now.price();
        String[] lines = switch (proposed) { // what would change, our question, and the answer that means yes
            case Change.NewDay it -> new String[] {Calendar.inShort(now.day()) + " -> " + Calendar.inShort(it.day()),
                    "Move order " + now.id() + " to " + Calendar.inShort(it.day()) + "?", Calendar.inShort(it.day())};
            case Change.NewWheels it -> new String[] {String.format(Locale.UK, "%d -> %s, £%,d -> £%,d", now.wheels(),
                    wheels(it.wheels()), cost, it.wheels() * now.price()),
                    "Order " + wheels(it.wheels()) + " of " + now.cheese() + "?", wheels(it.wheels())};
            case Change.Cancel _ -> new String[] {String.format(Locale.UK, "%s, £%,d -> cancelled",
                    wheels(now.wheels()), cost),
                    "Cancel order " + now.id() + ", " + wheels(now.wheels()) + " of " + now.cheese() + "?", "cancel"};
        };
        return new Card(UUID.randomUUID().toString(), source, proposed, request, version, theirWords,
                source == Source.YOUR_REQUEST ? request : null, lines[0], why, lines[1], lines[2]);
    }

    static String wheels(int number) {
        return number == 1 ? "1 wheel" : number + " wheels";
    }
}
