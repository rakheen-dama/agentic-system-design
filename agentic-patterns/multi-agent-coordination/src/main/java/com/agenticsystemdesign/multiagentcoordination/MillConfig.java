package com.agenticsystemdesign.multiagentcoordination;

import com.agenticsystemdesign.multiagentcoordination.gateway.ModelGateway;
import com.agenticsystemdesign.multiagentcoordination.mill.Mill;
import com.agenticsystemdesign.multiagentcoordination.naive.SharedMapTeam;
import com.agenticsystemdesign.multiagentcoordination.naive.StaleReader;
import com.agenticsystemdesign.multiagentcoordination.plan.Plans;
import com.agenticsystemdesign.multiagentcoordination.rival.LetterReader;
import com.agenticsystemdesign.multiagentcoordination.rival.OneReader;
import com.agenticsystemdesign.multiagentcoordination.rival.PlanSearch;
import com.agenticsystemdesign.multiagentcoordination.run.Runs;
import com.agenticsystemdesign.multiagentcoordination.sheet.Rules;
import com.agenticsystemdesign.multiagentcoordination.team.PartAgent;
import com.agenticsystemdesign.multiagentcoordination.team.Team;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Puts the mill, the five versions and the plans together. */
@Configuration(proxyBeanMethods = false)
public class MillConfig {

    @Bean
    Mill mill() {
        return Mill.load();
    }

    @Bean
    Plans plans(Mill mill, ModelGateway gateway, Runs runs) {
        return new Plans(new Rules(mill), versions(mill, gateway), runs);
    }

    public static Plans.Versions versions(Mill mill, ModelGateway gateway) {
        PlanSearch search = new PlanSearch(mill);
        return (version, run, onTheWay) -> switch (version) {
            case SHARED_MAP -> new SharedMapTeam(new PartAgent(mill, gateway, run), onTheWay);
            case TEAM -> new Team(mill, new PartAgent(mill, gateway, run), true, onTheWay);
            case IN_TURN -> new Team(mill, new PartAgent(mill, gateway, run), false, onTheWay);
            case ONE_READER -> new OneReader(new LetterReader(gateway, run), search, onTheWay);
            case STALE_READER -> new StaleReader(new LetterReader(gateway, run), search, onTheWay);
        };
    }
}
