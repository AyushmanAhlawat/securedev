import { useEffect } from "react";
import { Link, useSearchParams } from "react-router-dom";
import { OnboardingLayout } from "@/components/layout/onboarding-layout";
import { Button } from "@/components/ui/button";
import { appConfig } from "@/config";
import { ONBOARDING_COPY } from "@/data/onboarding-copy";
import { CONNECT_CHANNEL, connectMessage, isConnectResult, type ConnectResult } from "@/lib/github-popup";

const copy = ONBOARDING_COPY.done;

function continueTo(result: ConnectResult) {
  return result === "installed" ? appConfig.routes.onboardingGithub : `${appConfig.routes.onboardingGithub}?error=${result}`;
}

/**
 * The GitHub window's last page (GitHub's Setup URL after an install or a settings change, or our callback after a
 * refusal): it tells the SecureDev window only the result code (same origin only), then closes itself. It fetches
 * nothing, shows no data and trusts nothing GitHub appended.
 */
export function OnboardingGithubDonePage() {
  const [searchParams] = useSearchParams();
  const raw = searchParams.get("result");
  const result: ConnectResult = isConnectResult(raw) ? raw : "github-error";

  useEffect(() => {
    const message = connectMessage(result);
    try {
      window.opener?.postMessage(message, window.location.origin);
    } catch {
      // the opener may be gone; the channel below still reaches it
    }
    if (typeof BroadcastChannel !== "undefined") {
      const channel = new BroadcastChannel(CONNECT_CHANNEL);
      channel.postMessage(message);
      channel.close();
    }
    window.close();
  }, [result]);

  const detail = result === "installed" ? copy.installed
    : ONBOARDING_COPY.installErrors[result] ?? ONBOARDING_COPY.installErrorFallback;
  return (
    <OnboardingLayout title={copy.title} subtitle={detail}>
      <Button asChild variant="outline"><Link to={continueTo(result)}>{copy.continueHere}</Link></Button>
    </OnboardingLayout>
  );
}
