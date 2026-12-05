package dev.pclink.backend.command;

import dev.pclink.backend.common.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** Outcome of a finished command: the agent's result JSON or its error message. */
@Entity
@Table(name = "command_results")
public class CommandResult extends BaseEntity {
    @Column(name = "command_id", nullable = false)
    private UUID commandId;
    @Column
    private String result;
    @Column(length = 1024)
    private String error;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected CommandResult() {
    }

    public CommandResult(UUID commandId, String result, String error, Instant now) {
        this.commandId = commandId;
        this.result = result;
        this.error = error;
        this.createdAt = now;
    }

    public UUID getCommandId() { return commandId; }
    public String getResult() { return result; }
    public String getError() { return error; }
}
