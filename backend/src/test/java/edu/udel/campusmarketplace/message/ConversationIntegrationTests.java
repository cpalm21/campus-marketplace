package edu.udel.campusmarketplace.message;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import edu.udel.campusmarketplace.auth.TokenVerifier;
import edu.udel.campusmarketplace.auth.VerifiedUser;
import edu.udel.campusmarketplace.listing.CreateListingRequest;
import edu.udel.campusmarketplace.listing.ListingService;
import edu.udel.campusmarketplace.user.NewUser;
import edu.udel.campusmarketplace.user.User;
import edu.udel.campusmarketplace.user.UserRepository;

/** Firebase is mocked; all membership checks, SQL, and transaction behavior use real Postgres. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@EnabledIfEnvironmentVariable(named = "DATABASE_URL", matches = ".+")
class ConversationIntegrationTests {
    private static final String ROOT = "/api/users/me/conversations";
    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository users;
    @Autowired private ListingService listings;
    @Autowired private ConversationService service;
    @Autowired private MessageService legacy;
    @MockitoBean private TokenVerifier tokens;
    private User seller;
    private User buyer;
    private User other;
    private User temple;
    private UUID listingId;
    private int category;

    @BeforeEach
    void fixtures() {
        UUID university = users.findUniversityIdByEmailDomain("udel.edu").orElseThrow();
        UUID templeId = users.findUniversityIdByEmailDomain("temple.edu").orElseThrow();
        seller = user("seller", university, "udel.edu");
        buyer = user("buyer", university, "udel.edu");
        other = user("other", university, "udel.edu");
        temple = user("temple", templeId, "temple.edu");
        jdbc.update("UPDATE users SET first_name = 'Sam', last_name = 'Seller' WHERE user_id = ?", seller.userId());
        category = jdbc.queryForObject("SELECT category_id FROM categories WHERE name = 'Furniture'", Integer.class);
        listingId = createListing("Desk");
        jdbc.update("INSERT INTO listing_images(listing_id, image_url, image_order) VALUES (?, 'https://example.com/desk.jpg', 1)", listingId);
        actAs(buyer);
    }

    private User user(String prefix, UUID university, String domain) {
        String uid = prefix + "-" + UUID.randomUUID();
        return users.insert(new NewUser(uid, uid + "@" + domain, university, "First", "Last"));
    }

    private UUID createListing(String title) {
        return listings.create(identity(seller), new CreateListingRequest(title, BigDecimal.TEN, category, "Good", null, null)).listingId();
    }

    private static VerifiedUser identity(User user) { return new VerifiedUser(user.firebaseUid(), user.email(), true); }
    private void actAs(User user) { when(tokens.verify(any())).thenReturn(identity(user)); }
    private UUID open(User user) { return service.open(identity(user), listingId).conversationId(); }
    private MessageResponse send(User user, UUID id, String text) { return service.send(identity(user), id, new SendMessageRequest(text)); }
    private long countMessages() { return jdbc.queryForObject("SELECT count(*) FROM messages WHERE listing_id = ?", Long.class, listingId); }

    @Test
    void openIsPersistentIdempotentAndBothInboxesContainAnEmptyThread() throws Exception {
        UUID id = open(buyer);
        assertThat(open(buyer)).isEqualTo(id);
        mvc.perform(post("/api/listings/" + listingId + "/conversation"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.conversationId").value(id.toString()))
                .andExpect(jsonPath("$.participantName").value("Sam Seller"))
                .andExpect(jsonPath("$.listingImage").value("https://example.com/desk.jpg"))
                .andExpect(jsonPath("$.latestMessage").isEmpty()).andExpect(jsonPath("$.unreadCount").value(0))
                .andExpect(jsonPath("$.buyerId").doesNotExist()).andExpect(jsonPath("$.sellerId").doesNotExist());
        assertThat(service.inbox(identity(seller), 20, null).items()).hasSize(1);
        assertThat(service.inbox(identity(buyer), 20, null).items()).hasSize(1);
        assertThat(service.inbox(identity(other), 20, null).items()).isEmpty();
        assertThat(countMessages()).isZero();
    }

    @Test
    void legacySendCreatesAConversationAndSellerCanReply() throws Exception {
        mvc.perform(post("/api/listings/" + listingId + "/messages").contentType(MediaType.APPLICATION_JSON)
                .content("{\"text\":\"  Still available?  \",\"senderId\":\"" + other.userId() + "\",\"receiverId\":\"" + other.userId() + "\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.text").value("Still available?"))
                .andExpect(jsonPath("$.isMine").value(true));
        UUID id = service.inbox(identity(seller), 20, null).items().getFirst().conversationId();
        assertThat(jdbc.queryForObject("SELECT sender_id FROM messages WHERE conversation_id = ?", UUID.class, id)).isEqualTo(buyer.userId());
        actAs(seller);
        mvc.perform(post(ROOT + "/" + id + "/messages").contentType(MediaType.APPLICATION_JSON)
                .content("{\"text\":\"Yes!\",\"receiverId\":\"" + other.userId() + "\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.isMine").value(true));
        actAs(buyer);
        mvc.perform(get(ROOT + "/" + id + "/messages")).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[1].isMine").value(false))
                .andExpect(jsonPath("$.items[1].text").value("Yes!"));
        assertThat(legacy.thread(identity(buyer), listingId)).hasSize(2);
        assertThat(service.detail(identity(buyer), id).unreadCount()).isEqualTo(1);
        assertThat(service.detail(identity(seller), id).unreadCount()).isEqualTo(1);
        assertThat(service.unreadCount(identity(seller)).unreadCount()).isEqualTo(1);
    }

    @Test
    void buyersAreSeparatedAndNonmembersCannotReadSendOrAcknowledge() throws Exception {
        UUID first = open(buyer);
        MessageResponse message = send(buyer, first, "Private buyer one");
        UUID second = open(other);
        send(other, second, "Private buyer two");
        assertThat(first).isNotEqualTo(second);
        assertThat(service.inbox(identity(seller), 20, null).items()).hasSize(2);
        assertThat(service.messages(identity(other), second, 50, null).items()).extracting(MessageResponse::text)
                .containsExactly("Private buyer two");
        actAs(other);
        for (String suffix : List.of("", "/messages")) mvc.perform(get(ROOT + "/" + first + suffix)).andExpect(status().isNotFound());
        mvc.perform(post(ROOT + "/" + first + "/messages").contentType(MediaType.APPLICATION_JSON).content("{\"text\":\"Intrude\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(put(ROOT + "/" + first + "/read").contentType(MediaType.APPLICATION_JSON)
                .content("{\"throughMessageId\":\"" + message.messageId() + "\"}")).andExpect(status().isNotFound());
        assertThat(service.detail(identity(seller), first).unreadCount()).isEqualTo(1);
    }

    @Test
    void campusBoundariesApplyToExistingConversationsAndNewOpens() throws Exception {
        UUID id = open(buyer);
        actAs(temple);
        mvc.perform(get(ROOT)).andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(get(ROOT + "/" + id)).andExpect(status().isNotFound());
        mvc.perform(post("/api/listings/" + listingId + "/conversation")).andExpect(status().isNotFound());
        mvc.perform(post(ROOT + "/" + id + "/messages").contentType(MediaType.APPLICATION_JSON).content("{\"text\":\"No\"}"))
                .andExpect(status().isNotFound());
        assertThat(service.unreadCount(identity(temple)).unreadCount()).isZero();
    }

    @Test
    void acknowledgmentsAreBoundedToDisplayedMessagesAndReceiver() throws Exception {
        UUID id = open(buyer);
        MessageResponse first = send(buyer, id, "First");
        MessageResponse second = send(buyer, id, "Second");
        MessageResponse reply = send(seller, id, "Reply");
        Instant updated = service.detail(identity(seller), id).updatedAt();
        assertThat(service.markRead(identity(seller), id, first.messageId())).isEqualTo(new ConversationService.ReadReceipt(1, 1));
        assertThat(service.markRead(identity(seller), id, first.messageId())).isEqualTo(new ConversationService.ReadReceipt(0, 1));
        assertThat(service.messages(identity(buyer), id, 50, null).items().getLast().isRead()).isFalse();
        assertThat(service.markRead(identity(seller), id, second.messageId()).unreadCount()).isZero();
        assertThat(service.detail(identity(seller), id).updatedAt()).isEqualTo(updated);
        assertThat(service.markRead(identity(buyer), id, reply.messageId())).isEqualTo(new ConversationService.ReadReceipt(1, 0));
        assertThat(service.messages(identity(buyer), id, 50, null).items()).allMatch(MessageResponse::isRead);
        actAs(seller);
        mvc.perform(get(ROOT + "/unread-count")).andExpect(status().isOk()).andExpect(jsonPath("$.unreadCount").value(0));
    }

    @Test
    void readingDoesNotMarkMessagesReadAndForeignMarkersAreRejected() throws Exception {
        UUID id = open(buyer);
        send(buyer, id, "Unread");
        UUID otherId = open(other);
        MessageResponse foreign = send(other, otherId, "Other conversation");
        actAs(seller);
        mvc.perform(get(ROOT)).andExpect(status().isOk());
        mvc.perform(get(ROOT + "/" + id + "/messages")).andExpect(status().isOk());
        mvc.perform(put(ROOT + "/" + id + "/read").contentType(MediaType.APPLICATION_JSON)
                .content("{\"throughMessageId\":\"" + foreign.messageId() + "\"}")).andExpect(status().isNotFound());
        assertThat(service.detail(identity(seller), id).unreadCount()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Sold", "Removed"})
    void historyRemainsReadableButNewSendsAreBlocked(String state) throws Exception {
        UUID id = open(buyer);
        MessageResponse message = send(buyer, id, "Before removal");
        if (state.equals("Sold")) listings.changeStatus(identity(seller), listingId, "Sold");
        else listings.delete(identity(seller), listingId);
        mvc.perform(get(ROOT + "/" + id + "/messages")).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1));
        mvc.perform(get(ROOT + "/" + id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.listingRemoved").value(state.equals("Removed")));
        assertThat(legacy.thread(identity(buyer), listingId)).hasSize(1);
        assertThat(open(buyer)).isEqualTo(id);
        int expected = state.equals("Sold") ? 409 : 404;
        mvc.perform(post(ROOT + "/" + id + "/messages").contentType(MediaType.APPLICATION_JSON).content("{\"text\":\"After\"}"))
                .andExpect(status().is(expected));
        actAs(other);
        mvc.perform(post("/api/listings/" + listingId + "/conversation")).andExpect(status().is(expected));
        assertThat(service.markRead(identity(seller), id, message.messageId()).markedRead()).isEqualTo(1);
    }

    @Test
    void messagePagesReachHistoryBeyondTheLegacyCapWithoutGapsOrTimestampTies() throws Exception {
        UUID id = open(buyer);
        var batch = new ArrayList<Object[]>();
        for (int index = 0; index < 205; index++) batch.add(new Object[]{id, listingId, buyer.userId(), seller.userId(), "Message " + index});
        jdbc.batchUpdate("""
                INSERT INTO messages(conversation_id, listing_id, sender_id, receiver_id, message, sent_at)
                VALUES (?, ?, ?, ?, ?, timestamp '2026-01-01 00:00:00')
                """, batch);
        var seen = new HashSet<UUID>();
        MessagePage page = service.messages(identity(buyer), id, 50, null);
        assertThat(page.items().getFirst().text()).isEqualTo("Message 155");
        assertThat(page.items().getLast().text()).isEqualTo("Message 204");
        String cursor;
        do {
            for (MessageResponse item : page.items()) assertThat(seen.add(item.messageId())).isTrue();
            cursor = page.nextCursor();
            if (cursor != null) page = service.messages(identity(buyer), id, 50, cursor);
        } while (cursor != null);
        assertThat(seen).hasSize(205);
        assertThat(legacy.thread(identity(buyer), listingId)).hasSize(200);
        mvc.perform(get(ROOT + "/" + id + "/messages").param("limit", "200"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(200))
                .andExpect(jsonPath("$.nextCursor").isString());
    }

    @Test
    void inboxPaginationUsesStableTiesAndCursorsAreScopedToTheViewer() throws Exception {
        UUID first = open(buyer);
        for (String title : List.of("Second", "Third")) service.open(identity(buyer), createListing(title));
        jdbc.update("UPDATE conversations SET updated_at = timestamptz '2026-01-01 00:00:00Z' WHERE buyer_id = ?", buyer.userId());
        var seen = new HashSet<UUID>();
        ConversationPage page = service.inbox(identity(buyer), 1, null);
        String initialCursor = page.nextCursor();
        String cursor;
        do {
            assertThat(page.items()).hasSize(1);
            assertThat(seen.add(page.items().getFirst().conversationId())).isTrue();
            cursor = page.nextCursor();
            if (cursor != null) page = service.inbox(identity(buyer), 1, cursor);
        } while (cursor != null);
        assertThat(seen).hasSize(3);
        actAs(seller);
        mvc.perform(get(ROOT).param("cursor", initialCursor)).andExpect(status().isBadRequest());
        send(buyer, first, "Bump to newest");
        assertThat(service.inbox(identity(buyer), 20, null).items().getFirst().conversationId()).isEqualTo(first);
    }

    @Test
    void idempotentSendReplaysTheSameMessageAndRejectsRequestIdReuse() {
        UUID id = open(buyer);
        UUID key = UUID.randomUUID();
        var request = new SendMessageRequest("  Retry safely  ", key);
        MessageResponse original = service.send(identity(buyer), id, request);
        assertThat(service.send(identity(buyer), id, request).messageId()).isEqualTo(original.messageId());
        assertThat(legacy.send(identity(buyer), listingId, request).messageId()).isEqualTo(original.messageId());
        assertThat(countMessages()).isEqualTo(1);
        assertThatThrownBy(() -> service.send(identity(buyer), id, new SendMessageRequest("Changed", key)))
                .isInstanceOf(ResponseStatusException.class);
        service.send(identity(seller), id, new SendMessageRequest("Other sender can reuse UUID", key));
        assertThat(countMessages()).isEqualTo(2);
        listings.changeStatus(identity(seller), listingId, "Sold");
        assertThat(service.send(identity(buyer), id, request).messageId()).isEqualTo(original.messageId());
    }

    @Test
    void verificationAndProfileChecksApplyToAllMutations() throws Exception {
        UUID id = open(buyer);
        MessageResponse message = send(seller, id, "Incoming");
        when(tokens.verify(any())).thenReturn(new VerifiedUser(buyer.firebaseUid(), buyer.email(), false));
        mvc.perform(get(ROOT)).andExpect(status().isOk());
        mvc.perform(get(ROOT + "/" + id + "/messages")).andExpect(status().isOk());
        mvc.perform(post("/api/listings/" + listingId + "/conversation")).andExpect(status().isForbidden());
        mvc.perform(post(ROOT + "/" + id + "/messages").contentType(MediaType.APPLICATION_JSON).content("{\"text\":\"No\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(put(ROOT + "/" + id + "/read").contentType(MediaType.APPLICATION_JSON)
                .content("{\"throughMessageId\":\"" + message.messageId() + "\"}")).andExpect(status().isForbidden());
        when(tokens.verify(any())).thenReturn(new VerifiedUser(buyer.firebaseUid(), "changed@udel.edu", true));
        mvc.perform(get(ROOT)).andExpect(status().isForbidden());
    }

    @Test
    void malformedRequestsAndMissingTokensReturnClientErrors() throws Exception {
        UUID id = open(buyer);
        for (String body : List.of("{}", "{\"text\":\"  \"}", "{\"text\":\"Hi\",\"clientMessageId\":\"invalid\"}")) {
            mvc.perform(post(ROOT + "/" + id + "/messages").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(put(ROOT + "/" + id + "/read").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(get(ROOT + "/invalid")).andExpect(status().isBadRequest());
        mvc.perform(get(ROOT).param("limit", "101")).andExpect(status().isBadRequest());
        mvc.perform(get(ROOT + "/" + id + "/messages").param("limit", "201")).andExpect(status().isBadRequest());
        mvc.perform(get(ROOT + "/" + id + "/messages").param("cursor", "!")).andExpect(status().isBadRequest());
        when(tokens.verify(null)).thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Missing token."));
        mvc.perform(get(ROOT)).andExpect(status().isUnauthorized());
        mvc.perform(get(ROOT + "/" + id + "/messages")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/listings/" + listingId + "/conversation")).andExpect(status().isUnauthorized());
    }

    @Test
    void databaseRejectsMessagesWhoseParticipantsDoNotMatchTheConversation() {
        UUID id = open(buyer);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO messages(conversation_id, listing_id, sender_id, receiver_id, message) VALUES (?, ?, ?, ?, 'Invalid')
                """, id, listingId, other.userId(), seller.userId())).isInstanceOf(DataIntegrityViolationException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"buyer_id", "seller_id", "listing_id"})
    void conversationMembershipCannotBeReassignedEvenBeforeAnyMessages(String column) {
        UUID id = open(buyer);
        UUID replacement = column.equals("listing_id") ? createListing("Another listing") : other.userId();
        // Column names come only from this test's fixed allowlist.
        assertThatThrownBy(() -> jdbc.update("UPDATE conversations SET " + column + " = ? WHERE conversation_id = ?", replacement, id))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(error -> {
                    Throwable root = error;
                    while (root.getCause() != null) root = root.getCause();
                    assertThat(root).isInstanceOf(java.sql.SQLException.class);
                    assertThat(((java.sql.SQLException) root).getSQLState()).isEqualTo("23514");
                    assertThat(root.getMessage()).contains("Conversation membership is immutable");
                });
    }
}
