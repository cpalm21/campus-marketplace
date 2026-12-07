package edu.udel.campusmarketplace.user;

import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * Reads and writes users.
 *
 * Firebase owns credentials; this repository only stores marketplace profiles.
 */
@Repository
public class UserRepository {

	private static final String COLUMNS =
			"user_id, firebase_uid, email, university_id, first_name, last_name, created_at";

	private static final RowMapper<User> ROW_MAPPER = (rs, rowNum) -> new User(
			rs.getObject("user_id", UUID.class),
			rs.getString("firebase_uid"),
			rs.getString("email"),
			rs.getObject("university_id", UUID.class),
			rs.getString("first_name"),
			rs.getString("last_name"),
			rs.getTimestamp("created_at") == null
					? null
					: rs.getTimestamp("created_at").toInstant());

	private final JdbcTemplate jdbcTemplate;

	UserRepository(JdbcTemplate jdbcTemplate) {
		this.jdbcTemplate = jdbcTemplate;
	}

	/**
	 * Finds the user with this Firebase UID.
	 *
	 * @return the user, or empty when nobody has registered with that UID
	 */
	public Optional<User> findByFirebaseUid(String firebaseUid) {
		String sql = "SELECT " + COLUMNS + """
				 FROM users
				WHERE firebase_uid = ?
				""";

		// query rather than queryForObject: an absent user is an ordinary
		// outcome here, not the exception queryForObject would throw.
		return jdbcTemplate.query(sql, ROW_MAPPER, firebaseUid).stream().findFirst();
	}

	/**
	 * Finds the university that owns an email domain.
	 *
	 * Used by registration and by the shared participating-profile access check.
	 *
	 * Matching on the domain rather than the display name keeps the mapping in
	 * data: adding a university is an insert, not a code change, and a name is
	 * easy to retype slightly differently.
	 *
	 * @param emailDomain the part after the '@', for example "udel.edu"
	 * @return the university's id, or empty when no university claims it
	 */
	public Optional<UUID> findUniversityIdByEmailDomain(String emailDomain) {
		String sql = """
				SELECT university_id
				FROM universities
				WHERE lower(email_domain) = lower(?)
				""";

		return jdbcTemplate
				.query(sql, (rs, rowNum) -> rs.getObject("university_id", UUID.class), emailDomain)
				.stream()
				.findFirst();
	}

	/**
	 * Inserts a new user and returns the stored row.
	 *
	 * RETURNING hands back user_id and created_at in the same round trip, so
	 * the database generates both and we never invent a UUID in Java.
	 *
	 * The conflict clause stays a no-op touch of firebase_uid rather than
	 * writing the incoming name. Two first-time registrations racing each
	 * other must converge on one row, and the loser must not overwrite the
	 * name the winner stored. Filling in a name that is genuinely missing is
	 * {@link #fillMissingName}'s job, where the condition can be stated.
	 */
	public User insert(NewUser newUser) {
		String sql = """
				INSERT INTO users (firebase_uid, email, university_id, first_name, last_name)
				VALUES (?, ?, ?, ?, ?)
				ON CONFLICT (firebase_uid) DO UPDATE SET firebase_uid = EXCLUDED.firebase_uid
				RETURNING
				""" + COLUMNS;

		return jdbcTemplate.queryForObject(
				sql,
				ROW_MAPPER,
				newUser.firebaseUid(),
				newUser.email(),
				newUser.universityId(),
				newUser.firstName(),
				newUser.lastName());
	}

	/**
	 * Stores a name on a profile that has none, and returns the updated row.
	 *
	 * Only a row with neither name set is touched, so a stored name is never
	 * replaced. That makes this safe to call on every registration: the first
	 * name given wins, and a later sign-in cannot rename the account. Renaming
	 * is {@link #updateName}'s job, reached only by an explicit profile edit.
	 *
	 * @return the updated user, or empty when the row already had a name
	 */
	public Optional<User> fillMissingName(String firebaseUid, String firstName, String lastName) {
		String sql = """
				UPDATE users
				SET first_name = ?, last_name = ?
				WHERE firebase_uid = ?
				  AND first_name IS NULL
				  AND last_name IS NULL
				RETURNING
				""" + COLUMNS;

		return jdbcTemplate.query(sql, ROW_MAPPER, firstName, lastName, firebaseUid).stream().findFirst();
	}

	/**
	 * Replaces the name on a profile, and returns the updated row.
	 *
	 * Unconditional, unlike {@link #fillMissingName}: this is the explicit edit
	 * path, so an existing name is meant to be overwritten. The caller has
	 * already been resolved from a verified token, so the only row this can
	 * reach is their own.
	 *
	 * @return the updated user, or empty when no profile has that Firebase UID
	 */
	public Optional<User> updateName(String firebaseUid, String firstName, String lastName) {
		String sql = """
				UPDATE users
				SET first_name = ?, last_name = ?
				WHERE firebase_uid = ?
				RETURNING
				""" + COLUMNS;

		return jdbcTemplate.query(sql, ROW_MAPPER, firstName, lastName, firebaseUid).stream().findFirst();
	}

}
