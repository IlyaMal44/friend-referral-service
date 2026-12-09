package org.friendreferral.domain;

import java.util.List;

public record Invitees(int count, List<UserBrief> invitees) {
}
