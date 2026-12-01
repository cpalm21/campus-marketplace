package edu.udel.campusmarketplace.message;

import java.util.UUID;

import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import edu.udel.campusmarketplace.auth.TokenVerifier;

@RestController
public class OpenConversationController {
    private final ConversationService service;
    private final TokenVerifier tokens;

    OpenConversationController(ConversationService service, TokenVerifier tokens) {
        this.service = service;
        this.tokens = tokens;
    }

    @PostMapping("/api/listings/{listingId}/conversation")
    public ConversationResponse open(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @PathVariable UUID listingId) {
        return service.open(tokens.verify(authorization), listingId);
    }
}
