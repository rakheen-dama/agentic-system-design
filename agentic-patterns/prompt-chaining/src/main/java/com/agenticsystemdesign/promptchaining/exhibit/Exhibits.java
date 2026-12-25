package com.agenticsystemdesign.promptchaining.exhibit;

import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** The museum's catalogue. It never changes here: corrected notes belong to the chain that got them. */
@Component
public class Exhibits {

    private final List<Exhibit> exhibits = MuseumFile.read().exhibits();

    public Optional<Exhibit> find(String id) {
        return exhibits.stream().filter(exhibit -> exhibit.id().equals(id)).findFirst();
    }
}
