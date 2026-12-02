package edu.udel.campusmarketplace.user;

import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import edu.udel.campusmarketplace.auth.TokenVerifier;

/**
 * User profile endpoints.
 */
@RestController
@RequestMapping("/api/users")
public class UserController {

	private final UserService userService;
	private final TokenVerifier tokenVerifier;

	UserController(UserService userService, TokenVerifier tokenVerifier) {
		this.userService = userService;
		this.tokenVerifier = tokenVerifier;
	}

	/**
	 * Creates the caller's profile row after Firebase has created the account.
	 *
	 * Identity comes from the verified ID token, never from the body, so a
	 * caller cannot register as someone else. The body carries only the name
	 * the signup form collected, and is optional: registration also runs on
	 * login, where there is no name to send. The header is optional to Spring
	 * only so a missing one fails as 401 from the verifier rather than as a
	 * generic 400.
	 *
	 * Responds 200 for both new and existing profiles, preserving the signup
	 * client's idempotent registration contract.
	 */
	@PostMapping("/register")
	public UserResponse register(
			@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
			@RequestBody(required = false) RegisterRequest request) {
		return userService.register(tokenVerifier.verify(authorization), request);
	}

}
