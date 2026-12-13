package com.agenticsystemdesign.evals.live;

import com.agenticsystemdesign.evals.TestcontainersConfiguration;
import com.agenticsystemdesign.evals.calibrate.Calibration;
import com.agenticsystemdesign.evals.calibrate.CalibrationItem;
import com.agenticsystemdesign.evals.calibrate.CalibrationSeeder;
import com.agenticsystemdesign.evals.grade.Judge;
import com.agenticsystemdesign.evals.grade.JudgeVersion;
import com.agenticsystemdesign.evals.grade.Rubric;
import com.agenticsystemdesign.evals.shop.ShopSeeder;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * The real judge model against the human labels, with each rubric. Reported, never a gate. Rubrics to measure:
 * {@code -Drubrics=v2-evidence,v1-lax}; splits: {@code -Dsplits=VALIDATION}.
 */
@Tag("live")
@SpringBootTest(properties = {"evals.seed-on-startup=false", "spring.docker.compose.enabled=false"})
@Import(TestcontainersConfiguration.class)
class JudgeCalibrationLiveTest {

    @Autowired
    Calibration calibration;

    @Autowired
    Judge judge;

    @Autowired
    ShopSeeder shop;

    @Autowired
    CalibrationSeeder labels;

    @Test
    void theJudgeModelAgainstTheHumanLabels() {
        shop.seed();
        labels.seed();
        for (String rubric : System.getProperty("rubrics", "v2-evidence,v1-lax").split(",")) {
            JudgeVersion v = Rubric.load(rubric).judgeWith(judge.current());
            for (String split : System.getProperty("splits", "CALIBRATION,VALIDATION").split(",")) {
                long start = System.currentTimeMillis();
                Calibration.Report r = calibration.measure(v, CalibrationItem.Split.valueOf(split));
                System.out.printf("%n=== %s %s (%s): %d items, %d votes, %d s%n", rubric, split, v.id(), r.items(),
                        r.votesCast(), (System.currentTimeMillis() - start) / 1000);
                System.out.println(r);
            }
        }
    }
}
