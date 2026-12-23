import type { ReactNode } from "react";
import { cn } from "@/lib/utils";

export type Column<T> = { id: string; header: ReactNode; cell: (row: T) => ReactNode; className?: string };

/** A table from data: columns say what each cell shows; it scrolls sideways on small screens. */
export function DataTable<T>({ columns, rows, rowKey, caption }: {
  columns: Column<T>[];
  rows: T[];
  rowKey: (row: T) => string | number;
  caption: string;
}) {
  return (
    <div className="overflow-x-auto">
      <table className="w-full min-w-[720px] text-left text-sm">
        <caption className="sr-only">{caption}</caption>
        <thead>
          <tr className="border-b border-line text-xs uppercase tracking-wide text-muted">
            {columns.map((column) => (
              <th key={column.id} scope="col" className={cn("px-5 py-3 font-semibold", column.className)}>{column.header}</th>
            ))}
          </tr>
        </thead>
        <tbody>
          {rows.map((row) => (
            <tr key={rowKey(row)} className="border-b border-line last:border-0">
              {columns.map((column) => (
                <td key={column.id} className={cn("px-5 py-3 align-middle", column.className)}>{column.cell(row)}</td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
