import { useEffect } from "react";
import { createBrowserRouter, Outlet, RouterProvider, ScrollRestoration, useLocation } from "react-router-dom";
import { MarketingLayout } from "@/components/layout/marketing-layout";
import { LandingPage } from "@/pages/landing-page";
import { PricingPage } from "@/pages/pricing-page";
import { FeaturesPage } from "@/pages/features-page";
import { HowItWorksPage } from "@/pages/how-it-works-page";
import { GetStartedPage } from "@/pages/get-started-page";
import { ContactPage } from "@/pages/contact-page";
import { LoginPage } from "@/pages/login-page";
import { LoginVerifyPage } from "@/pages/login-verify-page";
import { SignUpPage } from "@/pages/signup-page";
import { VerifyEmailPage } from "@/pages/verify-email-page";
import { CompanyDetailsPage } from "@/pages/company-details-page";
import { AuthenticatorPage } from "@/pages/authenticator-page";
import { RequireSession } from "@/components/auth/require-session";
import { appConfig } from "@/config";
import { HomePage } from "@/pages/home-page";
import { WorkspacePage } from "@/pages/workspace-page";
import { NotFoundPage } from "@/pages/not-found-page";

/** Scrolls to #section links such as /#features after navigation. */
function HashScroll() {
  const { hash, pathname } = useLocation();
  useEffect(() => {
    if (!hash) return;
    document.getElementById(hash.slice(1))?.scrollIntoView();
  }, [hash, pathname]);
  return null;
}

function Root() {
  return (
    <>
      <ScrollRestoration />
      <HashScroll />
      <Outlet />
    </>
  );
}

const routes = [
  {
    element: <Root />,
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
      { path: appConfig.routes.signUp, element: <SignUpPage /> },
      { path: appConfig.routes.verifyEmail, element: <VerifyEmailPage /> },
      { path: appConfig.routes.companyDetails, element: <CompanyDetailsPage /> },
      { path: appConfig.routes.authenticator, element: <AuthenticatorPage /> },
      {
        // Signed-in pages: GET /api/v1/users/me first; not signed in → the sign-in page.
        element: <RequireSession />,
        children: [
          { path: appConfig.routes.home, element: <HomePage /> },
          { path: "/workspace/:projectId", element: <WorkspacePage /> },
        ],
      },
    ],
  },
];

// Normal URLs (browser history); the server serves index.html for every app path.
const router = createBrowserRouter(routes);

export default function App() {
  return <RouterProvider router={router} />;
}
