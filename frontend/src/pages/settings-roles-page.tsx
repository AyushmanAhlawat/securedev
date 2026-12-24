import { useCallback, useState, type FormEvent } from "react";
import { rolesApi, type Role, type RoleRank } from "@/api/roles";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { SettingsLayout } from "@/components/layout/settings-layout";
import { PermissionChecklist } from "@/components/team/permission-checklist";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { ConfirmDialog } from "@/components/ui/confirm-dialog";
import { EmptyState } from "@/components/ui/empty-state";
import { FormField } from "@/components/ui/form-field";
import { Select } from "@/components/ui/select";
import { Input } from "@/components/ui/input";
import { ResourceView } from "@/components/ui/resource-view";
import { ONBOARDING_COPY } from "@/data/onboarding-copy";
import { ROLES_COPY as copy } from "@/data/team-copy";
import { can, PERMISSIONS } from "@/lib/permissions";
import { useSignedIn } from "@/lib/signed-in-context";
import { useApiAction } from "@/lib/use-api-action";
import { useApiResource } from "@/lib/use-api-resource";

/** Feature M: a custom role is ranked like one of these (never the owner); the server refuses a rank above yours. */
const CUSTOM_RANKS: RoleRank[] = ["ADMIN", "DEVELOPER", "VIEWER"];

type Editing = { customRoleId: number | null; name: string; permissions: Set<string>; rank: RoleRank };

function RoleCard({ role, actions, ownerNote }: { role: Role; actions?: React.ReactNode; ownerNote?: string }) {
  return (
    <Card>
      <CardHeader>
        <CardTitle className="[overflow-wrap:anywhere]">{role.name}</CardTitle>
        {role.builtIn && <Badge>{copy.builtIn}</Badge>}
        <Badge variant="outline">{copy.rankBadge(copy.ranks[role.rank] ?? role.rank)}</Badge>
        <span className="text-xs text-muted">{copy.members(role.memberCount)}</span>
        {actions && <span className="ml-auto flex gap-2">{actions}</span>}
      </CardHeader>
      <CardContent>
        {role.permissions.length === 0
          ? <p className="text-sm text-muted">{copy.noPermissions}</p>
          : <ul className="flex flex-wrap gap-1.5">{role.permissions.map((key) => <li key={key}><Badge variant="soft">{key}</Badge></li>)}</ul>}
        {ownerNote && <p className="mt-3 text-xs text-muted">{ownerNote}</p>}
      </CardContent>
    </Card>
  );
}

/** /settings/roles: built-in roles (read-only) and custom roles (roles.manage; never more than the editor holds). */
export function SettingsRolesPage() {
  return (
    <SettingsLayout page="roles" title={copy.title} subtitle={copy.subtitle} noAccess={copy.noAccess}>
      <RolesContent />
    </SettingsLayout>
  );
}

/** Rendered only for members who may open the page, so nothing is loaded otherwise. */
function RolesContent() {
  const { me } = useSignedIn();
  const canEdit = can(me, PERMISSIONS.rolesManage);
  const { state, reload } = useApiResource(useCallback((signal: AbortSignal) => rolesApi.list(signal), []));
  const save = useApiAction(async (editing: Editing) => editing.customRoleId === null
    ? rolesApi.create(editing.name.trim(), [...editing.permissions], editing.rank)
    : rolesApi.update(editing.customRoleId, editing.name.trim(), [...editing.permissions], editing.rank));
  const remove = useApiAction(rolesApi.remove);
  const [editing, setEditing] = useState<Editing | null>(null);
  const [deleting, setDeleting] = useState<Role | null>(null);

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (!editing) return;
    const result = await save.run(editing);
    if (result.ok) { setEditing(null); reload(); }
  }

  return (
    <>
      {canEdit && !editing && (
        <div className="mb-4 flex justify-end">
          <Button onClick={() => setEditing({ customRoleId: null, name: "", permissions: new Set(), rank: "DEVELOPER" })}>{copy.create}</Button>
        </div>
      )}
      <ResourceView state={state} loadingLabel={copy.loading} retryLabel={ONBOARDING_COPY.retry} onRetry={reload}>
        {({ permissions, roles }) => (
          <div className="space-y-8">
            {editing && (
              <Card>
                <CardContent>
                  <form onSubmit={submit} className="space-y-5">
                    <FormField id="role-name" label={copy.nameLabel}>
                      <Input id="role-name" maxLength={60} value={editing.name}
                             onChange={(event) => setEditing({ ...editing, name: event.target.value })} />
                    </FormField>
                    <FormField id="role-rank" label={copy.rankLabel} hint={copy.rankHint}>
                      <Select id="role-rank" value={editing.rank} onChange={(event) => setEditing({ ...editing, rank: event.target.value as RoleRank })}
                              options={CUSTOM_RANKS.map((rank) => ({ value: rank, label: copy.ranks[rank] ?? rank }))} />
                    </FormField>
                    <PermissionChecklist permissions={permissions} selected={editing.permissions} legend={copy.permissionsLabel}
                                         mayGive={(key) => me.permissions.includes(key)} scopeLabels={copy.scopes}
                                         notYoursLabel={copy.notYours}
                                         onToggle={(key) => {
                                           const next = new Set(editing.permissions);
                                           if (next.has(key)) next.delete(key); else next.add(key);
                                           setEditing({ ...editing, permissions: next });
                                         }} />
                    {save.error !== null && <ApiErrorNotice error={save.error} />}
                    <div className="flex gap-3">
                      <Button type="submit" disabled={save.pending || !editing.name.trim()}>{save.pending ? copy.saving : copy.save}</Button>
                      <Button type="button" variant="ghost" onClick={() => setEditing(null)}>{copy.cancel}</Button>
                    </div>
                  </form>
                </CardContent>
              </Card>
            )}
            <section className="grid gap-4 md:grid-cols-2">
              {roles.filter((role) => role.builtIn).map((role) => (
                <RoleCard key={role.role} role={role} ownerNote={role.role === "OWNER" ? copy.ownerNote : undefined} />
              ))}
            </section>
            <section>
              <h2 className="mb-3 text-lg font-semibold">{copy.custom}</h2>
              {roles.filter((role) => !role.builtIn).length === 0
                ? <EmptyState title={copy.noCustom} />
                : (
                  <div className="grid gap-4 md:grid-cols-2">
                    {roles.filter((role) => !role.builtIn).map((role) => (
                      <RoleCard key={role.customRoleId} role={role} actions={canEdit && role.grantable && (
                        <>
                          <Button size="sm" variant="outline" onClick={() => setEditing({ customRoleId: role.customRoleId,
                            name: role.name, permissions: new Set(role.permissions), rank: role.rank })}>{copy.edit}</Button>
                          <Button size="sm" variant="ghost" onClick={() => setDeleting(role)}>{copy.delete}</Button>
                        </>
                      )} />
                    ))}
                  </div>
                )}
            </section>
          </div>
        )}
      </ResourceView>
      <ConfirmDialog open={deleting !== null} title={deleting ? copy.deleteTitle(deleting.name) : ""} body={copy.deleteBody}
                     confirmLabel={copy.delete} cancelLabel={copy.cancel} pending={remove.pending} error={remove.error}
                     onCancel={() => setDeleting(null)}
                     onConfirm={async () => {
                       if (!deleting?.customRoleId) return;
                       const result = await remove.run(deleting.customRoleId);
                       if (result.ok) { setDeleting(null); reload(); }
                     }} />
    </>
  );
}
