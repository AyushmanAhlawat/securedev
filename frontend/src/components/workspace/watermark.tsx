import { useEffect, useState } from "react";

const TILES = 24;

/** A faint repeated "who and when" over the editor (anti-leak deterrent); it never takes clicks or text selection. */
export function Watermark({ text }: { text: (time: string) => string }) {
  const [time, setTime] = useState(() => formatTime(new Date()));
  useEffect(() => {
    const timer = setInterval(() => setTime(formatTime(new Date())), 30_000);
    return () => clearInterval(timer);
  }, []);
  const label = text(time);
  return (
    <div aria-hidden="true" data-testid="watermark"
         className="pointer-events-none absolute inset-0 z-10 grid select-none grid-cols-3 content-around overflow-hidden opacity-[0.07]">
      {Array.from({ length: TILES }, (_, index) => (
        <span key={index} className="-rotate-[20deg] whitespace-nowrap text-center text-sm font-semibold text-ink">{label}</span>
      ))}
    </div>
  );
}

function formatTime(date: Date) {
  const pad = (value: number) => String(value).padStart(2, "0");
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`;
}
