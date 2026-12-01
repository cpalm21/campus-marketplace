package edu.udel.campusmarketplace.message;

import java.util.UUID;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import edu.udel.campusmarketplace.auth.TokenVerifier;

@RestController
@RequestMapping("/api/users/me/conversations")
public class ConversationController {
    private final ConversationService service;
    private final TokenVerifier tokens;

    ConversationController(ConversationService service, TokenVerifier tokens) {
        this.service = service;
        this.tokens = tokens;
    }

    @GetMapping
    public ConversationPage inbox(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam(defaultValue = "20") int limit, @RequestParam(required = false) String cursor) {
        return service.inbox(tokens.verify(authorization), limit, cursor);
    }

    @GetMapping("/unread-count")
    public ConversationService.UnreadCount unreadCount(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        return service.unreadCount(tokens.verify(authorization));
    }

    @GetMapping("/{conversationId}")
    public ConversationResponse detail(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @PathVariable UUID conversationId) {
        return service.detail(tokens.verify(authorization), conversationId);
    }

    @GetMapping("/{conversationId}/messages")
    public MessagePage messages(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @PathVariable UUID conversationId, @RequestParam(defaultValue = "50") int limit,
            @RequestParam(required = false) String cursor) {
        return service.messages(tokens.verify(authorization), conversationId, limit, cursor);
    }

    @PostMapping("/{conversationId}/messages")
    @ResponseStatus(HttpStatus.CREATED)
    public MessageResponse send(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @PathVariable UUID conversationId, @RequestBody SendMessageRequest request) {
        return service.send(tokens.verify(authorization), conversationId, request);
    }

    public record ReadRequest(UUID throughMessageId) { }

    @PutMapping("/{conversationId}/read")
    public ConversationService.ReadReceipt read(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @PathVariable UUID conversationId, @RequestBody ReadRequest request) {
        return service.markRead(tokens.verify(authorization), conversationId, request.throughMessageId());
    }
}
