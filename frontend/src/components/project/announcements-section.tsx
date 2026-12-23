import { type FormEvent, useCallback, useState } from "react";
import { projectPageApi, type Announcement } from "@/api/project-page";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { ConfirmDialog } from "@/components/ui/confirm-dialog";
import { FormField } from "@/components/ui/form-field";
import { Input, Textarea } from "@/components/ui/input";
import { Notice } from "@/components/ui/notice";
import { ResourceView } from "@/components/ui/resource-view";
import { Select } from "@/components/ui/select";
import { timeAgo } from "@/data/home-copy";
import { PROJECT_COPY } from "@/data/project-copy";
import { useApiAction } from "@/lib/use-api-action";
import { useApiResource } from "@/lib/use-api-resource";

const copy = PROJECT_COPY.announcements;
const CATEGORY_VARIANT: Record<string, "bad" | "action" | "outline"> = { BREAKING: "bad", RELEASE: "action", NOTICE: "outline" };

/** Announcements of the project; project.settings.manage posts (with a category) and deletes. */
export function AnnouncementsSection({ projectId, canPost }: { projectId: number; canPost: boolean }) {
  const { state, reload } = useApiResource(useCallback((signal: AbortSignal) => projectPageApi.announcements(projectId, signal), [projectId]));
  const remove = useApiAction(projectPageApi.deleteAnnouncement);
  const [deleting, setDeleting] = useState<Announcement | null>(null);
  return (
    <div className="space-y-5">
      {canPost && <AnnouncementForm projectId={projectId} onPosted={reload} />}
      <ResourceView state={state} loadingLabel={PROJECT_COPY.loading} retryLabel={PROJECT_COPY.retry} onRetry={reload}>
        {(announcements) => announcements.length === 0 ? <p className="text-sm text-muted">{copy.empty}</p> : (
          <ul className="divide-y divide-line rounded-lg border border-line">
            {announcements.map((announcement) => (
              <li key={announcement.announcementId} className="flex gap-3 px-4 py-3">
                <div className="min-w-0 flex-1">
                  <div className="flex flex-wrap items-center gap-2 text-xs text-muted">
                    <Badge variant={CATEGORY_VARIANT[announcement.category ?? ""] ?? "outline"}>
                      {copy.categories.find((category) => category.value === announcement.category)?.label ?? announcement.category}
                    </Badge>
                    <span>{timeAgo(announcement.createdAt)}</span>
                  </div>
                  <p className="mt-1 font-semibold [overflow-wrap:anywhere]">{announcement.title}</p>
                  <p className="mt-0.5 whitespace-pre-line text-sm text-muted [overflow-wrap:anywhere]">{announcement.body}</p>
                </div>
                {canPost && <Button size="sm" variant="ghost" className="self-start" onClick={() => setDeleting(announcement)}>{copy.delete}</Button>}
              </li>
            ))}
          </ul>
        )}
      </ResourceView>
      <ConfirmDialog open={deleting !== null} title={copy.confirmDeleteTitle} body={copy.confirmDeleteBody} confirmLabel={copy.delete}
                     cancelLabel={PROJECT_COPY.cancel} pending={remove.pending} error={remove.error}
                     onCancel={() => setDeleting(null)}
                     onConfirm={async () => {
                       if (deleting && (await remove.run(projectId, deleting.announcementId)).ok) {
                         setDeleting(null);
                         reload();
                       }
                     }} />
    </div>
  );
}

function AnnouncementForm({ projectId, onPosted }: { projectId: number; onPosted: () => void }) {
  const [form, setForm] = useState({ title: "", body: "", category: "NOTICE" });
  const [posted, setPosted] = useState(false);
  const { run, pending, error } = useApiAction(projectPageApi.postAnnouncement);
  async function submit(event: FormEvent) {
    event.preventDefault();
    setPosted(false);
    if ((await run(projectId, { ...form, title: form.title.trim(), body: form.body.trim() })).ok) {
      setForm({ title: "", body: "", category: form.category });
      setPosted(true);
      onPosted();
    }
  }
  return (
    <form onSubmit={submit} className="space-y-4 rounded-lg border border-line p-4" noValidate>
      <div className="grid gap-4 sm:grid-cols-[1fr_12rem]">
        <FormField id="announcementTitle" label={copy.title}>
          <Input id="announcementTitle" maxLength={200} value={form.title} onChange={(e) => setForm({ ...form, title: e.target.value })} />
        </FormField>
        <FormField id="announcementCategory" label={copy.category}>
          <Select id="announcementCategory" options={copy.categories} value={form.category}
                  onChange={(e) => setForm({ ...form, category: e.target.value })} />
        </FormField>
      </div>
      <FormField id="announcementBody" label={copy.text}>
        <Textarea id="announcementBody" rows={3} value={form.body} onChange={(e) => setForm({ ...form, body: e.target.value })} />
      </FormField>
      <ApiErrorNotice error={error} />
      {posted && <Notice tone="ok">{copy.posted}</Notice>}
      <Button type="submit" disabled={pending || !form.title.trim() || !form.body.trim()}>{pending ? copy.posting : copy.post}</Button>
    </form>
  );
}
