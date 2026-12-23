package com.agenticsystemdesign.codereviewbot.sandbox;

import com.agenticsystemdesign.codereviewbot.snapshot.GitRepositories;
import com.agenticsystemdesign.codereviewbot.snapshot.ReviewScope;
import com.agenticsystemdesign.codereviewbot.snapshot.Side;
import com.agenticsystemdesign.codereviewbot.temporal.Heartbeats;
import org.springframework.stereotype.Component;

@Component
class ExperimentActivitiesImpl implements ExperimentActivities {

    private final GitRepositories git;
    private final DockerSandbox sandbox;

    ExperimentActivitiesImpl(GitRepositories git, DockerSandbox sandbox) {
        this.git = git;
        this.sandbox = sandbox;
    }

    @Override
    public Run run(Experiment experiment, Side revision) {
        ReviewScope scope = experiment.scope();
        return Heartbeats.beating(() -> {
            try (var snapshot = git.pin(scope.repo(), scope.baseSha(), scope.headSha())) {
                return sandbox.run(experiment.over(snapshot.files(revision)));
            }
        });
    }
}
