import type { Member } from "@/api/members";
import { roleValue, type Role } from "@/api/roles";
import { RoleSelect } from "@/components/team/role-select";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { DataTable, type Column } from "@/components/ui/data-table";
import { MEMBERS_COPY as copy } from "@/data/team-copy";
import { memberName } from "@/lib/member-name";

/** Members with role, status and projects; role changes and removal appear only for members.manage holders. */
export function MembersTable({ members, roles, canManage, canInvite, onChangeRole, onRemove, onInviteExisting }: {
  members: Member[];
  roles: Role[];
  canManage: boolean;
  canInvite: boolean;
  onChangeRole: (member: Member, value: string) => void;
  onRemove: (member: Member) => void;
  onInviteExisting: (member: Member) => void;
}) {
  const mayManage = (member: Member) => {
    const current = roles.find((role) => roleValue(role) === roleValue(member));
    // Your own role is read-only here; nobody manages a role more powerful than their own.
    return canManage && !member.you && (current?.grantable ?? false);
  };
  const columns: Column<Member>[] = [
    { id: "name", header: copy.columns.name, cell: (member) => (
      <span className="[overflow-wrap:anywhere]">
        <span className="block font-semibold">{memberName(member)}{member.you && <span className="text-muted"> ({copy.you})</span>}</span>
        {member.email && <span className="block text-xs text-muted">{member.email}</span>}
      </span>
    ) },
    { id: "role", header: copy.columns.role, className: "w-48", cell: (member) => mayManage(member)
      ? <RoleSelect id={`role-${member.userAccountId}`} label={copy.roleLabel(memberName(member))} roles={roles}
                    value={roleValue(member)} onChange={(value) => onChangeRole(member, value)} />
      : <Badge>{member.roleName}</Badge> },
    { id: "status", header: copy.columns.status, cell: (member) => (
      <Badge variant={member.status === "ACTIVE" ? "soft" : "outline"}>{copy.statuses[member.status] ?? member.status}</Badge>
    ) },
    { id: "lastSignIn", header: copy.columns.lastSignIn, cell: (member) => (
      <span className="text-xs text-muted">{member.lastSignInAt ? new Date(member.lastSignInAt).toLocaleDateString() : copy.never}</span>
    ) },
    { id: "projects", header: copy.columns.projects, cell: (member) => member.projectCount },
    { id: "actions", header: copy.columns.actions, className: "text-right", cell: (member) => (
      <span className="flex justify-end gap-2">
        {canInvite && member.status === "INVITED" && (
          <Button size="sm" variant="outline" onClick={() => onInviteExisting(member)}>{copy.inviteExisting}</Button>
        )}
        {mayManage(member) && (
          <Button size="sm" variant="ghost" onClick={() => onRemove(member)}>{copy.remove}</Button>
        )}
      </span>
    ) },
  ];
  return <DataTable columns={columns} rows={members} rowKey={(member) => member.userAccountId} caption={copy.title} />;
}
