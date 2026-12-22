import { ClipboardX, FileLock, FlaskConical, Layers, ScrollText, SquareTerminal } from "lucide-react";

export const FEATURES = [
  {
    icon: SquareTerminal,
    title: "VS Code-style IDE in the browser",
    text: "Explorer, tabs, editor and terminal. Developers start coding in seconds with nothing to install on their laptop.",
    tag: "For developers",
  },
  {
    icon: FileLock,
    title: "No download, no .git folder",
    text: "Code stays on your server. There is no zip, no clone and no git history inside a workspace to copy out.",
    tag: "Code stays put",
  },
  {
    icon: ClipboardX,
    title: "Copy limit and watermark",
    text: "Copies are capped at 10 lines, every screen carries the user's name and time, and blocked copies are logged.",
    tag: "Leak protection",
  },
  {
    icon: FlaskConical,
    title: "Tests pass before every push",
    text: "Your tests run in a clean sandbox. A push reaches GitHub only when they pass on that exact code.",
    tag: "Quality gate",
  },
  {
    icon: ScrollText,
    title: "Audit log of every action",
    text: "Opens, saves, commits, pushes and blocked copies are recorded with who, what and when.",
    tag: "For owners",
  },
  {
    icon: Layers,
    title: "Shared packages, fast starts",
    text: "Each project's packages are stored once and shared read-only, so a workspace opens without npm install.",
    tag: "Fast setup",
  },
];
