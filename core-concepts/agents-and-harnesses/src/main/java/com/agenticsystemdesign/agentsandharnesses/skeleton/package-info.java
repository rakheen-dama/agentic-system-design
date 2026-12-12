/**
 * WP0's placeholders, so the context starts and the workers register before any package exists: a stub run
 * workflow that completes, and a no-op bean for every port and activity interface. Every bean here is a
 * {@code @Fallback}: a package that provides the real bean replaces it just by existing. WP7 deletes this package
 * once every real bean is wired.
 */
package com.agenticsystemdesign.agentsandharnesses.skeleton;
