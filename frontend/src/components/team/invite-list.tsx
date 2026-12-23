import type { Invite } from "@/api/invites";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { EmptyState } from "@/components/ui/empty-state";
import { INVITE_LIST_COPY as copy } from "@/data/team-copy";

const STATUS_VARIANT = { PENDING: "soft", EXPIRED: "outline", ACCEPTED: "action", REVOKED: "outline" } as const;

/** Sent invites with their status; resend and withdraw only when the page passes them (and only for pending/expired). */
export function InviteList({ invites, onResend, onRevoke }: {
  invites: Invite[];
  onResend?: (invite: Invite) => void;
  onRevoke?: (invite: Invite) => void;
}) {
  if (invites.length === 0) return <EmptyState title={copy.empty} />;
  return (
    <ul className="divide-y divide-line">
      {invites.map((invite) => {
        const open = invite.status === "PENDING" || invite.status === "EXPIRED";
        return (
          <li key={invite.inviteId} className="flex flex-wrap items-center gap-x-4 gap-y-2 px-5 py-3">
            <span className="min-w-40 flex-[1_1_12rem] [overflow-wrap:anywhere]">
              <span className="block font-semibold">{invite.email}</span>
              <span className="block text-xs text-muted">
                {invite.projects.length === 0 ? copy.noProjects : invite.projects
                  .map((project) => `${project.projectName ?? project.projectId} (${project.folder ?? copy.wholeProject})`).join(", ")}
              </span>
            </span>
            <span className="flex flex-wrap gap-1.5">
              <Badge>{invite.roleName}</Badge>
              <Badge variant={STATUS_VARIANT[invite.status]}>{copy.statuses[invite.status] ?? invite.status}</Badge>
            </span>
            {invite.status === "PENDING" && (
              <span className="text-xs text-muted">{copy.expires(new Date(invite.expiresAt).toLocaleDateString())}</span>
            )}
            {open && (onResend || onRevoke) && (
              <span className="flex shrink-0 gap-2">
                {onResend && <Button size="sm" variant="outline" onClick={() => onResend(invite)}>{copy.resend}</Button>}
                {onRevoke && invite.status === "PENDING" && (
                  <Button size="sm" variant="ghost" onClick={() => onRevoke(invite)}>{copy.revoke}</Button>
                )}
              </span>
            )}
          </li>
        );
      })}
    </ul>
  );
}
