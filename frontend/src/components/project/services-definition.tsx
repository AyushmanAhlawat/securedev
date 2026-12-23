import type { ServicesDefinition } from "@/api/project-page";
import { FactList } from "@/components/ui/fact-list";
import { PROJECT_COPY } from "@/data/project-copy";

const copy = PROJECT_COPY.services;

/** A services definition as names only: services, env variable names (never values), setup and run commands. */
export function ServicesDefinitionView({ definition }: { definition: ServicesDefinition }) {
  const envKeys = [...(definition.envKeys ?? Object.keys(definition.env ?? {})),
    ...definition.services.flatMap((service) => service.envKeys ?? Object.keys(service.env ?? {}))];
  return (
    <FactList facts={[
      { label: copy.services, value: definition.services.map((service) => `${service.alias} (${service.image})`).join(", ") || "—" },
      { label: copy.envKeys, value: envKeys.length ? <span className="font-mono text-xs">{envKeys.join(", ")}</span> : "—" },
      { label: copy.setup, value: definition.setup.length
          ? <ol className="list-decimal pl-5 font-mono text-xs">{definition.setup.map((command, index) => <li key={index}>{command}</li>)}</ol>
          : "—" },
      { label: copy.run, value: Object.keys(definition.run).length
          ? <ul className="font-mono text-xs">{Object.entries(definition.run).map(([name, run]) => <li key={name}>{name}: {run.command} (:{run.port})</li>)}</ul>
          : "—" },
    ]} />
  );
}
