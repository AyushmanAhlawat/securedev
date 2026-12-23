// Text for the sign-up / sign-in flow (pages and components read it from here).
import { FileLock, ScrollText, ShieldCheck } from "lucide-react";

export const AUTH_POINTS = [
  { icon: ShieldCheck, text: "Every sign-in needs your password and a code from your authenticator app." },
  { icon: FileLock, text: "Code stays on the server. Nothing is downloaded to your laptop." },
  { icon: ScrollText, text: "Every action in a workspace is recorded in your company's audit log." },
];

export const AUTH_MESSAGES = {
  unreachable: "SecureDev could not be reached. Check your connection and try again.",
  ticketMissing: "Your sign-in step expired. Please sign in again.",
  checkingSession: "Checking your session…",
  legacyGithub: "Continue with GitHub (legacy)",
  legacyGithubHint: "For accounts from before company sign-in, until your invite link arrives.",
  resetSent: "If that company and email have an account, a reset link is on its way. It works once, for 30 minutes.",
  resetDone: "Your password is changed and every session was signed out. Sign in again (your authenticator is still needed).",
};

export const MFA_METHODS = [
  { id: "totp", label: "Authenticator app", field: "6-digit code", inputMode: "numeric", maxLength: 6 },
  { id: "emailCode", label: "Email code", field: "Code from your email", inputMode: "numeric", maxLength: 6 },
  { id: "recoveryCode", label: "Recovery code", field: "One of your recovery codes", inputMode: "text", maxLength: 32 },
] as const;

/** Sign-up shows "Step 4 of 4" on the authenticator page (invites and sign-in use their own or none). */
export const SIGN_UP_AUTHENTICATOR_STEP = { current: 4, total: 4 };
