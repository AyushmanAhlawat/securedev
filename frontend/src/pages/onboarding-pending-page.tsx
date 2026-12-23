import { useState } from "react";
import { OnboardingLayout } from "@/components/layout/onboarding-layout";
import { Button } from "@/components/ui/button";
import { ONBOARDING_COPY } from "@/data/onboarding-copy";
import { useSignedIn } from "@/lib/signed-in-context";

const copy = ONBOARDING_COPY.pending;

/** People who may not connect GitHub, in a company that has not finished: no steps, no data, just this. */
export function OnboardingPendingPage() {
  const { refresh } = useSignedIn();
  const [checking, setChecking] = useState(false);
  return (
    <OnboardingLayout title={copy.title} subtitle={copy.body}>
      <Button variant="outline" disabled={checking}
              onClick={() => { setChecking(true); void refresh().finally(() => setChecking(false)); }}>
        {copy.retry}
      </Button>
    </OnboardingLayout>
  );
}
