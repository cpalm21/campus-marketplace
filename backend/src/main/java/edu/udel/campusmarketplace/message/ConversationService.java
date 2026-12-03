package edu.udel.campusmarketplace.message;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import edu.udel.campusmarketplace.auth.VerifiedUser;
import edu.udel.campusmarketplace.listing.Listing;
import edu.udel.campusmarketplace.listing.ListingRepository;
import edu.udel.campusmarketplace.user.CurrentUserService;
import edu.udel.campusmarketplace.user.User;

@Service
public class ConversationService {
    private final ConversationRepository conversations;
    private final MessageRepository messages;
    private final ListingRepository listings;
    private final CurrentUserService users;

    ConversationService(ConversationRepository conversations, MessageRepository messages,
            ListingRepository listings, CurrentUserService users) {
        this.conversations = conversations;
        this.messages = messages;
        this.listings = listings;
        this.users = users;
    }

    public ConversationPage inbox(VerifiedUser identity, int limit, String cursor) {
        User user = users.require(identity, false);
        limit(limit, 100);
        List<ConversationRow> rows = conversations.inbox(user.userId(), user.universityId(), limit + 1,
                MessagingCursor.inbox(cursor, user.userId()));
        boolean more = rows.size() > limit;
        return new ConversationPage(rows.stream().limit(limit).map(row -> ConversationResponse.of(row, user.userId())).toList(),
                more ? MessagingCursor.inbox(rows.get(limit - 1).conversation(), user.userId()) : null);
    }

    public ConversationResponse detail(VerifiedUser identity, UUID id) {
        return detail(id, users.require(identity, false));
    }

    @Transactional
    public ConversationResponse open(VerifiedUser identity, UUID listingId) {
        User user = users.require(identity, true);
        var existing = conversations.findForBuyer(listingId, user.userId(), user.universityId());
        if (existing.isPresent()) return detail(existing.get().conversationId(), user);
        Listing listing = writableListing(listingId, user);
        requireBuyer(listing, user);
        UUID id = conversations.open(listingId, user.userId(), listing.userId());
        return detail(id, user);
    }

    @Transactional
    public MessageResponse sendToSeller(VerifiedUser identity, UUID listingId, SendMessageRequest request) {
        User user = users.require(identity, true);
        MessageService.validate(request);
        var existing = conversations.findForBuyer(listingId, user.userId(), user.universityId());
        if (existing.isPresent()) {
            MessageResponse replay = replay(existing.get(), user, request);
            if (replay != null) return replay;
        }
        var lockedListing = listings.find(listingId, user.universityId(), true);
        // The first send may have created its conversation while this request waited for the listing lock.
        existing = conversations.findForBuyer(listingId, user.userId(), user.universityId());
        if (existing.isPresent()) {
            MessageResponse replay = replay(existing.get(), user, request);
            if (replay != null) return replay;
        }
        Listing listing = requireWritable(lockedListing);
        requireBuyer(listing, user);
        UUID id = conversations.open(listingId, user.userId(), listing.userId());
        Conversation conversation = member(id, user, true);
        return append(conversation, user, request);
    }

    @Transactional
    public MessageResponse send(VerifiedUser identity, UUID id, SendMessageRequest request) {
        User user = users.require(identity, true);
        MessageService.validate(request);
        Conversation conversation = member(id, user, false);
        MessageResponse replay = replay(conversation, user, request);
        if (replay != null) return replay;
        // Always listing before conversation. Read receipts only lock the conversation.
        var lockedListing = listings.find(conversation.listingId(), user.universityId(), true);
        // Replays remain successful even if a sale/removal committed alongside the original send.
        replay = replay(conversation, user, request);
        if (replay != null) return replay;
        requireWritable(lockedListing);
        conversation = member(id, user, true);
        return append(conversation, user, request);
    }

