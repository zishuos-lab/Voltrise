package dev.voltlog.s25;

// Fixed read-only operations. No app-supplied command strings.
interface IReadings {
    String battery() = 1;
    String usage() = 2;
    int stateOfHealth() = 3;
    void destroy() = 16777114;
}
