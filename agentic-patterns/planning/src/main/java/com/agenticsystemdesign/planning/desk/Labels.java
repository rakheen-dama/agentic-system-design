package com.agenticsystemdesign.planning.desk;

/** How pressing a job is. The model picks one word of each kind; what the words are worth is decided here. */
public record Labels(Urgency urgency, Impact impact) {

    public enum Urgency {
        NOW(6), THIS_WEEK(3), WHENEVER(0);

        private final int points;

        Urgency(int points) {
            this.points = points;
        }
    }

    public enum Impact {
        SAFETY(4), BUSINESS(2), HOUSEKEEPING(0);

        private final int points;

        Impact(int points) {
            this.points = points;
        }
    }

    /** For a job that nobody could label: neither first nor last. */
    static final Labels MIDDLE = new Labels(Urgency.THIS_WEEK, Impact.BUSINESS);

    /** 0 to 10 */
    public int score() {
        return urgency.points + impact.points;
    }
}
