import { useState } from "react"
import type { FormEvent } from "react"
import { useNavigate } from "react-router"
import { updateProfile } from "firebase/auth"
import { useAuth } from "./authContext"
import { resetPassword } from "./authService"
import { Icon, ListingLayout, PageHeader } from "./listingComponents"
import "./listingformpage.css"

export default function AccountSettingsPage() {
  const { user, signOut } = useAuth()
  const navigate = useNavigate()
  const [displayName, setDisplayName] = useState(
    user?.displayName || user?.email?.split("@")[0] || "",
  )
  const [profileMessage, setProfileMessage] = useState("")
  const [profileError, setProfileError] = useState("")
  const [securityMessage, setSecurityMessage] = useState("")
  const [securityError, setSecurityError] = useState("")
  const [saving, setSaving] = useState(false)
  const [resetting, setResetting] = useState(false)

  async function saveProfile(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!user) return

    const name = displayName.trim()
    setProfileMessage("")
    setProfileError("")

    if (!name) {
      setProfileError("Enter a display name.")
      return
    }

    setSaving(true)
    try {
      await updateProfile(user, { displayName: name })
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
              <h2>{displayName || "CampusLoop member"}</h2>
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
                      <span>Display name</span>
                      <input
                        value={displayName}
                        onChange={(event) => setDisplayName(event.target.value)}
                        autoComplete="name"
                      />
                    </label>
                    <label className="field">
                      <span>University email</span>
                      <input value={user?.email || ""} readOnly />
                    </label>
                  </div>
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
                      disabled={saving}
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
