import { useEffect } from "react";
import { Outlet, ScrollRestoration, useLocation } from "react-router-dom";

/** Scrolls to #section links such as /#features after navigation. */
function HashScroll() {
  const { hash, pathname } = useLocation();
  useEffect(() => {
    if (!hash) return;
    document.getElementById(hash.slice(1))?.scrollIntoView();
  }, [hash, pathname]);
  return null;
}

/** The root of every route: scroll restoration and #section scrolling. */
export function AppRoot() {
  return (
    <>
      <ScrollRestoration />
      <HashScroll />
      <Outlet />
    </>
  );
}
