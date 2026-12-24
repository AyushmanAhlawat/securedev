import { useCallback, useMemo, useState } from "react";
import { messagesApi, type ComposeOptions, type MessageAudience, type MessageLevel } from "@/api/messages";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { Button } from "@/components/ui/button";
import { Dialog } from "@/components/ui/dialog";
import { FormField } from "@/components/ui/form-field";
import { Input, Textarea } from "@/components/ui/input";
import { LoadingState } from "@/components/ui/loading-state";
import { Notice } from "@/components/ui/notice";
import { Select } from "@/components/ui/select";
import { appConfig } from "@/config";
import { MESSAGES_COPY } from "@/data/messages-copy";
import { audiencesOf, levelsFor } from "@/lib/compose-options";
import { useApiResource } from "@/lib/use-api-resource";

const copy = MESSAGES_COPY.dialog;

export type ComposePreset = {
  audience?: MessageAudience;
  projectId?: number;
  /** Answer a received message: it goes back to its sender only. */
  replyTo?: { messageId: number; senderId: number; senderName: string };
};

/**
 * New message or reply. Everything offered comes from the server's compose options: the audiences this member may
 * use, the projects and people they may address, and per choice only the levels their permissions and rank allow.
 */
export function ComposeDialog({ open, preset, onClose, onSent }: {
  open: boolean;
  preset?: ComposePreset;
  onClose: () => void;
  onSent: () => void;
}) {
  const { state } = useApiResource(useCallback((signal: AbortSignal) => messagesApi.composeOptions(signal), []));
  return (
    <Dialog open={open} title={preset?.replyTo ? copy.replyTitle(preset.replyTo.senderName) : copy.title} onClose={onClose}
            closeLabel={copy.close} wide>
      {state.kind === "loading" && <LoadingState label={MESSAGES_COPY.loading} />}
      {state.kind === "failed" && <ApiErrorNotice error={state.failure} />}
      {state.kind === "ready" && <ComposeForm options={state.data} preset={preset} onCancel={onClose} onSent={onSent} />}
    </Dialog>
  );
}

function ComposeForm({ options, preset, onCancel, onSent }: {
  options: ComposeOptions;
  preset?: ComposePreset;
  onCancel: () => void;
  onSent: () => void;
}) {
  const reply = preset?.replyTo;
  const audiences = audiencesOf(options);
  const [audience, setAudience] = useState<MessageAudience>(reply ? "USERS" : preset?.audience ?? audiences[0] ?? "USERS");
  const [projectId, setProjectId] = useState<number | null>(preset?.projectId ?? options.projects[0]?.projectId ?? null);
  const [userIds, setUserIds] = useState<number[]>(reply ? [reply.senderId] : []);
  const levels = useMemo(() => levelsFor(options, audience, projectId, userIds), [options, audience, projectId, userIds]);
  const [level, setLevel] = useState<MessageLevel>("INFO");
  const [subject, setSubject] = useState("");
  const [body, setBody] = useState("");
  const [problem, setProblem] = useState<string | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [sending, setSending] = useState(false);
  const chosenLevel = levels.includes(level) ? level : levels[0] ?? "INFO";
  const higher = options.recipients.filter((recipient) => audience === "USERS" && userIds.includes(recipient.userId) && recipient.higherRank);

  if (audiences.length === 0 && !reply) return <Notice>{copy.noOptions}</Notice>;

  async function send() {
    setProblem(null);
    setError(null);
    if (!subject.trim()) return setProblem(copy.subjectRequired);
    if (!reply && audience === "USERS" && userIds.length === 0) return setProblem(copy.choosePeople);
    if (!reply && audience === "PROJECT" && projectId === null) return setProblem(copy.chooseProject);
    setSending(true);
    try {
      await messagesApi.send(reply
        ? { level: chosenLevel, subject: subject.trim(), body: body.trim() || undefined, replyToMessageId: reply.messageId }
        : { level: chosenLevel, audience, subject: subject.trim(), body: body.trim() || undefined,
          projectId: audience === "PROJECT" ? projectId ?? undefined : undefined,
          userIds: audience === "USERS" ? userIds : undefined });
      onSent();
    } catch (failure) {
      setError(failure);
    } finally {
      setSending(false);
    }
  }

  return (
    <form className="space-y-4" onSubmit={(event) => { event.preventDefault(); void send(); }}>
      {!reply && (
        <FormField id="message-audience" label={copy.audience}>
          <Select id="message-audience" value={audience} onChange={(event) => setAudience(event.target.value as MessageAudience)}
                  options={audiences.map((value) => ({ value, label: MESSAGES_COPY.audiences[value] ?? value }))} />
        </FormField>
      )}
      {!reply && audience === "PROJECT" && (
        <FormField id="message-project" label={copy.project}>
          <Select id="message-project" value={projectId === null ? "" : String(projectId)}
                  onChange={(event) => setProjectId(Number(event.target.value))}
                  options={options.projects.map((project) => ({ value: String(project.projectId), label: project.name }))} />
        </FormField>
      )}
      {!reply && audience === "USERS" && (
        <fieldset>
          <legend className="mb-1 text-sm font-semibold">{copy.people}</legend>
          <ul className="max-h-40 space-y-1 overflow-y-auto rounded-lg border border-line p-2">
            {options.recipients.map((recipient) => (
              <li key={recipient.userId}>
                <label className="flex items-center gap-2 text-sm">
                  <input type="checkbox" checked={userIds.includes(recipient.userId)}
                         onChange={(event) => setUserIds((current) => event.target.checked
                           ? [...current, recipient.userId] : current.filter((id) => id !== recipient.userId))} />
                  <span className="min-w-0 [overflow-wrap:anywhere]">{recipient.name ?? recipient.userId}</span>
                </label>
              </li>
            ))}
          </ul>
        </fieldset>
      )}
      {higher.map((recipient) => (
        <Notice key={recipient.userId}>{copy.higherRank(recipient.name ?? String(recipient.userId), recipient.remainingToday)}</Notice>
      ))}
      <FormField id="message-level" label={copy.level}>
        <Select id="message-level" value={chosenLevel} onChange={(event) => setLevel(event.target.value as MessageLevel)}
                options={levels.map((value) => ({ value, label: MESSAGES_COPY.levels[value] ?? value }))} />
      </FormField>
      <FormField id="message-subject" label={copy.subject}>
        <Input id="message-subject" value={subject} maxLength={appConfig.messages.subjectMaxLength}
               onChange={(event) => setSubject(event.target.value)} />
      </FormField>
      <FormField id="message-body" label={copy.body}>
        <Textarea id="message-body" value={body} rows={5} maxLength={appConfig.messages.bodyMaxLength}
                  onChange={(event) => setBody(event.target.value)} />
      </FormField>
      {problem && <Notice tone="warn">{problem}</Notice>}
      <ApiErrorNotice error={error} />
      <div className="flex justify-end gap-2">
        <Button type="button" variant="ghost" onClick={onCancel}>{copy.cancel}</Button>
        <Button type="submit" disabled={sending}>{sending ? copy.sending : copy.send}</Button>
      </div>
    </form>
  );
}
