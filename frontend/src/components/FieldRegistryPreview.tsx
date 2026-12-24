import { useMemo, useState } from 'react';
import type { FieldDefinition, TemplateValidationReport } from '../types/api';

interface FieldRegistryPreviewProps {
  fields: FieldDefinition[];
  extractedFields: Record<string, string | null>;
  validation: TemplateValidationReport | null;
}

export function FieldRegistryPreview({
  fields,
  extractedFields,
  validation,
}: FieldRegistryPreviewProps) {
  const [search, setSearch] = useState('');
  const [entityFilter, setEntityFilter] = useState('all');

  const categories = useMemo(() => {
    const unique = Array.from(new Set(fields.map((f) => f.entity_type)));
    return ['all', ...unique];
  }, [fields]);

  const filteredFields = useMemo(() => {
    const q = search.trim().toLowerCase();
    return fields.filter((f) => {
      if (entityFilter !== 'all' && f.entity_type !== entityFilter) return false;
      if (!q) return true;
      return (
        f.field_code.toLowerCase().includes(q) ||
        f.description.toLowerCase().includes(q) ||
        String(f.row_number).includes(q)
      );
    });
  }, [fields, search, entityFilter]);

  return (
    <section className="space-y-5">
      {/* Validation Summary Banner */}
      <div className="bg-white border border-slate-200 rounded-xl p-5 shadow-sm space-y-4">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div>
            <h2 className="text-lg font-semibold text-slate-900">
              Excel Field Registry Preview (Development Verification)
            </h2>
            <p className="text-sm text-slate-600">
              Loaded dynamically from the unmodified master Excel workbook. Eventual Excel export contains only 2 columns: field code and fetched data.
            </p>
          </div>
          <div className="flex items-center gap-2">
            <span
              className={`rounded-full px-3 py-1 text-xs font-semibold border ${fields.length === 114
                ? 'border-emerald-200 bg-emerald-50 text-emerald-800'
                : 'border-red-200 bg-red-50 text-red-800'
                }`}
            >
              Loaded Fields: {fields.length} / {validation?.expected_fields ?? 114}
            </span>
          </div>
        </div>

        {validation && (
          <div className="grid grid-cols-1 md:grid-cols-4 gap-3 text-xs">
            <div className="rounded-lg border border-slate-200 bg-slate-50 p-3">
              <p className="text-slate-500">Master Workbook</p>
              <p className="font-semibold text-slate-900 mt-0.5 truncate">
                {validation.master_workbook.filename}
              </p>
              <p className="text-slate-600 mt-0.5">
                {validation.master_workbook.exists ? 'Loaded (read-only)' : 'Missing'}
              </p>
            </div>
            <div className="rounded-lg border border-slate-200 bg-slate-50 p-3">
              <p className="text-slate-500">Output Reference</p>
              <p className="font-semibold text-slate-900 mt-0.5 truncate">
                {validation.output_workbook.filename}
              </p>
              <p className="text-slate-600 mt-0.5">
                {validation.output_workbook.exists ? 'Verified' : 'Not supplied yet'}
              </p>
            </div>
            <div className="rounded-lg border border-slate-200 bg-slate-50 p-3">
              <p className="text-slate-500">Existing Defaults</p>
              <p className="font-semibold text-slate-900 mt-0.5">
                {Object.keys(validation.existing_defaults).length} fields
              </p>
              <p className="text-slate-600 mt-0.5">Preserved as-is</p>
            </div>
            <div className="rounded-lg border border-slate-200 bg-slate-50 p-3">
              <p className="text-slate-500">Reported Inconsistencies</p>
              <p className="font-semibold text-slate-900 mt-0.5">
                {validation.issues.length} findings
              </p>
              <p className="text-slate-600 mt-0.5">Reported without altering source</p>
            </div>
          </div>
        )}

        {validation && validation.issues.length > 0 && (
          <details className="rounded-lg border border-amber-200 bg-amber-50/70 p-3 text-xs text-amber-950">
            <summary className="cursor-pointer font-semibold">
              View Template Inspection &amp; Inconsistency Report ({validation.issues.length} items)
            </summary>
            <ul className="mt-2 space-y-1 list-disc pl-5 max-h-48 overflow-y-auto">
              {validation.issues.map((issue, idx) => (
                <li key={idx}>
                  <span className="font-semibold uppercase">[{issue.severity}]</span> {issue.message}
                </li>
              ))}
            </ul>
          </details>
        )}
      </div>

      {/* Filter + Registry Table */}
      <div className="bg-white border border-slate-200 rounded-xl shadow-sm overflow-hidden">
        <div className="flex flex-wrap items-center justify-between gap-3 border-b border-slate-200 px-5 py-3.5 bg-slate-50/70">
          <input
            type="search"
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            placeholder="Filter by row, field code, or description..."
            className="w-full sm:w-80 rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-sm text-slate-900 focus:border-blue-600 focus:outline-none"
          />
          <div className="flex items-center gap-2">
            <label htmlFor="category-filter" className="text-xs font-medium text-slate-600">
              Category:
            </label>
            <select
              id="category-filter"
              value={entityFilter}
              onChange={(e) => setEntityFilter(e.target.value)}
              className="rounded-lg border border-slate-300 bg-white px-2.5 py-1.5 text-sm text-slate-800 focus:border-blue-600 focus:outline-none"
            >
              {categories.map((cat) => (
                <option key={cat} value={cat}>
                  {cat}
                </option>
              ))}
            </select>
          </div>
        </div>

        <div className="overflow-x-auto max-h-[540px] overflow-y-auto">
          <table className="min-w-full divide-y divide-slate-200 text-sm">
            <thead className="sticky top-0 bg-slate-100 text-left text-xs font-semibold uppercase tracking-wider text-slate-700">
              <tr>
                <th className="px-4 py-3 w-20">Row</th>
                <th className="px-4 py-3">Field Code</th>
                <th className="px-4 py-3">Original Description</th>
                <th className="px-4 py-3">Category</th>
                <th className="px-4 py-3">Default Value</th>
                <th className="px-4 py-3">Current Extracted Value</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100 bg-white">
              {filteredFields.map((field) => {
                const currentVal = extractedFields[field.field_code] ?? field.default_value ?? '';
                return (
                  <tr key={field.row_number} className="hover:bg-slate-50/80">
                    <td className="px-4 py-2.5 font-mono text-xs text-slate-500">
                      {field.row_number}
                    </td>
                    <td className="px-4 py-2.5 font-mono text-xs font-semibold text-blue-900">
                      {field.field_code}
                    </td>
                    <td className="px-4 py-2.5 text-slate-800">{field.description}</td>
                    <td className="px-4 py-2.5">
                      <span className="rounded bg-slate-100 px-2 py-0.5 text-xs text-slate-600">
                        {field.entity_type}
                      </span>
                    </td>
                    <td className="px-4 py-2.5 text-slate-600">
                      {field.default_value ?? <span className="text-slate-300">—</span>}
                    </td>
                    <td className="px-4 py-2.5 text-slate-800">
                      {currentVal || <span className="text-slate-300">—</span>}
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      </div>
    </section>
  );
}

