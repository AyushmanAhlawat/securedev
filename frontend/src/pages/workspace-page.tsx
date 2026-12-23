import { Link, useParams } from "react-router-dom";
import { SquareTerminal } from "lucide-react";
import { Button } from "@/components/ui/button";
import { appConfig } from "@/config";

/**
 * Placeholder. The workspace (IDE) screen keeps its existing design
 * (Workspace.dc.html in the design canvas) and is ported here in the frontend phase:
 * Monaco editor + xterm.js terminal, using the same theme tokens as this app.
 */
export function WorkspacePage() {
  const { projectId } = useParams();
  return (
    <main className="grid min-h-screen place-items-center px-6">
      <div className="max-w-md text-center">
        <SquareTerminal className="mx-auto size-10 text-action" aria-hidden="true" />
        <h1 className="mt-4 text-2xl font-bold">Workspace: {projectId}</h1>
        <p className="mt-3 text-muted">
          The IDE screen keeps its current design and will be built here with Monaco and xterm.js.
        </p>
        <Button asChild variant="outline" className="mt-6">
          <Link to={appConfig.routes.home}>Back to home</Link>
        </Button>
      </div>
    </main>
  );
}
