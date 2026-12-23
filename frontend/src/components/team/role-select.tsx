import { roleValue, type Role } from "@/api/roles";
import { Select } from "@/components/ui/select";

/** The roles the signed-in member may give (no escalation); the current role stays visible even if it is not. */
export function RoleSelect({ id, roles, value, placeholder, onChange, disabled, label }: {
  id: string;
  roles: Role[];
  value: string;
  placeholder?: string;
  onChange: (value: string) => void;
  disabled?: boolean;
  label?: string;
}) {
  const options = roles.filter((role) => role.grantable || roleValue(role) === value)
    .map((role) => ({ value: roleValue(role), label: role.name }));
  return (
    <Select id={id} aria-label={label} options={options} placeholder={placeholder} value={value}
            disabled={disabled} onChange={(event) => onChange(event.target.value)} />
  );
}
