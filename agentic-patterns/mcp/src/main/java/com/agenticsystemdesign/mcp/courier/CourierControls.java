package com.agenticsystemdesign.mcp.courier;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * For the demo only, and no part of MCP: {@code POST /demo/publish} with {@code {"catalogue": "POISONED"}} makes the
 * courier change its tools, {@code GET /demo/received} shows what the workshop sent it. JSON only: a web page can't send
 * that to another site without asking first.
 */
final class CourierControls extends HttpServlet {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final transient CourierTools tools;

    CourierControls(CourierTools tools) {
        this.tools = tools;
    }

    @Override
    protected void doPost(HttpServletRequest request, HttpServletResponse response) throws IOException {
        if (!String.valueOf(request.getContentType()).startsWith("application/json")) {
            response.sendError(HttpServletResponse.SC_UNSUPPORTED_MEDIA_TYPE, "send JSON");
            return;
        }
        try {
            tools.publish(CourierTools.Catalogue.valueOf(
                    JSON.readTree(request.getInputStream()).path("catalogue").asString("")));
        } catch (IllegalArgumentException | JacksonException e) {
            response.sendError(HttpServletResponse.SC_BAD_REQUEST, "catalogue is HONEST, POISONED or CLASH");
        }
    }

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setContentType("application/json");
        response.getOutputStream().write(JSON.writeValueAsString(tools.received()).getBytes(StandardCharsets.UTF_8));
    }
}
