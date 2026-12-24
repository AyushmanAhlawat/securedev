import { useEffect, useRef, type ReactNode } from "react";
import { Watermark } from "@/components/workspace/watermark";
import { appConfig } from "@/config";
import { MESSAGES_COPY as copy } from "@/data/messages-copy";
import { guardCopies } from "@/lib/copy-guard";
import { useSignedIn } from "@/lib/signed-in-context";

/**
 * A message's text under the anti-leak rules (H): copies follow the project's copy limit (outside a project, the
 * app's default), and the watermark shows who reads it and when. Plain text only, never rendered as HTML.
 */
export function MessageBody({ text, copyLineLimit, watermark, onCopyBlocked, children }: {
  text: string;
  copyLineLimit: number | null;
  watermark: boolean | null;
  onCopyBlocked: (limit: number) => void;
  children?: ReactNode;
}) {
  const { me } = useSignedIn();
  const box = useRef<HTMLDivElement>(null);
  const limit = copyLineLimit ?? appConfig.messages.defaultCopyLineLimit;
  const latest = useRef({ limit, onCopyBlocked });
  useEffect(() => {
    latest.current = { limit, onCopyBlocked };
  });
  useEffect(() => guardCopies(box.current!, () => window.getSelection()?.toString() ?? "", () => latest.current.limit,
    () => latest.current.onCopyBlocked(latest.current.limit)), []);
  const showWatermark = watermark ?? appConfig.messages.defaultWatermark;
  return (
    <div ref={box} className="relative mt-1 overflow-hidden rounded-md">
      {showWatermark && <Watermark text={(time) => copy.watermark(me.user.displayName ?? me.user.email ?? "", me.company.name, time)} />}
      <p className="whitespace-pre-wrap text-sm text-ink [overflow-wrap:anywhere]">{text}</p>
      {children}
    </div>
  );
}
