import { useCallback, useEffect, useState } from "react";
import { Link } from "react-router-dom";
import { alertsApi, type Alert } from "@/api/alerts";
import { homeApi, type Home, type HomeProject } from "@/api/home";
import type { Project } from "@/api/projects";
import { ActivityItem } from "@/components/home/activity-item";
import { AlertItem } from "@/components/home/alert-item";
import { AnnouncementItem } from "@/components/home/announcement-item";
import { ProjectRow } from "@/components/home/project-row";
import { ResumeCard } from "@/components/home/resume-card";
import { SummaryCard } from "@/components/home/summary-card";
import { AppLayout } from "@/components/layout/app-layout";
import { InviteTeamCard } from "@/components/team/invite-team-card";
import { ProjectAccessDialog } from "@/components/team/project-access-dialog";
import { Button } from "@/components/ui/button";
import { Card, CardHeader, CardTitle } from "@/components/ui/card";
import { EmptyState } from "@/components/ui/empty-state";
import { LoadingState } from "@/components/ui/loading-state";
import { ResourceView } from "@/components/ui/resource-view";
import { Tabs } from "@/components/ui/tabs";
import { appConfig } from "@/config";
import { HOME_COPY as copy } from "@/data/home-copy";
import { can, PERMISSIONS } from "@/lib/permissions";
import { useSignedIn } from "@/lib/signed-in-context";
import { useApiResource } from "@/lib/use-api-resource";

/** What the access dialog needs from a Home project. */
function asProject(project: HomeProject): Project {
  return { sharedProjectId: project.projectId, githubRepoFullName: project.name, defaultBranchName: project.defaultBranch,
    myProjectMemberRole: project.myRole ?? "MEMBER", mySharedFolderPath: project.folder, sharedProjectStatus: project.status };
}

/** The alerts tab: loaded when opened; mark read / all read. */
function AlertsPanel({ onChanged }: { onChanged: () => void }) {
  const [alerts, setAlerts] = useState<Alert[] | null>(null);
  useEffect(() => {
    let current = true;
    alertsApi.list({ limit: 10 }).then((page) => { if (current) setAlerts(page.items); }).catch(() => { if (current) setAlerts([]); });
    return () => { current = false; };
  }, []);
  if (alerts === null) return <LoadingState label={copy.loading} />;
  if (alerts.length === 0) return <EmptyState title={copy.alerts.empty} />;
  return (
    <>
      <ul className="divide-y divide-line">
        {alerts.map((alert) => (
          <AlertItem key={alert.alertId} alert={alert} onMarkRead={async (item) => {
            await alertsApi.markRead(item.alertId);
            setAlerts((current) => current?.map((a) => (a.alertId === item.alertId ? { ...a, read: true } : a)) ?? null);
            onChanged();
          }} />
        ))}
      </ul>
      <div className="flex flex-wrap justify-between gap-2 border-t border-line px-5 py-3">
        <Button size="sm" variant="ghost" onClick={async () => {
          await alertsApi.markAllRead();
          setAlerts((current) => current?.map((a) => ({ ...a, read: true })) ?? null);
          onChanged();
        }}>{copy.alerts.markAllRead}</Button>
        <Button asChild size="sm" variant="link"><Link to={appConfig.routes.alerts}>{copy.alerts.seeAll}</Link></Button>
      </div>
    </>
  );
}

