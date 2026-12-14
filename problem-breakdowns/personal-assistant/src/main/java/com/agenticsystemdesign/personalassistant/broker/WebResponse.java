package com.agenticsystemdesign.personalassistant.broker;

/**
 * What the egress proxy answered.
 *
 * @param outcome PAGE (the page, fetched without the user's session), HELD (a submit became an action awaiting
 *                approval: {@code held}), REFUSED (a host not on the allowlist, a method the proxy doesn't pass)
 */
public record WebResponse(Outcome outcome, String url, int status, String html, ActionView held, String reason) {

    public enum Outcome { PAGE, HELD, REFUSED }

    public static WebResponse page(String url, int status, String html) {
        return new WebResponse(Outcome.PAGE, url, status, html, null, null);
    }

    public static WebResponse held(String url, ActionView action) {
        return new WebResponse(Outcome.HELD, url, 0, null, action, null);
    }

    public static WebResponse refused(String url, String reason) {
        return new WebResponse(Outcome.REFUSED, url, 0, null, null, reason);
    }
}
