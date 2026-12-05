package edu.udel.campusmarketplace.user;

/**
 * What the account settings page sends to PUT /api/users/me.
 *
 * Both names are required here, which is the opposite of
 * {@link RegisterRequest}. Registration treats a missing name as "none given",
 * because it also runs on login, where there is nothing to send. This endpoint
 * is only reached by someone deliberately editing their profile, so a blank
 * name is a mistake to report rather than a silent no-op.
 */
public record UpdateProfileRequest(String firstName, String lastName) {
}
