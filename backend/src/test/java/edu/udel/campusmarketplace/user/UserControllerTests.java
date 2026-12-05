package edu.udel.campusmarketplace.user;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import edu.udel.campusmarketplace.auth.TokenVerifier;
import edu.udel.campusmarketplace.auth.VerifiedUser;

/**
 * Covers the controller and the service rules behind it. The token verifier
 * and the repository are mocked, so these run without Firebase credentials and
 * without a database; header parsing is covered in FirebaseTokenVerifierTests.
 */
@SpringBootTest
@AutoConfigureMockMvc
class UserControllerTests {

	private static final String FIREBASE_UID = "firebase-uid-123";
	private static final String UD_EMAIL = "palmerc@udel.edu";
	private static final UUID UD_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
	private static final UUID USER_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");

	@Autowired
	private MockMvc mockMvc;

	@MockitoBean
	private TokenVerifier tokenVerifier;

	@MockitoBean
	private UserRepository userRepository;

	@BeforeEach
	void onlyUdelIsAParticipatingUniversity() {
		when(userRepository.findUniversityIdByEmailDomain(any())).thenReturn(Optional.empty());
		when(userRepository.findUniversityIdByEmailDomain("udel.edu")).thenReturn(Optional.of(UD_ID));
	}

	private void callerIs(String firebaseUid, String email, boolean emailVerified) {
		when(tokenVerifier.verify(any()))
				.thenReturn(new VerifiedUser(firebaseUid, email, emailVerified));
	}

	private static User storedUser() {
		return new User(USER_ID, FIREBASE_UID, UD_EMAIL, UD_ID, "Test", "User", Instant.now());
	}

	/** A profile from before the signup form sent a name. */
	private static User namelessUser() {
		return new User(USER_ID, FIREBASE_UID, UD_EMAIL, UD_ID, null, null, Instant.now());
	}

	/** A login, which has no name to send and so posts no body at all. */
	private ResultActions register() throws Exception {
		return mockMvc.perform(post("/api/users/register")
				.header(HttpHeaders.AUTHORIZATION, "Bearer any-token"));
	}

	/** A signup, which posts the name the form collected. */
	private ResultActions register(String json) throws Exception {
		return mockMvc.perform(post("/api/users/register")
				.header(HttpHeaders.AUTHORIZATION, "Bearer any-token")
				.contentType(MediaType.APPLICATION_JSON)
				.content(json));
	}

	private ResultActions readProfile() throws Exception {
		return mockMvc.perform(get("/api/users/me")
				.header(HttpHeaders.AUTHORIZATION, "Bearer any-token"));
	}

	private ResultActions updateProfile(String json) throws Exception {
		var request = put("/api/users/me").header(HttpHeaders.AUTHORIZATION, "Bearer any-token");
		if (json != null) {
			request = request.contentType(MediaType.APPLICATION_JSON).content(json);
		}
		return mockMvc.perform(request);
	}

	// ---- GET /api/users/me ------------------------------------------------

	@Test
	void profileReturnsTheStoredName() throws Exception {
		callerIs(FIREBASE_UID, UD_EMAIL, true);
		when(userRepository.findByFirebaseUid(FIREBASE_UID)).thenReturn(Optional.of(storedUser()));

		readProfile()
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.email").value(UD_EMAIL))
				.andExpect(jsonPath("$.firstName").value("Test"))
				.andExpect(jsonPath("$.lastName").value("User"));
	}

	/**
	 * Reading must work before the verification link is opened, since
	 * registration happens first and the account should still see itself.
	 */
	@Test
	void profileDoesNotRequireAVerifiedEmail() throws Exception {
		callerIs(FIREBASE_UID, UD_EMAIL, false);
		when(userRepository.findByFirebaseUid(FIREBASE_UID)).thenReturn(Optional.of(storedUser()));

		readProfile().andExpect(status().isOk());
	}

	@Test
	void profileRefusesACallerWithNoRegisteredRow() throws Exception {
		callerIs(FIREBASE_UID, UD_EMAIL, true);
		when(userRepository.findByFirebaseUid(FIREBASE_UID)).thenReturn(Optional.empty());

		readProfile().andExpect(status().isForbidden());
	}

	// ---- PUT /api/users/me ------------------------------------------------

	/** The edit path overwrites, unlike registration's fill-if-missing. */
	@Test
	void updateReplacesAnExistingName() throws Exception {
		callerIs(FIREBASE_UID, UD_EMAIL, true);
		when(userRepository.findByFirebaseUid(FIREBASE_UID)).thenReturn(Optional.of(storedUser()));
		when(userRepository.updateName(FIREBASE_UID, "Jordan", "Rivera")).thenReturn(Optional.of(
				new User(USER_ID, FIREBASE_UID, UD_EMAIL, UD_ID, "Jordan", "Rivera", Instant.now())));

		updateProfile("{\"firstName\":\"Jordan\",\"lastName\":\"Rivera\"}")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.firstName").value("Jordan"))
				.andExpect(jsonPath("$.lastName").value("Rivera"));

		verify(userRepository).updateName(FIREBASE_UID, "Jordan", "Rivera");
	}

