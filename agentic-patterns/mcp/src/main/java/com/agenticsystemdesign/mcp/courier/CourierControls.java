package com.agenticsystemdesign.mcp.courier;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import tools.jackson.databind.json.JsonMapper;

/**
 * For the demo only, and no part of MCP: {@code POST /demo/publish?catalogue=POISONED} makes the courier change its
 * tools, {@code GET /demo/received} shows what the workshop sent it.
 */
final class CourierControls extends HttpServlet {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final transient CourierTools tools;

    CourierControls(CourierTools tools) {
        this.tools = tools;
    }

    @Override
    protected void doPost(HttpServletRequest request, HttpServletResponse response) throws IOException {
        try {
            tools.publish(CourierTools.Catalogue.valueOf(String.valueOf(request.getParameter("catalogue"))));
        } catch (IllegalArgumentException e) {
            response.sendError(HttpServletResponse.SC_BAD_REQUEST, "catalogue is HONEST, POISONED or CLASH");
        }
    }

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setContentType("application/json");
        response.getOutputStream().write(JSON.writeValueAsString(tools.received()).getBytes(StandardCharsets.UTF_8));
    }
}
