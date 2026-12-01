package com.chronicle.netflix.core;

/** The pairing with Chronicle, kept by the app. No password is ever part of it. */
public interface Account {
    /** The Chronicle address, or null before setup. */
    String address();
    /** The device key, or null before setup. */
    String apiKey();
    String deviceName();
    /** The progress, in percent, at which a play on this device counts as watched. */
    int watchedPercent();
    /** Chronicle refused the key: nothing is sent until the user signs in again. */
    boolean rejected();
    void rejected(boolean rejected);
    /** A report reached Chronicle at this device time. */
    void sent(long wall);
}
