import type { ComposeOptions, MessageAudience, MessageLevel } from "@/api/messages";

const LEVEL_ORDER: MessageLevel[] = ["INFO", "IMPORTANT", "CRITICAL"];

/** The audiences this member may use, in a stable order. */
export function audiencesOf(options: ComposeOptions): MessageAudience[] {
  const audiences: MessageAudience[] = [];
  if (options.recipients.length > 0) audiences.push("USERS");
  if (options.projects.length > 0) audiences.push("PROJECT");
  if (options.companyLevels.length > 0) audiences.push("COMPANY");
  return audiences;
}

/** The levels allowed for this choice: every chosen person must allow a level for it to be offered. */
export function levelsFor(options: ComposeOptions, audience: MessageAudience, projectId: number | null, userIds: number[]): MessageLevel[] {
  if (audience === "COMPANY") return LEVEL_ORDER.filter((level) => options.companyLevels.includes(level));
  if (audience === "PROJECT") {
    const project = options.projects.find((candidate) => candidate.projectId === projectId);
    return project ? LEVEL_ORDER.filter((level) => project.levels.includes(level)) : [];
  }
  const chosen = options.recipients.filter((recipient) => userIds.includes(recipient.userId));
  if (chosen.length === 0) return ["INFO"];
  return LEVEL_ORDER.filter((level) => chosen.every((recipient) => recipient.levels.includes(level)));
}
