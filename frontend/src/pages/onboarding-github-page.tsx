import { useState } from "react";
import { useSearchParams } from "react-router-dom";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { OnboardingLayout } from "@/components/layout/onboarding-layout";
import { ChoiceList } from "@/components/onboarding/choice-list";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { LoadingState } from "@/components/ui/loading-state";
import { Notice } from "@/components/ui/notice";
import { ONBOARDING_COPY, ONBOARDING_STEPS } from "@/data/onboarding-copy";
import { useApiAction } from "@/lib/use-api-action";
import { useGithubConnect } from "@/lib/use-github-connect";

const copy = ONBOARDING_COPY.github;

/** Step 1 (owners): approve SecureDev on GitHub, then pick the installation; the page never waits on a redirect. */
export function OnboardingGithubPage() {
  const [searchParams] = useSearchParams();
  const github = useGithubConnect();
  const choose = useApiAction(github.choose);
  const [choosingId, setChoosingId] = useState<string | null>(null);
  const errorCode = github.failedResult ?? searchParams.get("error");
  const status = github.connect?.status;
  const waiting = status === "AUTHORIZING" || status === "READY";

  async function pick(id: string) {
    setChoosingId(id);
    await choose.run(Number(id));
    setChoosingId(null);
  }

  return (
    <OnboardingLayout title={copy.title} subtitle={copy.subtitle} steps={ONBOARDING_STEPS} current="github">
      {errorCode && !waiting && (
        <Notice tone="bad" className="mb-6">
          {ONBOARDING_COPY.installErrors[errorCode] ?? ONBOARDING_COPY.installErrorFallback}
        </Notice>
      )}
      {github.error !== null && <div className="mb-6"><ApiErrorNotice error={github.error} /></div>}
      {choose.error !== null && <div className="mb-6"><ApiErrorNotice error={choose.error} /></div>}

      {github.blocked && (
        <Notice tone="warn" className="mb-6" title={copy.blocked}>
          <Button variant="outline" size="sm" className="mt-3" onClick={() => github.start({ inThisTab: true })}>
            {copy.inThisTab}
          </Button>
        </Notice>
      )}

      {github.connect === null && <LoadingState label={ONBOARDING_COPY.checking} />}

      {(status === "NONE" || status === "EXPIRED") && (
        <>
          {status === "EXPIRED" && <Notice tone="warn" className="mb-6">{copy.expired}</Notice>}
          <Button onClick={() => github.start()}>{status === "EXPIRED" ? copy.again : copy.action}</Button>
        </>
      )}

      {status === "AUTHORIZING" && (
        <>
          <Notice>{copy.authorizing}</Notice>
          <p className="mt-4 text-sm text-muted">{copy.notFoundHelp}</p>
          <div className="mt-6 flex flex-wrap gap-3">
            <Button variant="outline" onClick={github.reopenGithub}>{copy.reopen}</Button>
            <Button variant="ghost" onClick={github.cancel}>{copy.cancel}</Button>
          </div>
        </>
      )}

      {status === "READY" && github.connect && (
        <section aria-label={copy.listLabel}>
          {github.connect.githubLogin && (
            <p className="mb-4 text-sm text-muted">{copy.signedInAs(github.connect.githubLogin)}</p>
          )}
          <h2 className="mb-3 font-semibold">{copy.listTitle}</h2>
          {github.connect.installations.length === 0
            ? <Notice>{copy.empty}</Notice>
            : (
              <ChoiceList
                actionLabel={copy.use}
                pendingLabel={copy.using}
                pendingId={choosingId}
                onChoose={pick}
                items={github.connect.installations.map((installation) => ({
                  id: String(installation.installationId),
                  title: installation.accountLogin,
                  disabled: !installation.linkable,
                  tags: (
                    <>
                      <Badge>{copy.accountTypes[installation.accountType] ?? installation.accountType}</Badge>
                      <Badge>{copy.selection[installation.repositorySelection] ?? installation.repositorySelection}</Badge>
                      {installation.reason && <Badge variant="bad">{copy.reasons[installation.reason] ?? installation.reason}</Badge>}
                    </>
                  ),
                }))}
              />
            )}
          <div className="mt-6 flex flex-wrap gap-3">
            <Button variant="outline" onClick={github.installOnAnotherAccount}>{copy.installOnAnother}</Button>
            <Button variant="outline" onClick={() => void github.checkNow()}>{copy.checkAgain}</Button>
            <Button variant="ghost" onClick={github.cancel}>{copy.cancel}</Button>
          </div>
          <p className="mt-6 text-sm text-muted">{copy.orgHelp}</p>
          <p className="mt-2 text-sm text-muted">{copy.notFoundHelp}</p>
        </section>
      )}
    </OnboardingLayout>
  );
}
