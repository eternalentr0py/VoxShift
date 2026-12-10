package dev.voxshift.app;

/**
 * When VoxShift itself is ticked in its own LSPosed scope, the hook replaces isActive() so the UI
 * can show that the module is loaded. The body is deliberately not a constant so the compiler
 * cannot inline it into callers.
 */
public final class ModuleStatus {
    private ModuleStatus() {}

    public static boolean isActive() {
        return System.nanoTime() < 0;
    }
}
