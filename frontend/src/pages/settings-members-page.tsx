import { useCallback, useState } from "react";
import { invitesApi, type Invite } from "@/api/invites";
import { membersApi, type Member } from "@/api/members";
import { parseRoleValue, rolesApi } from "@/api/roles";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { SettingsLayout } from "@/components/layout/settings-layout";
import { ExistingAccountInviteDialog } from "@/components/team/existing-account-invite-dialog";
import { InviteDialog } from "@/components/team/invite-dialog";
import { InviteList } from "@/components/team/invite-list";
import { MembersTable } from "@/components/team/members-table";
import { memberName } from "@/lib/member-name";
import { Button } from "@/components/ui/button";
import { Card, CardHeader, CardTitle } from "@/components/ui/card";
import { ConfirmDialog } from "@/components/ui/confirm-dialog";
import { Notice } from "@/components/ui/notice";
import { ResourceView } from "@/components/ui/resource-view";
import { ONBOARDING_COPY } from "@/data/onboarding-copy";
import { INVITE_FORM_COPY, INVITE_LIST_COPY, MEMBERS_COPY as copy, ROLES_COPY } from "@/data/team-copy";
import { can, PERMISSIONS } from "@/lib/permissions";
import { useSignedIn } from "@/lib/signed-in-context";
import { useApiAction } from "@/lib/use-api-action";
import { useApiResource } from "@/lib/use-api-resource";

/** /settings/members: members (role changes and removal for members.manage) and invites (members.invite). */
export function SettingsMembersPage() {
  return (
    <SettingsLayout page="members" title={copy.title} subtitle={copy.subtitle} noAccess={copy.noAccess}>
      <MembersContent />
    </SettingsLayout>
  );
}

/** Rendered only for members who may open the page, so nothing is loaded otherwise. */
function MembersContent() {
  const { me, refresh } = useSignedIn();
  const canManage = can(me, PERMISSIONS.membersManage);
  const canInvite = can(me, PERMISSIONS.membersInvite);
  const { state, reload } = useApiResource(useCallback(async (signal: AbortSignal) => {
    const [members, roles, invites] = await Promise.all([membersApi.list(signal), rolesApi.list(signal),
      canInvite ? invitesApi.list(signal) : Promise.resolve([] as Invite[])]);
    return { members, roles, invites };
  }, [canInvite]));
  const action = useApiAction(async (work: () => Promise<unknown>) => { await work(); });
  const [notice, setNotice] = useState<string | null>(null);
  const [removing, setRemoving] = useState<Member | null>(null);
  const [revoking, setRevoking] = useState<Invite | null>(null);
  const [inviting, setInviting] = useState(false);
  const [invitingExisting, setInvitingExisting] = useState<Member | null>(null);

  async function run(work: () => Promise<unknown>, done?: string) {
    setNotice(null);
    const result = await action.run(work);
    if (result.ok) {
      if (done) setNotice(done);
      reload();
      void refresh(); // my own role may have changed
    }
  }

  return (
    <>
      {canInvite && <div className="mb-4 flex justify-end"><Button onClick={() => setInviting(true)}>{copy.invite}</Button></div>}
      {action.error !== null && <div className="mb-4"><ApiErrorNotice error={action.error} /></div>}
      {notice && <Notice tone="ok" className="mb-4">{notice}</Notice>}
      <ResourceView state={state} loadingLabel={copy.loading} retryLabel={ONBOARDING_COPY.retry} onRetry={reload}>
        {({ members, roles, invites }) => (
          <div className="space-y-6">
            <Card className="overflow-hidden">
              <MembersTable members={members} roles={roles.roles} canManage={canManage} canInvite={canInvite}
                            onChangeRole={(member, value) => {
                              const { role, customRoleId } = parseRoleValue(value);
                              void run(() => membersApi.changeRole(member.userAccountId, role, customRoleId), copy.roleChanged);
                            }}
                            onRemove={setRemoving}
                            onInviteExisting={setInvitingExisting} />
            </Card>
            {canInvite && (
              <Card className="overflow-hidden">
                <CardHeader><CardTitle>{INVITE_LIST_COPY.title}</CardTitle></CardHeader>
                <InviteList invites={invites}
                            onResend={(invite) => void run(() => invitesApi.resend(invite.inviteId))}
                            onRevoke={setRevoking} />
              </Card>
            )}
          </div>
        )}
      </ResourceView>

      <ConfirmDialog open={removing !== null} title={removing ? copy.removeTitle(memberName(removing)) : ""}
                     body={copy.removeBody} confirmLabel={copy.remove} cancelLabel={ROLES_COPY.cancel}
                     pending={action.pending} error={null} onCancel={() => setRemoving(null)}
                     onConfirm={() => { const member = removing; setRemoving(null);
                       if (member) void run(() => membersApi.remove(member.userAccountId)); }} />
      <ConfirmDialog open={revoking !== null} title={INVITE_LIST_COPY.revokeTitle}
                     body={revoking ? INVITE_LIST_COPY.revokeBody(revoking.email) : ""} confirmLabel={INVITE_LIST_COPY.revoke}
                     cancelLabel={ROLES_COPY.cancel} pending={action.pending} error={null} onCancel={() => setRevoking(null)}
                     onConfirm={() => { const invite = revoking; setRevoking(null);
                       if (invite) void run(() => invitesApi.revoke(invite.inviteId)); }} />
      <InviteDialog open={inviting} onClose={() => { setInviting(false); reload(); }} />
      <ExistingAccountInviteDialog member={invitingExisting} onClose={() => setInvitingExisting(null)}
                                   onSent={() => { setInvitingExisting(null); setNotice(INVITE_FORM_COPY.sent(1)); reload(); }} />
    </>
  );
}
