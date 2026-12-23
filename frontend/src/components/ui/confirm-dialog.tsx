import type { ReactNode } from "react";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { Button } from "@/components/ui/button";
import { Dialog } from "@/components/ui/dialog";

/** "Are you sure?" for anything that can't be undone; the server's refusal is shown in place. */
export function ConfirmDialog({ open, title, body, confirmLabel, cancelLabel, pending, error, onConfirm, onCancel }: {
  open: boolean;
  title: ReactNode;
  body: ReactNode;
  confirmLabel: string;
  cancelLabel: string;
  pending: boolean;
  error: unknown;
  onConfirm: () => void;
  onCancel: () => void;
}) {
  return (
    <Dialog open={open} title={title} onClose={onCancel} closeLabel={cancelLabel}
            footer={
              <>
                <Button variant="ghost" onClick={onCancel}>{cancelLabel}</Button>
                <Button variant="destructive" onClick={onConfirm} disabled={pending}>{confirmLabel}</Button>
              </>
            }>
      <p className="text-sm text-muted">{body}</p>
      {error !== null && <div className="mt-4"><ApiErrorNotice error={error} /></div>}
    </Dialog>
  );
}
