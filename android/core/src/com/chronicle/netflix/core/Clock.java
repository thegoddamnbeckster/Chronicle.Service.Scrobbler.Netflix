package com.chronicle.netflix.core;

public interface Clock {
    /** The device's date and time, in milliseconds since 1970. */
    long wall();
    /** Milliseconds since the device started, never going backwards. */
    long mono();
    /** A number that changes with every device start. */
    int boot();
}
