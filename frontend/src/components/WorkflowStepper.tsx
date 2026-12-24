const WORKFLOW_STEPS = [
  { number: 1, label: 'Upload Documents', phase: 'Phase 1 (Active)', enabled: true },
  { number: 2, label: 'OCR Processing', phase: 'Phase 2', enabled: false },
  { number: 3, label: 'Resolve Questions', phase: 'Phase 2', enabled: false },
  { number: 4, label: 'Review Data', phase: 'Phase 2', enabled: false },
  { number: 5, label: 'Download Excel', phase: 'Phase 2', enabled: false },
] as const;

export function WorkflowStepper() {
  return (
    <nav aria-label="Document processing workflow" className="bg-white border border-slate-200 rounded-xl p-4 shadow-sm">
      <ol className="grid grid-cols-1 sm:grid-cols-5 gap-3">
        {WORKFLOW_STEPS.map((step) => (
          <li
            key={step.number}
            className={`flex items-center gap-3 rounded-lg border px-3 py-2.5 ${
              step.enabled
                ? 'border-blue-600 bg-blue-50/70 text-blue-900'
                : 'border-slate-200 bg-slate-50 text-slate-500'
            }`}
          >
            <span
              className={`flex h-7 w-7 shrink-0 items-center justify-center rounded-full text-xs font-semibold ${
                step.enabled
                  ? 'bg-blue-600 text-white'
                  : 'bg-slate-200 text-slate-600'
              }`}
            >
              {step.number}
            </span>
            <div className="min-w-0">
              <p className="text-sm font-semibold truncate">{step.label}</p>
              <p className="text-xs opacity-80">{step.phase}</p>
            </div>
          </li>
        ))}
      </ol>
    </nav>
  );
}

