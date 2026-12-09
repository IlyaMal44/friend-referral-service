package org.friendreferral.domain;

public record Registration(long id, String login, String referralCode, Long inviterId) {
}
