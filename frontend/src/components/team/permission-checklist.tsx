import type { PermissionInfo } from "@/api/roles";

/** Checkboxes for permissions, grouped by scope; ones the editor does not hold are disabled (no escalation). */
export function PermissionChecklist({ permissions, selected, mayGive, onToggle, scopeLabels, notYoursLabel, legend }: {
  permissions: PermissionInfo[];
  selected: ReadonlySet<string>;
  mayGive: (key: string) => boolean;
  onToggle: (key: string) => void;
  scopeLabels: Record<string, string>;
  notYoursLabel: string;
  legend: string;
}) {
  const scopes = [...new Set(permissions.map((permission) => permission.scope))];
  return (
    <fieldset className="space-y-4">
      <legend className="text-sm font-semibold">{legend}</legend>
      {scopes.map((scope) => (
        <div key={scope}>
          <p className="mb-2 text-xs font-semibold uppercase tracking-wide text-muted">{scopeLabels[scope] ?? scope}</p>
          <ul className="space-y-2">
            {permissions.filter((permission) => permission.scope === scope).map((permission) => {
              const allowed = mayGive(permission.key);
              return (
                <li key={permission.key}>
                  <label className={allowed ? "flex cursor-pointer gap-3" : "flex gap-3 opacity-60"}
                         title={allowed ? undefined : notYoursLabel}>
                    <input type="checkbox" className="mt-1 size-4 accent-[var(--sd-action)]" disabled={!allowed}
                           checked={selected.has(permission.key)} onChange={() => onToggle(permission.key)} />
                    <span>
                      <span className="block font-mono text-xs">{permission.key}</span>
                      <span className="block text-sm text-muted">{permission.description}</span>
                    </span>
                  </label>
                </li>
              );
            })}
          </ul>
        </div>
      ))}
    </fieldset>
  );
}
