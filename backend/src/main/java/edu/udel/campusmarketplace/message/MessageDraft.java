package edu.udel.campusmarketplace.message;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Normalizes and validates text once before send/replay logic uses it. */
record MessageDraft(String text, UUID clientMessageId) {
    MessageDraft {
        text = text == null ? "" : text.strip();
        if (text.isEmpty()) throw invalid("A message cannot be empty.");
        if (text.indexOf('\0') >= 0) throw invalid("A message cannot contain a null character.");
        if (text.codePointCount(0, text.length()) > 2000) throw invalid("A message cannot be longer than 2000 characters.");
    }

    static MessageDraft from(SendMessageRequest request) {
        if (request == null) throw invalid("A message body is required.");
        return new MessageDraft(request.text(), request.clientMessageId());
    }

    private static ResponseStatusException invalid(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }
}
