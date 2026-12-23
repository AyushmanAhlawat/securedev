/** Up to two initials from a name (or a login), on the context colour. */
export function UserInitials({ name, label }: { name: string; label: string }) {
  const initials = name.trim().split(/[\s._-]+/).filter(Boolean).slice(0, 2)
    .map((part) => part[0]!.toUpperCase()).join("") || "?";
  return (
    <span role="img" aria-label={label}
          className="grid size-9 place-items-center rounded-full bg-context text-[13px] font-bold text-on-context">
      {initials}
    </span>
  );
}
