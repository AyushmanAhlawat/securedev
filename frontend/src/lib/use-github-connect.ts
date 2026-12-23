import { useCallback, useEffect, useRef, useState } from "react";
import { onboardingApi, type ConnectStatus } from "@/api/onboarding";
import {
  CONNECT_CHANNEL, openGithubWindow, readChannelMessage, readConnectMessage, sendWindowTo, startPolling,
  type ConnectResult,
} from "@/lib/github-popup";
import { useSignedIn } from "@/lib/signed-in-context";

/**
 * "Connect GitHub" (option A): GitHub opens in its own window; this page asks the server every few seconds what the
 * authorized GitHub user can install on, and the owner picks one. Nothing depends on GitHub redirecting back.
 */
export function useGithubConnect() {
  const { refresh } = useSignedIn();
  const [connect, setConnect] = useState<ConnectStatus | null>(null);
  const [blocked, setBlocked] = useState(false);
  const [failedResult, setFailedResult] = useState<ConnectResult | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [pollingKey, setPollingKey] = useState(0);
  const popupRef = useRef<Window | null>(null);
  const authorizeUrlRef = useRef<string | null>(null);

  /** One question to the server; false when there is nothing left to wait for. */
  const check = useCallback(async () => {
    try {
      const status = await onboardingApi.connectStatus();
      setConnect(status);
      setError(null);
      return status.status === "AUTHORIZING" || status.status === "READY";
    } catch (failure) {
      setError(failure); // shown, and asked again on the next tick
      return true;
    }
  }, []);

  // Where it stands when the page opens (e.g. back from GitHub in this same tab), then polling while it waits.
  useEffect(() => startPolling(check, { immediate: true }), [check, pollingKey]);

  const handleResult = useCallback((result: ConnectResult) => {
    if (result === "installed") void check();
    else {
      setFailedResult(result);
      void check();
    }
  }, [check]);

  useEffect(() => {
    const origin = window.location.origin;
    const onMessage = (event: MessageEvent) => {
      const result = readConnectMessage(event, popupRef.current, origin);
      if (result) handleResult(result);
    };
    window.addEventListener("message", onMessage);
    const channel = typeof BroadcastChannel === "undefined" ? null : new BroadcastChannel(CONNECT_CHANNEL);
    if (channel) {
      channel.onmessage = (event: MessageEvent) => {
        const result = readChannelMessage(event, origin);
        if (result) handleResult(result);
      };
    }
    return () => {
      window.removeEventListener("message", onMessage);
      channel?.close();
    };
  }, [handleResult]);

  /** Opens (or re-opens) the GitHub window at an address; false when the browser blocks it. */
  const openAt = useCallback((url: string) => {
    const popup = popupRef.current && !popupRef.current.closed ? popupRef.current : openGithubWindow();
    if (!popup) {
      setBlocked(true);
      return false;
    }
    popupRef.current = popup;
    sendWindowTo(popup, url);
    return true;
  }, []);

  const start = useCallback(async ({ inThisTab = false } = {}) => {
    setFailedResult(null);
    setError(null);
    setBlocked(false);
    // The window must open inside the click, before any await, or the browser blocks it.
    const popup = inThisTab ? null : openGithubWindow();
    if (!inThisTab && !popup) {
      setBlocked(true);
      return;
    }
    try {
      const { authorizeUrl } = await onboardingApi.startConnect();
      authorizeUrlRef.current = authorizeUrl;
      if (inThisTab) {
        window.location.assign(authorizeUrl);
        return;
      }
      popupRef.current = popup;
      sendWindowTo(popup!, authorizeUrl);
      setPollingKey((key) => key + 1);
    } catch (failure) {
      popup?.close();
      setError(failure);
    }
  }, []);

  const choose = useCallback(async (installationId: number) => {
    await onboardingApi.chooseInstallation(installationId);
    popupRef.current?.close();
    await refresh(); // the gate then opens "choose repositories"
  }, [refresh]);

  const cancel = useCallback(async () => {
    await onboardingApi.cancelConnect().catch(() => undefined);
    popupRef.current?.close();
    await check();
  }, [check]);

  return {
    connect, blocked, failedResult, error, start, choose, cancel,
    checkNow: check,
    installOnAnotherAccount: () => { if (connect) openAt(connect.installUrl); },
    reopenGithub: () => { if (authorizeUrlRef.current) openAt(authorizeUrlRef.current); },
  };
}
