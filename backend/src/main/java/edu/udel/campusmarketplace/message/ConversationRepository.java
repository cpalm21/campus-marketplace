package edu.udel.campusmarketplace.message;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class ConversationRepository {
    private static final String COLUMNS = """
            c.conversation_id, c.listing_id, c.buyer_id, c.seller_id, c.updated_at,
            l.listing_name, l.price, l.status, l.deleted_at IS NOT NULL AS listing_removed,
            (SELECT image_url FROM public.listing_images WHERE listing_id = l.listing_id
             ORDER BY image_order, listing_image_id LIMIT 1) AS image_url,
            btrim(concat_ws(' ', buyer.first_name, buyer.last_name)) AS buyer_name,
            btrim(concat_ws(' ', seller.first_name, seller.last_name)) AS seller_name
            """;
    private static final String FROM = """
             FROM public.conversations c JOIN public.listings l ON l.listing_id = c.listing_id
             JOIN public.users buyer ON buyer.user_id = c.buyer_id
             JOIN public.users seller ON seller.user_id = c.seller_id
            """;
    private static final String ACCESS = """
             WHERE buyer.university_id = ? AND seller.university_id = ? AND (c.buyer_id = ? OR c.seller_id = ?)
            """;
    private static final String SUMMARY = "SELECT " + COLUMNS + """
            , latest.message_id AS last_message_id, latest.sender_id AS last_sender_id,
              latest.receiver_id AS last_receiver_id, latest.message AS last_text,
              latest.sent_at AS last_sent_at, latest.is_read AS last_is_read,
              (SELECT count(*) FROM public.messages unread WHERE unread.conversation_id = c.conversation_id
               AND unread.receiver_id = ? AND unread.is_read = FALSE) AS unread_count
            """ + FROM + """
             LEFT JOIN LATERAL (SELECT message_id, sender_id, receiver_id, message, sent_at, is_read
                 FROM public.messages WHERE conversation_id = c.conversation_id
                 ORDER BY message_order DESC LIMIT 1) latest ON TRUE
            """ + ACCESS;

    private static final RowMapper<ConversationRow> SUMMARY_MAPPER = (row, index) -> {
        Conversation conversation = map(row);
        UUID messageId = row.getObject("last_message_id", UUID.class);
        Message latest = messageId == null ? null : new Message(messageId, conversation.listingId(),
                row.getObject("last_sender_id", UUID.class), row.getObject("last_receiver_id", UUID.class),
                row.getString("last_text"), row.getObject("last_sent_at", java.time.LocalDateTime.class).toInstant(ZoneOffset.UTC),
                row.getBoolean("last_is_read"));
        return new ConversationRow(conversation, latest, row.getLong("unread_count"));
    };
    private final JdbcTemplate jdbc;

    ConversationRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public UUID open(UUID listingId, UUID buyerId, UUID sellerId) {
        return jdbc.queryForObject("""
                INSERT INTO public.conversations AS c(listing_id, buyer_id, seller_id) VALUES (?, ?, ?)
                ON CONFLICT (listing_id, buyer_id) DO UPDATE SET buyer_id = EXCLUDED.buyer_id
                RETURNING c.conversation_id
                """, UUID.class, listingId, buyerId, sellerId);
    }

    public Optional<Conversation> find(UUID id, UUID callerId, UUID universityId, boolean lock) {
        return jdbc.query("SELECT " + COLUMNS + FROM + ACCESS + " AND c.conversation_id = ?"
                + (lock ? " FOR UPDATE OF c" : ""), (row, index) -> map(row),
                universityId, universityId, callerId, callerId, id).stream().findFirst();
    }

    public Optional<Conversation> findForBuyer(UUID listingId, UUID buyerId, UUID universityId) {
        return jdbc.query("SELECT " + COLUMNS + FROM + ACCESS + " AND c.listing_id = ? AND c.buyer_id = ?",
                (row, index) -> map(row), universityId, universityId, buyerId, buyerId, listingId, buyerId)
                .stream().findFirst();
    }

    public Optional<ConversationRow> detail(UUID id, UUID callerId, UUID universityId) {
        return jdbc.query(SUMMARY + " AND c.conversation_id = ?", SUMMARY_MAPPER,
                callerId, universityId, universityId, callerId, callerId, id).stream().findFirst();
    }

    public List<ConversationRow> inbox(UUID callerId, UUID universityId, int limit, MessagingCursor cursor) {
        StringBuilder sql = new StringBuilder(SUMMARY);
        List<Object> args = new ArrayList<>(List.of(callerId, universityId, universityId, callerId, callerId));
        if (cursor != null) {
            sql.append(" AND (c.updated_at, c.conversation_id) < (?, ?)");
            args.add(OffsetDateTime.ofInstant(cursor.updatedAt(), ZoneOffset.UTC));
            args.add(cursor.conversationId());
        }
        sql.append(" ORDER BY c.updated_at DESC, c.conversation_id DESC LIMIT ?");
        args.add(limit);
        return jdbc.query(sql.toString(), SUMMARY_MAPPER, args.toArray());
    }

    public long unreadCount(UUID callerId, UUID universityId) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM public.messages m JOIN public.conversations c ON c.conversation_id = m.conversation_id
                JOIN public.users buyer ON buyer.user_id = c.buyer_id JOIN public.users seller ON seller.user_id = c.seller_id
                WHERE m.receiver_id = ? AND m.is_read = FALSE
                  AND buyer.university_id = ? AND seller.university_id = ?
                  AND (c.buyer_id = ? OR c.seller_id = ?)
                """, Long.class, callerId, universityId, universityId, callerId, callerId);
    }

    public void touch(UUID id) {
        jdbc.update("UPDATE public.conversations SET updated_at = clock_timestamp() WHERE conversation_id = ?", id);
    }

    private static Conversation map(ResultSet row) throws SQLException {
        return new Conversation(row.getObject("conversation_id", UUID.class), row.getObject("listing_id", UUID.class),
                row.getObject("buyer_id", UUID.class), row.getObject("seller_id", UUID.class), row.getString("listing_name"),
                row.getBigDecimal("price"), row.getString("image_url"), row.getString("status"), row.getBoolean("listing_removed"),
                row.getString("buyer_name"), row.getString("seller_name"), row.getObject("updated_at", OffsetDateTime.class).toInstant());
    }
}
