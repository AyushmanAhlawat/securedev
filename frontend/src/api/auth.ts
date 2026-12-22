// O2 contract; backend in progress. Until Feature O2 ships these endpoints answer 404 (ApiError.isNotAvailable).
// Agreed: signup, verify-email, companies, login, login/mfa.
// Proposed here (confirm in O2): totp/enrol, totp/confirm, verify-email/resend.
import { api, ApiError } from "@/api/client";

export type SignUpRequest = { name: string; email: string; password: string };
export type VerifyEmailRequest = { code: string };
export type CompanyDetailsRequest = {
  name: string;
  slug: string;
  businessType: string;
  country: string;
  timeZone: string;
  teamSize: string;
};
export type CompanyResponse = { companyId: number; name: string; slug: string };

/** Returned once; the secret itself is only inside the otpauth URI and is never stored by the app. */
export type TotpEnrolment = { otpauthUri: string };
export type TotpConfirmed = { recoveryCodes: string[] };

export type SignInRequest = { slug: string; email: string; password: string };
/** A 5-minute, single-use ticket: kept in memory only (lib/sign-in-ticket), never in storage. */
export type SignInTicket = { ticket: string };
export type MfaMethod = "totp" | "emailCode" | "recoveryCode";
export type MfaRequest = { ticket: string } & Partial<Record<MfaMethod, string>>;

/**
 * Until O2 the backend does not know these routes, and Spring Security answers them with its own 403 (no message)
 * instead of a 404: that is shown as "not available yet". Remove in O2 (the routes then answer with real errors).
 */
async function notYetInO2<T>(call: Promise<T>): Promise<T> {
  try {
    return await call;
  } catch (failure) {
    if (failure instanceof ApiError && failure.status === 403 && !failure.fromSecureDev) {
      throw new ApiError(404, null, "Not available yet");
    }
    throw failure;
  }
}

export const authApi = {
  signUp: (request: SignUpRequest) => notYetInO2(api.post<void>("/api/v1/auth/signup", request)),
  verifyEmail: (request: VerifyEmailRequest) => notYetInO2(api.post<void>("/api/v1/auth/verify-email", request)),
  resendEmailCode: () => notYetInO2(api.post<void>("/api/v1/auth/verify-email/resend")),
  createCompany: (request: CompanyDetailsRequest) =>
    notYetInO2(api.post<CompanyResponse>("/api/v1/companies", request)),
  enrolTotp: () => notYetInO2(api.post<TotpEnrolment>("/api/v1/auth/totp/enrol")),
  confirmTotp: (code: string) => notYetInO2(api.post<TotpConfirmed>("/api/v1/auth/totp/confirm", { code })),
  signIn: (request: SignInRequest) => notYetInO2(api.post<SignInTicket>("/api/v1/auth/login", request)),
  completeMfa: (request: MfaRequest) => notYetInO2(api.post<void>("/api/v1/auth/login/mfa", request)),
};
