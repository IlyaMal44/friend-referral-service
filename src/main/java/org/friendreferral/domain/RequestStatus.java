package org.friendreferral.domain;

import java.util.Locale;

public enum RequestStatus {
    PENDING,
    ACCEPTED,
    REJECTED,
    CANCELLED;

    public String wire() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static RequestStatus fromWire(String value) {
        return RequestStatus.valueOf(value.toUpperCase(Locale.ROOT));
    }
}
