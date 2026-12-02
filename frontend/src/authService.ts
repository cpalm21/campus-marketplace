import {
    createUserWithEmailAndPassword,
    sendEmailVerification,
    sendPasswordResetEmail,
    signInWithEmailAndPassword,
    signOut
} from "firebase/auth";
import type { User } from "firebase/auth";
import { auth } from "./firebase";

// Mirrors the backend's UserResponse record. firstName and lastName are null
// for an account that registered before signup started sending a name.
type UserResponse = {
    firebaseUid: string;
    email: string;
    firstName: string | null;
    lastName: string | null;
};

// The name collected at signup. Absent on login, which has no name to send.
type ProfileName = {
    firstName: string;
    lastName: string;
};

// Creates the caller's profile row in our backend.
//
// Identity is never in the body: the ID token goes in the Authorization header
// and the backend reads the UID and email out of it, so who you are is proven
// rather than claimed. The body carries only the name, and only at signup.
//
// Calling without a name is the login path. The backend leaves a stored name
// alone when none is sent, so logging in can never blank out your name.
async function registerProfile(user: User, name?: ProfileName): Promise<void> {
    const token = await user.getIdToken();

    const response = await fetch("/api/users/register", {
        method: "POST",
        headers: {
            Authorization: "Bearer " + token,
            ...(name ? { "Content-Type": "application/json" } : {}),
        },
        ...(name ? { body: JSON.stringify(name) } : {}),
    });

    if (!response.ok) {
        throw new Error(
            `Profile registration failed with status ${response.status}.`
        );
    }

    const profile: UserResponse = await response.json();

    console.info("Backend verified registration for", profile.firebaseUid);
}

// The first_name and last_name columns are VARCHAR(50). Checked here as well
// as in the form so a long name is a clear message rather than a 400.
const NAME_MAX = 50;

// Validates inputs, creates the Firebase account, and sends verification email.
export async function signUp(
    email: string,
    password: string,
    confirmPassword: string,
    firstName: string,
    lastName: string
): Promise<User> {
    const normalizedEmail = email.trim();
    const emailParts = normalizedEmail.split("@");
    const name = {
        firstName: firstName.trim(),
        lastName: lastName.trim(),
    };

    if (
        emailParts.length !== 2 ||
        emailParts[1].toLowerCase() !== "udel.edu"
    ) {
        throw new Error("Please use your University of Delaware email.");
    }

    if (!name.firstName || !name.lastName) {
        throw new Error("Please enter your first and last name.");
    }

    if (
        name.firstName.length > NAME_MAX ||
        name.lastName.length > NAME_MAX
    ) {
        throw new Error(
            `Names must be ${NAME_MAX} characters or fewer.`
        );
    }

    if (password !== confirmPassword) {
        throw new Error("Passwords do not match.");
    }

    const result = await createUserWithEmailAndPassword(
        auth,
        normalizedEmail,
        password
    );

    await sendEmailVerification(result.user);

    // Deliberately non-fatal. The Firebase account already exists by this
    // point, so throwing here would report "signup failed" for an account the
    // user cannot create again — the email is taken. Registration is
    // idempotent, so a later sign-in can create the missing profile row.
    try {
        await registerProfile(result.user, name);
    } catch (err) {
        console.warn("Could not create backend profile for new user.", err);
    }

    return result.user;
}

// Signs in an existing user and requires a verified UD email.
export async function logIn(
    email: string,
    password: string
): Promise<User> {
    const normalizedEmail = email.trim();
    const emailParts = normalizedEmail.split("@");

    if (
        emailParts.length !== 2 ||
        emailParts[1].toLowerCase() !== "udel.edu"
    ) {
        throw new Error("Please use your University of Delaware email.");
    }

    if (!password) {
        throw new Error("Enter your password.");
    }

    // Firebase checks whether the email and password are correct.
    const result = await signInWithEmailAndPassword(
        auth,
        normalizedEmail,
        password
    );

    // A correct password alone does not mean the email is verified.
    if (!result.user.emailVerified) {
        await signOut(auth);
        throw new Error(
            "Please verify your UD email before logging in. Check your inbox for the verification link."
        );
    }

    // Retry profile creation in case it failed during signup.
    // Your existing code describes this endpoint as idempotent:
    // calling it again should not create a duplicate profile.
    try {
        await registerProfile(result.user);
    } catch (err) {
        console.warn(
            "Signed in to Firebase, but could not sync the backend profile.",
            err
        );
    }

    return result.user;
}

export async function resetPassword(email: string): Promise<void> {
    await sendPasswordResetEmail(auth, email.trim());
}