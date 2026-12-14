package com.agenticsystemdesign.personalassistant.broker;

import java.util.Map;

/** What the cell's browser asks the egress proxy for: a URL, and for a form submit its method and fields. */
public record WebRequest(String method, String url, Map<String, String> form) {

    public WebRequest {
        method = method == null ? "GET" : method.toUpperCase(java.util.Locale.ROOT);
        form = form == null ? Map.of() : Map.copyOf(form);
    }

    public static WebRequest get(String url) {
        return new WebRequest("GET", url, Map.of());
    }
}
