import { useCallback, useState } from "react";
import { Link } from "react-router-dom";
import { homeApi, toProject, type ActivityItem as Activity, type Home, type HomeProject, type UpdateItem as UpdateItemData } from "@/api/home";
import { messagesApi, type InboxItem } from "@/api/messages";
import { ActivityItem } from "@/components/home/activity-item";
import { UpdateItem } from "@/components/home/update-item";
import { MessageRow } from "@/components/messages/message-row";
import { ProjectRow } from "@/components/home/project-row";
import { ResumeCard } from "@/components/home/resume-card";
import { SummaryCard } from "@/components/home/summary-card";
import { AppLayout } from "@/components/layout/app-layout";
import { InviteTeamCard } from "@/components/team/invite-team-card";
import { ProjectAccessDialog } from "@/components/team/project-access-dialog";
import { Button } from "@/components/ui/button";
import { Card, CardHeader, CardTitle } from "@/components/ui/card";
import { EmptyState } from "@/components/ui/empty-state";
import { PaginatedList } from "@/components/ui/paginated-list";
import { ResourceView } from "@/components/ui/resource-view";
import { Tabs } from "@/components/ui/tabs";
import { appConfig } from "@/config";
import { HOME_COPY as copy } from "@/data/home-copy";
import { can, PERMISSIONS } from "@/lib/permissions";
import { useSignedIn } from "@/lib/signed-in-context";
import { useApiResource } from "@/lib/use-api-resource";

const listLabels = (empty: string) => ({ list: copy.listLabel, loading: copy.loading, empty, loadMore: copy.loadMore,
  loadingMore: copy.loadingMore });

/** The inbox tab on Home (system alerts and messages): the same list as /inbox, first page here, mark read. */
function InboxPanel({ onChanged }: { onChanged: () => void }) {
  return (
    <PaginatedList<InboxItem> labels={listLabels(copy.alerts.empty)}
                              load={(cursor, size, signal) => messagesApi.inbox("ALL", cursor, size, signal)}
                              itemKey={(item) => item.itemId}
                              header={null}
                              renderItem={(item, replace) => (
                                <MessageRow level={item.level} title={item.title} body={null} sender={item.sender}
                                            createdAt={item.createdAt} read={item.read} link={item.link}
                                            copyLineLimit={item.copyLineLimit} watermark={item.watermark}
                                            onCopyBlocked={() => undefined}
                                            actions={!item.read && (
                                              <Button size="sm" variant="ghost" onClick={async () => {
                                                await messagesApi.markRead(item.itemId);
                                                replace({ ...item, read: true });
                                                onChanged();
                                              }}>{copy.alerts.markRead}</Button>
                                            )} />)} />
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
                <ActivityList key={activityTab} scope={activityTab === "mine" ? "MINE" : "TEAM"}
                              empty={activityTab === "mine" ? copy.activity.emptyMine : copy.activity.emptyTeam} />
              </Tabs>
            ) : <ActivityList scope="MINE" empty={copy.activity.emptyMine} />}
          </Card>
        </main>

        <aside className="flex min-w-0 flex-[1_1_320px] flex-col gap-5 self-start">
          <Card className="overflow-hidden">
            <Tabs label={copy.updates.tab} active={feedTab} onChange={setFeedTab}
                  tabs={[{ id: "updates", label: copy.updates.tab, badge: home.unreadUpdates },
                    { id: "inbox", label: copy.alerts.tab, badge: home.unreadAlerts }]}>
              {feedTab === "updates" ? (
                <PaginatedList<UpdateItemData> labels={listLabels(copy.updates.empty)}
                                               load={(cursor, size, signal) => homeApi.updates(cursor, size, signal)}
                                               itemKey={(update) => update.id}
                                               header={home.unreadUpdates > 0 && (
                                                 <div className="border-b border-line px-5 py-2">
                                                   <Button size="sm" variant="ghost" onClick={async () => { await homeApi.markUpdatesRead(newestUpdate); reload(); }}>
                                                     {copy.updates.markAllRead}
                                                   </Button>
                                                 </div>
                                               )}
                                               renderItem={(update) => <UpdateItem update={update} projectName={names[update.sharedProjectId] ?? ""} />} />
              ) : (
                <>
                  <InboxPanel onChanged={reload} />
                  <div className="border-t border-line px-5 py-3 text-right">
                    <Button asChild size="sm" variant="link"><Link to={appConfig.routes.inbox}>{copy.alerts.seeAll}</Link></Button>
                  </div>
                </>
              )}
            </Tabs>
          </Card>

          {home.admin && (
            <>
              <SummaryCard title={copy.admin.teamTitle}
                           facts={[copy.admin.members(home.admin.memberCount), copy.admin.pending(home.admin.pendingInvites)]}
                           action={<Button asChild size="sm" variant="outline"><Link to={appConfig.routes.settingsMembers}>{copy.admin.manageMembers}</Link></Button>} />
              <SummaryCard title={copy.admin.githubTitle}
                           facts={[home.admin.githubConnected ? copy.admin.connected : copy.admin.notConnected,
                             copy.admin.projectCount(home.admin.projectCount)]}
                           action={can(me, PERMISSIONS.githubManage) && (
                             <Button asChild size="sm" variant="outline"><Link to={appConfig.routes.settingsGithub}>{copy.admin.manageGithub}</Link></Button>)} />
            </>
          )}
        </aside>
      </div>
      <ProjectAccessDialog project={managing ? toProject(managing) : null} onClose={() => { setManaging(null); reload(); }}
                           canInvite={can(me, PERMISSIONS.membersInvite)} />
    </div>
  );
}

/** Recent activity, mine or the team's: the shared paginated list on the keyset activity endpoint. */
function ActivityList({ scope, empty }: { scope: "MINE" | "TEAM"; empty: string }) {
  return (
    <PaginatedList<Activity> labels={listLabels(empty)} load={(cursor, size, signal) => homeApi.activity(scope, cursor, size, signal)}
                             itemKey={(item) => item.id} renderItem={(item) => <ActivityItem activity={item} />} />
  );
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
