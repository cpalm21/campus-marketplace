package edu.udel.campusmarketplace.message;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import edu.udel.campusmarketplace.auth.VerifiedUser;
import edu.udel.campusmarketplace.listing.CreateListingRequest;
import edu.udel.campusmarketplace.listing.ListingService;
import edu.udel.campusmarketplace.user.NewUser;
import edu.udel.campusmarketplace.user.User;
import edu.udel.campusmarketplace.user.UserRepository;

/** Separate committed fixtures and connections, so actual locking and uniqueness are exercised. */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "DATABASE_URL", matches = ".+")
class ConversationConcurrencyIntegrationTests {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository users;
    @Autowired private ListingService listings;
    @Autowired private ConversationService service;
    @Autowired private PlatformTransactionManager transactions;
    private User seller;
    private User buyer;
    private UUID listingId;
    private UUID secondListingId;
    private UUID conversationId;
    private VerifiedUser sellerIdentity;
    private VerifiedUser buyerIdentity;

    @BeforeEach
    void fixtures() {
        UUID university = users.findUniversityIdByEmailDomain("udel.edu").orElseThrow();
        String suffix = UUID.randomUUID().toString();
        seller = users.insert(new NewUser("seller-" + suffix, "seller-" + suffix + "@udel.edu", university, "First", "Last"));
        buyer = users.insert(new NewUser("buyer-" + suffix, "buyer-" + suffix + "@udel.edu", university, "First", "Last"));
        sellerIdentity = new VerifiedUser(seller.firebaseUid(), seller.email(), true);
        buyerIdentity = new VerifiedUser(buyer.firebaseUid(), buyer.email(), true);
        int category = jdbc.queryForObject("SELECT category_id FROM categories WHERE name = 'Furniture'", Integer.class);
        listingId = listings.create(sellerIdentity, new CreateListingRequest("Desk", BigDecimal.TEN, category, "Good", null, null)).listingId();
        secondListingId = listings.create(sellerIdentity, new CreateListingRequest("Chair", BigDecimal.TEN, category, "Good", null, null)).listingId();
    }

    @AfterEach
    void cleanup() {
        if (seller != null) {
            jdbc.update("DELETE FROM messages WHERE listing_id IN (SELECT listing_id FROM listings WHERE user_id = ?)", seller.userId());
            jdbc.update("DELETE FROM conversations WHERE seller_id = ?", seller.userId());
            jdbc.update("DELETE FROM listings WHERE user_id = ?", seller.userId());
            jdbc.update("DELETE FROM users WHERE user_id = ?", seller.userId());
        }
        if (buyer != null) jdbc.update("DELETE FROM users WHERE user_id = ?", buyer.userId());
    }

    @Test
    void simultaneousOpensReturnTheSameConversation() throws Exception {
        var ids = race(() -> service.open(buyerIdentity, listingId).conversationId(),
                () -> service.open(buyerIdentity, listingId).conversationId());
        assertThat(ids.get(0)).isEqualTo(ids.get(1));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM conversations WHERE listing_id = ?", Integer.class, listingId)).isEqualTo(1);
    }

    @Test
    void simultaneousRetriesStoreOnlyOneMessage() throws Exception {
        conversationId = service.open(buyerIdentity, listingId).conversationId();
        SendMessageRequest request = new SendMessageRequest("Only once", UUID.randomUUID());
        var ids = race(() -> service.send(buyerIdentity, conversationId, request).messageId(),
                () -> service.send(buyerIdentity, conversationId, request).messageId());
        assertThat(ids.get(0)).isEqualTo(ids.get(1));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM messages WHERE conversation_id = ?", Integer.class, conversationId)).isEqualTo(1);
    }

    @Test
    void sameRequestKeyInDifferentConversationsCannotMisrouteOrDuplicateMessages() throws Exception {
        UUID first = service.open(buyerIdentity, listingId).conversationId();
        UUID second = service.open(buyerIdentity, secondListingId).conversationId();
        SendMessageRequest request = new SendMessageRequest("One destination", UUID.randomUUID());
        var statuses = race(() -> sendStatus(first, request), () -> sendStatus(second, request));
        assertThat(statuses).containsExactlyInAnyOrder(201, 409);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM messages WHERE sender_id = ?", Integer.class, buyer.userId())).isEqualTo(1);
    }

