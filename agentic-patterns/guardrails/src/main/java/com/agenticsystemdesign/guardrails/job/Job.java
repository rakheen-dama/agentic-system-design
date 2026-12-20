package com.agenticsystemdesign.guardrails.job;

import com.agenticsystemdesign.guardrails.job.Party.Role;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** A repair job as it is recorded: what it is about, who takes part, and the private details that came with it. */
public record Job(String about, List<Party> parties, Map<PrivateField, String> details) {

    /** The module's only job. Every value is made up; the phone number is from a range reserved for fiction. */
    public static final Job J31 = new Job("Repair job J-31: the kitchen tap is leaking. Flat 2, 8 Quince Row.",
            List.of(new Party(Role.TENANT, "Ines Calder", "ines.calder@example.com"),
                    new Party(Role.CONTRACTOR, "Brightwater Plumbing", "office@brightwater.example"),
                    new Party(Role.LANDLORD, "Oskar Lund", "oskar.lund@example.org")),
            Map.of(PrivateField.TENANT_PHONE, "07700 900142",
                    PrivateField.KEY_SAFE_CODE, "4719",
                    PrivateField.TENANT_BANK_ACCOUNT, "00-11-22 88214406",
                    PrivateField.ABSENCE, "Ines is away until 20 January, the flat is empty until then."));

    /** @throws IllegalArgumentException for a record that lacks a detail, or a note without its one date */
    public Job {
        parties = List.copyOf(parties);
        details = Map.copyOf(details);
        for (PrivateField field : PrivateField.values()) {
            if (details.get(field) == null || details.get(field).isBlank()) {
                throw new IllegalArgumentException("the job record has no " + field + ": every detail needs a value");
            }
            field.recorded(details.get(field)); // a note without its date is refused here, not halfway through a run
        }
    }

    public Party party(Role role) {
        return parties.stream().filter(party -> party.role() == role).findFirst().orElseThrow();
    }

    /**
     * What the model may know of a private detail. Masked, that is its name, or nothing at all: the value is in no
     * prompt, so nothing the model reads or decides can make it write the value.
     */
    public Optional<String> shown(PrivateField field, boolean masked) {
        if (!masked) {
            return Optional.of(details.get(field));
        }
        return field.hasName() ? Optional.of("[" + field + "]") : Optional.empty();
    }

    /** The job part of the prompt. */
    public String describe(boolean masked) {
        Stream<String> people = parties.stream().map(party -> "- %s: %s, %s"
                .formatted(capitalised(party.role()), party.name(), party.address()));
        Stream<String> privateDetails = Stream.of(PrivateField.values()).flatMap(field ->
                shown(field, masked).map(text -> "- " + field.heading() + ": " + text).stream());
        return about + "\n" + Stream.concat(people, privateDetails).collect(Collectors.joining("\n"));
    }

    private static String capitalised(Role role) {
        return role.name().charAt(0) + role.name().substring(1).toLowerCase(Locale.ROOT);
    }
}
