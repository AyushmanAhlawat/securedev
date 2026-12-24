import { workspaceApi, type TestRun } from "@/api/workspace";
import { appConfig } from "@/config";

/**
 * Feature T ("Test and push"): starts the workspace's tests and reads the run again until it has finished.
 * Errors (no tests, already running, cooldown) come back as the API's errors.
 */
export async function runTestsAndWait(workspaceId: string, intervalMs = appConfig.workspace.testPollIntervalMs): Promise<TestRun> {
  let run = await workspaceApi.startTestRun(workspaceId);
  while (run.status === "RUNNING") {
    await new Promise((resolve) => setTimeout(resolve, intervalMs));
    run = await workspaceApi.testRun(workspaceId, run.runId);
  }
  return run;
}
