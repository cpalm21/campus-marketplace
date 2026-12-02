package edu.udel.campusmarketplace.user;

/**
 * What the signup form sends to /api/users/register.
 *
 * Both fields are optional, and the endpoint still accepts no body at all.
 * That is deliberate: registration also runs on login, so that a user whose
 * first call failed still gets a row on the next sign-in, and the login form
 * has no name to send. A login therefore posts nothing and must not be
 * treated as a request to blank out a name that is already stored.
 *
 * The name is the only thing a caller may supply here. Identity still comes
 * from the verified Firebase token, so a caller cannot register as someone
 * else; the worst they can do is choose their own display name, which is what
 * a signup form is for.
 */
public record RegisterRequest(String firstName, String lastName) {
}
