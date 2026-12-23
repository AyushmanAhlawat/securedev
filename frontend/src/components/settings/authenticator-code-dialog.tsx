import { type FormEvent, useState } from "react";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { Button } from "@/components/ui/button";
import { Dialog } from "@/components/ui/dialog";
import { FormField } from "@/components/ui/form-field";
import { Input } from "@/components/ui/input";

/** Confirms a sensitive change with a current 6-digit authenticator code. */
export function AuthenticatorCodeDialog({ open, title, body, codeLabel, confirmLabel, pendingLabel, cancelLabel, pending, error,
                                          onConfirm, onCancel }: {
  open: boolean;
  title: string;
  body: string;
  codeLabel: string;
  confirmLabel: string;
  pendingLabel: string;
  cancelLabel: string;
  pending: boolean;
  error: unknown;
  onConfirm: (code: string) => void;
  onCancel: () => void;
}) {
  const [code, setCode] = useState("");
  function submit(event: FormEvent) {
    event.preventDefault();
    onConfirm(code);
  }
  return (
    <Dialog open={open} title={title} onClose={() => { setCode(""); onCancel(); }} closeLabel={cancelLabel}>
      <form onSubmit={submit} className="space-y-4" noValidate>
        <p className="text-sm text-muted">{body}</p>
        <FormField id="confirmCode" label={codeLabel}>
          <Input id="confirmCode" inputMode="numeric" autoComplete="one-time-code" maxLength={6} value={code}
                 onChange={(e) => setCode(e.target.value.replace(/\D/g, ""))} />
        </FormField>
        <ApiErrorNotice error={error} />
        <div className="flex justify-end gap-3">
          <Button type="button" variant="ghost" onClick={() => { setCode(""); onCancel(); }}>{cancelLabel}</Button>
          <Button type="submit" variant="destructive" disabled={pending || code.length !== 6}>{pending ? pendingLabel : confirmLabel}</Button>
        </div>
      </form>
    </Dialog>
  );
}
