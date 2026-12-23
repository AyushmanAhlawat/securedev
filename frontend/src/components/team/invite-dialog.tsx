import type { Invite } from "@/api/invites";
import { InviteForm } from "@/components/team/invite-form";
import { Dialog } from "@/components/ui/dialog";
import { ResourceView } from "@/components/ui/resource-view";
import { INVITE_TEAM_COPY as copy } from "@/data/team-copy";
import { ONBOARDING_COPY } from "@/data/onboarding-copy";
import { useTeamOptions } from "@/lib/use-team-options";

function InviteDialogContent({ defaultProjectId, onSent }: { defaultProjectId?: number; onSent: (invites: Invite[]) => void }) {
  const { state, reload } = useTeamOptions();
  return (
    <ResourceView state={state} loadingLabel={copy.loading} retryLabel={ONBOARDING_COPY.retry} onRetry={reload}>
      {({ roles, projects }) => (
        <InviteForm roles={roles.roles} projects={projects} defaultProjectId={defaultProjectId} onSent={onSent} />
      )}
    </ResourceView>
  );
}

/** The invite form in a dialog (Home, header menu, settings); roles and projects load when it opens. */
export function InviteDialog({ open, onClose, defaultProjectId, onSent }: {
  open: boolean;
  onClose: () => void;
  defaultProjectId?: number;
  onSent?: (invites: Invite[]) => void;
}) {
  return (
    <Dialog open={open} title={copy.dialogTitle} onClose={onClose} closeLabel={copy.close} wide>
      {open && <InviteDialogContent defaultProjectId={defaultProjectId} onSent={(invites) => onSent?.(invites)} />}
    </Dialog>
  );
}
