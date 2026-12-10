package org.friendreferral.http;

import io.javalin.http.Context;
import org.friendreferral.domain.ApiException;
import org.friendreferral.persistence.Database;
import org.friendreferral.persistence.UserRepository;

public final class Auth {
    private final Database database;
    private final UserRepository users;

    public Auth(Database database, UserRepository users) {
        this.database = database;
        this.users = users;
    }

    public long authenticate(Context ctx) {
        String header = ctx.header("X-User-Id");
        if (header == null || header.isBlank()) {
            throw ApiException.unauthorized();
        }
        long userId;
        try {
            userId = Long.parseLong(header.trim());
        } catch (NumberFormatException exception) {
            throw ApiException.unauthorized();
        }
        boolean exists = database.inTransaction(connection -> users.exists(connection, userId));
        if (!exists) {
            throw ApiException.unauthorized();
        }
        return userId;
    }
}
