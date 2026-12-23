import type { ReactNode } from "react";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";

/** A titled card with an optional one-line description and header action; settings and project sections use it. */
export function SectionCard({ title, description, action, children }: {
  title: ReactNode;
  description?: ReactNode;
  action?: ReactNode;
  children: ReactNode;
}) {
  return (
    <Card>
      <CardHeader className="flex-wrap">
        <div className="min-w-0 flex-1">
          <CardTitle>{title}</CardTitle>
          {description && <p className="mt-1 text-sm text-muted">{description}</p>}
        </div>
        {action}
      </CardHeader>
      <CardContent className="space-y-4">{children}</CardContent>
    </Card>
  );
}
