package edu.udel.campusmarketplace.message;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record ConversationResponse(UUID conversationId, UUID listingId, String listingTitle,
        BigDecimal listingPrice, String listingImage, String listingStatus, boolean listingRemoved,
        String participantName, MessageResponse latestMessage, long unreadCount, Instant updatedAt) {
    static ConversationResponse of(ConversationRow row, UUID viewerId) {
        Conversation conversation = row.conversation();
        boolean buyer = viewerId.equals(conversation.buyerId());
        String name = buyer ? conversation.sellerName() : conversation.buyerName();
        if (name == null || name.isBlank()) name = buyer ? "Seller" : "Buyer";
        return new ConversationResponse(conversation.conversationId(), conversation.listingId(),
                conversation.listingTitle(), conversation.listingPrice(), conversation.listingImage(),
                conversation.listingStatus(), conversation.listingRemoved(), name,
                row.latestMessage() == null ? null : MessageResponse.of(row.latestMessage(), viewerId),
                row.unreadCount(), conversation.updatedAt());
    }
}
