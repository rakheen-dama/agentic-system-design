package com.agenticsystemdesign.agentsandharnesses.tools;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.regex.Pattern;

/**
 * Guarantee: a path the model gives names a file inside the workspace, or it is refused with the reason.
 *
 * <ol>
 *   <li>Lexical ({@link #relative}): an absolute path is refused; the rest is normalised, and one that climbs out
 *       ({@code ../billing-service/...}) is refused. What is left must be a {@linkplain #isPlainPath plain path}:
 *       the form edits are recorded in, and the only form a diff shows.</li>
 *   <li>On disk ({@link #resolve}): no part of the path, from the workspace root down, may be a symbolic link,
 *       wherever it points. Materialisation never writes links, so this only matters if something else did.</li>
 * </ol>
 * A materialised folder is never shared with code that runs (one call per folder), so nothing can swap a file for a
 * link between this check and the read.
 */
public final class PathGuard {

    private static final String OUTSIDE = "You may only read and change files inside the workspace; paths are "
            + "relative to its root, e.g. src/shop/Shipping.java. A change anywhere else needs its own task and its "
            + "owner's review.";

    static final int MAX_LENGTH = 200;
    private static final Pattern PLAIN = Pattern.compile("[A-Za-z0-9._-]+(?:/[A-Za-z0-9._-]+)*");

    private PathGuard() {
    }

    /**
     * The model's path, normalised and relative with forward slashes ("" for the root itself), or refused. The raw
     * string must be printable ASCII before anything else looks at it, so no part of it, even one that
     * normalisation would drop ({@code src/shop/\u202E/../Checkout.java}), can carry a hidden character; habits like
     * {@code ./src/...} or {@code a/../b} still resolve. Callers echo the result or {@link #shown}, never the raw input.
     */
    static String relative(String requested) {
        if (requested == null || requested.isBlank()) {
            throw new ToolError("path is empty: give a path relative to the workspace root, e.g. src/shop/Checkout.java");
        }
        if (!requested.chars().allMatch(c -> c >= 0x21 && c <= 0x7E)) {
            throw new ToolError("'" + shown(requested) + "' is not a plain path: it holds a character other than "
                    + "printable ASCII (a space, a control character, an invisible or a non-ASCII one), "
                    + "e.g. src/shop/Checkout.java");
        }
        String slashes = requested.replace('\\', '/');
        if (slashes.startsWith("/") || slashes.matches("^[A-Za-z]:.*") || slashes.startsWith("~")) {
            throw new ToolError.Refused("'" + shown(requested) + "' is an absolute path. " + OUTSIDE);
        }
        String relative;
        try {
            relative = Path.of(slashes).normalize().toString().replace('\\', '/');
        } catch (InvalidPathException e) {
            relative = null; // a NUL, say: not plain either
        }
        if (relative != null && (relative.equals("..") || relative.startsWith("../"))) {
            throw new ToolError.Refused("'" + shown(requested) + "' is outside the workspace. " + OUTSIDE);
        }
        if (relative == null || !relative.isEmpty() && !isPlainPath(relative)) {
            throw new ToolError("'" + shown(requested) + "' is not a plain path: use only letters, digits, '.', '_' "
                    + "and '-' between the slashes (at most " + MAX_LENGTH + " characters), e.g. src/shop/Checkout.java");
        }
        return relative;
    }

    /**
     * The only paths a workspace holds: ASCII segments of {@code [A-Za-z0-9._-]}, none empty, "." or "..", joined
     * by "/", at most {@value #MAX_LENGTH} characters. An allow-list, not a deny-list: a newline could forge the
     * file headers of the unified diff a maintainer approves, and a bidi override (U+202E), a zero-width character
     * or a BOM could make one path display as another. Public so the snapshot can check every path before hashing.
     */
    public static boolean isPlainPath(String path) {
        if (path == null || path.isEmpty() || path.length() > MAX_LENGTH || !PLAIN.matcher(path).matches()) {
            return false;
        }
        for (String segment : path.split("/")) {
            if (segment.equals(".") || segment.equals("..")) {
                return false;
            }
        }
        return true;
    }

    /**
     * A path, or any name the model chose, as a message may echo it: printable ASCII only and at most
     * {@value #MAX_LENGTH} characters, so the message can't hide anything either.
     */
    public static String shown(String text) {
        String printable = String.valueOf(text).replaceAll("[^\\x20-\\x7E]", "?");
        return printable.length() <= MAX_LENGTH ? printable : printable.substring(0, MAX_LENGTH) + "...";
    }

    /** The file a model's path names under {@code workspace}: inside it, and reached through no link. */
    static Path resolve(Path workspace, String requested) {
        String relative = relative(requested);
        Path file = workspace;
        for (String part : relative.isEmpty() ? new String[0] : relative.split("/")) {
            file = file.resolve(part);
            if (Files.isSymbolicLink(file)) {
                throw new ToolError.Refused("'" + shown(requested) + "' goes through a link ("
                        + workspace.relativize(file).toString().replace('\\', '/')
                        + "); links are never followed. " + OUTSIDE);
            }
        }
        if (!realParent(file).startsWith(real(workspace))) { // belt and braces: no part above was a link either
            throw new ToolError.Refused("'" + shown(requested) + "' is outside the workspace. " + OUTSIDE);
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
