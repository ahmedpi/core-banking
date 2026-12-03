package com.ahmed.corebanking.dto;

import java.time.Instant;

public record SupportChatResponse(
        String conversationId,
        String reply,
        boolean fallbackUsed,
        Instant timestamp
) {
}
