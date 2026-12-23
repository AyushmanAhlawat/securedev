import { useCallback, useState } from "react";
import { invitesApi } from "@/api/invites";
import { membersApi } from "@/api/members";
import { InviteDialog } from "@/components/team/invite-dialog";
import { Button } from "@/components/ui/button";
import { INVITE_TEAM_COPY as copy } from "@/data/team-copy";
import { useApiResource } from "@/lib/use-api-resource";

/** Home: "Invite your team" while the inviter is alone or invites are pending (hidden otherwise or on errors). */
export function InviteTeamCard() {
  const { state, reload } = useApiResource(useCallback(async (signal: AbortSignal) => {
    const [members, invites] = await Promise.all([membersApi.list(signal), invitesApi.list(signal)]);
    return { memberCount: members.length, pendingCount: invites.filter((invite) => invite.status === "PENDING").length };
  }, []));
  const [open, setOpen] = useState(false);
  if (state.kind !== "ready") return null;
  const { memberCount, pendingCount } = state.data;
  if (memberCount > 1 && pendingCount === 0) return null;
  return (
    <section className="mb-5 flex flex-wrap items-center gap-4 rounded-xl border border-action bg-action/5 p-5">
      <div className="min-w-0 flex-[1_1_320px]">
        <h2 className="text-lg font-semibold">{copy.cardTitle}</h2>
        <p className="mt-1 text-sm text-muted">{pendingCount > 0 ? copy.cardBodyPending(pendingCount) : copy.cardBodyAlone}</p>
      </div>
      <Button onClick={() => setOpen(true)}>{copy.cardAction}</Button>
      <InviteDialog open={open} onClose={() => { setOpen(false); reload(); }} />
    </section>
  );
}
