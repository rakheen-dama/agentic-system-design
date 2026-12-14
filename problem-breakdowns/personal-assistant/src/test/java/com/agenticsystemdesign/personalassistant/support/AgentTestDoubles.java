package com.agenticsystemdesign.personalassistant.support;

import com.agenticsystemdesign.personalassistant.cell.Cell;
import com.agenticsystemdesign.personalassistant.cell.CellComponent;
import com.agenticsystemdesign.personalassistant.world.World;
import java.util.List;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * WP-B's stand-ins for the parts built in parallel: the broker (WP-A, also the executor on the {@code broker} queue)
 * and memory (WP-C, with a memory workflow that takes the finished-task signals). Integration removes this class.
 */
@TestConfiguration(proxyBeanMethods = false)
public class AgentTestDoubles {

    @Bean
    FakeBroker fakeBroker(World world, JdbcClient control) {
        return new FakeBroker(world, control);
    }

    @Bean
    FakeMemories fakeMemories() {
        return new FakeMemories();
    }

    @Bean
    CellComponent fakeMemoryWorkflow() {
        return new CellComponent() {
            @Override
            public List<Class<?>> workflowTypes() {
                return List.of(NoopMemoryWorkflow.class);
            }

            @Override
            public List<Object> activitiesFor(Cell cell) {
                return List.of();
            }
        };
    }
}
