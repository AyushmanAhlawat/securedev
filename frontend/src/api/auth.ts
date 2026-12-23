// Feature O2 sign-up / sign-in API (backend: AuthController, CompanySignupController).
import { api } from "@/api/client";

export type SignUpRequest = { name: string; email: string; password: string };
export type VerifyEmailRequest = { code: string };
export type CompanyDetailsRequest = {
  name: string;
  /** Optional: suggested from the name when empty. */
  slug: string;
  businessType: string;
  country: string;
  timeZone: string;
  teamSize: string;
};
export type CompanyResponse = { companyId: number; name: string; slug: string };
export type SlugAvailability = { slug: string; available: boolean; reason: string | null };

/** Returned once; the secret itself is only inside the otpauth URI and is never stored by the app. */
export type TotpEnrolment = { otpauthUri: string };
export type TotpConfirmed = { recoveryCodes: string[] };

export type SignInRequest = { slug: string; email: string; password: string };
/**
 * ticket: a 5-minute, single-use step kept in memory only (lib/sign-in-ticket), never in storage.
 * authenticatorSetupRequired: the password was right but no authenticator is set up yet: the ticket only allows
 * confirming the code emailed to the account (allowAuthenticatorSetup), then setting one up.
 */
export type SignInStart = { ticket: string; authenticatorSetupRequired: boolean };
export type MfaMethod = "totp" | "emailCode" | "recoveryCode";
export type MfaRequest = { ticket: string } & Partial<Record<MfaMethod, string>>;

export const authApi = {
  signUp: (request: SignUpRequest) => api.post<void>("/api/v1/auth/signup", request),
  verifyEmail: (request: VerifyEmailRequest) => api.post<void>("/api/v1/auth/verify-email", request),
  resendEmailCode: () => api.post<void>("/api/v1/auth/verify-email/resend"),
  slugAvailability: (slug: string) =>
    api.get<SlugAvailability>(`/api/v1/companies/slug-availability?slug=${encodeURIComponent(slug)}`),
  createCompany: (request: CompanyDetailsRequest) => api.post<CompanyResponse>("/api/v1/companies", request),
  enrolTotp: () => api.post<TotpEnrolment>("/api/v1/auth/totp/enrol"),
  confirmTotp: (code: string) => api.post<TotpConfirmed>("/api/v1/auth/totp/confirm", { code }),
  signIn: (request: SignInRequest) => api.post<SignInStart>("/api/v1/auth/login", request),
  sendLoginEmailCode: (ticket: string) => api.post<void>("/api/v1/auth/login/email-code", { ticket }),
  completeMfa: (request: MfaRequest) => api.post<void>("/api/v1/auth/login/mfa", request),
  allowAuthenticatorSetup: (ticket: string, emailCode: string) =>
    api.post<void>("/api/v1/auth/login/enrolment-code", { ticket, emailCode }),
  signOut: () => api.post<void>("/api/v1/auth/logout"),
  forgotPassword: (slug: string, email: string) => api.post<void>("/api/v1/auth/password/forgot", { slug, email }),
  resetPassword: (token: string, password: string) =>
    api.post<void>("/api/v1/auth/password/reset", { token, password }),
};
