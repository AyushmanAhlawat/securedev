import { useState, type FormEvent } from "react";
import { Plus, Trash2 } from "lucide-react";
import { invitesApi, type Invite } from "@/api/invites";
import type { Project } from "@/api/projects";
import { parseRoleValue, type Role } from "@/api/roles";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { RoleSelect } from "@/components/team/role-select";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Notice } from "@/components/ui/notice";
import { Select } from "@/components/ui/select";
import { INVITE_FORM_COPY as copy } from "@/data/team-copy";

type AccessRow = { projectId: string; access: "WHOLE" | "FOLDER"; folder: string };
type PersonRow = { key: number; email: string; role: string; projects: AccessRow[]; error?: unknown };

/**
 * One form for every place people are invited (onboarding, Home, settings, project access): a row per person with
 * email, role (only roles the inviter may give) and project access (whole project or one folder).
 */
export function InviteForm({ roles, projects, defaultProjectId, onSent }: {
  roles: Role[];
  projects: Project[];
  defaultProjectId?: number;
  onSent: (invites: Invite[]) => void;
}) {
  const [nextKey, setNextKey] = useState(1);
  const newRow = (key: number): PersonRow => ({
    key, email: "", role: "",
    projects: defaultProjectId ? [{ projectId: String(defaultProjectId), access: "WHOLE", folder: "" }] : [],
  });
  const [rows, setRows] = useState<PersonRow[]>(() => [newRow(0)]);
  const [pending, setPending] = useState(false);
  const [problem, setProblem] = useState<string | null>(null);
  const [sentCount, setSentCount] = useState(0);

  const update = (key: number, change: (row: PersonRow) => PersonRow) =>
    setRows((current) => current.map((row) => (row.key === key ? change(row) : row)));
  const updateAccess = (key: number, index: number, change: Partial<AccessRow>) =>
    update(key, (row) => ({ ...row, projects: row.projects.map((access, i) => (i === index ? { ...access, ...change } : access)) }));

  async function submit(event: FormEvent) {
    event.preventDefault();
    setProblem(null);
    setSentCount(0);
    if (rows.some((row) => !row.email.trim() || !row.role)) return setProblem(copy.needsEmailAndRole);
    if (rows.some((row) => row.projects.some((access) => !access.projectId || (access.access === "FOLDER" && !access.folder.trim())))) {
      return setProblem(copy.needsFolder);
    }
    setPending(true);
    const sent: Invite[] = [];
    const failed: PersonRow[] = [];
    for (const row of rows) {
      const { role, customRoleId } = parseRoleValue(row.role);
      try {
        sent.push(await invitesApi.create({
          email: row.email.trim(), role, customRoleId,
          projects: row.projects.map((access) => ({
            projectId: Number(access.projectId), access: access.access,
            folder: access.access === "FOLDER" ? access.folder.trim() : undefined,
          })),
        }));
      } catch (failure) {
        failed.push({ ...row, error: failure });
      }
    }
    setPending(false);
    setSentCount(sent.length);
    setRows(failed.length > 0 ? failed : [newRow(nextKey)]);
    setNextKey((key) => key + 1);
    if (sent.length > 0) onSent(sent);
  }

  const projectOptions = projects.map((project) => ({ value: String(project.sharedProjectId), label: project.githubRepoFullName }));

  return (
    <form onSubmit={submit} className="space-y-5" noValidate>
      {rows.map((row, rowIndex) => (
        <fieldset key={row.key} className="space-y-3 rounded-xl border border-line p-4">
          <legend className="sr-only">{copy.emailLabel} {rowIndex + 1}</legend>
          {row.error !== undefined && (
            <div><p className="mb-1 text-sm font-semibold">{copy.rowFailed}</p><ApiErrorNotice error={row.error} /></div>
          )}
          <div className="flex flex-wrap gap-3">
            <Input aria-label={`${copy.emailLabel} ${rowIndex + 1}`} type="email" autoComplete="off" className="flex-[2_1_14rem]"
                   placeholder={copy.emailPlaceholder} value={row.email}
                   onChange={(event) => update(row.key, (current) => ({ ...current, email: event.target.value }))} />
            <div className="flex-[1_1_10rem]">
              <RoleSelect id={`invite-role-${row.key}`} label={`${copy.roleLabel} ${rowIndex + 1}`} roles={roles}
                          value={row.role} placeholder={copy.rolePlaceholder}
                          onChange={(value) => update(row.key, (current) => ({ ...current, role: value }))} />
            </div>
            {rows.length > 1 && (
              <Button type="button" variant="ghost" size="icon" aria-label={copy.removePerson}
                      onClick={() => setRows((current) => current.filter((candidate) => candidate.key !== row.key))}>
                <Trash2 />
              </Button>
            )}
          </div>
          <div className="space-y-2">
            <p className="text-xs font-semibold uppercase tracking-wide text-muted">{copy.projectsLabel}</p>
            {row.projects.length === 0 && <p className="text-sm text-muted">{copy.noProjectsHint}</p>}
            {row.projects.map((access, index) => (
              <div key={index} className="flex flex-wrap items-center gap-3">
                <div className="flex-[2_1_12rem]">
                  <Select aria-label={`${copy.projectsLabel} ${rowIndex + 1}.${index + 1}`} options={projectOptions}
                          placeholder={copy.projectPlaceholder} value={access.projectId}
                          onChange={(event) => updateAccess(row.key, index, { projectId: event.target.value })} />
                </div>
                <div className="flex-[1_1_9rem]">
                  <Select aria-label={`${copy.folderLabel} ${rowIndex + 1}.${index + 1}`} value={access.access}
                          options={[{ value: "WHOLE", label: copy.wholeProject }, { value: "FOLDER", label: copy.folder }]}
                          onChange={(event) => updateAccess(row.key, index, { access: event.target.value as AccessRow["access"] })} />
                </div>
                {access.access === "FOLDER" && (
                  <Input aria-label={`${copy.folderLabel} path ${rowIndex + 1}.${index + 1}`} className="flex-[1_1_10rem] font-mono"
                         placeholder={copy.folderPlaceholder} value={access.folder}
                         onChange={(event) => updateAccess(row.key, index, { folder: event.target.value })} />
                )}
                <Button type="button" variant="ghost" size="icon" aria-label={copy.removeProject}
                        onClick={() => update(row.key, (current) => ({ ...current, projects: current.projects.filter((_, i) => i !== index) }))}>
                  <Trash2 />
                </Button>
              </div>
            ))}
            {projects.length > 0 && (
              <Button type="button" variant="link" size="sm" className="h-auto"
                      onClick={() => update(row.key, (current) => ({ ...current, projects: [...current.projects, { projectId: "", access: "WHOLE", folder: "" }] }))}>
                <Plus /> {copy.addProject}
              </Button>
            )}
          </div>
        </fieldset>
      ))}
      {problem && <Notice tone="bad">{problem}</Notice>}
      {sentCount > 0 && <Notice tone="ok">{copy.sent(sentCount)}</Notice>}
      <div className="flex flex-wrap gap-3">
        <Button type="button" variant="outline" onClick={() => { setRows((current) => [...current, newRow(nextKey)]); setNextKey((key) => key + 1); }}>
          <Plus /> {copy.addPerson}
        </Button>
        <Button type="submit" disabled={pending}>{pending ? copy.sending : copy.send(rows.length)}</Button>
      </div>
    </form>
  );
}
