package com.chatify.conversation;

public enum ParticipantRole {
    OWNER,
    ADMIN,
    MEMBER;

    public boolean isAdminOrOwner() {
        return this == OWNER || this == ADMIN;
    }
}
