import { onboardingApi } from "@/api/onboarding";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { OnboardingLayout } from "@/components/layout/onboarding-layout";
import { Button } from "@/components/ui/button";
import { ONBOARDING_COPY, ONBOARDING_STEPS } from "@/data/onboarding-copy";
import { useApiAction } from "@/lib/use-api-action";
import { useSignedIn } from "@/lib/signed-in-context";

const copy = ONBOARDING_COPY.invite;

/** Step 3 (optional): until invites exist (O3) only "do this later", which the server remembers. */
export function OnboardingInvitePage() {
  const { refresh } = useSignedIn();
  const { run, pending, error } = useApiAction(onboardingApi.skipInvite);

  async function later() {
    const result = await run();
    if (result.ok) await refresh();
  }

  return (
    <OnboardingLayout title={copy.title} subtitle={copy.subtitle} steps={ONBOARDING_STEPS} current="invite">
      {error !== null && <div className="mb-6"><ApiErrorNotice error={error} /></div>}
      <Button onClick={later} disabled={pending}>{pending ? copy.pending : copy.later}</Button>
    </OnboardingLayout>
  );
}
