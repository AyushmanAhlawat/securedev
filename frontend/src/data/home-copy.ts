// Text for the signed-in home page.

export const HOME_COPY = {
  title: "Home",
  projectsTitle: "Your projects",
  projectsCount: (count: number) => (count === 1 ? "1 project" : `${count} projects`),
  projectsLoading: "Loading your projects…",
  projectsEmptyTitle: "No projects shared with you yet",
  projectsEmptyBody: "When a project is shared with you, it appears here.",
  wholeProject: "whole project",
  roles: { OWNER: "Owner", MEMBER: "Member" } as Record<string, string>,
  inactive: "GitHub access stopped",
  retry: "Try again",
  signedInAs: (name: string) => `Signed in as ${name}`,
};
