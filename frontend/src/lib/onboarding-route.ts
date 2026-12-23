import type { Me } from "@/api/session";
import { appConfig } from "@/config";

const { routes } = appConfig;

/** Where onboarding wants this user to be, or null when the app is open to them. */
export function onboardingTarget(me: Me): string | null {
  const { nextStep } = me.onboarding;
  if (nextStep === "DONE") return null;
  if (nextStep === "INVITE_TEAM") return routes.onboardingInvite;
  // Connecting needs github.manage, choosing repositories projects.create; without it: "still being set up".
  const needed = nextStep === "CONNECT_GITHUB" ? appConfig.githubManagePermission : appConfig.projectsCreatePermission;
  if (!me.permissions.includes(needed)) return routes.onboardingPending;
  return nextStep === "CONNECT_GITHUB" ? routes.onboardingGithub : routes.onboardingRepositories;
}

/** The one gate rule for every signed-in URL: null = render it, otherwise redirect there. */
export function redirectFor(me: Me, pathname: string): string | null {
  const target = onboardingTarget(me);
  if (target === null) return pathname.startsWith(routes.onboardingPrefix) ? routes.home : null;
  return pathname === target ? null : target;
}
