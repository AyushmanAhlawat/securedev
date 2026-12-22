---
name: securedev-checkpoint-report
description: "Write a checkpoint report at the end of a part."
---

# SecureDev checkpoint report

Use after the `securedev-test-gate` passed. Short, factual, no file contents or secrets.

1. **Headline:** "Checkpoint N (Feature X, Part P): `mvn clean test` N run, F failures, S skipped (up from M)";
   leak scan clean; live objects identical (count); nothing committed.
2. **Design decisions** (only if any were made or changed in this part), with the reason in one line each.
3. **What was built:** endpoints (method + path + status codes), rules, limits (with values), audit types.
4. **Files:** new / changed (paths relative to the repo; group by module).
5. **Tests added:** table `Test | What it covers`, with the count per class.
6. **Bugs found and fixed:** `<feature>-B<n>` with one line each (cause → fix); product gaps `<feature>-G<n>`.
7. **Notes / not finished:** anything deferred, behaviour changes to existing endpoints, J follow-ups.
8. End with the **exact stop phrase** from the prompt, then stop and wait.
