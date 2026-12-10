package org.friendreferral.persistence;

import java.sql.SQLException;

public final class Sql {
    private Sql() {
    }

    static RuntimeException wrap(SQLException exception) {
        return new UncheckedSqlException(exception);
    }

    public static boolean isUniqueViolation(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof SQLException sql && "23505".equals(sql.getSQLState())) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }
}
