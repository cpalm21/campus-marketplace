package edu.udel.campusmarketplace.user;

import java.time.Instant;
import java.util.UUID;

/**
 * A row in the users table.
 *
 * Distinct from {@link UserResponse}: this is everything we store, while that
 * is only what the frontend is allowed to see.
 *
 * firstName and lastName are nullable. The columns were made optional when
 * Firebase took over credentials, and accounts created before the signup form
 * started sending a name have neither. Anything that displays a name has to
 * cope with their absence rather than assume one is present.
 */
public record User(
		UUID userId,
		String firebaseUid,
		String email,
		UUID universityId,
		String firstName,
		String lastName,
		Instant createdAt) {

	/**
	 * The name to show for this user, or null when none was ever stored.
	 *
	 * Built here rather than in each caller so the inbox, a listing and a
	 * profile all describe the same person the same way.
	 */
	public String displayName() {
		String first = firstName == null ? "" : firstName.strip();
		String last = lastName == null ? "" : lastName.strip();
		String joined = (first + " " + last).strip();
		return joined.isEmpty() ? null : joined;
	}
}
