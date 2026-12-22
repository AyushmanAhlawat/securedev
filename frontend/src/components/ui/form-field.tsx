import type { ReactNode } from "react";
import { FieldError, Label } from "@/components/ui/input";

/** Label + control + hint or error, the same everywhere. */
export function FormField({ id, label, hint, error, children }: {
  id: string;
  label: ReactNode;
  hint?: ReactNode;
  error?: ReactNode;
  children: ReactNode;
}) {
  return (
    <div className="space-y-2">
      <Label htmlFor={id}>{label}</Label>
      {children}
      {error ? <FieldError>{error}</FieldError> : hint && <p className="text-[13px] text-muted">{hint}</p>}
    </div>
  );
}
