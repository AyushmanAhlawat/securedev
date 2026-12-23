import { useCallback, useState, type FormEvent } from "react";
import { invitesApi } from "@/api/invites";
import type { Member } from "@/api/members";
import { parseRoleValue, roleValue, rolesApi } from "@/api/roles";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { memberName } from "@/lib/member-name";
import { RoleSelect } from "@/components/team/role-select";
import { Button } from "@/components/ui/button";
import { Dialog } from "@/components/ui/dialog";
import { FormField } from "@/components/ui/form-field";
import { Input } from "@/components/ui/input";
import { ResourceView } from "@/components/ui/resource-view";
import { ONBOARDING_COPY } from "@/data/onboarding-copy";
import { EXISTING_INVITE_COPY as copy } from "@/data/team-copy";
import { useApiAction } from "@/lib/use-api-action";
import { useApiResource } from "@/lib/use-api-resource";

function Content({ member, onSent }: { member: Member; onSent: () => void }) {
  const { state, reload } = useApiResource(useCallback((signal: AbortSignal) => rolesApi.list(signal), []));
  const [email, setEmail] = useState(member.email ?? "");
  const [role, setRole] = useState(roleValue(member));
  const send = useApiAction(invitesApi.create);

  async function submit(event: FormEvent) {
    event.preventDefault();
    const { role: chosenRole, customRoleId } = parseRoleValue(role);
    const result = await send.run({ email: email.trim(), role: chosenRole, customRoleId,
      userAccountId: member.userAccountId, projects: [] });
    if (result.ok) onSent();
  }

  return (
    <ResourceView state={state} loadingLabel={copy.loading} retryLabel={ONBOARDING_COPY.retry} onRetry={reload}>
      {({ roles }) => (
        <form onSubmit={submit} className="space-y-5">
          <p className="text-sm text-muted">{copy.body}</p>
          <FormField id="existing-email" label={copy.emailLabel}>
            <Input id="existing-email" type="email" value={email} onChange={(event) => setEmail(event.target.value)} />
          </FormField>
          <FormField id="existing-role" label={copy.roleLabel}>
            <RoleSelect id="existing-role" roles={roles} value={role} onChange={setRole} />
          </FormField>
          {send.error !== null && <ApiErrorNotice error={send.error} />}
          <Button type="submit" disabled={send.pending || !email.trim()}>{send.pending ? copy.sending : copy.send}</Button>
        </form>
      )}
    </ResourceView>
  );
}

/** An account from before company sign-in (INVITED, signs in with GitHub) gets its invite: it keeps its projects. */
export function ExistingAccountInviteDialog({ member, onClose, onSent }: {
  member: Member | null;
  onClose: () => void;
  onSent: () => void;
}) {
  return (
    <Dialog open={member !== null} title={member ? copy.title(memberName(member)) : ""} onClose={onClose} closeLabel={copy.close}>
      {member && <Content member={member} onSent={onSent} />}
    </Dialog>
  );
}
