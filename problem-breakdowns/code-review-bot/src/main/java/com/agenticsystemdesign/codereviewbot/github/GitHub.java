package com.agenticsystemdesign.codereviewbot.github;

import java.util.List;

/** The part of GitHub's REST API the bot uses, with GitHub's names. */
public interface GitHub {

    record Pull(int number, String title, String author, String baseSha, String headSha) { }

    record InlineComment(String path, int line, String body) { }

    record PostedReview(long id, String author, String commitId, String body) { }

    /** GitHub couldn't be reached or didn't answer: the request may or may not have been carried out. */
    class NoAnswerException extends RuntimeException {

        public NoAnswerException(String message) {
            super(message);
        }
    }

    /** GitHub answered 422: it won't take these comments, now or later. */
    class RefusedException extends RuntimeException {

        public RefusedException(String message) {
            super(message);
        }
    }

    /** {@code GET /repos/{repo}/pulls/{number}} */
    Pull pull(String repo, int number);

    /** {@code GET /repos/{repo}/collaborators/{login}/permission}: admin, write, read or none. */
    String permission(String repo, String login);

    /** {@code GET /repos/{repo}/pulls/{number}/reviews}: all of them (GitHub sends pages). */
    List<PostedReview> reviews(String repo, int number);

    /**
     * {@code POST /repos/{repo}/pulls/{number}/reviews} with event COMMENT: the body and every inline comment appear
     * together or not at all. GitHub documents no idempotency key for it.
     */
    long createReview(String repo, int number, String commitId, String body, List<InlineComment> comments);
}