	@Test
	void updateTrimsTheSubmittedName() throws Exception {
		callerIs(FIREBASE_UID, UD_EMAIL, true);
		when(userRepository.findByFirebaseUid(FIREBASE_UID)).thenReturn(Optional.of(storedUser()));
		when(userRepository.updateName(any(), any(), any())).thenReturn(Optional.of(storedUser()));

		updateProfile("{\"firstName\":\"  Jordan \",\"lastName\":\" Rivera  \"}")
				.andExpect(status().isOk());

		verify(userRepository).updateName(FIREBASE_UID, "Jordan", "Rivera");
	}

	/**
	 * Blank is an error here, unlike registration, where it means no name was
	 * given. An edit that cleared a field is a mistake worth reporting.
	 */
	@Test
	void updateRejectsABlankName() throws Exception {
		callerIs(FIREBASE_UID, UD_EMAIL, true);
		when(userRepository.findByFirebaseUid(FIREBASE_UID)).thenReturn(Optional.of(storedUser()));

		updateProfile("{\"firstName\":\"   \",\"lastName\":\"Rivera\"}")
				.andExpect(status().isBadRequest());

		verify(userRepository, never()).updateName(any(), any(), any());
	}

	@Test
	void updateRejectsAMissingBody() throws Exception {
		callerIs(FIREBASE_UID, UD_EMAIL, true);
		when(userRepository.findByFirebaseUid(FIREBASE_UID)).thenReturn(Optional.of(storedUser()));

		updateProfile(null).andExpect(status().isBadRequest());

		verify(userRepository, never()).updateName(any(), any(), any());
	}

	@Test
	void updateRejectsAnOverlongName() throws Exception {
		callerIs(FIREBASE_UID, UD_EMAIL, true);
		when(userRepository.findByFirebaseUid(FIREBASE_UID)).thenReturn(Optional.of(storedUser()));

		updateProfile("{\"firstName\":\"" + "a".repeat(51) + "\",\"lastName\":\"Rivera\"}")
				.andExpect(status().isBadRequest());

		verify(userRepository, never()).updateName(any(), any(), any());
	}

	/** Writing is gated on verification, the same as listings and messaging. */
	@Test
	void updateRefusesAnUnverifiedEmail() throws Exception {
		callerIs(FIREBASE_UID, UD_EMAIL, false);
		when(userRepository.findByFirebaseUid(FIREBASE_UID)).thenReturn(Optional.of(storedUser()));

		updateProfile("{\"firstName\":\"Jordan\",\"lastName\":\"Rivera\"}")
				.andExpect(status().isForbidden());

		verify(userRepository, never()).updateName(any(), any(), any());
	}

	@Test
	void updateRequiresAToken() throws Exception {
		when(tokenVerifier.verify(any())).thenThrow(
				new org.springframework.web.server.ResponseStatusException(
						org.springframework.http.HttpStatus.UNAUTHORIZED, "no token"));

		mockMvc.perform(put("/api/users/me")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"firstName\":\"Mallory\",\"lastName\":\"Hacker\"}"))
				.andExpect(status().isUnauthorized());

