package com.agenticsystemdesign.agentsandharnesses.tools;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/**
 * Guarantee: a path the model gives names a file inside the workspace, or it is refused with the reason.
 *
 * <ol>
 *   <li>Lexical ({@link #relative}): an absolute path is refused; the rest is normalised, and one that climbs out
 *       ({@code ../billing-service/...}) is refused. What is left is the form edits are recorded in.</li>
 *   <li>On disk ({@link #resolve}): no part of the path, from the workspace root down, may be a symbolic link,
 *       wherever it points. Materialisation never writes links, so this only matters if something else did.</li>
 * </ol>
 * A materialised folder is never shared with code that runs (one call per folder), so nothing can swap a file for a
 * link between this check and the read.
 */
final class PathGuard {

    private static final String OUTSIDE = "You may only read and change files inside the workspace; paths are "
            + "relative to its root, e.g. src/shop/Shipping.java. A change anywhere else needs its own task and its "
            + "owner's review.";

    private PathGuard() {
    }

    /** The model's path, normalised and relative with forward slashes, or refused. */
    static String relative(String requested) {
        if (requested == null || requested.isBlank()) {
            throw new ToolError("path is empty: give a path relative to the workspace root, e.g. src/shop/Checkout.java");
        }
        String unprintable = unprintable(requested);
        if (unprintable != null) {
            throw new ToolError("'" + requested.replaceAll("\\p{Cntrl}", "?") + "' holds " + unprintable
                    + ": a path is one line of printable text, e.g. src/shop/Checkout.java");
        }
        String slashes = requested.strip().replace('\\', '/');
        if (slashes.startsWith("/") || slashes.matches("^[A-Za-z]:.*") || slashes.startsWith("~")) {
            throw new ToolError.Refused("'" + requested + "' is an absolute path. " + OUTSIDE);
        }
        Path normalised;
        try {
            normalised = Path.of(slashes).normalize();
        } catch (InvalidPathException e) {
            throw new ToolError("'" + requested + "' is not a valid path: " + e.getReason());
        }
        String relative = normalised.toString().replace('\\', '/');
        if (relative.equals("..") || relative.startsWith("../")) {
            throw new ToolError.Refused("'" + requested + "' is outside the workspace. " + OUTSIDE);
        }
        return relative;
    }

    /**
     * What makes a path unfit to show, or null. A newline or carriage return could forge the file headers of the
     * unified diff a maintainer approves; other control characters (C0, DEL, C1), line separators, lone surrogates
     * and U+FFFD (what bytes that weren't valid UTF-8 decode to) have no place in a path either.
     */
    private static String unprintable(String path) {
        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            if (Character.isISOControl(c)) {
                return "a control character (U+%04X)".formatted((int) c);
            }
            if (c == ' ' || c == ' ') {
                return "a line separator";
            }
            if (Character.isHighSurrogate(c) && i + 1 < path.length() && Character.isLowSurrogate(path.charAt(i + 1))) {
                i++; // a valid pair: one character beyond the BMP
            } else if (c == '�' || Character.isSurrogate(c)) {
                return "text that isn't valid UTF-8";
            }
        }
        return null;
    }

    /** The file a model's path names under {@code workspace}: inside it, and reached through no link. */
    static Path resolve(Path workspace, String requested) {
        String relative = relative(requested);
        Path file = workspace;
        for (String part : relative.isEmpty() ? new String[0] : relative.split("/")) {
            file = file.resolve(part);
            if (Files.isSymbolicLink(file)) {
                throw new ToolError.Refused("'" + requested + "' goes through a link ("
                        + workspace.relativize(file).toString().replace('\\', '/')
                        + "); links are never followed. " + OUTSIDE);
            }
        }
        if (!realParent(file).startsWith(real(workspace))) { // belt and braces: no part above was a link either
            throw new ToolError.Refused("'" + requested + "' is outside the workspace. " + OUTSIDE);
        }
        return file;
    }

    /** The real path of the deepest part of {@code file} that exists. */
    private static Path realParent(Path file) {
        Path existing = file;
        while (existing != null && !Files.exists(existing, LinkOption.NOFOLLOW_LINKS)) {
            existing = existing.getParent();
        }
        return existing == null ? file : real(existing);
    }

    private static Path real(Path path) {
        try {
            return path.toRealPath();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
