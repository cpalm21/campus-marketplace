package edu.udel.campusmarketplace.message;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Internal membership and listing metadata. Never serialized directly. */
record Conversation(UUID conversationId, UUID listingId, UUID buyerId, UUID sellerId,
        String listingTitle, BigDecimal listingPrice, String listingImage, String listingStatus,
        boolean listingRemoved, String buyerName, String sellerName, Instant updatedAt) {
    UUID otherParticipant(UUID callerId) {
        return callerId.equals(buyerId) ? sellerId : buyerId;
    }
}