function HomeContent({ home, reload }: { home: Home; reload: () => void }) {
  const { me } = useSignedIn();
  const [managing, setManaging] = useState<HomeProject | null>(null);
  const [feedTab, setFeedTab] = useState("updates");
  const [activityTab, setActivityTab] = useState("mine");
  const names = Object.fromEntries(home.projects.map((project) => [project.projectId, project.name]));
  const newestUpdate = home.updates.reduce((max, update) => Math.max(max, update.id), 0);

  return (
    <div className="flex flex-col gap-5">
      {home.resume && <ResumeCard resume={home.resume} />}
      <div className="flex flex-wrap gap-6">
        <main className="flex min-w-0 flex-[999_1_600px] flex-col gap-5">
          <Card className="overflow-hidden">
            <CardHeader>
              <CardTitle>{copy.projects.title}</CardTitle>
              <span className="text-xs text-muted">{copy.projects.count(home.projects.length)}</span>
            </CardHeader>
            {home.projects.length === 0
              ? <EmptyState title={copy.projects.emptyTitle}
                            body={can(me, PERMISSIONS.projectsCreate) ? copy.projects.emptyManagerBody : copy.projects.emptyBody} />
              : <ul className="divide-y divide-line">{home.projects.map((project) => (
                  <ProjectRow key={project.projectId} project={project} onManageAccess={setManaging} />))}</ul>}
          </Card>

          <Card className="overflow-hidden">
            <CardHeader><CardTitle>{copy.activity.title}</CardTitle></CardHeader>
            {home.teamActivity !== null ? (
              <Tabs label={copy.activity.title} active={activityTab} onChange={setActivityTab}
                    tabs={[{ id: "mine", label: copy.activity.mine }, { id: "team", label: copy.activity.team }]}>
                <ActivityList items={activityTab === "mine" ? home.myActivity : home.teamActivity}
                              empty={activityTab === "mine" ? copy.activity.emptyMine : copy.activity.emptyTeam} />
              </Tabs>
            ) : <ActivityList items={home.myActivity} empty={copy.activity.emptyMine} />}
          </Card>
        </main>

        <aside className="flex min-w-0 flex-[1_1_320px] flex-col gap-5 self-start">
          <Card className="overflow-hidden">
            <Tabs label={copy.updates.tab} active={feedTab} onChange={setFeedTab}
                  tabs={[{ id: "updates", label: copy.updates.tab, badge: home.unreadUpdates },
                    { id: "alerts", label: copy.alerts.tab, badge: home.unreadAlerts }]}>
              {feedTab === "updates" ? (
                home.updates.length === 0 ? <EmptyState title={copy.updates.empty} /> : (
                  <>
                    <ul className="divide-y divide-line">{home.updates.map((update) => (
                      <AnnouncementItem key={update.id} update={update} projectName={names[update.sharedProjectId] ?? ""} />))}</ul>
                    {home.unreadUpdates > 0 && (
                      <div className="border-t border-line px-5 py-3">
                        <Button size="sm" variant="ghost" onClick={async () => { await homeApi.markUpdatesRead(newestUpdate); reload(); }}>
                          {copy.updates.markAllRead}
                        </Button>
                      </div>
                    )}
                  </>
                )
              ) : <AlertsPanel onChanged={reload} />}
            </Tabs>
          </Card>

          {home.admin && (
            <>
              <SummaryCard title={copy.admin.teamTitle}
                           facts={[copy.admin.members(home.admin.memberCount), copy.admin.pending(home.admin.pendingInvites)]}
                           action={<Button asChild size="sm" variant="outline"><Link to={appConfig.routes.settingsMembers}>{copy.admin.manageMembers}</Link></Button>} />
              <SummaryCard title={copy.admin.githubTitle}
                           facts={[home.admin.githubConnected ? copy.admin.connected : copy.admin.notConnected,
                             copy.admin.projectCount(home.admin.projectCount)]} />
            </>
          )}
        </aside>
      </div>
      <ProjectAccessDialog project={managing ? asProject(managing) : null} onClose={() => { setManaging(null); reload(); }}
                           canInvite={can(me, PERMISSIONS.membersInvite)} />
    </div>
  );
}

function ActivityList({ items, empty }: { items: Home["myActivity"]; empty: string }) {
  if (items.length === 0) return <EmptyState title={empty} />;
  return <ul className="divide-y divide-line">{items.map((item, index) => <ActivityItem key={index} activity={item} />)}</ul>;
}

/** Home: one call (GET /api/v1/home), already filtered by the server for this member. */
export function HomePage() {
  const { me } = useSignedIn();
  const { state, reload } = useApiResource(useCallback((signal: AbortSignal) => homeApi.get(signal), []));
  return (
    <AppLayout>
      <h1 className="sr-only">{copy.title}</h1>
      {can(me, PERMISSIONS.membersInvite) && <div className="mb-5"><InviteTeamCard /></div>}
      <ResourceView state={state} loadingLabel={copy.loading} retryLabel={copy.retry} onRetry={reload}>
        {(home) => <HomeContent home={home} reload={reload} />}
      </ResourceView>
    </AppLayout>
  );
}
