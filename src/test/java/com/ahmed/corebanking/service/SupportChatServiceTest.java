package com.ahmed.corebanking.service;

import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
public class SupportChatServiceTest {

    //Happy Path Wiring:
        // Confirm that conversationId is passed into the advisor parameters and accountNumber is passed into toolContext.
    //Graceful Degradation (Fallback):
        // If the ChatClient throws a runtime exception (simulating an Ollama timeout or connection refused) or returns null/blank text, does SupportChatService catch it cleanly and return fallbackUsed = true with our friendly fallback message instead of crashing?
}

