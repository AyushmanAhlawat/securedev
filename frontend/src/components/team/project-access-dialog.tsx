import { useCallback, useState } from "react";
import { membersApi, type Member } from "@/api/members";
import type { Project } from "@/api/projects";
import { projectMembersApi, type ProjectMember } from "@/api/project-members";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { memberName } from "@/lib/member-name";
import { InviteForm } from "@/components/team/invite-form";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { ConfirmDialog } from "@/components/ui/confirm-dialog";
import { Dialog } from "@/components/ui/dialog";
import { Input } from "@/components/ui/input";
import { ResourceView } from "@/components/ui/resource-view";
import { Select } from "@/components/ui/select";
import { ONBOARDING_COPY } from "@/data/onboarding-copy";
import { PROJECT_ACCESS_COPY as copy, ROLES_COPY } from "@/data/team-copy";
import { useApiAction } from "@/lib/use-api-action";
import { useApiResource } from "@/lib/use-api-resource";
import { useTeamOptions } from "@/lib/use-team-options";

type AccessData = { projectMembers: ProjectMember[]; companyMembers: Member[] | null };

function personName(member: ProjectMember) {
  return member.displayName || member.githubLogin || `#${member.userAccountId}`;
}

/** The invite form for this project; roles and projects load only when it is shown. */
function ProjectInviteSection({ projectId }: { projectId: number }) {
  const { state, reload } = useTeamOptions();
  return (
    <ResourceView state={state} loadingLabel={copy.loading} retryLabel={ONBOARDING_COPY.retry} onRetry={reload}>
      {({ roles, projects }) => (
        <InviteForm roles={roles.roles} projects={projects} defaultProjectId={projectId} onSent={() => undefined} />
      )}
    </ResourceView>
  );
}

function AccessContent({ project, canInvite }: { project: Project; canInvite: boolean }) {
  const projectId = project.sharedProjectId;
  const { state, reload } = useApiResource(useCallback(async (signal: AbortSignal): Promise<AccessData> => {
    const projectMembers = await projectMembersApi.list(projectId, signal);
    // Listing the company's members needs members.invite or members.manage; without it, only invite is offered.
    const companyMembers = await membersApi.list(signal).catch(() => null);
    return { projectMembers, companyMembers };
  }, [projectId]));
  const action = useApiAction(async (work: () => Promise<unknown>) => { await work(); });
  const [folders, setFolders] = useState<Record<number, string>>({});
  const [newMember, setNewMember] = useState({ userAccountId: "", folder: "" });
  const [removing, setRemoving] = useState<ProjectMember | null>(null);

  async function run(work: () => Promise<unknown>) {
    const result = await action.run(work);
    if (result.ok) reload();
    return result.ok;
  }

  return (
    <ResourceView state={state} loadingLabel={copy.loading} retryLabel={ONBOARDING_COPY.retry} onRetry={reload}>
      {({ projectMembers, companyMembers }) => {
        const candidates = (companyMembers ?? []).filter((member) =>
          !projectMembers.some((projectMember) => projectMember.userAccountId === member.userAccountId));
        return (
          <div className="space-y-6">
            {action.error !== null && <ApiErrorNotice error={action.error} />}
            <ul className="divide-y divide-line rounded-xl border border-line">
              {projectMembers.map((member) => (
                <li key={member.projectMemberId} className="flex flex-wrap items-center gap-3 px-4 py-3">
                  <span className="min-w-32 flex-[1_1_10rem] font-semibold [overflow-wrap:anywhere]">{personName(member)}</span>
                  {member.projectMemberRole === "OWNER"
                    ? <Badge variant="soft">{copy.owner}</Badge>
                    : (
                      <>
                        <Input aria-label={copy.folderLabel(personName(member))} className="h-9 flex-[1_1_10rem] font-mono"
                               placeholder={copy.wholeProject} value={folders[member.projectMemberId] ?? member.sharedFolderPath ?? ""}
                               onChange={(event) => setFolders((current) => ({ ...current, [member.projectMemberId]: event.target.value }))} />
                        <Button size="sm" variant="outline" disabled={action.pending
                          || (folders[member.projectMemberId] ?? member.sharedFolderPath ?? "") === (member.sharedFolderPath ?? "")}
                                onClick={() => run(() => projectMembersApi.changeFolder(projectId, member.projectMemberId,
                                  (folders[member.projectMemberId] ?? "").trim() || null))}>
                          {copy.saveFolder}
                        </Button>
                        <Button size="sm" variant="ghost" onClick={() => setRemoving(member)}>{copy.remove}</Button>
                      </>
                    )}
                </li>
              ))}
            </ul>

            {companyMembers !== null && candidates.length > 0 && (
              <section className="space-y-3">
                <h3 className="font-semibold">{copy.addTitle}</h3>
                <div className="flex flex-wrap gap-3">
                  <div className="flex-[2_1_12rem]">
                    <Select aria-label={copy.memberLabel} placeholder={copy.memberPlaceholder} value={newMember.userAccountId}
                            options={candidates.map((member) => ({ value: String(member.userAccountId), label: memberName(member) }))}
                            onChange={(event) => setNewMember((current) => ({ ...current, userAccountId: event.target.value }))} />
                  </div>
                  <Input aria-label={copy.folderLabel(copy.memberLabel)} className="flex-[1_1_10rem] font-mono"
                         placeholder={copy.wholeProject} value={newMember.folder}
                         onChange={(event) => setNewMember((current) => ({ ...current, folder: event.target.value }))} />
                  <Button disabled={!newMember.userAccountId || action.pending}
                          onClick={async () => {
                            const ok = await run(() => projectMembersApi.add(projectId, Number(newMember.userAccountId),
                              newMember.folder.trim() || null));
                            if (ok) setNewMember({ userAccountId: "", folder: "" });
                          }}>
                    {copy.add}
                  </Button>
                </div>
              </section>
            )}

            {canInvite && (
              <section className="space-y-3">
                <h3 className="font-semibold">{copy.inviteTitle}</h3>
                <ProjectInviteSection projectId={projectId} />
              </section>
            )}

            <ConfirmDialog open={removing !== null} title={removing ? copy.removeTitle(personName(removing)) : ""}
                           body={copy.removeBody} confirmLabel={copy.remove} cancelLabel={ROLES_COPY.cancel}
                           pending={action.pending} error={null}
                           onCancel={() => setRemoving(null)}
                           onConfirm={async () => {
                             const member = removing;
                             setRemoving(null);
                             if (member) await run(() => projectMembersApi.remove(projectId, member.projectMemberId));
                           }} />
          </div>
        );
      }}
    </ResourceView>
  );
}

/** "Manage access" for one project: who has it (whole/folder), add a teammate, change a folder, remove, invite new. */
export function ProjectAccessDialog({ project, onClose, canInvite }: {
  project: Project | null;
  onClose: () => void;
  canInvite: boolean;
}) {
  return (
    <Dialog open={project !== null} title={project ? copy.title(project.githubRepoFullName) : ""} onClose={onClose}
            closeLabel={copy.close} wide>
      {project && <AccessContent project={project} canInvite={canInvite} />}
    </Dialog>
  );
}
