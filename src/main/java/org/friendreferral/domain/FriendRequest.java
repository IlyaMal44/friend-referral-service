package org.friendreferral.domain;

public record FriendRequest(long id, long senderId, long addresseeId, RequestStatus status) {
    public FriendRequest withStatus(RequestStatus next) {
        return new FriendRequest(id, senderId, addresseeId, next);
    }
}
