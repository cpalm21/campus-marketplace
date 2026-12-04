package edu.udel.campusmarketplace.message;

record ConversationRow(Conversation conversation, Message latestMessage, long unreadCount) {
}
