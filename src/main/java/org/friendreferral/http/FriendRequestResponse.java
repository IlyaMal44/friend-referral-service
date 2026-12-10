package org.friendreferral.http;

import org.friendreferral.domain.FriendRequest;

public record FriendRequestResponse(long id, long senderId, long addresseeId, String status) {
    public static FriendRequestResponse from(FriendRequest request) {
        return new FriendRequestResponse(
                request.id(),
                request.senderId(),
                request.addresseeId(),
                request.status().wire()
        );
    }
}
