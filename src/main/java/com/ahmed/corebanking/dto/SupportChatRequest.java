package com.ahmed.corebanking.dto;

public record SupportChatRequest(
        String conversationId,
        String accountNumber,
        String message

) {
    public SupportChatRequest {
        if (conversationId == null || conversationId.isBlank()) {
            throw new IllegalArgumentException("conversationId is required");
        }
        if (accountNumber == null || accountNumber.isBlank()) {
            throw new IllegalArgumentException("accountNumber is required");
        }
        if (message == null || message.isBlank()) {
            throw new IllegalArgumentException("message is required");
        }
    }
}
