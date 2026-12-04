package com.ahmed.corebanking.controller;

public class SupportChatControllerTest {
    //Valid Request:
        // Posting a well-formed JSON body to POST /api/v1/support/chat returns 200 OK and serializes SupportChatResponse properly.
    //Validation Guardrails:
        // Sending a blank conversationId, accountNumber, or message triggers your SupportChatRequest compact-constructor check and maps cleanly to a 400 Bad Request via your global exception handler.
}
