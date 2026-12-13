package com.agenticsystemdesign.rag.ingest;

/** pgvector's text form, {@code [0.1,0.2,...]}: the SQL casts it, so no pgvector JDBC type is needed. */
final class Vectors {

    private Vectors() { }

    static String literal(float[] v) {
        StringBuilder s = new StringBuilder(v.length * 12).append('[');
        for (int i = 0; i < v.length; i++) {
            s.append(i == 0 ? "" : ",").append(v[i]);
        }
        return s.append(']').toString();
    }

    static float[] parse(String text) {
        String[] parts = text.substring(1, text.length() - 1).split(",");
        float[] v = new float[parts.length];
        for (int i = 0; i < parts.length; i++) {
            v[i] = Float.parseFloat(parts[i]);
        }
        return v;
    }
}
