package edu.udel.campusmarketplace.message;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Versioned, bounded positions scoped to either a caller's inbox or one conversation. */
record MessagingCursor(Instant updatedAt, UUID conversationId, Long messageOrder) {
    static MessagingCursor inbox(String value, UUID callerId) {
        if (value == null) return null;
        try {
            String[] parts = decode(value);
            if (parts.length != 4 || !parts[0].equals("inbox1") || !parts[1].equals(callerId.toString())) throw new IllegalArgumentException();
            Instant time = Instant.parse(parts[2]);
            int year = time.atOffset(java.time.ZoneOffset.UTC).getYear();
            if (year < 1 || year > 9999) throw new IllegalArgumentException();
            return new MessagingCursor(time, UUID.fromString(parts[3]), null);
        } catch (IllegalArgumentException | java.time.DateTimeException exception) { throw invalid(); }
    }

    static MessagingCursor messages(String value, UUID conversationId) {
        if (value == null) return null;
        try {
            String[] parts = decode(value);
            if (parts.length != 3 || !parts[0].equals("messages1") || !parts[1].equals(conversationId.toString())) throw new IllegalArgumentException();
            long order = Long.parseLong(parts[2]);
            if (order < 1) throw new IllegalArgumentException();
            return new MessagingCursor(null, conversationId, order);
        } catch (IllegalArgumentException exception) { throw invalid(); }
    }

    static String inbox(Conversation conversation, UUID callerId) {
        return encode("inbox1|" + callerId + "|" + conversation.updatedAt() + "|" + conversation.conversationId());
    }

    static String messages(UUID conversationId, long order) {
        return encode("messages1|" + conversationId + "|" + order);
    }

    private static String[] decode(String value) {
        if (value.length() > 300) throw new IllegalArgumentException();
        return new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8).split("\\|", -1);
    }

    private static String encode(String value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid messaging cursor.");
    }
}
