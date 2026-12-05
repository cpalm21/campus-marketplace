package edu.udel.campusmarketplace.user;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import edu.udel.campusmarketplace.auth.VerifiedUser;

/**
 * Registration and profile logic.
 */
@Service
public class UserService {

	/** Matches the first_name and last_name columns, which are VARCHAR(50). */
	private static final int NAME_MAX = 50;

	private final UserRepository userRepository;
	private final CurrentUserService users;

	UserService(UserRepository userRepository, CurrentUserService users) {
		this.userRepository = userRepository;
		this.users = users;
	}

	/**
	 * Returns the signed-in caller's stored profile.
	 *
	 * Resolved through {@link CurrentUserService} rather than by UID alone, so
	 * an identity that has not registered, whose token email no longer matches
	 * its profile, or whose university has been revoked is refused here in the
	 * same way it would be refused by listings and messaging.
	 *
	 * Reading does not require a verified email. Registration runs before the
	 * verification link is opened, so a new account must still be able to see
	 * its own profile; only the write below demands verification.
	 */
	public UserResponse profile(VerifiedUser identity) {
		return UserResponse.of(users.require(identity, false));
	}

	/**
	 * Replaces the caller's name.
	 *
	 * This is the explicit edit path, so it overwrites rather than filling a
	 * gap, and both names are required. Writing demands a verified email,
	 * matching how listing and messaging writes are gated.
	 *
	 * The row is located by the Firebase UID from the token, never by an id in
	 * the request, so there is no way to aim this at someone else's profile.
	 */
	public UserResponse updateProfile(VerifiedUser identity, UpdateProfileRequest request) {
		User user = users.require(identity, true);

		if (request == null) {
			throw badRequest("A first and last name are required.");
		}
		String firstName = requiredName(request.firstName(), "first");
		String lastName = requiredName(request.lastName(), "last");

		// Empty would mean the row vanished between the two statements, which
		// nothing in the application does; reporting it beats returning a
		// stale profile that suggests the edit was saved.
		return UserResponse.of(userRepository.updateName(user.firebaseUid(), firstName, lastName)
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT,
						"Your profile could not be updated. Try again.")));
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

	/**
	 * Cleans one half of a name that the caller must supply.
	 *
	 * Same length and character rules as {@link #name}, but blank is an error
	 * instead of meaning "absent". A profile edit that left a field empty is a
	 * mistake worth reporting, whereas registration has to tolerate a missing
	 * name because login sends none.
	 */
	private static String requiredName(String value, String which) {
		String cleaned = name(value, which);
		if (cleaned == null) {
			throw badRequest("A " + which + " name is required.");
		}
		return cleaned;
	}

	private static ResponseStatusException badRequest(String message) {
		return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
	}

	/** The part after the last '@', or "" when there is no '@'. */
	private static String domainOf(String email) {
		int at = email.lastIndexOf('@');
		return at < 0 ? "" : email.substring(at + 1);
	}

}
