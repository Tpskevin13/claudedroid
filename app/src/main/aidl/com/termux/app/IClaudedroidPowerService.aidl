package com.termux.app;

/** Claudedroid: what ClaudedroidPowerService does, in Shizuku's process. */
interface IClaudedroidPowerService {
    /** Called by Shizuku to end the process; the number is fixed by Shizuku. */
    void destroy() = 16777114;
    String run(String command, int timeoutSeconds) = 1;
}
