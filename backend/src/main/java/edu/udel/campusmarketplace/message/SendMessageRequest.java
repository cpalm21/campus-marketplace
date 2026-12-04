package edu.udel.campusmarketplace.message;

import java.util.UUID;

/** Untrusted text plus an optional sender-scoped retry key. Participant IDs are never accepted. */
public record SendMessageRequest(String text, UUID clientMessageId) {
    public SendMessageRequest(String text) { this(text, null); }
}
