package com.agenticsystemdesign.a2a.desk.partner;

/** Makes a partner's words fit to show: dish names, reasons, questions, errors, ids. They are outside data. */
public final class PartnerText {

    private static final int LONGEST = 80;

    private PartnerText() { }

    /** Without control, format and line-breaking characters, and at most {@value #LONGEST} characters long. */
    public static String shown(String theirs) {
        if (theirs == null) {
            return "";
        }
        return theirs.replaceAll("[\\p{C}\\p{Zl}\\p{Zp}]+", " ").strip().codePoints().limit(LONGEST)
                .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();
    }
}
