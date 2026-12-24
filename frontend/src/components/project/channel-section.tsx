import { useCallback, useState } from "react";
import { messagesApi, type Message } from "@/api/messages";
import { ComposeDialog } from "@/components/messages/compose-dialog";
import { MessageRow } from "@/components/messages/message-row";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import { PaginatedList } from "@/components/ui/paginated-list";
import { SectionCard } from "@/components/ui/section-card";
import { MESSAGES_COPY as copy } from "@/data/messages-copy";
import { useApiResource } from "@/lib/use-api-resource";

/** The project's channel (Feature M; was "Announcements"): its messages, post to it, mute it. */
export function ChannelSection({ projectId }: { projectId: number }) {
  const mutes = useApiResource(useCallback((signal: AbortSignal) => messagesApi.mutes(signal), []));
  const [composing, setComposing] = useState(false);
  const [reloadKey, setReloadKey] = useState(0);
  const [notice, setNotice] = useState<string | null>(null);
  const muted = mutes.state.kind === "ready" && mutes.state.data.projectIds.includes(projectId);

  return (
    <SectionCard title={copy.channel.title} description={copy.channel.body}
                 action={(
                   <div className="flex flex-wrap gap-2">
                     <Button size="sm" variant="ghost" onClick={async () => {
                       await (muted ? messagesApi.unmute("project", projectId) : messagesApi.mute("project", projectId));
                       mutes.reload();
                     }}>{muted ? copy.unmuteProject : copy.muteProject}</Button>
                     <Button size="sm" onClick={() => setComposing(true)}>{copy.channel.post}</Button>
                   </div>
                 )}>
      {notice && <div className="mb-3"><Notice tone="warn">{notice}</Notice></div>}
      <PaginatedList<Message> reloadKey={reloadKey}
                              labels={{ list: copy.list, loading: copy.loading, empty: copy.empty.CHANNEL!, loadMore: copy.loadMore,
                                loadingMore: copy.loadingMore }}
                              load={(cursor, size, signal) => messagesApi.channel(projectId, cursor, size, signal)}
                              itemKey={(message) => message.messageId}
                              renderItem={(message) => (
                                <MessageRow level={message.level} title={message.subject} body={message.body} sender={message.sender}
                                            createdAt={message.createdAt} copyLineLimit={message.copyLineLimit}
                                            watermark={message.watermark} onCopyBlocked={(limit) => setNotice(copy.copyBlocked(limit))} />)} />
      {composing && (
        <ComposeDialog open preset={{ audience: "PROJECT", projectId }} onClose={() => setComposing(false)}
                       onSent={() => { setComposing(false); setReloadKey((n) => n + 1); }} />
      )}
    </SectionCard>
  );
}
