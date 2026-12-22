package com.agenticsystemdesign.guiagent.browser;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The {@code gui.*} settings in application.yaml.
 *
 * @param node          the Node 24 that runs the driver
 * @param driver        the path of {@code ts/src/driver.ts}
 * @param screenshots   a folder for a picture of every look; empty for none
 * @param answerTimeout how long one command to the driver may take; then its browser is killed
 * @param holdApproval  how long a card keeps its browser and page open for a person
 */
@ConfigurationProperties("gui")
public record GuiProperties(int sitePort, String node, String driver, String screenshots, Duration answerTimeout,
                            Duration holdApproval) {

    public GuiProperties {
        if (answerTimeout == null || answerTimeout.isNegative() || answerTimeout.isZero()
                || holdApproval == null || holdApproval.isNegative() || holdApproval.isZero()) {
            throw new IllegalArgumentException("gui.answer-timeout and gui.hold-approval must be above zero");
        }
    }
}
