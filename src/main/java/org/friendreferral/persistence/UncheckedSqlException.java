package org.friendreferral.persistence;

import java.sql.SQLException;

final class UncheckedSqlException extends RuntimeException {
    UncheckedSqlException(SQLException cause) {
        super(cause.getMessage(), cause);
    }
}
