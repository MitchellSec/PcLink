package dev.pclink.backend.command;

public enum CommandStatus {
    PENDING, RECEIVED, RUNNING, SUCCEEDED, FAILED, EXPIRED, CANCELLED;

    public boolean terminal() {
        return this == SUCCEEDED || this == FAILED || this == EXPIRED || this == CANCELLED;
    }
}
