import { useCallback, useState } from "react";
import { Link, useParams, useSearchParams } from "react-router-dom";
import { toProject, type HomeProject } from "@/api/home";
import { projectPageApi, type ProjectOverview } from "@/api/project-page";
import { AppLayout } from "@/components/layout/app-layout";
import { AnnouncementsSection } from "@/components/project/announcements-section";
import { AuditSection } from "@/components/project/audit-section";
import { BuildFilesSection } from "@/components/project/build-files-section";
import { AntiLeakSection } from "@/components/project/anti-leak-section";
import { TestsSection } from "@/components/project/tests-section";
import { ServicesSection } from "@/components/project/services-section";
import { ToolchainsSection } from "@/components/project/toolchains-section";
import { ProjectAccessDialog } from "@/components/team/project-access-dialog";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { FactList } from "@/components/ui/fact-list";
import { Notice } from "@/components/ui/notice";
import { ResourceView } from "@/components/ui/resource-view";
import { SectionCard } from "@/components/ui/section-card";
import { Tabs } from "@/components/ui/tabs";
import { appConfig } from "@/config";
import { HOME_COPY } from "@/data/home-copy";
import { PROJECT_COPY as copy, PROJECT_SECTIONS, type ProjectSectionId } from "@/data/project-copy";
import { can, PERMISSIONS } from "@/lib/permissions";
import { useSignedIn } from "@/lib/signed-in-context";
import { useApiResource } from "@/lib/use-api-resource";

const SECTION_DESCRIPTIONS: Partial<Record<ProjectSectionId, string>> = {
  access: copy.access.body, "build-files": copy.buildFiles.body, toolchains: copy.toolchains.body, services: copy.services.body,
  tests: copy.tests.body, "anti-leak": copy.antiLeak.body, announcements: copy.announcements.body, audit: copy.audit.body,
};

/** /projects/:projectId: the project's overview and the sections this member may see (the server decides). */
export function ProjectPage() {
  const projectId = Number(useParams().projectId);
  const { state, reload } = useApiResource(useCallback((signal: AbortSignal) => projectPageApi.overview(projectId, signal), [projectId]));
  return (
    <AppLayout>
      <ResourceView state={state} loadingLabel={copy.loading} retryLabel={copy.retry} onRetry={reload}>
        {(overview) => <ProjectContent overview={overview} reload={reload} />}
      </ResourceView>
    </AppLayout>
  );
}

function ProjectContent({ overview, reload }: { overview: ProjectOverview; reload: () => void }) {
  const { me } = useSignedIn();
  const [searchParams, setSearchParams] = useSearchParams();
  const { project, permissions } = overview;
  const holds = (permission: string) => permissions.includes(permission);
  const sections = PROJECT_SECTIONS.filter((section) =>
    (!section.needsMembership || project.member) && (section.permission === null || holds(section.permission)));
  const requested = searchParams.get("section");
  const active = sections.find((section) => section.id === requested)?.id ?? "overview";

  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-end gap-4">
        <div className="min-w-0 flex-1">
          <Link to={appConfig.routes.home} className="text-sm text-muted hover:text-ink">← {copy.back}</Link>
          <h1 className="mt-1 text-2xl font-bold tracking-tight [overflow-wrap:anywhere]">{project.name}</h1>
          <div className="mt-2 flex flex-wrap gap-1.5">
            {project.member
              ? <Badge>{HOME_COPY.projects.roles[project.myRole ?? ""] ?? project.myRole}</Badge>
              : <Badge variant="outline">{HOME_COPY.projects.notMember}</Badge>}
            {project.readOnly && <Badge variant="outline">{HOME_COPY.projects.readOnly}</Badge>}
            {project.status !== "ACTIVE" && <Badge variant="bad">{HOME_COPY.projects.inactive}</Badge>}
          </div>
        </div>
        {project.member && project.status === "ACTIVE" && (
          <Button asChild><Link to={`${appConfig.routes.workspace}/${project.projectId}`}>{copy.openWorkspace}</Link></Button>
        )}
      </div>
      {!project.member && <Notice>{copy.notMemberNote}</Notice>}
      {project.readOnly && <Notice>{copy.readOnlyNote}</Notice>}

      <div className="overflow-hidden rounded-xl border border-line bg-panel">
        <Tabs label={project.name} active={active}
              onChange={(id) => setSearchParams(id === "overview" ? {} : { section: id }, { replace: true })}
              tabs={sections.map((section) => ({ id: section.id, label: section.label }))}>
          <div className="p-5">
            <SectionBody id={active} project={project} holds={holds} canInvite={can(me, PERMISSIONS.membersInvite)} reload={reload} />
          </div>
        </Tabs>
      </div>
    </div>
  );
}