    public MessagePage messages(VerifiedUser identity, UUID id, int limit, String cursor) {
        User user = users.require(identity, false);
        member(id, user, false);
        limit(limit, 200);
        MessagingCursor before = MessagingCursor.messages(cursor, id);
        var rows = messages.page(id, before == null ? null : before.messageOrder(), limit + 1);
        boolean more = rows.size() > limit;
        var selected = rows.subList(0, Math.min(limit, rows.size()));
        var items = new ArrayList<>(selected.stream().map(row -> MessageResponse.of(row.message(), user.userId())).toList());
        Collections.reverse(items);
        return new MessagePage(List.copyOf(items), more ? MessagingCursor.messages(id, selected.getLast().order()) : null);
    }

    public record ReadReceipt(int markedRead, long unreadCount) { }
    public record UnreadCount(long unreadCount) { }

    @Transactional
    public ReadReceipt markRead(VerifiedUser identity, UUID id, UUID throughMessageId) {
        User user = users.require(identity, true);
        member(id, user, true);
        if (throughMessageId == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "throughMessageId is required.");
        long through = messages.position(id, throughMessageId).orElseThrow(ConversationService::notFound);
        int changed = messages.markRead(id, user.userId(), through);
        return new ReadReceipt(changed, messages.unread(id, user.userId()));
    }

    public UnreadCount unreadCount(VerifiedUser identity) {
        User user = users.require(identity, false);
        return new UnreadCount(conversations.unreadCount(user.userId(), user.universityId()));
    }

    private ConversationResponse detail(UUID id, User user) {
        return ConversationResponse.of(conversations.detail(id, user.userId(), user.universityId())
                .orElseThrow(ConversationService::notFound), user.userId());
    }

    private Conversation member(UUID id, User user, boolean lock) {
        return conversations.find(id, user.userId(), user.universityId(), lock).orElseThrow(ConversationService::notFound);
    }

    private Listing writableListing(UUID listingId, User user) {
        return requireWritable(listings.find(listingId, user.universityId(), true));
    }

    private static Listing requireWritable(Optional<Listing> candidate) {
        Listing listing = candidate.orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Listing not found."));
        if (listing.status().equals("Sold")) throw new ResponseStatusException(HttpStatus.CONFLICT,
                "This item has sold, so it can no longer be messaged about.");
        return listing;
    }

    private static void requireBuyer(Listing listing, User user) {
        if (listing.userId().equals(user.userId())) throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "You cannot message yourself about your own listing.");
    }

    private MessageResponse append(Conversation conversation, User user, SendMessageRequest request) {
        // Recheck after acquiring the conversation lock: another attempt may have committed while we waited.
        MessageResponse replay = replay(conversation, user, request);
        if (replay != null) return replay;
        NewMessage outgoing = new NewMessage(conversation.listingId(), user.userId(),
                conversation.otherParticipant(user.userId()), request.text().strip(), request.clientMessageId());
        Message stored = messages.insert(outgoing);
        checkReplay(stored, outgoing);
        conversations.touch(conversation.conversationId());
        return MessageResponse.of(stored, user.userId());
    }

    private MessageResponse replay(Conversation conversation, User user, SendMessageRequest request) {
        if (request.clientMessageId() == null) return null;
        var existing = messages.findRequest(user.userId(), request.clientMessageId());
        if (existing.isEmpty()) return null;
        checkReplay(existing.get(), new NewMessage(conversation.listingId(), user.userId(),
                conversation.otherParticipant(user.userId()), request.text().strip(), request.clientMessageId()));
        return MessageResponse.of(existing.get(), user.userId());
    }

    private static void checkReplay(Message stored, NewMessage outgoing) {
        if (!stored.listingId().equals(outgoing.listingId()) || !stored.senderId().equals(outgoing.senderId())
                || !stored.receiverId().equals(outgoing.receiverId()) || !stored.text().equals(outgoing.text())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "clientMessageId was already used for a different message.");
        }
    }

    private static void limit(int value, int max) {
        if (value < 1 || value > max) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Limit must be between 1 and " + max + ".");
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Conversation or message not found.");
    }
}
