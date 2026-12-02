package edu.udel.campusmarketplace.user;

/**
 * Public view of a user. Mirrors the columns the frontend is allowed to see,
 * so it must never grow a credentials field.
 *
 * All four fields come from the stored profile. Listing ownership is resolved
 * from the verified Firebase identity on the server.
 *
 * firstName and lastName are sent as stored, and are null for an account that
 * registered before the signup form sent a name. The joined form is left to
 * the caller rather than sent as a third field, since it carries no fact the
 * other two do not; {@link User#displayName()} is where the backend joins them
 * when it needs to name someone inside another response.
 */
public record UserResponse(String firebaseUid, String email, String firstName, String lastName) {

	static UserResponse of(User user) {
		return new UserResponse(user.firebaseUid(), user.email(), user.firstName(), user.lastName());
	}
}
