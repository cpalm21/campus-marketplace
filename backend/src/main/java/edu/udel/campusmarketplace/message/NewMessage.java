package edu.udel.campusmarketplace.message;

import java.util.UUID;

/** Validated outgoing message. The service derives participants; the optional request key comes from the client. */
record NewMessage(UUID listingId, UUID senderId, UUID receiverId, String text, UUID clientMessageId) {
    NewMessage(UUID listingId, UUID senderId, UUID receiverId, String text) { this(listingId, senderId, receiverId, text, null); }
}
