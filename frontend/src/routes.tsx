// Every route of the app (App.tsx serves them with browser history; tests with memory history).
import { Navigate, type RouteObject } from "react-router-dom";
import { AppRoot } from "@/components/layout/app-root";
import { MarketingLayout } from "@/components/layout/marketing-layout";
import { LandingPage } from "@/pages/landing-page";
import { PricingPage } from "@/pages/pricing-page";
import { FeaturesPage } from "@/pages/features-page";
import { HowItWorksPage } from "@/pages/how-it-works-page";
import { GetStartedPage } from "@/pages/get-started-page";
import { ContactPage } from "@/pages/contact-page";
import { LoginPage } from "@/pages/login-page";
import { LoginVerifyPage } from "@/pages/login-verify-page";
import { LoginConfirmEmailPage } from "@/pages/login-confirm-email-page";
import { SignUpPage } from "@/pages/signup-page";
import { VerifyEmailPage } from "@/pages/verify-email-page";
import { CompanyDetailsPage } from "@/pages/company-details-page";
import { AuthenticatorPage } from "@/pages/authenticator-page";
import { ForgotPasswordPage } from "@/pages/forgot-password-page";
import { ResetPasswordPage } from "@/pages/reset-password-page";
import { SignedInGate } from "@/components/auth/signed-in-gate";
import { appConfig } from "@/config";
import { HomePage } from "@/pages/home-page";
import { WorkspacePage } from "@/pages/workspace-page";
import { OnboardingGithubPage } from "@/pages/onboarding-github-page";
import { OnboardingGithubDonePage } from "@/pages/onboarding-github-done-page";
import { InviteAcceptPage } from "@/pages/invite-accept-page";
import { SettingsMembersPage } from "@/pages/settings-members-page";
import { SettingsRolesPage } from "@/pages/settings-roles-page";
import { InboxPage } from "@/pages/inbox-page";
import { ProjectPage } from "@/pages/project-page";
import { SettingsCompanyPage } from "@/pages/settings-company-page";
import { SettingsGithubPage } from "@/pages/settings-github-page";
import { SettingsProfilePage } from "@/pages/settings-profile-page";
import { INVITE_ACCEPT_COPY } from "@/data/team-copy";
import { SIGN_UP_AUTHENTICATOR_STEP } from "@/data/auth-copy";
import { OnboardingRepositoriesPage } from "@/pages/onboarding-repositories-page";
import { OnboardingInvitePage } from "@/pages/onboarding-invite-page";
import { OnboardingPendingPage } from "@/pages/onboarding-pending-page";
import { NotFoundPage } from "@/pages/not-found-page";

export const routes: RouteObject[] = [
  {
    element: <AppRoot />,
    children: [
      {
        element: <MarketingLayout />,
        children: [
          { path: "/", element: <LandingPage /> },
          { path: "/features", element: <FeaturesPage /> },
          { path: "/how-it-works", element: <HowItWorksPage /> },
          { path: "/pricing", element: <PricingPage /> },
          { path: "/get-started", element: <GetStartedPage /> },
          { path: "/contact", element: <ContactPage /> },
          { path: "*", element: <NotFoundPage /> },
        ],
      },
      { path: appConfig.routes.signIn, element: <LoginPage /> },
      { path: appConfig.routes.signInVerify, element: <LoginVerifyPage /> },
      { path: appConfig.routes.signInConfirmEmail, element: <LoginConfirmEmailPage /> },
      { path: appConfig.routes.signUp, element: <SignUpPage /> },
      { path: appConfig.routes.verifyEmail, element: <VerifyEmailPage /> },
      { path: appConfig.routes.companyDetails, element: <CompanyDetailsPage /> },
      { path: appConfig.routes.authenticator, element: <AuthenticatorPage step={SIGN_UP_AUTHENTICATOR_STEP} /> },
      // Sign-in of an account without an authenticator (after the email code): no sign-up steps.
      { path: appConfig.routes.signInAuthenticator, element: <AuthenticatorPage /> },
      { path: appConfig.routes.forgotPassword, element: <ForgotPasswordPage /> },
      { path: appConfig.routes.resetPassword, element: <ResetPasswordPage /> },
      // The GitHub window's last page: no data, only a result code to the SecureDev window (outside the gate).
      { path: appConfig.routes.onboardingGithubDone, element: <OnboardingGithubDonePage /> },
      // Accepting an invite: not signed in yet (public); the authenticator page is the sign-up one.
      { path: appConfig.routes.inviteAccept, element: <InviteAcceptPage /> },
      { path: appConfig.routes.inviteAuthenticator, element: <AuthenticatorPage step={INVITE_ACCEPT_COPY.authenticatorStep} /> },
      {
        // Every signed-in page: GET /api/v1/me first; signed out → sign-in; onboarding not finished → its step.
        element: <SignedInGate />,
        children: [
          { path: appConfig.routes.onboardingGithub, element: <OnboardingGithubPage /> },
          { path: appConfig.routes.onboardingRepositories, element: <OnboardingRepositoriesPage /> },
          { path: appConfig.routes.onboardingInvite, element: <OnboardingInvitePage /> },
          { path: appConfig.routes.onboardingPending, element: <OnboardingPendingPage /> },
          { path: `${appConfig.routes.onboardingPrefix}/*`, element: null },
          { path: appConfig.routes.home, element: <HomePage /> },
          { path: appConfig.routes.settingsMembers, element: <SettingsMembersPage /> },
          { path: appConfig.routes.inbox, element: <InboxPage /> },
          // Feature M: system alerts are part of the inbox; the old address opens it.
          { path: appConfig.routes.alerts, element: <Navigate to={appConfig.routes.inbox} replace /> },
          { path: appConfig.routes.settingsProfile, element: <SettingsProfilePage /> },
          { path: appConfig.routes.settingsCompany, element: <SettingsCompanyPage /> },
          { path: appConfig.routes.settingsGithub, element: <SettingsGithubPage /> },
          { path: `${appConfig.routes.project}/:projectId`, element: <ProjectPage /> },
          { path: appConfig.routes.settingsRoles, element: <SettingsRolesPage /> },
          { path: `${appConfig.routes.workspace}/:projectId`, element: <WorkspacePage /> },
        ],
      },
    ],
  },
];
