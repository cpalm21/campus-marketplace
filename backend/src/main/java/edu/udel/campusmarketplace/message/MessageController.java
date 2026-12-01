package edu.udel.campusmarketplace.message;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import edu.udel.campusmarketplace.auth.TokenVerifier;

/** Compatibility routes from the initial messaging PR. Seller replies use conversation IDs. */
@RestController
@RequestMapping("/api/listings/{listingId}/messages")
public class MessageController {
    private final MessageService messageService;
    private final TokenVerifier tokenVerifier;

    MessageController(MessageService messageService, TokenVerifier tokenVerifier) {
        this.messageService = messageService;
        this.tokenVerifier = tokenVerifier;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public MessageResponse send(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @PathVariable UUID listingId, @RequestBody SendMessageRequest request) {
        return messageService.send(tokenVerifier.verify(authorization), listingId, request);
    }

    /** Retains its bare-array shape and 200-message cap; new clients should use paginated conversations. */
    @GetMapping
    public List<MessageResponse> thread(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @PathVariable UUID listingId) {
        return messageService.thread(tokenVerifier.verify(authorization), listingId);
    }
}
