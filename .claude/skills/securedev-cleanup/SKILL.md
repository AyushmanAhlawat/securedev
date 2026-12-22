---
name: securedev-cleanup
description: "Clean up after a live check."
disable-model-invocation: true
---

# SecureDev cleanup

1. **Stop dev servers** started for the check (in the right account's terminal, e.g. `pkill -f vite`), and
   confirm the port no longer listens.
2. **Discard test files** with SecureDev's API as the account that made them:
   `POST /api/v1/workspaces/{id}/changes/discard {"paths":[…]}`; never `rm` in the work tree from the host.
3. **Turn off switches** turned on for the test (e.g. project preview) unless Ayushman says otherwise.
4. **Confirm** `GET /api/v1/workspaces/{id}/changes` is `[]` for both the owner's and the member's workspace.
5. **List what is still running** (containers, gateways, background processes) and what is left on disk.
6. **Ask before deleting anything else** (images, networks, service data, database rows).
