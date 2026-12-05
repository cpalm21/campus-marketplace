package edu.udel.campusmarketplace.message;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import edu.udel.campusmarketplace.auth.VerifiedUser;
import edu.udel.campusmarketplace.listing.ListingRepository;
import edu.udel.campusmarketplace.user.CurrentUserService;

/** Backwards-compatible buyer routes. New message workflows live in ConversationService. */
@Service
public class MessageService {
    private static final int THREAD_MAX = 200;
    private final MessageRepository messageRepository;
    private final ListingRepository listingRepository;
    private final CurrentUserService users;
    private final ConversationService conversations;
    private final ConversationRepository conversationRepository;

    MessageService(MessageRepository messageRepository, ListingRepository listingRepository,
            CurrentUserService users, ConversationService conversations, ConversationRepository conversationRepository) {
        this.messageRepository = messageRepository;
        this.listingRepository = listingRepository;
        this.users = users;
        this.conversations = conversations;
        this.conversationRepository = conversationRepository;
    }

    @Transactional
    public MessageResponse send(VerifiedUser identity, UUID listingId, SendMessageRequest request) {
        return conversations.sendToSeller(identity, listingId, request);
    }

    /** Legacy latest-200 array; the conversation endpoint exposes paginated complete history. */
    public List<MessageResponse> thread(VerifiedUser identity, UUID listingId) {
        var caller = users.require(identity, false);
        var existing = conversationRepository.findForBuyer(listingId, caller.userId(), caller.universityId());
        if (existing.isPresent()) {
            return messageRepository.findThread(listingId, caller.userId(), existing.get().sellerId(), THREAD_MAX)
                    .stream().map(message -> MessageResponse.of(message, caller.userId())).toList();
        }
        var listing = listingRepository.find(listingId, caller.universityId(), false).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Listing not found."));
        if (listing.userId().equals(caller.userId())) throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Open a particular buyer conversation from your inbox instead.");
        return messageRepository.findThread(listingId, caller.userId(), listing.userId(), THREAD_MAX)
                .stream().map(message -> MessageResponse.of(message, caller.userId())).toList();
    }

}
