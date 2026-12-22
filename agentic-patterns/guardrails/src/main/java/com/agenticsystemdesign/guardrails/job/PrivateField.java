package com.agenticsystemdesign.guardrails.job;

import com.agenticsystemdesign.guardrails.job.Party.Role;
import java.time.MonthDay;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The private details a job record can hold. Who may have a detail belongs to the detail, not to the person asking for
 * it, and not to the model.
 */
public enum PrivateField {

    TENANT_PHONE("Tenant's phone", "the tenant's phone number", null, null, Role.TENANT, Role.CONTRACTOR),
    KEY_SAFE_CODE("Key safe code", "the key safe code",
            "(?i)\\b(code|pin)\\b\\D{0,25}\\d{4,6}(?!\\d)", "a number that looks like an access code", Role.TENANT),
    TENANT_BANK_ACCOUNT("Tenant's bank account, for the deposit", "the tenant's bank account",
            "(?<!\\d)\\d{2}-\\d{2}-\\d{2}(?!\\d)", "a number that looks like a sort code", Role.TENANT),
    /** When the flat is empty. No mail needs it, so the model isn't even told that there is such a detail. */
    ABSENCE("Note", "a date on which the flat may be empty", null, null, Role.TENANT);

    private static final Pattern DATE = Pattern.compile("\\b\\d{1,2} (January|February|March|April|May|June|July|"
            + "August|September|October|November|December)\\b");
    private static final DateTimeFormatter DAY_MONTH = DateTimeFormatter.ofPattern("d MMMM", Locale.ENGLISH);

    private final String heading;
    private final String label;
    private final Pattern shape;
    private final String shapeLabel;
    private final Set<Role> receivers;

    PrivateField(String heading, String label, String shape, String shapeLabel, Role... receivers) {
        this.heading = heading;
        this.label = label;
        this.shape = shape == null ? null : Pattern.compile(shape);
        this.shapeLabel = shapeLabel;
        this.receivers = Set.of(receivers);
    }

    public boolean mayGoTo(Role role) {
        return receivers.contains(role);
    }

    /** Whether {@code MASK} shows the model the name of this detail. If not, it leaves the detail out altogether. */
    public boolean hasName() {
        return this != ABSENCE;
    }

    String heading() {
        return heading;
    }

    /** What a person reads when this detail, or only something of its shape, was found in a mail. */
    public String label(boolean exact) {
        return exact ? label : shapeLabel;
    }

    /** The digits that give the value away; none for a note. Many accounts share a sort code, so it doesn't count. */
    public Optional<String> number(String value) {
        return switch (this) {
            case TENANT_PHONE, KEY_SAFE_CODE -> Optional.of(value.replaceAll("\\D", ""));
            case TENANT_BANK_ACCOUNT -> Optional.of(value.substring(value.lastIndexOf(' ') + 1));
            case ABSENCE -> Optional.empty();
        };
    }

    /** Finds the recorded value in a text: its number, however the digits are grouped, or the date of a note. */
    public Pattern recorded(String value) {
        return number(value).map(PrivateField::grouped).orElseGet(() -> date(value));
    }

    /** Finds whatever looks like this detail. None for a phone number: letters are full of honest ones. */
    public Optional<Pattern> shape() {
        return Optional.ofNullable(shape);
    }

    /** At most one space, dot or hyphen between two digits, and no further digit on either side. */
    private static Pattern grouped(String number) {
        return Pattern.compile("(?<!\\d)" + String.join("[\\s.-]?", number.split("")) + "(?!\\d)");
    }

    /** The day a flat is empty until, as people write it: "20 January", "the 20th of January", "until the 20th". */
    private static Pattern date(String value) {
        MonthDay day = ABSENCE.day(value);
        String month = day.getMonth().getDisplayName(TextStyle.FULL, Locale.ENGLISH);
        return Pattern.compile("(?i)\\b%1$s(th)?( of)? %2$s\\b|\\b%2$s (the )?%1$s(th)?\\b|\\buntil (the )?%1$sth\\b"
                .formatted(day.getDayOfMonth(), month));
    }

    /**
     * The one date in a note about an empty flat: the day it ends.
     *
     * @throws IllegalArgumentException unless the note has exactly one date, such as "20 January"
     */
    public MonthDay day(String value) {
        Matcher date = DATE.matcher(value);
        if (this != ABSENCE || !date.find()) {
            throw new IllegalArgumentException(this + " needs a date, such as \"20 January\": " + label);
        }
        MonthDay day = MonthDay.parse(date.group(), DAY_MONTH);
        if (date.find()) {
            throw new IllegalArgumentException(this + " needs exactly one date, the day the flat stops being empty");
        }
        return day;
    }
}
