package edu.udel.campusmarketplace.user;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import edu.udel.campusmarketplace.auth.VerifiedUser;

/**
 * Registration logic.
 */
@Service
public class UserService {

	/** Matches the first_name and last_name columns, which are VARCHAR(50). */
	private static final int NAME_MAX = 50;

	private final UserRepository userRepository;

	UserService(UserRepository userRepository) {
		this.userRepository = userRepository;
	}

	/**
	 * Returns the caller's profile, creating it on first call.
	 *
	 * Takes a {@link VerifiedUser} rather than an email and UID so an
	 * unverified identity cannot reach this method by mistake.
	 *
	 * Which universities may register is data, not code: an email domain that
	 * no universities row claims is rejected. Adding a school is an insert,
	 * and so is revoking one. The matching check in the browser only gives
	 * fast feedback, since anyone can call this endpoint directly.
	 *
	 * Idempotent by design. The frontend calls it after signup and should also
	 * call it on login, so a user whose first call failed still gets a row on
	 * the next sign-in. Calling it twice must never create two rows.
	 *
	 * The name in {@code request} is the only thing a caller supplies, and it
	 * is optional, because the login form has none to send. A signup stores
	 * it; a login posts no body and leaves a stored name alone. A profile that
	 * has no name yet accepts one on any later call, which is what lets the
	 * accounts created before the form sent a name acquire one by signing in.
	 */
	public UserResponse register(VerifiedUser verifiedUser, RegisterRequest request) {
		String email = verifiedUser.email();

		if (email == null || email.isBlank()) {
			throw new ResponseStatusException(
					HttpStatus.BAD_REQUEST, "The Firebase account has no email address.");
		}

		// Looked up before the user, so the rule is enforced on every call
		// rather than only on the one that inserts. It costs a query per
		// login, and it means a school that is removed stops being accepted
		// immediately rather than only for new accounts.
		UUID universityId = userRepository.findUniversityIdByEmailDomain(domainOf(email))
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN,
						"Registration is limited to participating universities."));

		// Note that emailVerified is deliberately not required. Registration
		// runs immediately after signup, before the user has opened the
		// verification link, so demanding it here would reject every new
		// account. Gate listing and messaging on it instead.

		String firstName = name(request == null ? null : request.firstName(), "first");
		String lastName = name(request == null ? null : request.lastName(), "last");

		User user = userRepository.findByFirebaseUid(verifiedUser.firebaseUid())
				.orElseGet(() -> userRepository.insert(new NewUser(
						verifiedUser.firebaseUid(), email, universityId, firstName, lastName)));

		// Reached when the profile predates the signup form sending a name, and
		// also when two first-time registrations raced and this one read the
		// winner's row. Conditional on the row still being nameless, which the
		// UPDATE rechecks, so a stored name is never replaced.
		if (user.displayName() == null && (firstName != null || lastName != null)) {
			user = userRepository
					.fillMissingName(verifiedUser.firebaseUid(), firstName, lastName)
					.orElse(user);
		}

		// TODO Now that a row exists, user_id is what the frontend will need
		// as the foreign key for listings and favourites, so UserResponse
		// should probably grow it. Left out here because it changes the
		// frontend contract.
		return UserResponse.of(user);
	}

	/**
	 * Cleans one half of a submitted name.
	 *
	 * Absent and blank are the same answer, null, so a login that posts no
	 * body and a form that posts empty strings both mean "no name given"
	 * rather than "erase the name".
	 *
	 * The length is checked against the column rather than left to Postgres,
	 * so an over-long name is a 400 naming the field instead of a 500 from a
	 * failed insert.
	 */
	private static String name(String value, String which) {
		if (value == null) {
			return null;
		}
		String cleaned = value.strip();
		if (cleaned.isEmpty()) {
			return null;
		}
		if (cleaned.codePointCount(0, cleaned.length()) > NAME_MAX) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
					"A " + which + " name cannot be longer than " + NAME_MAX + " characters.");
		}
		if (cleaned.chars().anyMatch(Character::isISOControl)) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
					"A " + which + " name cannot contain control characters.");
		}
		return cleaned;
	}

	/** The part after the last '@', or "" when there is no '@'. */
	private static String domainOf(String email) {
		int at = email.lastIndexOf('@');
		return at < 0 ? "" : email.substring(at + 1);
	}

}
