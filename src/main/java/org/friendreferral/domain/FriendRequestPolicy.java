package org.friendreferral.domain;

/**
 * Допустимые переходы заявки. Дружба создаётся только когда эффект APPLY совпадает с принятием
 * NO_OP намеренно ничего не записывает: повторное принятие не восстанавливает удалённую дружбу
 */
public final class FriendRequestPolicy {
    private FriendRequestPolicy() {
    }

    public enum Action {
        ACCEPT,
        REJECT,
        CANCEL
    }

    public enum Effect {
        APPLY,
        NO_OP,
        CONFLICT
    }

    public static Effect effect(RequestStatus status, Action action) {
        return switch (status) {
            case PENDING -> Effect.APPLY;
            case ACCEPTED -> action == Action.ACCEPT ? Effect.NO_OP : Effect.CONFLICT;
            case REJECTED -> action == Action.REJECT ? Effect.NO_OP : Effect.CONFLICT;
            case CANCELLED -> action == Action.CANCEL ? Effect.NO_OP : Effect.CONFLICT;
        };
    }
}
