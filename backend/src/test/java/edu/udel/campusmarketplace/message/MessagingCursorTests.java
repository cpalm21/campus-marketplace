package edu.udel.campusmarketplace.message;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.server.ResponseStatusException;

class MessagingCursorTests {
    @ParameterizedTest
    @ValueSource(strings = {"", "!", "a", "aW5ib3gxfHh8eHx4", "bWVzc2FnZXMxfHh8LTE="})
    void malformedCursorsFailAsBadRequests(String cursor) {
        assertThatThrownBy(() -> MessagingCursor.inbox(cursor, UUID.randomUUID())).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> MessagingCursor.messages(cursor, UUID.randomUUID())).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void positionsRoundTripAndCannotBeReusedAcrossScopes() {
        UUID callerId = UUID.randomUUID();
        UUID conversationId = UUID.randomUUID();
        Instant updatedAt = Instant.now();
        Conversation conversation = new Conversation(conversationId, UUID.randomUUID(), callerId, UUID.randomUUID(),
                "Desk", BigDecimal.TEN, null, "Available", false, "Buyer", "Seller", updatedAt);
        String inbox = MessagingCursor.inbox(conversation, callerId);
        assertThat(MessagingCursor.inbox(inbox, callerId).updatedAt()).isEqualTo(updatedAt);
        assertThatThrownBy(() -> MessagingCursor.inbox(inbox, UUID.randomUUID())).isInstanceOf(ResponseStatusException.class);
        String messages = MessagingCursor.messages(conversationId, 42);
        assertThat(MessagingCursor.messages(messages, conversationId).messageOrder()).isEqualTo(42);
        assertThatThrownBy(() -> MessagingCursor.messages(messages, UUID.randomUUID())).isInstanceOf(ResponseStatusException.class);
    }
}
