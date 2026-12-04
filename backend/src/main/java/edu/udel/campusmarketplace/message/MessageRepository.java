package edu.udel.campusmarketplace.message;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * Reads and writes messages.
 */
@Repository
public class MessageRepository {

	/**
	 * sent_at is read without a null guard because the column is NOT NULL as
	 * of the messaging migration, matching
	 * {@link edu.udel.campusmarketplace.listing.ListingRepository}, which
	 * reads created_at the same way.
	 *
	 * The timestamp columns are TIMESTAMP rather than TIMESTAMPTZ, so they
	 * carry no zone and are read as UTC here. application.properties sets the
	 * connection's time zone to UTC so that the value written matches.
	 */
	private static final RowMapper<Message> ROW_MAPPER = (rs, rowNum) -> new Message(
			rs.getObject("message_id", UUID.class),
			rs.getObject("listing_id", UUID.class),
			rs.getObject("sender_id", UUID.class),
			rs.getObject("receiver_id", UUID.class),
			rs.getString("message"),
			rs.getObject("sent_at", LocalDateTime.class).toInstant(ZoneOffset.UTC),
			rs.getBoolean("is_read"));

	private final JdbcTemplate jdbcTemplate;

	MessageRepository(JdbcTemplate jdbcTemplate) {
		this.jdbcTemplate = jdbcTemplate;
	}

	/**
	 * Inserts a message and returns the stored row.
	 *
	 * RETURNING hands back message_id, sent_at and is_read in the same round
	 * trip, so the database generates all three and we never invent a UUID, a
	 * timestamp, or a read flag in Java. Same reasoning as
	 * {@link edu.udel.campusmarketplace.listing.ListingRepository#insert}.
	 *
	 * The column list is explicit and in schema order. Relying on positional
	 * defaults would break the next time a column is added.
	 */
	public Message insert(NewMessage newMessage) {
		String sql = """
				INSERT INTO public.messages (listing_id, sender_id, receiver_id, message, conversation_id, client_message_id)
				SELECT ?, ?, ?, ?, c.conversation_id, ? FROM public.conversations c
				WHERE c.listing_id = ? AND ((c.buyer_id = ? AND c.seller_id = ?) OR (c.buyer_id = ? AND c.seller_id = ?))
				ON CONFLICT (sender_id, client_message_id) WHERE client_message_id IS NOT NULL
				DO UPDATE SET client_message_id = EXCLUDED.client_message_id
				RETURNING message_id, listing_id, sender_id, receiver_id, message, sent_at, is_read
				""";

		return jdbcTemplate.queryForObject(
				sql,
				ROW_MAPPER,
				newMessage.listingId(),
				newMessage.senderId(),
				newMessage.receiverId(),
				newMessage.text(), newMessage.clientMessageId(), newMessage.listingId(),
                newMessage.senderId(), newMessage.receiverId(), newMessage.receiverId(), newMessage.senderId());
	}

    /** Compatibility read, using the persisted membership and ordered-message index. */
	public List<Message> findThread(UUID listingId, UUID buyerId, UUID sellerId, int limit) {
		String sql = """
				SELECT m.message_id, m.listing_id, m.sender_id, m.receiver_id, m.message, m.sent_at, m.is_read
                FROM public.messages m JOIN public.conversations c ON c.conversation_id = m.conversation_id
                WHERE c.listing_id = ? AND c.buyer_id = ? AND c.seller_id = ?
                ORDER BY m.message_order DESC
				LIMIT ?
				""";

		List<Message> newestFirst = jdbcTemplate.query(
				sql, ROW_MAPPER, listingId, buyerId, sellerId, limit);

		List<Message> oldestFirst = new ArrayList<>(newestFirst);
		Collections.reverse(oldestFirst);
		return List.copyOf(oldestFirst);
	}

    record PositionedMessage(Message message, long order) { }

    public List<PositionedMessage> page(UUID conversationId, Long before, int limit) {
        String sql = "SELECT message_id, listing_id, sender_id, receiver_id, message, sent_at, is_read, message_order"
                + " FROM public.messages WHERE conversation_id = ?"
                + (before == null ? "" : " AND message_order < ?") + " ORDER BY message_order DESC LIMIT ?";
        Object[] args = before == null ? new Object[]{conversationId, limit} : new Object[]{conversationId, before, limit};
        return jdbcTemplate.query(sql, (row, index) -> new PositionedMessage(ROW_MAPPER.mapRow(row, index), row.getLong("message_order")), args);
    }

    public Optional<Message> findRequest(UUID senderId, UUID clientMessageId) {
        return jdbcTemplate.query("""
                SELECT message_id, listing_id, sender_id, receiver_id, message, sent_at, is_read
                FROM public.messages WHERE sender_id = ? AND client_message_id = ?
                """, ROW_MAPPER, senderId, clientMessageId).stream().findFirst();
    }

    public Optional<Long> position(UUID conversationId, UUID messageId) {
        return jdbcTemplate.query("SELECT message_order FROM public.messages WHERE conversation_id = ? AND message_id = ?",
                (row, index) -> row.getLong("message_order"), conversationId, messageId).stream().findFirst();
    }

    public int markRead(UUID conversationId, UUID receiverId, long through) {
        return jdbcTemplate.update("""
                UPDATE public.messages SET is_read = TRUE
                WHERE conversation_id = ? AND receiver_id = ? AND is_read = FALSE AND message_order <= ?
                """, conversationId, receiverId, through);
    }

    public long unread(UUID conversationId, UUID receiverId) {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM public.messages WHERE conversation_id = ? AND receiver_id = ? AND is_read = FALSE",
                Long.class, conversationId, receiverId);
    }

}
