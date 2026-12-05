import { apiFetch } from "./apiClient"

/**
 * The signed-in student's stored profile.
 *
 * Mirrors the backend's UserResponse. The name lives in our database, not in
 * Firebase: Firebase owns credentials, and its `displayName` is never written,
 * so reading it would always give null. Anything that shows a name reads it
 * from here.
 */
export type Profile = {
  firebaseUid: string
  email: string
  /** Null for an account that registered before signup sent a name. */
  firstName: string | null
  lastName: string | null
}

export function loadProfile(signal?: AbortSignal): Promise<Profile> {
  return apiFetch<Profile>("/api/users/me", { signal })
}

/**
 * Replaces the stored name.
 *
 * Both halves are required by the backend, which answers 400 with a message
 * naming the field when one is blank or longer than 50 characters. Saving also
 * needs a verified email and answers 403 otherwise, so a brand new account can
 * read its profile but cannot yet edit it.
 */
export function saveProfileName(firstName: string, lastName: string): Promise<Profile> {
  return apiFetch<Profile>("/api/users/me", {
    method: "PUT",
    body: { firstName, lastName },
  })
}
