package com.agenticsystemdesign.personalassistant.world;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /world/sites/{host}/...}: a fake site's page as an anonymous visitor sees it, for a person watching the
 * demo. The agent never comes this way: its browser reaches sites only through the broker's egress proxy.
 */
@RestController
class WorldSiteView {

    private final World world;

    WorldSiteView(World world) {
        this.world = world;
    }

    @GetMapping("/world/sites/{host}/**")
    ResponseEntity<String> page(@PathVariable String host, HttpServletRequest request) {
        String prefix = "/world/sites/" + host;
        String path = request.getRequestURI().substring(request.getRequestURI().indexOf(prefix) + prefix.length());
        String query = request.getQueryString() == null ? "" : "?" + request.getQueryString();
        var page = world.fetch("GET", "https://" + host + (path.isEmpty() ? "/" : path) + query, Map.of(), null);
        return ResponseEntity.status(page.status()).contentType(MediaType.TEXT_HTML).body(page.html());
    }
}
