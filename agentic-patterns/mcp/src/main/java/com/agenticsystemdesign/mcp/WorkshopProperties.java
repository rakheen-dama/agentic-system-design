package com.agenticsystemdesign.mcp;

import java.nio.file.Path;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The {@code workshop.*} settings in application.yaml. Not {@code @Value}: that also evaluates a <code>#{</code> or
 * <code>${</code> inside a value, and quotes the whole value when it can't, a password in it included.
 *
 * @param roundTimeout one request to a server
 * @param callTimeout  one tool call, or one page of a listing
 */
@ConfigurationProperties("workshop")
record WorkshopProperties(Path ordersFile, Path ordersLog, String courierUrl, Duration roundTimeout,
                          Duration callTimeout) { }
