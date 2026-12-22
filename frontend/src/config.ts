// App settings from Vite env values (VITE_*), never secrets. Defaults keep development working out of the box.
const env = import.meta.env;

export const appConfig = {
  /**
   * Temporary: today's GitHub sign-in (Feature A) stays reachable until O2 replaces it. Set
   * VITE_LEGACY_GITHUB_SIGNIN=false to hide it; the link and this flag go away in O2.
   */
  legacyGithubSignIn: env.VITE_LEGACY_GITHUB_SIGNIN !== "false",
  legacyGithubSignInUrl: "/api/v1/github/connect",
  routes: {
    signIn: "/login",
    signInVerify: "/login/verify",
    signUp: "/signup",
    verifyEmail: "/signup/verify-email",
    companyDetails: "/signup/company",
    authenticator: "/signup/authenticator",
    home: "/home",
  },
} as const;
