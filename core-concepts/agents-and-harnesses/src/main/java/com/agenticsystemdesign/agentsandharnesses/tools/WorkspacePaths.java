package com.agenticsystemdesign.agentsandharnesses.tools;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;

/**
 * The path guard. Every file tool resolves the model's path here before touching anything, and only a path that
 * ends up inside the task's workspace gets through. Two checks:
 * <ol>
 *   <li>lexical: resolve against the workspace and normalise, so {@code ../billing-service/x} is caught;</li>
 *   <li>physical: follow symlinks on the part of the path that exists, so a link inside the workspace that points
 *       outside it is caught too.</li>
 * </ol>
 * The model is told why a path was refused, so it can correct itself. Paths are always relative to the workspace
 * root, and nothing changes directory, so the same path always means the same file.
 */
public final class WorkspacePaths {

    private WorkspacePaths() { }

    public static Path resolveInside(Path workspace, String requested) {
        if (requested == null || requested.isBlank()) {
            throw new ToolException("path is empty; give a path relative to the workspace root, e.g. src/shop/Checkout.java");
        }
        Path root = workspace.toAbsolutePath().normalize();
        Path candidate;
        try {
            candidate = root.resolve(requested).normalize();
        } catch (InvalidPathException e) {
            throw new ToolException("'" + requested + "' is not a valid path");
        }
        if (!candidate.startsWith(root)) {
            throw new PermissionDeniedException("'" + requested + "' is outside the workspace. You may only read and "
                    + "change files inside it; paths are relative to the workspace root (e.g. src/shop/Shipping.java). "
                    + "A change elsewhere needs its own task and its own owner's review.");
        }
        try {
            Path existing = candidate;
            while (!Files.exists(existing, java.nio.file.LinkOption.NOFOLLOW_LINKS) && existing.startsWith(root)) {
                existing = existing.getParent();
            }
            if (!existing.toRealPath().startsWith(root.toRealPath())) {
                throw new PermissionDeniedException("'" + requested + "' goes through a link that leads outside the "
                        + "workspace. You may only read and change files inside it.");
            }
        } catch (IOException e) {
            throw new ToolException("'" + requested + "' could not be resolved: " + e.getMessage());
        }
        return candidate;
    }

    /** The path as the model should see it: relative to the workspace root, with forward slashes. */
    public static String display(Path workspace, Path file) {
        return workspace.toAbsolutePath().normalize().relativize(file).toString().replace('\\', '/');
    }
}