		verify(userRepository, never()).updateName(any(), any(), any());
	}

	@Test
	void registerCreatesTheUserOnFirstCall() throws Exception {
		callerIs(FIREBASE_UID, UD_EMAIL, false);
		when(userRepository.findByFirebaseUid(FIREBASE_UID)).thenReturn(Optional.empty());
		when(userRepository.insert(any())).thenReturn(storedUser());

		register()
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.firebaseUid").value(FIREBASE_UID))
				.andExpect(jsonPath("$.email").value(UD_EMAIL));

		// A login posts no body, so the row is created without a name rather
		// than with an invented one.
		verify(userRepository).insert(new NewUser(FIREBASE_UID, UD_EMAIL, UD_ID, null, null));
	}

	@Test
	void registerStoresTheNameTheSignupFormSent() throws Exception {
		callerIs(FIREBASE_UID, UD_EMAIL, false);
		when(userRepository.findByFirebaseUid(FIREBASE_UID)).thenReturn(Optional.empty());
		when(userRepository.insert(any())).thenReturn(storedUser());

		register("{\"firstName\":\"Alex\",\"lastName\":\"Morgan\"}")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.firstName").value("Test"))
				.andExpect(jsonPath("$.lastName").value("User"));

		verify(userRepository).insert(new NewUser(FIREBASE_UID, UD_EMAIL, UD_ID, "Alex", "Morgan"));
	}

	/** Surrounding whitespace is the submitter's, not part of the name. */
	@Test
	void registerTrimsASubmittedName() throws Exception {
		callerIs(FIREBASE_UID, UD_EMAIL, false);
		when(userRepository.findByFirebaseUid(FIREBASE_UID)).thenReturn(Optional.empty());
		when(userRepository.insert(any())).thenReturn(storedUser());

		register("{\"firstName\":\"  Alex  \",\"lastName\":\"  Morgan \"}").andExpect(status().isOk());

		verify(userRepository).insert(new NewUser(FIREBASE_UID, UD_EMAIL, UD_ID, "Alex", "Morgan"));
	}

	/**
	 * A blank name means none was given, not that a stored one should be
	 * erased, so it is stored as null rather than as an empty string.
	 */
	@Test
	void registerTreatsABlankNameAsAbsent() throws Exception {
		callerIs(FIREBASE_UID, UD_EMAIL, false);
		when(userRepository.findByFirebaseUid(FIREBASE_UID)).thenReturn(Optional.empty());
		when(userRepository.insert(any())).thenReturn(storedUser());

		register("{\"firstName\":\"   \",\"lastName\":\"\"}").andExpect(status().isOk());

		verify(userRepository).insert(new NewUser(FIREBASE_UID, UD_EMAIL, UD_ID, null, null));
	}

	/** first_name and last_name are VARCHAR(50), so 51 characters is a 400. */
	@Test
	void registerRejectsAnOverlongName() throws Exception {
		callerIs(FIREBASE_UID, UD_EMAIL, false);
		when(userRepository.findByFirebaseUid(FIREBASE_UID)).thenReturn(Optional.empty());

		register("{\"firstName\":\"" + "a".repeat(51) + "\",\"lastName\":\"Morgan\"}")
				.andExpect(status().isBadRequest());

		verify(userRepository, never()).insert(any());
	}

	/**
	 * A profile created before the form sent a name picks one up on a later
	 * call, which is how the existing nameless accounts acquire names.
	 */
	@Test
	void registerFillsInAMissingNameOnALaterCall() throws Exception {
		callerIs(FIREBASE_UID, UD_EMAIL, true);
		when(userRepository.findByFirebaseUid(FIREBASE_UID)).thenReturn(Optional.of(namelessUser()));
		when(userRepository.fillMissingName(FIREBASE_UID, "Alex", "Morgan"))
				.thenReturn(Optional.of(storedUser()));

		register("{\"firstName\":\"Alex\",\"lastName\":\"Morgan\"}")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.firstName").value("Test"));

		verify(userRepository).fillMissingName(FIREBASE_UID, "Alex", "Morgan");
		verify(userRepository, never()).insert(any());
	}

	/**
	 * The login path must not touch a stored name. It posts no body, so there
	 * is nothing to write and no reason to attempt a fill.
	 */
	@Test
	void registerOnLoginLeavesAStoredNameAlone() throws Exception {
		callerIs(FIREBASE_UID, UD_EMAIL, true);
		when(userRepository.findByFirebaseUid(FIREBASE_UID)).thenReturn(Optional.of(storedUser()));

		register()
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.firstName").value("Test"))
				.andExpect(jsonPath("$.lastName").value("User"));

		verify(userRepository, never()).fillMissingName(any(), any(), any());
		verify(userRepository, never()).insert(any());
	}

	/**
	 * A nameless profile signing in without a name stays nameless, and no
	 * pointless update is issued.
	 */
	@Test
	void registerOnLoginDoesNotFillANamelessProfileWithNothing() throws Exception {
		callerIs(FIREBASE_UID, UD_EMAIL, true);
		when(userRepository.findByFirebaseUid(FIREBASE_UID)).thenReturn(Optional.of(namelessUser()));

		register()
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.firstName").doesNotExist())
				.andExpect(jsonPath("$.lastName").doesNotExist());

		verify(userRepository, never()).fillMissingName(any(), any(), any());
	}

	/**
	 * The frontend calls this after signup and should call it again on login,
	 * so a second call must return the existing row rather than insert twice.
	 */
	@Test
	void registerIsIdempotentForAnAlreadyRegisteredUser() throws Exception {
		callerIs(FIREBASE_UID, UD_EMAIL, true);
		when(userRepository.findByFirebaseUid(FIREBASE_UID)).thenReturn(Optional.of(storedUser()));

		register()
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.firebaseUid").value(FIREBASE_UID));

		verify(userRepository, never()).insert(any());
	}

	/**
	 * An unverified email must still register: signup happens before the user
	 * opens the verification link.
	 */
	@Test
	void registerAcceptsAnUnverifiedEmail() throws Exception {
		callerIs(FIREBASE_UID, UD_EMAIL, false);
		when(userRepository.findByFirebaseUid(FIREBASE_UID)).thenReturn(Optional.empty());
		when(userRepository.insert(any())).thenReturn(storedUser());

		register().andExpect(status().isOk());
	}

	@Test
	void registerRejectsADomainNoUniversityClaims() throws Exception {
		callerIs("firebase-uid-456", "someone@gmail.com", true);

		register().andExpect(status().isForbidden());

		verify(userRepository, never()).insert(any());
	}

	/**
	 * A lookalike domain must not pass: the lookup uses the part after the
	 * last '@', not a suffix match.
	 */
	@Test
	void registerRejectsALookalikeDomain() throws Exception {
		callerIs("firebase-uid-789", "attacker@notudel.edu", true);

		register().andExpect(status().isForbidden());

		verify(userRepository, never()).insert(any());
	}

	@Test
	void registerRejectsATokenCarryingNoEmail() throws Exception {
		callerIs("firebase-uid-000", null, false);

		register().andExpect(status().isBadRequest());

		verify(userRepository, never()).insert(any());
	}

}
