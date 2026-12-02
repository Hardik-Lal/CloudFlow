package com.cloudflow.agent.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/**
 * @param environmentId the environment selected in the UI, used when the message names none
 * @param clientMessageId set by the client; resending the same id returns the first answer instead
 *     of acting twice
 */
public record SendMessageRequest(
    @NotBlank @Size(max = 1000) String content, UUID environmentId, UUID clientMessageId) {}
