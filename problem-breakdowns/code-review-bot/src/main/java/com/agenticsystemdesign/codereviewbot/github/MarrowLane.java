package com.agenticsystemdesign.codereviewbot.github;

import com.agenticsystemdesign.codereviewbot.snapshot.GitRepositories;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** Marrow Lane Allotments (fictional): makes its repository, people and pull requests from the fixtures at startup. */
@Component
public class MarrowLane implements InitializingBean {

    public static final String REPO = "marrow-lane/allotments";
    private static final String ROOT = "world/allotments/";

    record PullFixture(int number, String branch, String title, String author) { }

    private final GitRepositories git;
    private final FakeGitHub github;

    MarrowLane(GitRepositories git, FakeGitHub github) {
        this.git = git;
        this.github = github;
    }

    @Override
    public void afterPropertiesSet() {
        github.addCollaborator(REPO, "priya", "write");
        github.addCollaborator(REPO, "tomas", "write");
        github.addCollaborator(REPO, "visitor", "read");
        String base = baseSha();
        for (PullFixture pull : pulls()) {
            github.openPull(REPO, pull.number(), pull.title(), pull.author(), base,
                    headSha(pull.branch()));
        }
    }

    /** The first commit. The same files always make the same id. */
    public String baseSha() {
        return git.commit(REPO, null, "Open the lane", files("base/"));
    }

    /** A branch's commit on it. */
    public String headSha(String branch) {
        return git.commit(REPO, baseSha(), branch, head(branch));
    }

    /** The base with a branch's files laid over it. */
    public Map<String, String> head(String branch) {
        Map<String, String> head = files("base/");
        head.putAll(files("prs/" + branch + "/"));
        return head;
    }

    private static List<PullFixture> pulls() {
        try (var in = MarrowLane.class.getClassLoader().getResourceAsStream(ROOT + "pulls.yaml")) {
            return new YAMLMapper().readValue(in, new TypeReference<>() { });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Map<String, String> files(String folder) {
        try {
            String root = ROOT + folder;
            Map<String, String> files = new TreeMap<>();
            for (var file : new PathMatchingResourcePatternResolver().getResources("classpath:" + root + "**/*.*")) {
                if (file.isReadable() && !file.getFilename().isEmpty()) {
                    String url = file.getURL().getPath();
                    files.put(url.substring(url.indexOf(root) + root.length()),
                            file.getContentAsString(StandardCharsets.UTF_8));
                }
            }
            return files;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