function SectionBody({ id, project, holds, canInvite, reload }: {
  id: ProjectSectionId;
  project: HomeProject;
  holds: (permission: string) => boolean;
  canInvite: boolean;
  reload: () => void;
}) {
  const projectId = project.projectId;
  const body = (() => {
    switch (id) {
      case "overview": return <ProjectFacts project={project} />;
      case "access": return <AccessSection project={project} canInvite={canInvite} onClosed={reload} />;
      case "build-files": return <BuildFilesSection projectId={projectId} canEdit={holds(PERMISSIONS.projectSettingsManage)} />;
      case "toolchains": return <ToolchainsSection projectId={projectId} canEdit={holds(PERMISSIONS.projectSettingsManage)} />;
      case "services": return <ServicesSection projectId={projectId} canConfirm={holds(PERMISSIONS.projectServicesConfirm)} workspaceId={project.workspaceId} />;
      case "tests": return <TestsSection projectId={projectId} />;
      case "anti-leak": return <AntiLeakSection projectId={projectId} canEditPreview={holds(PERMISSIONS.projectPreviewManage)} />;
      case "announcements": return <AnnouncementsSection projectId={projectId} canPost={holds(PERMISSIONS.projectSettingsManage)} />;
      case "audit": return <AuditSection projectId={projectId} />;
    }
  })();
  const description = SECTION_DESCRIPTIONS[id];
  return (
    <div className="space-y-4">
      {description && <p className="text-sm text-muted">{description}</p>}
      {body}
    </div>
  );
}

function ProjectFacts({ project }: { project: HomeProject }) {
  const facts = [
    { label: copy.overview.repository, value: <span className="font-mono">{project.name}</span> },
    { label: copy.overview.defaultBranch, value: <span className="font-mono">{project.defaultBranch}</span> },
    { label: copy.overview.access, value: !project.member ? HOME_COPY.projects.notMember
        : `${HOME_COPY.projects.roles[project.myRole ?? ""] ?? project.myRole} · ${project.folder ? copy.overview.folder(project.folder) : copy.overview.wholeProject}${project.readOnly ? ` · ${HOME_COPY.projects.readOnly}` : ""}` },
  ];
  if (project.member) {
    facts.push({ label: copy.overview.workspace, value: HOME_COPY.projects.workspace[project.workspaceStatus] ?? project.workspaceStatus });
    facts.push({ label: copy.overview.commitsBehind, value: project.commitsBehind === null ? copy.overview.unknown
        : project.commitsBehind === 0 ? HOME_COPY.projects.upToDate : HOME_COPY.projects.behind(project.commitsBehind) });
  }
  if (project.memberCount !== null) facts.push({ label: copy.overview.members, value: HOME_COPY.projects.members(project.memberCount) });
  return <SectionCard title={project.name}><FactList facts={facts} /></SectionCard>;
}

function AccessSection({ project, canInvite, onClosed }: { project: HomeProject; canInvite: boolean; onClosed: () => void }) {
  const [open, setOpen] = useState(false);
  return (
    <>
      <Button onClick={() => setOpen(true)}>{copy.access.manage}</Button>
      <ProjectAccessDialog project={open ? toProject(project) : null} canInvite={canInvite}
                           onClose={() => { setOpen(false); onClosed(); }} />
    </>
  );
}