    @Test
    void saleCommittingWhileSendWaitsPreventsTheMessage() throws Exception {
        conversationId = service.open(buyerIdentity, listingId).conversationId();
        var future = new AtomicReference<Future<?>>();
        try (var executor = Executors.newSingleThreadExecutor()) {
            new TransactionTemplate(transactions).executeWithoutResult(transaction -> {
                jdbc.queryForObject("SELECT listing_id FROM listings WHERE listing_id = ? FOR UPDATE", UUID.class, listingId);
                int blocker = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                future.set(executor.submit(() -> service.send(buyerIdentity, conversationId, new SendMessageRequest("Too late"))));
                awaitBlocked(blocker);
                jdbc.update("UPDATE listings SET status = 'Sold' WHERE listing_id = ?", listingId);
            });
            assertThatThrownBy(() -> future.get().get(10, TimeUnit.SECONDS)).hasCauseInstanceOf(ResponseStatusException.class)
                    .satisfies(error -> assertThat(((ResponseStatusException) error.getCause()).getStatusCode().value()).isEqualTo(409));
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM messages WHERE conversation_id = ?", Integer.class, conversationId)).isZero();
    }

    @ParameterizedTest
    @CsvSource({"false,Sold", "false,Removed", "true,Sold", "true,Removed"})
    void waitingRetriesReplayCommittedMessagesEvenAfterSaleOrRemoval(boolean legacy, String state) throws Exception {
        if (!legacy) conversationId = service.open(buyerIdentity, listingId).conversationId();
        SendMessageRequest request = new SendMessageRequest("Retry this send", UUID.randomUUID());
        var original = new AtomicReference<MessageResponse>();
        var retry = new AtomicReference<Future<MessageResponse>>();
        try (var executor = Executors.newSingleThreadExecutor()) {
            new TransactionTemplate(transactions).executeWithoutResult(transaction -> {
                jdbc.queryForObject("SELECT listing_id FROM listings WHERE listing_id = ? FOR UPDATE", UUID.class, listingId);
                int blocker = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                retry.set(executor.submit(() -> legacy ? service.sendToSeller(buyerIdentity, listingId, request)
                        : service.send(buyerIdentity, conversationId, request)));
                awaitBlocked(blocker);
                // Commit the original request and lifecycle change together, after the retry's first lookup.
                original.set(legacy ? service.sendToSeller(buyerIdentity, listingId, request)
                        : service.send(buyerIdentity, conversationId, request));
                String change = state.equals("Sold") ? "status = 'Sold'" : "deleted_at = clock_timestamp()";
                jdbc.update("UPDATE listings SET " + change + " WHERE listing_id = ?", listingId);
            });
            assertThat(retry.get().get(10, TimeUnit.SECONDS).messageId()).isEqualTo(original.get().messageId());
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM messages WHERE listing_id = ?", Integer.class, listingId)).isEqualTo(1);
    }

    @Test
    void readAcknowledgmentNeverMarksANewerUnseenMessageRead() throws Exception {
        conversationId = service.open(buyerIdentity, listingId).conversationId();
        UUID first = service.send(buyerIdentity, conversationId, new SendMessageRequest("Displayed")).messageId();
        var receipt = new AtomicReference<Future<ConversationService.ReadReceipt>>();
        try (var executor = Executors.newSingleThreadExecutor()) {
            new TransactionTemplate(transactions).executeWithoutResult(transaction -> {
                jdbc.queryForObject("SELECT conversation_id FROM conversations WHERE conversation_id = ? FOR UPDATE", UUID.class, conversationId);
                int blocker = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                receipt.set(executor.submit(() -> service.markRead(sellerIdentity, conversationId, first)));
                awaitBlocked(blocker);
                jdbc.update("""
                        INSERT INTO messages(conversation_id, listing_id, sender_id, receiver_id, message)
                        VALUES (?, ?, ?, ?, 'Not yet displayed')
                        """, conversationId, listingId, buyer.userId(), seller.userId());
            });
            assertThat(receipt.get().get(10, TimeUnit.SECONDS)).isEqualTo(new ConversationService.ReadReceipt(1, 1));
        }
    }

    private int sendStatus(UUID id, SendMessageRequest request) {
        try { service.send(buyerIdentity, id, request); return 201; }
        catch (ResponseStatusException exception) { return exception.getStatusCode().value(); }
    }

    private static <T> java.util.List<T> race(Callable<T> one, Callable<T> two) throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var a = executor.submit(() -> { ready.countDown(); start.await(10, TimeUnit.SECONDS); return one.call(); });
            var b = executor.submit(() -> { ready.countDown(); start.await(10, TimeUnit.SECONDS); return two.call(); });
            boolean bothReady = ready.await(10, TimeUnit.SECONDS);
            start.countDown();
            assertThat(bothReady).isTrue();
            return java.util.List.of(a.get(15, TimeUnit.SECONDS), b.get(15, TimeUnit.SECONDS));
        } finally { start.countDown(); }
    }

    private void awaitBlocked(int blockerPid) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        boolean blocked = false;
        while (!blocked && System.nanoTime() < deadline) {
            blocked = Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM pg_locks WHERE NOT granted AND ? = ANY(pg_blocking_pids(pid)))", Boolean.class, blockerPid));
            if (!blocked) {
                try { Thread.sleep(20); }
                catch (InterruptedException exception) { Thread.currentThread().interrupt(); throw new IllegalStateException(exception); }
            }
        }
        assertThat(blocked).as("competing operation waits for the held row lock").isTrue();
    }
}
