package com.termux.app;

import androidx.annotation.Keep;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * Claudedroid: runs commands for {@link ClaudedroidPower}. Shizuku starts this class in a process
 * of its own, as the system's shell user (or root, if Shizuku was started with root): there is no
 * app here, so nothing of the app (settings, chat) can be used from it.
 */
@Keep
public class ClaudedroidPowerService extends IClaudedroidPowerService.Stub {

    /** Characters of output kept: enough to read, and far below Binder's 1 MB limit. */
    private static final int MAX_OUTPUT = 60_000;

    /** Shizuku creates it with this constructor. */
    @Keep
    public ClaudedroidPowerService() {}

    @Override
    public void destroy() {
        System.exit(0);
    }

    @Override
    public String run(String command, int timeoutSeconds) {
        try {
            return exec(timeoutSeconds, "/system/bin/sh", "-c", command);
        } catch (Exception e) {
            return "Could not run it: " + e.getMessage() + "\n[exit code 126]";
        }
    }

    /** Runs a program and waits: its output (errors included), ending in "[exit code N]" or "[stopped after N s…]". */
    static String exec(int timeoutSeconds, String... command) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        process.getOutputStream().close(); // no input: commands that ask end instead of waiting
        StringBuilder output = new StringBuilder();
        boolean[] cut = {false};
        Thread reader = new Thread(() -> {
            try (InputStreamReader stream = new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8)) {
                char[] buffer = new char[8192];
                int count;
                while ((count = stream.read(buffer)) != -1) {
                    synchronized (output) {
                        int room = MAX_OUTPUT - output.length();
                        output.append(buffer, 0, Math.min(count, room));
                        if (count > room) cut[0] = true;
                    }
                }
            } catch (IOException ignored) {}
        }, "claudedroid-power-output");
        reader.setDaemon(true);
        reader.start();

        // Process.waitFor with a time limit is Android 8+ only.
        long end = System.nanoTime() + timeoutSeconds * 1_000_000_000L;
        Integer exit = null;
        while (exit == null && System.nanoTime() < end) {
            try {
                exit = process.exitValue();
            } catch (IllegalThreadStateException running) {
                Thread.sleep(50);
            }
        }
        if (exit == null) process.destroy();
        reader.join(1000); // a program left in the background may keep the output open
        String text;
        synchronized (output) {
            text = output.toString().trim();
            if (cut[0]) text += "\n[output cut at " + MAX_OUTPUT + " characters]";
        }
        return (text + (exit != null ? "\n[exit code " + exit + "]"
            : "\n[stopped after " + timeoutSeconds + " s; what it started may still be running]")).trim();
    }
}
