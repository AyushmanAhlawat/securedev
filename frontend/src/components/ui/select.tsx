import * as React from "react";
import { cn } from "@/lib/utils";

export type SelectOption = { value: string; label: string };

/** A native select styled like Input, filled from data (options). */
export const Select = React.forwardRef<HTMLSelectElement,
  React.SelectHTMLAttributes<HTMLSelectElement> & { options: SelectOption[]; placeholder?: string }>(
  ({ className, options, placeholder, ...props }, ref) => (
    <select
      ref={ref}
      className={cn(
        "h-11 w-full rounded-lg border border-line bg-ground px-3 text-sm text-ink focus:border-action focus:outline-none aria-[invalid=true]:border-bad",
        className,
      )}
      {...props}
    >
      {placeholder && <option value="">{placeholder}</option>}
      {options.map((option) => <option key={option.value} value={option.value}>{option.label}</option>)}
    </select>
  ),
);
Select.displayName = "Select";
