---
name: securedev-status-pack
description: "Write backend/api-tests/feature-<x>-status.md after the live check passes."
disable-model-invocation: true
---

# SecureDev status pack

Write `backend/api-tests/feature-<x>-status.md` in the same format as `feature-i4-status.md`:

- **Status:** done / open bugs; test count history (before the feature → each checkpoint → final).
- **1 Summary:** one table or short list per part (what was built, rules, limits with values).
- **2 Live check:** the live-check table (`# | Check | Account | Expected | Actual | Result`).
- **3 Bugs:** fixed and open, with IDs (`<feature>-B<n>`, gaps `<feature>-G<n>`), severity, cause → fix.
- **4 Security confirmations:** what was verified (access, isolation, audit content, leak scan).
- **5 Cleanup:** what is still running or left behind, and how to discard it.
- **6 Project status:** done / pending features (A–K, I, I2, I3, I4, C2, T, J, frontend, VPS).
- **7 Follow-ups:** "Planned before the frontend" and "For J" (one line each).

Then shrink that feature in `docs/project-notes.md` to 2–3 lines (state + key decisions + link to the status
file), move its open items to the gaps / J lists there, and show the status file.
