package lane.marrow.rent;

import java.time.LocalDate;

/** A season's rent for one plot, owed once {@code due} has passed. */
public record Invoice(String plotId, long pence, LocalDate due) { }
