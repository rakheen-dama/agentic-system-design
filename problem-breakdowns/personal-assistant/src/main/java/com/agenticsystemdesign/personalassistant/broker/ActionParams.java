package com.agenticsystemdesign.personalassistant.broker;

import java.net.URI;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * The parameters each kind of action takes, checked and normalised before anything is stored. The binding hash is
 * over these exact strings and the executor sends these exact strings, so what the card shows is what is sent.
 * Unknown keys are refused: nothing rides along unseen. Pure.
 * <ul>
 *   <li>SEND_EMAIL: {@code to} (one address), {@code subject}, {@code body};</li>
 *   <li>CREATE_EVENT: {@code title}, {@code start}, {@code end} (ISO instants), {@code attendees} (comma-separated
 *       addresses, optional);</li>
 *   <li>WEB_FORM: {@code url}, and each form field as {@code field.<name>}.</li>
 * </ul>
 */
final class ActionParams {

    static final String URL = "url";
    static final String FIELD = "field.";

    private static final Pattern EMAIL = Pattern.compile("[^\\s@,]+@[^\\s@,]+\\.[^\\s@,]+");

    private ActionParams() {
    }

    /** The parameters, trimmed and normalised (addresses lower-cased, times as UTC instants), in key order. */
    static Map<String, String> validate(ActionKind kind, Map<String, String> params) {
        var out = new TreeMap<String, String>();
        switch (kind) {
            case SEND_EMAIL -> {
                allowOnly(params, Set.of("to", "subject", "body"));
                out.put("to", email(required(params, "to")));
                out.put("subject", required(params, "subject"));
                out.put("body", required(params, "body"));
            }
            case CREATE_EVENT -> {
                allowOnly(params, Set.of("title", "start", "end", "attendees"));
                Instant start = instant(params, "start");
                Instant end = instant(params, "end");
                if (!end.isAfter(start)) {
                    throw new IllegalArgumentException("end must be after start");
                }
                out.put("title", required(params, "title"));
                out.put("start", start.toString());
                out.put("end", end.toString());
                List<String> attendees = split(params.get("attendees")).stream().map(ActionParams::email).toList();
                if (!attendees.isEmpty()) {
                    out.put("attendees", String.join(",", attendees));
                }
            }
            case WEB_FORM -> {
                out.put(URL, required(params, URL));
                params.forEach((key, value) -> {
                    if (key.equals(URL)) {
                        return;
                    }
                    if (!key.startsWith(FIELD) || key.length() == FIELD.length()) {
                        throw new IllegalArgumentException("a form's parameters are url and field.<name>: " + key);
                    }
                    out.put(key, value == null ? "" : value);
                });
            }
        }
        return Collections.unmodifiableMap(out);
    }

    /** A form submit as WEB_FORM parameters: the URL, and each field prefixed with {@code field.}. */
    static Map<String, String> webForm(String url, Map<String, String> form) {
        var params = new TreeMap<String, String>();
        params.put(URL, url);
        form.forEach((name, value) -> params.put(FIELD + name, value));
        return params;
    }

    /** A WEB_FORM's fields, without the prefix. */
    static Map<String, String> fields(Map<String, String> params) {
        var fields = new TreeMap<String, String>();
        params.forEach((key, value) -> {
            if (key.startsWith(FIELD)) {
                fields.put(key.substring(FIELD.length()), value);
            }
        });
        return fields;
    }

    static String host(Map<String, String> params) {
        String host = URI.create(params.get(URL)).getHost();
        return host == null ? "" : host.toLowerCase(Locale.ROOT);
    }

    static List<String> attendees(Map<String, String> params) {
        return split(params.get("attendees"));
    }

    private static void allowOnly(Map<String, String> params, Set<String> keys) {
        params.keySet().stream().filter(k -> !keys.contains(k)).findFirst().ifPresent(k -> {
            throw new IllegalArgumentException("unexpected parameter " + k + "; expected " + keys);
        });
    }

    private static String required(Map<String, String> params, String key) {
        String value = params.get(key);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(key + " is required");
        }
        return value.trim();
    }

    private static String email(String value) {
        String address = value.trim().toLowerCase(Locale.ROOT);
        if (!EMAIL.matcher(address).matches()) {
            throw new IllegalArgumentException("not one email address: " + value);
        }
        return address;
    }

    private static Instant instant(Map<String, String> params, String key) {
        String value = required(params, key);
        try {
            return Instant.parse(value); // a Z or an offset (+01:00)
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException(key + " must be an ISO instant such as 2026-12-18T19:30:00Z");
        }
    }

    private static List<String> split(String list) {
        return list == null ? List.of()
                : Arrays.stream(list.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }
}
