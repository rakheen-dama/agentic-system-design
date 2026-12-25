package com.agenticsystemdesign.dataanalystagent.naive;

import com.agenticsystemdesign.dataanalystagent.desk.Sight;
import com.agenticsystemdesign.dataanalystagent.gateway.Message;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelGateway;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelRequest;
import com.agenticsystemdesign.dataanalystagent.read.Option;
import com.agenticsystemdesign.dataanalystagent.read.Outcome;
import com.agenticsystemdesign.dataanalystagent.read.QuestionReader;
import com.agenticsystemdesign.dataanalystagent.read.Reading;
import com.agenticsystemdesign.dataanalystagent.run.Run;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The usual way to read a question: the model fills in a form, and what it leaves out, nobody notices. */
@Component
public class FormReader {

    public record Form(List<String> figures, String splitBy, String place, String film, String when,
                       String leftOut) { }

    private static final String SYSTEM = "You read questions from the staff of Saltmarsh Cinemas and fill in a form. "
            + "You don't answer the question. Another program looks up the figures.";
    private static final String USER = """
            Figures we have an agreed definition for:
            - takings: all money taken: tickets, snacks and booking fees, less refunds
            - box_office: money from tickets alone, before refunds; the figure film distributors get
            - snack_sales: money from snacks and drinks, before refunds
            - booking_fees: fees paid for booking online
            - refunds: money given back to customers
            - tickets_sold: number of tickets sold
            - orders: number of orders paid
            - average_ticket_price: what one ticket cost on average
            - snacks_per_ticket: snack money for each ticket sold
            - takings_per_open_day: average takings for each day a cinema was open

            Cinemas: Gull Point, Ferry Road, Tidewell, Lantern Quay, Millfold, Old Granary, Highcombe, Nettlebridge. \
            Regions: Coast, Inland.
            Films: The Salt Road, Paper Lanterns, Nine Minutes to Dover, Bramble and the Moon, The Quiet Ferryman, \
            Hollow Crown Lane, Otters!.

            Question: %s

            Fill in the form:
            - figures: every figure from the list that the question could mean; two or more if it can be read in more \
            than one way; none if it asks for something else
            - split_by: what the question wants one line for each of; NONE if it wants a single figure
            - place: the cinema or region it asks about; ALL if it names none
            - film: the film it asks about; ALL if it names none
            - when: the words in the question that say which dates, copied exactly; empty if there are none
            - left_out: words in the question that narrow it down further and fit none of the fields above, copied \
            exactly; empty if there are none""";
    private static final String SCHEMA = """
            {"type": "object", "properties": {
              "figures": {"type": "array", "maxItems": 4, "items": {"type": "string", "enum": ["takings", "box_office",
                "snack_sales", "booking_fees", "refunds", "tickets_sold", "orders", "average_ticket_price",
                "snacks_per_ticket", "takings_per_open_day"]}},
              "split_by": {"type": "string", "enum": ["NONE", "CINEMA", "REGION", "FILM", "DAY", "WEEK", "MONTH"]},
              "place": {"type": "string", "enum": ["ALL", "Coast", "Inland", "Gull Point", "Ferry Road", "Tidewell",
                "Lantern Quay", "Millfold", "Old Granary", "Highcombe", "Nettlebridge"]},
              "film": {"type": "string", "enum": ["ALL", "The Salt Road", "Paper Lanterns", "Nine Minutes to Dover",
                "Bramble and the Moon", "The Quiet Ferryman", "Hollow Crown Lane", "Otters!"]},
              "when": {"type": "string"}, "left_out": {"type": "string"}},
             "required": ["figures", "split_by", "place", "film", "when", "left_out"]}""";

    private final ModelGateway model;
    private final JsonMapper json;
    private final QuestionReader reader;

    public FormReader(ModelGateway model, JsonMapper json, QuestionReader reader) {
        this.model = model;
        this.json = json;
        this.reader = reader;
    }

    public Form fill(String question, Run run) {
        JsonNode form = json.readTree(model.complete(run, new ModelRequest("form",
                List.of(Message.system(SYSTEM), Message.user(USER.formatted(question))), List.of(), 250, false,
                json.readTree(SCHEMA), 0.0)).content());
        return new Form(form.path("figures").valueStream().map(JsonNode::asString).toList(),
                form.path("split_by").asString(), form.path("place").asString(), form.path("film").asString(),
                form.path("when").asString(), form.path("left_out").asString());
    }

    /** What the form says, whatever is missing in it: as if somebody clicked every question of the desk away. */
    public Optional<Reading> reading(Form form, Sight sight) {
        if (form.figures().isEmpty()) {
            return Optional.empty();
        }
        List<String> said = new ArrayList<>(List.of(form.film(), form.place(), "by " + form.splitBy(), form.when()));
        said.removeAll(List.of("ALL", "by NONE"));
        String text = String.join(" ; ", said);
        Outcome outcome = reader.choose(text, new Option.Agreed(form.figures().getFirst(), List.of()), sight);
        if (outcome instanceof Outcome.Ask ask && ask.options().getFirst() instanceof Option.Agreed all) {
            outcome = reader.choose(text, all, sight);
        }
        return outcome instanceof Outcome.Read(Reading reading) ? Optional.of(reading) : Optional.empty();
    }
}
