import { type FormEvent, useState } from "react";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { Button } from "@/components/ui/button";
import { Dialog } from "@/components/ui/dialog";
import { FormField } from "@/components/ui/form-field";
import { Input } from "@/components/ui/input";

/** Asks for one text value (a name); validate returns a message to show, or null when the value is fine. */
export function PromptDialog({ open, title, label, initialValue = "", placeholder, confirmLabel, cancelLabel, pending, error,
                               validate, onConfirm, onCancel }: {
  open: boolean;
  title: string;
  label: string;
  initialValue?: string;
  placeholder?: string;
  confirmLabel: string;
  cancelLabel: string;
  pending: boolean;
  error: unknown;
  validate?: (value: string) => string | null;
  onConfirm: (value: string) => void;
  onCancel: () => void;
}) {
  const [value, setValue] = useState(initialValue);
  const problem = value.trim() ? validate?.(value.trim()) ?? null : null;
  function submit(event: FormEvent) {
    event.preventDefault();
    if (value.trim() && !problem) onConfirm(value.trim());
  }
  return (
    <Dialog open={open} title={title} onClose={onCancel} closeLabel={cancelLabel}>
      <form onSubmit={submit} className="space-y-4" noValidate>
        <FormField id="promptValue" label={label} error={problem ?? undefined}>
          <Input id="promptValue" autoFocus value={value} placeholder={placeholder} onChange={(e) => setValue(e.target.value)} />
        </FormField>
        <ApiErrorNotice error={error} />
        <div className="flex justify-end gap-3">
          <Button type="button" variant="ghost" onClick={onCancel}>{cancelLabel}</Button>
          <Button type="submit" disabled={pending || !value.trim() || Boolean(problem)}>{confirmLabel}</Button>
        </div>
      </form>
    </Dialog>
  );
}
