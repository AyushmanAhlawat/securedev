import { useCallback, useState } from "react";
import type { Invite } from "@/api/invites";
import { onboardingApi } from "@/api/onboarding";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { OnboardingLayout } from "@/components/layout/onboarding-layout";
import { InviteForm } from "@/components/team/invite-form";
import { InviteList } from "@/components/team/invite-list";
import { Button } from "@/components/ui/button";
import { Card, CardHeader, CardTitle } from "@/components/ui/card";
import { ResourceView } from "@/components/ui/resource-view";
import { ONBOARDING_COPY, ONBOARDING_STEPS } from "@/data/onboarding-copy";
import { INVITE_LIST_COPY, INVITE_TEAM_COPY } from "@/data/team-copy";
import { useApiAction } from "@/lib/use-api-action";
import { useSignedIn } from "@/lib/signed-in-context";
import { useTeamOptions } from "@/lib/use-team-options";

const copy = ONBOARDING_COPY.invite;

/** Step 3 (optional): invite people with roles and project access, or "do this later" (kept on the server). */
export function OnboardingInvitePage() {
  const { refresh } = useSignedIn();
  const options = useTeamOptions();
  const [sent, setSent] = useState<Invite[]>([]);
  const skip = useApiAction(onboardingApi.skipInvite);
  const onSent = useCallback((invites: Invite[]) => setSent((current) => [...invites, ...current]), []);

  async function later() {
    const result = await skip.run();
    if (result.ok) await refresh();
  }

  return (
    <OnboardingLayout title={copy.title} subtitle={copy.subtitle} steps={ONBOARDING_STEPS} current="invite">
      <ResourceView state={options.state} loadingLabel={INVITE_TEAM_COPY.loading} retryLabel={ONBOARDING_COPY.retry}
                    onRetry={options.reload}>
        {({ roles, projects }) => <InviteForm roles={roles.roles} projects={projects} onSent={onSent} />}
      </ResourceView>
      {sent.length > 0 && (
        <Card className="mt-8 overflow-hidden">
          <CardHeader><CardTitle>{INVITE_LIST_COPY.title}</CardTitle></CardHeader>
          <InviteList invites={sent} />
        </Card>
      )}
      {skip.error !== null && <div className="mt-6"><ApiErrorNotice error={skip.error} /></div>}
      <div className="mt-8 flex flex-wrap gap-3">
        {sent.length > 0
          ? <Button onClick={() => void refresh()}>{copy.continue}</Button>
          : <Button variant="outline" onClick={later} disabled={skip.pending}>{skip.pending ? copy.pending : copy.later}</Button>}
      </div>
    </OnboardingLayout>
  );
}
