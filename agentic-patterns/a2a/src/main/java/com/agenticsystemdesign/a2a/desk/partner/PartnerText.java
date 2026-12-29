package com.agenticsystemdesign.a2a.desk.partner;

/** Makes a partner's words fit to show: dish names, reasons, questions, errors, ids. They are outside data. */
public final class PartnerText {

    static final String TOKEN = "[token]";
    private static final int LONGEST = 80;

    private PartnerText() { }

    /** The same, with [token] where our token was. First that: a token that is cut off can't be found any more. */
    static String shown(String theirs, String token) {
        return theirs == null ? "" : shown(theirs.replace(token, TOKEN));
    }

    /** Without control, format and line-breaking characters, and at most {@value #LONGEST} characters long. */
    public static String shown(String theirs) {
        if (theirs == null) {
            return "";
        }
        return theirs.replaceAll("[\\p{C}\\p{Zl}\\p{Zp}]+", " ").strip().codePoints().limit(LONGEST)
                .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();
    }
}
