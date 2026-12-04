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

/** Backwards-compatible buyer routes and shared message text validation. */
@Service
public class MessageService {
    private static final int TEXT_MAX = 2000;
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

	static void validate(SendMessageRequest request) {
		if (request == null) {
			throw badRequest("A message body is required.");
		}

		String text = trimmed(request.text());
		if (text.isEmpty()) {
			throw badRequest("A message cannot be empty.");
		}
        if (text.indexOf('\0') >= 0) throw badRequest("A message cannot contain a null character.");
		if (text.codePointCount(0, text.length()) > TEXT_MAX) {
			throw badRequest("A message cannot be longer than " + TEXT_MAX + " characters.");
		}
	}

	/** A null string counts as absent, which reads the same as an empty one. */
	private static String trimmed(String value) {
		return value == null ? "" : value.strip();
	}

	private static ResponseStatusException badRequest(String message) {
		return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
	}

}
