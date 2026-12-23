import { createContext, useContext } from "react";
import type { Me } from "@/api/session";

export type SignedIn = { me: Me; refresh: () => Promise<void> };

export const SignedInContext = createContext<SignedIn | null>(null);

/** The signed-in user (from GET /api/v1/me); only inside the signed-in gate. */
export function useSignedIn(): SignedIn {
  const signedIn = useContext(SignedInContext);
  if (!signedIn) throw new Error("useSignedIn is used outside the signed-in gate");
  return signedIn;
}
