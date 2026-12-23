import type { ReactNode } from "react";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";

/** A small card with a title, one or two facts and an optional action (team, GitHub). */
export function SummaryCard({ title, facts, action }: { title: string; facts: ReactNode[]; action?: ReactNode }) {
  return (
    <Card>
      <CardHeader><CardTitle>{title}</CardTitle></CardHeader>
      <CardContent className="space-y-1 text-sm">
        {facts.map((fact, index) => <p key={index}>{fact}</p>)}
        {action && <div className="pt-3">{action}</div>}
      </CardContent>
    </Card>
  );
}
