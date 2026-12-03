package com.ahmed.corebanking.controller;

import com.ahmed.corebanking.dto.SupportChatRequest;
import com.ahmed.corebanking.dto.SupportChatResponse;
import com.ahmed.corebanking.service.SupportChatService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/support")
@RequiredArgsConstructor
public class SupportChatController {
    private final SupportChatService supportChatService;

    @PostMapping("/chat")
    public ResponseEntity<SupportChatResponse> chat(@RequestBody SupportChatRequest request) {
        SupportChatResponse response = supportChatService.chat(request);
        return ResponseEntity.ok(response);
    }
}
