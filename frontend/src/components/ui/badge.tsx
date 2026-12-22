import * as React from "react";
import { cva, type VariantProps } from "class-variance-authority";
import { cn } from "@/lib/utils";

const badgeVariants = cva("inline-flex items-center rounded-md px-2 py-0.5 text-[11px] font-bold tracking-wide", {
  variants: {
    variant: {
      outline: "border border-line text-muted",
      action: "bg-action text-on-action",
      context: "bg-context text-on-context",
      bad: "bg-bad text-on-bad",
      soft: "bg-action/10 text-action",
    },
  },
  defaultVariants: { variant: "outline" },
});

export function Badge({
  className,
  variant,
  ...props
}: React.HTMLAttributes<HTMLSpanElement> & VariantProps<typeof badgeVariants>) {
  return <span className={cn(badgeVariants({ variant }), className)} {...props} />;
}
