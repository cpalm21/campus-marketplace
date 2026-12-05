import { useEffect, useState } from "react"
import type { FormEvent } from "react"
import { useNavigate } from "react-router"
import { useAuth } from "./authContext"
import { resetPassword } from "./authService"
import { Icon, ListingLayout, PageHeader } from "./listingComponents"
import { loadProfile, saveProfileName } from "./profileService"
import "./listingformpage.css"

/** Matches the first_name and last_name columns, which are VARCHAR(50). */
const NAME_MAX = 50

export default function AccountSettingsPage() {
  const { user, signOut } = useAuth()
  const navigate = useNavigate()
  // Two fields rather than one display name: the name is stored as
  // first_name and last_name, and Firebase's displayName is never written.
  const [firstName, setFirstName] = useState("")
  const [lastName, setLastName] = useState("")
  const [loading, setLoading] = useState(true)
  const [loadError, setLoadError] = useState("")
  const [profileMessage, setProfileMessage] = useState("")
  const [profileError, setProfileError] = useState("")
  const [securityMessage, setSecurityMessage] = useState("")
  const [securityError, setSecurityError] = useState("")
  const [saving, setSaving] = useState(false)
  const [resetting, setResetting] = useState(false)

  // Loads the stored name. Aborted on unmount so a slow response cannot set
  // state after the page has gone.
  useEffect(() => {
    const controller = new AbortController()

    loadProfile(controller.signal)
      .then((profile) => {
        // Null for an account that registered before signup sent a name,
        // which should show empty fields rather than the text "null".
        setFirstName(profile.firstName ?? "")
        setLastName(profile.lastName ?? "")
        setLoading(false)
      })
      .catch((error: unknown) => {
        if (controller.signal.aborted) return
        setLoadError(
          error instanceof Error ? error.message : "Could not load your profile.",
        )
        setLoading(false)
      })

    return () => controller.abort()
  }, [])

  async function saveProfile(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()

    const first = firstName.trim()
    const last = lastName.trim()
    setProfileMessage("")
    setProfileError("")

    // Checked here as well as on the server so a mistake is answered without
    // a round trip; the backend enforces the same two rules.
    if (!first || !last) {
      setProfileError("Enter your first and last name.")
      return
    }
    if (first.length > NAME_MAX || last.length > NAME_MAX) {
      setProfileError(`Names must be ${NAME_MAX} characters or fewer.`)
      return
    }

    setSaving(true)
    try {
      const saved = await saveProfileName(first, last)
      // Show what was stored rather than what was typed, so the page always
      // reflects the database.
      setFirstName(saved.firstName ?? "")
      setLastName(saved.lastName ?? "")
      setProfileMessage("Profile updated.")
    } catch (error) {
      setProfileError(
        error instanceof Error ? error.message : "Could not update your profile.",
      )
    } finally {
      setSaving(false)
    }
  }

  async function sendReset() {
    if (!user?.email) return

    setSecurityMessage("")
    setSecurityError("")
    setResetting(true)
    try {
      await resetPassword(user.email)
      setSecurityMessage("Password reset email sent.")
    } catch (error) {
      setSecurityError(
        error instanceof Error ? error.message : "Could not send the reset email.",
      )
    } finally {
      setResetting(false)
    }
  }

  async function handleSignOut() {
    await signOut()
    navigate("/", { replace: true })
  }

  return (
    <ListingLayout>
      <main className="page-main">
        <div className="container narrow-container">
          <PageHeader
            eyebrow="Your account"
            title="Account settings"
            text="Manage the information and security details for your CampusLoop account."
          />

          <section className="profile-hero" aria-label="Account summary">
            <div className="profile-avatar" aria-hidden="true">
              <Icon name="user" size={36} />
            </div>
            <div>
              <h2>
                {[firstName, lastName].filter(Boolean).join(" ") ||
                  "CampusLoop member"}
              </h2>
              <p>{user?.email}</p>
              <small className="verified-label">Verified UD account</small>
            </div>
          </section>

          <div className="settings-grid">
            <nav className="settings-nav" aria-label="Settings sections">
              <a href="#profile">Profile</a>
              <a href="#security">Security</a>
            </nav>

            <div className="settings-content">
              <section className="settings-card" id="profile">
                <div className="settings-card-heading">
                  <div>
                    <h2>Profile</h2>
                    <p>Choose the name shown across CampusLoop.</p>
                  </div>
                </div>
                <form onSubmit={saveProfile} noValidate>
                  <div className="form-fields">
                    <label className="field">
                      <span>First name</span>
                      <input
                        value={firstName}
                        onChange={(event) => setFirstName(event.target.value)}
                        autoComplete="given-name"
                        maxLength={NAME_MAX}
                        disabled={loading}
                      />
                    </label>
                    <label className="field">
                      <span>Last name</span>
                      <input
                        value={lastName}
                        onChange={(event) => setLastName(event.target.value)}
                        autoComplete="family-name"
                        maxLength={NAME_MAX}
                        disabled={loading}
                      />
                    </label>
                    <label className="field">
                      <span>University email</span>
                      <input value={user?.email || ""} readOnly />
                    </label>
                  </div>
                  {loadError && (
                    <p className="signup-feedback signup-error" role="alert">
                      {loadError}
                    </p>
                  )}
                  {profileError && (
                    <p className="signup-feedback signup-error" role="alert">
                      {profileError}
                    </p>
                  )}
                  {profileMessage && (
                    <p className="signup-feedback signup-success" role="status">
                      {profileMessage}
                    </p>
                  )}
                  <div className="settings-actions">
                    <button
                      className="button button-dark"
                      type="submit"
                      disabled={saving || loading}
                    >
                      {saving ? "Saving..." : "Save profile"}
                    </button>
                  </div>
                </form>
              </section>

              <section className="settings-card" id="security">
                <div className="settings-card-heading">
                  <div>
                    <h2>Security</h2>
                    <p>Manage password access and your active session.</p>
                  </div>
                </div>
                {securityError && (
                  <p className="signup-feedback signup-error" role="alert">
                    {securityError}
                  </p>
                )}
                {securityMessage && (
                  <p className="signup-feedback signup-success" role="status">
                    {securityMessage}
                  </p>
                )}
                <div className="settings-actions">
                  <button
                    className="button button-ghost"
                    type="button"
                    onClick={sendReset}
                    disabled={resetting}
                  >
                    {resetting ? "Sending..." : "Send password reset email"}
                  </button>
                  <button
                    className="button button-dark"
                    type="button"
                    onClick={handleSignOut}
                  >
                    Sign out
                  </button>
                </div>
              </section>
            </div>
          </div>
        </div>
      </main>
    </ListingLayout>
  )
}
