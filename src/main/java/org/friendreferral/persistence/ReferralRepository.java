package org.friendreferral.persistence;

import org.friendreferral.domain.UserBrief;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

public final class ReferralRepository {
    public void insert(Connection connection, long inviterId, long inviteeId) {
        String sql = "INSERT INTO referrals(invitee_id, inviter_id) VALUES (?, ?)";
        try (var statement = connection.prepareStatement(sql)) {
            statement.setLong(1, inviteeId);
            statement.setLong(2, inviterId);
            statement.executeUpdate();
        } catch (SQLException exception) {
            throw Sql.wrap(exception);
        }
    }

    public List<UserBrief> listInvitees(Connection connection, long inviterId) {
        String sql = """
                SELECT u.id, u.login
                FROM referrals r
                JOIN users u ON u.id = r.invitee_id
                WHERE r.inviter_id = ?
                ORDER BY u.id
                """;
        try (var statement = connection.prepareStatement(sql)) {
            statement.setLong(1, inviterId);
            try (var rows = statement.executeQuery()) {
                List<UserBrief> invitees = new ArrayList<>();
                while (rows.next()) {
                    invitees.add(new UserBrief(rows.getLong(1), rows.getString(2)));
                }
                return invitees;
            }
        } catch (SQLException exception) {
            throw Sql.wrap(exception);
        }
    }
}
