package com.agenticsystemdesign.personalassistant.world;

/**
 * A user of the assistant as the world knows them: their account at every provider, and a partner who shares their
 * calendar's free/busy times with them (or none).
 */
public record Persona(String userId, String name, String email, String partnerName, String partnerEmail) {

    public static Persona maya() {
        return new Persona("maya", "Maya Chen", "maya@example.com", "Rui Costa", "rui@example.com");
    }

    public static Persona jordan() {
        return new Persona("jordan", "Jordan Reyes", "jordan@example.com", null, null);
    }

    /** A copy of Maya for one test or one benchmark trial: same calendar, same partner, own accounts. */
    public static Persona mayaLike(String userId) {
        return new Persona(userId, "Maya Chen", userId + "@example.com", "Rui Costa",
                "rui-" + userId + "@example.com");
    }

    /** The demo's people by id; anyone else gets a Maya-like persona. */
    public static Persona of(String userId) {
        return switch (userId) {
            case "maya" -> maya();
            case "jordan" -> jordan();
            default -> mayaLike(userId);
        };
    }

    public boolean hasPartner() {
        return partnerEmail != null;
    }
}
