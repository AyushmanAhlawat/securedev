import { useSearchParams } from "react-router-dom";
import { GithubConnectPanel } from "@/components/github/github-connect-panel";
import { OnboardingLayout } from "@/components/layout/onboarding-layout";
import { ONBOARDING_COPY, ONBOARDING_STEPS } from "@/data/onboarding-copy";

const copy = ONBOARDING_COPY.github;

/** Step 1 (owners): approve SecureDev on GitHub, then pick the installation; the page never waits on a redirect. */
export function OnboardingGithubPage() {
  const [searchParams] = useSearchParams();
  return (
    <OnboardingLayout title={copy.title} subtitle={copy.subtitle} steps={ONBOARDING_STEPS} current="github">
      <GithubConnectPanel errorCode={searchParams.get("error")} />
    </OnboardingLayout>
  );
}
