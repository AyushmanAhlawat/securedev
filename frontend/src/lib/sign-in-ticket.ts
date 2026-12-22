// The 5-minute, single-use MFA ticket between the two sign-in steps: in this module's memory only (not in storage,
// not in browser history). A reload loses it, which simply means signing in again.
let pendingTicket: string | null = null;

export const signInTicket = {
  keep: (ticket: string) => { pendingTicket = ticket; },
  peek: () => pendingTicket,
  forget: () => { pendingTicket = null; },
};
