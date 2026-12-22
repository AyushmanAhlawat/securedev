import { Button } from "@/components/ui/button";
import { GithubIcon } from "@/components/ui/github-icon";
import { AUTH_MESSAGES } from "@/data/auth-copy";
import { appConfig } from "@/config";

/** Temporary (removed in O2): today's GitHub sign-in, behind appConfig.legacyGithubSignIn. */
export function LegacyGithubLink() {
  if (!appConfig.legacyGithubSignIn) return null;
  return (
    <div className="space-y-2">
      <Button asChild variant="outline" className="w-full">
        <a href={appConfig.legacyGithubSignInUrl}><GithubIcon className="size-4" /> {AUTH_MESSAGES.legacyGithub}</a>
      </Button>
      <p className="text-center text-xs text-muted">{AUTH_MESSAGES.legacyGithubHint}</p>
    </div>
  );
}
