import { type FormEvent, useState } from "react";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { Button } from "@/components/ui/button";
import { Dialog } from "@/components/ui/dialog";
import { FormField } from "@/components/ui/form-field";
import { Input, Textarea } from "@/components/ui/input";

/**
 * Title and description of a pull request from the current branch to the project's default branch; with
 * {@code bypassLabel} (the test gate blocks and the member may skip it) also the required reason.
 */
export function PullRequestDialog({ open, copy, cancelLabel, pending, error, bypassLabel, onCreate, onCancel }: {
  open: boolean;
  copy: { pullRequestTitle: string; prTitle: string; prBody: string; prCreate: string };
  cancelLabel: string;
  pending: boolean;
  error: unknown;
  bypassLabel?: string;
  onCreate: (title: string, body: string, bypassReason?: string) => void;
  onCancel: () => void;
}) {
  const [form, setForm] = useState({ title: "", body: "", reason: "" });
  const complete = form.title.trim() !== "" && (!bypassLabel || form.reason.trim() !== "");
  function submit(event: FormEvent) {
    event.preventDefault();
    if (complete) onCreate(form.title.trim(), form.body, bypassLabel ? form.reason.trim() : undefined);
  }
  return (
    <Dialog open={open} title={copy.pullRequestTitle} onClose={onCancel} closeLabel={cancelLabel}>
      <form onSubmit={submit} className="space-y-4" noValidate>
        <FormField id="prTitle" label={copy.prTitle}>
          <Input id="prTitle" autoFocus maxLength={256} value={form.title} onChange={(e) => setForm({ ...form, title: e.target.value })} />
        </FormField>
        <FormField id="prBody" label={copy.prBody}>
          <Textarea id="prBody" rows={5} maxLength={10_000} value={form.body} onChange={(e) => setForm({ ...form, body: e.target.value })} />
        </FormField>
        {bypassLabel && (
          <FormField id="prBypassReason" label={bypassLabel}>
            <Input id="prBypassReason" maxLength={200} value={form.reason} onChange={(e) => setForm({ ...form, reason: e.target.value })} />
          </FormField>
        )}
        <ApiErrorNotice error={error} />
        <div className="flex justify-end gap-3">
          <Button type="button" variant="ghost" onClick={onCancel}>{cancelLabel}</Button>
          <Button type="submit" disabled={pending || !complete}>{copy.prCreate}</Button>
        </div>
      </form>
    </Dialog>
  );
}
