package edu.udel.campusmarketplace.message;

import java.util.List;

public record ConversationPage(List<ConversationResponse> items, String nextCursor) {
}
