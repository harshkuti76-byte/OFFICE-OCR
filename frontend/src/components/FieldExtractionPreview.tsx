import { useEffect, useMemo, useRef, useState } from 'react';
import type {
  DocumentMetadata,
  ExtractionSummaryResponse,
  FieldActionType,
  FieldEvidenceResponse,
  FieldStatus,
  JavaExtractedField,
  JavaFieldCandidate,
  RenderedPageImage,
  SummaryActionResponse,
  SummaryActionType,
  SummaryEvidenceDto,
  SummaryEvidenceResponse,
} from '../types/api';
import {
  SUMMARY_FIELD_CODES,
  computeUnifiedDashboardStats,
  formatDurationMs,
  matchesFieldFilter,
  matchesFieldSearch,
  type FilterMode,
} from '../utils/fieldFiltering';

const FILTERS: Array<{ id: FilterMode; label: string }> = [
  { id: 'all', label: 'All' },
  { id: 'EXTRACTED', label: 'Extracted' },
  { id: 'CALCULATED', label: 'Calculated' },
  { id: 'GENERATED', label: 'Generated Summary' },
  { id: 'VALIDATED', label: 'Validated' },
  { id: 'PENDING_REVIEW', label: 'Pending Review' },
  { id: 'STALE', label: 'Stale' },
  { id: 'CONFIRMED', label: 'Confirmed' },
  { id: 'MISSING', label: 'Missing' },
  { id: 'AMBIGUOUS', label: 'Ambiguous' },
  { id: 'CONFLICT_PENDING', label: 'Conflicts' },
  { id: 'INVALID', label: 'Invalid' },
  { id: 'DISABLED', label: 'Disabled' },
];

function summaryRowClass(fieldCode: string): string {
  switch (fieldCode) {
    case "FCBRIEF'":
    case "FCRIFBRIEF'":
      return 'bg-sky-50/90 hover:bg-sky-100/80 border-l-4 border-l-sky-400';
    case "FBACKGROUND'":
    case "PROPBACKGROUND'":
      return 'bg-yellow-50/90 hover:bg-yellow-100/80 border-l-4 border-l-amber-400';
    case "PCIBILBRIEF'":
    case "PCRIFBRIEF'":
      return 'bg-emerald-50/90 hover:bg-emerald-100/80 border-l-4 border-l-emerald-400';
    default:
      return '';
  }
}

function summaryModalCardClass(fieldCode: string): string {
  switch (fieldCode) {
    case "FCBRIEF'":
    case "FCRIFBRIEF'":
      return 'border-sky-200 bg-sky-50/60';
    case "FBACKGROUND'":
    case "PROPBACKGROUND'":
      return 'border-amber-200 bg-yellow-50/70';
    case "PCIBILBRIEF'":
    case "PCRIFBRIEF'":
      return 'border-emerald-200 bg-emerald-50/60';
    default:
      return 'border-indigo-200 bg-indigo-50/40';
  }
}

function matchesFilter(f: JavaExtractedField, mode: FilterMode): boolean {
  return matchesFieldFilter(f, mode);
}

function statusBadgeClass(status: FieldStatus): string {
  switch (status) {
    case 'EXTRACTED':
    case 'VALIDATED':
    case 'APPROVED':
    case 'CONFIRMED':
      return 'bg-emerald-50 border-emerald-200 text-emerald-800';
    case 'GENERATED':
    case 'GENERATED_SUMMARY':
      return 'bg-indigo-50 border-indigo-200 text-indigo-800';
    case 'CALCULATED':
      return 'bg-blue-50 border-blue-200 text-blue-800';
    case 'STALE':
      return 'bg-orange-50 border-orange-300 text-orange-900';
    case 'CONFLICT_PENDING':
    case 'MULTIPLE_CANDIDATES':
    case 'REVIEW_REQUIRED':
      return 'bg-amber-50 border-amber-200 text-amber-800';
    case 'AMBIGUOUS':
    case 'EXTRACTION_FAILED':
    case 'INVALID':
      return 'bg-red-50 border-red-200 text-red-800';
    case 'DEFERRED_SUMMARY':
    case 'SUMMARY_PENDING':
      return 'bg-indigo-50 border-indigo-200 text-indigo-800';
    case 'DISABLED':
      return 'bg-slate-100 border-slate-300 text-slate-500';
    default:
      return 'bg-slate-50 border-slate-200 text-slate-600';
  }
}

interface FieldExtractionPreviewProps {
  fields: JavaExtractedField[];
  unifiedFields?: JavaExtractedField[];
  filterMode?: FilterMode;
  onFilterModeChange?: (mode: FilterMode) => void;
  search?: string;
  onSearchChange?: (q: string) => void;
  documents?: DocumentMetadata[];
  summary: ExtractionSummaryResponse | null;
  onInspectEvidence: (fieldCode: string) => Promise<FieldEvidenceResponse | null>;
  onConfirmValue?: (fieldCode: string, value: string) => Promise<boolean>;
  onApplyFieldAction?: (
    fieldCode: string,
    action: FieldActionType,
    options?: { candidateId?: string; manualValue?: string; reason?: string },
  ) => Promise<{ ok: boolean; error?: string; field?: JavaExtractedField }>;
  onReextractField?: (
    fieldCode: string,
    options?: { documentId?: string; pageNumber?: number; bbox?: number[] },
  ) => Promise<{ ok: boolean; error?: string; field?: JavaExtractedField }>;
  onLoadPageImage?: (documentId: string, pageNumber: number) => Promise<RenderedPageImage | null>;
  onInspectSummaryEvidence?: (fieldCode: string) => Promise<SummaryEvidenceResponse | null>;
  onGenerateAllSummaries?: (force?: boolean) => Promise<boolean>;
  onApplySummaryAction?: (
    fieldCode: string,
    action: SummaryActionType,
    options?: { editedText?: string; reason?: string },
  ) => Promise<{ ok: boolean; error?: string; res?: SummaryActionResponse }>;
}

export function FieldExtractionPreview({
  fields,
  unifiedFields,
  filterMode: controlledFilterMode,
  onFilterModeChange,
  search: controlledSearch,
  onSearchChange,
  documents = [],
  summary,
  onInspectEvidence,
  onConfirmValue,
  onApplyFieldAction,
  onReextractField,
  onLoadPageImage,
  onInspectSummaryEvidence,
  onGenerateAllSummaries,
  onApplySummaryAction,
}: FieldExtractionPreviewProps) {
  const [localFilterMode, setLocalFilterMode] = useState<FilterMode>('all');
  const [localSearch, setLocalSearch] = useState('');
  const filterMode = controlledFilterMode ?? localFilterMode;
  const setFilterMode = onFilterModeChange ?? setLocalFilterMode;
  const search = controlledSearch ?? localSearch;
  const setSearch = onSearchChange ?? setLocalSearch;
  const allScopeFields = unifiedFields && unifiedFields.length > 0 ? unifiedFields : fields;
  const [expandedRows, setExpandedRows] = useState<Record<string, boolean>>({});
  const [modalField, setModalField] = useState<JavaExtractedField | null>(null);
  const [modalCandidates, setModalCandidates] = useState<JavaFieldCandidate[]>([]);
  const [modalSummaryEvidence, setModalSummaryEvidence] = useState<SummaryEvidenceDto | null>(null);
  const [modalResolvedDocIds, setModalResolvedDocIds] = useState<Record<string, string>>({});
  const [modalWarnings, setModalWarnings] = useState<string[]>([]);
  const [resolvedDocId, setResolvedDocId] = useState<string | null>(null);
  const [manualValue, setManualValue] = useState('');
  const [actionReason, setActionReason] = useState('');
  const [modalError, setModalError] = useState<string | null>(null);
  const [copiedSummary, setCopiedSummary] = useState(false);
  const [generatingAll, setGeneratingAll] = useState(false);
  const [saving, setSaving] = useState(false);
  const [reextracting, setReextracting] = useState(false);
  const [loadingEvidence, setLoadingEvidence] = useState(false);
  const [pagePreview, setPagePreview] = useState<RenderedPageImage | null>(null);
  const [loadingPreview, setLoadingPreview] = useState(false);
  const previewUrlRef = useRef<string | null>(null);

  const revokePreview = () => {
    if (previewUrlRef.current) {
      URL.revokeObjectURL(previewUrlRef.current);
      previewUrlRef.current = null;
    }
    setPagePreview(null);
  };

  useEffect(() => {
    return () => {
      if (previewUrlRef.current) {
        URL.revokeObjectURL(previewUrlRef.current);
      }
    };
  }, []);

  const filtered = useMemo(() => {
    return fields.filter((f) => matchesFilter(f, filterMode) && matchesFieldSearch(f, search));
  }, [fields, filterMode, search]);

  const unifiedFilteredCount = useMemo(() => {
    return allScopeFields.filter((f) => matchesFilter(f, filterMode) && matchesFieldSearch(f, search)).length;
  }, [allScopeFields, filterMode, search]);

  const dashboardStats = useMemo(
    () => computeUnifiedDashboardStats(fields, allScopeFields),
    [fields, allScopeFields],
  );

  const effectiveReadinessStatus = useMemo(() => {
    const raw = summary?.status ?? 'UPLOADED';
    if (raw === 'READY_FOR_EXPORT' && dashboardStats.hasPendingReadinessIssues) {
      return 'REVIEW_REQUIRED';
    }
    return raw;
  }, [summary?.status, dashboardStats.hasPendingReadinessIssues]);

  const filterCounts = useMemo(() => {
    const counts: Record<FilterMode, number> = {
      all: allScopeFields.length,
      EXTRACTED: 0,
      CALCULATED: 0,
      GENERATED: 0,
      VALIDATED: 0,
      PENDING_REVIEW: 0,
      CONFIRMED: 0,
      STALE: 0,
      MISSING: 0,
      AMBIGUOUS: 0,
      CONFLICT_PENDING: 0,
      INVALID: 0,
      DISABLED: 0,
    };
    for (const f of allScopeFields) {
      for (const flt of FILTERS) {
        if (flt.id !== 'all' && matchesFilter(f, flt.id)) {
          counts[flt.id] += 1;
        }
      }
    }
    return counts;
  }, [allScopeFields]);

  const loadEvidencePreviewImage = async (
    cands: JavaFieldCandidate[],
    explicitDocId: string | null,
  ) => {
    if (!onLoadPageImage || cands.length === 0) {
      revokePreview();
      return;
    }
    const primary = cands[0];
    const pageNum = primary.evidence?.pageNumber ?? 1;
    const byName = documents.find(
      (d) =>
        primary.evidence?.documentName &&
        d.original_filename.toLowerCase() === primary.evidence.documentName.toLowerCase(),
    );
    const targetDocId = explicitDocId ?? byName?.document_id ?? primary.evidence?.documentId;
    if (!targetDocId) {
      revokePreview();
      return;
    }
    setLoadingPreview(true);
    try {
      const img = await onLoadPageImage(targetDocId, pageNum);
      if (img) {
        if (previewUrlRef.current) {
          URL.revokeObjectURL(previewUrlRef.current);
        }
        previewUrlRef.current = img.objectUrl;
        setPagePreview(img);
      }
    } catch {
      revokePreview();
    } finally {
      setLoadingPreview(false);
    }
  };

  const handleInspect = async (field: JavaExtractedField) => {
    revokePreview();
    setModalError(null);
    setActionReason('');
    setCopiedSummary(false);
    setResolvedDocId(null);
    setModalSummaryEvidence(null);
    setModalResolvedDocIds({});
    setModalField(field);
    setModalCandidates(field.candidates);
    setModalWarnings(field.warnings ?? []);
    setManualValue(field.value ?? field.candidates[0]?.normalizedValue ?? '');
    setLoadingEvidence(true);
    try {
      if (SUMMARY_FIELD_CODES.has(field.fieldCode) && onInspectSummaryEvidence) {
        const sumRes = await onInspectSummaryEvidence(field.fieldCode);
        if (sumRes) {
          setModalField(sumRes.field);
          setModalSummaryEvidence(sumRes.summary_evidence);
          setModalResolvedDocIds(sumRes.resolved_document_ids ?? {});
          setModalWarnings(sumRes.field.warnings ?? sumRes.summary_evidence?.warnings ?? []);
          setManualValue(sumRes.field.value ?? sumRes.summary_evidence?.generatedText ?? '');
        }
      } else {
        const live = await onInspectEvidence(field.fieldCode);
        if (live) {
          setModalCandidates(live.candidates);
          setModalWarnings(live.warnings ?? []);
          setResolvedDocId(live.resolved_document_id ?? null);
          await loadEvidencePreviewImage(live.candidates, live.resolved_document_id ?? null);
        } else {
          await loadEvidencePreviewImage(field.candidates, null);
        }
      }
    } finally {
      setLoadingEvidence(false);
    }
  };

  const handleViewSourceDoc = async (docId: string, pageNum: number) => {
    if (!onLoadPageImage || !docId) return;
    setLoadingPreview(true);
    try {
      const img = await onLoadPageImage(docId, pageNum);
      if (img) {
        if (previewUrlRef.current) {
          URL.revokeObjectURL(previewUrlRef.current);
        }
        previewUrlRef.current = img.objectUrl;
        setPagePreview(img);
      }
    } catch {
      setModalError('Unable to render source document page preview.');
    } finally {
      setLoadingPreview(false);
    }
  };

  const handleSummaryAction = async (
    action: SummaryActionType,
    editedText?: string,
  ) => {
    if (!modalField || !onApplySummaryAction) return;
    setModalError(null);
    setSaving(true);
    try {
      const result = await onApplySummaryAction(modalField.fieldCode, action, {
        editedText,
        reason: actionReason.trim() || undefined,
      });
      if (result.ok && result.res) {
        setModalField(result.res.field);
        setModalSummaryEvidence(result.res.summary_evidence);
        setModalWarnings(result.res.field.warnings ?? []);
        setManualValue(result.res.field.value ?? '');
        if (action === 'CONFIRM') {
          handleCloseModal();
        }
      } else if (!result.ok) {
        setModalError(result.error ?? 'Failed to update summary.');
      }
    } finally {
      setSaving(false);
    }
  };

  const handleCopySummary = async (text: string) => {
    if (!text) return;
    try {
      await navigator.clipboard.writeText(text);
      setCopiedSummary(true);
      setTimeout(() => setCopiedSummary(false), 2000);
    } catch {
      setModalError('Clipboard access unavailable in this browser.');
    }
  };

  const handleGenerateAll = async () => {
    if (!onGenerateAllSummaries) return;
    setGeneratingAll(true);
    try {
      await onGenerateAllSummaries(false);
    } finally {
      setGeneratingAll(false);
    }
  };

  const handleCloseModal = () => {
    revokePreview();
    setModalField(null);
    setModalSummaryEvidence(null);
    setModalError(null);
  };

  const handleAction = async (
    action: FieldActionType,
    options?: { candidateId?: string; manualValue?: string },
  ) => {
    if (!modalField) return;
    setModalError(null);
    if (onApplyFieldAction) {
      setSaving(true);
      try {
        const res = await onApplyFieldAction(modalField.fieldCode, action, {
          candidateId: options?.candidateId,
          manualValue: options?.manualValue,
          reason: actionReason.trim() || undefined,
        });
        if (res.ok) {
          handleCloseModal();
        } else {
          setModalError(res.error ?? 'Failed to apply validation action.');
        }
      } finally {
        setSaving(false);
      }
      return;
    }
    if (onConfirmValue && (options?.manualValue ?? modalField.value)) {
      setSaving(true);
      try {
        const ok = await onConfirmValue(
          modalField.fieldCode,
          options?.manualValue ?? modalField.value ?? '',
        );
        if (ok) {
          handleCloseModal();
        }
      } finally {
        setSaving(false);
      }
    }
  };

  const handleReextract = async () => {
    if (!modalField || !onReextractField) return;
    setModalError(null);
    setReextracting(true);
    try {
      const primaryEv = modalCandidates[0]?.evidence;
      const res = await onReextractField(modalField.fieldCode, {
        documentId: resolvedDocId ?? undefined,
        pageNumber: primaryEv?.pageNumber ?? undefined,
        bbox: primaryEv?.boundingBox ?? undefined,
      });
      if (res.ok && res.field) {
        setModalField(res.field);
        setModalCandidates(res.field.candidates);
        setModalWarnings(res.field.warnings ?? []);
        setManualValue(res.field.value ?? res.field.candidates[0]?.normalizedValue ?? '');
      } else if (!res.ok) {
        setModalError(res.error ?? 'Targeted re-extraction failed.');
      }
    } finally {
      setReextracting(false);
    }
  };

  if (fields.length === 0) {
    return (
      <div className="bg-white border border-slate-200 rounded-xl p-10 text-center text-sm text-slate-600">
        Loading 56-field configuration...
      </div>
    );
  }

  return (
    <section className="space-y-5">
      <div className="bg-white border border-slate-200 rounded-xl p-5 shadow-sm space-y-4">
        <div className="flex flex-wrap items-center justify-between gap-4">
          <div>
            <h2 className="text-lg font-semibold text-slate-900">
              Extracted Data Preview
            </h2>
            <p className="text-sm text-slate-600">
              Base fields: <strong>{dashboardStats.baseCount}</strong> · Guarantor fields:{' '}
              <strong>{dashboardStats.guarantorCount}</strong> · Total fields:{' '}
              <strong>{dashboardStats.total}</strong> · Enabled:{' '}
              <strong>{dashboardStats.enabled}</strong> (Direct:{' '}
              <strong>{dashboardStats.direct}</strong>, Calculated:{' '}
              <strong>{dashboardStats.calculatedTotal}</strong>, Summaries:{' '}
              <strong>{dashboardStats.summariesGenerated}/{dashboardStats.summariesTotal}</strong>) · Disabled:{' '}
              <strong>{dashboardStats.disabled}</strong>
            </p>
          </div>
          <div className="flex flex-wrap items-center gap-2">
            {onGenerateAllSummaries && (
              <button
                type="button"
                disabled={generatingAll}
                onClick={() => void handleGenerateAll()}
                className="rounded-lg border border-indigo-300 bg-indigo-50 px-3 py-1.5 text-xs font-semibold text-indigo-800 hover:bg-indigo-100 disabled:opacity-50"
              >
                {generatingAll ? 'Generating...' : 'Regenerate All Summaries'}
              </button>
            )}
            <span
              className={`rounded-full border px-3 py-1 text-xs font-semibold ${
                effectiveReadinessStatus === 'READY_FOR_EXPORT'
                  ? 'border-emerald-200 bg-emerald-50 text-emerald-800'
                  : effectiveReadinessStatus === 'REVIEW_REQUIRED'
                    ? 'border-amber-200 bg-amber-50 text-amber-800'
                    : 'border-blue-200 bg-blue-50 text-blue-800'
              }`}
            >
              Status: {effectiveReadinessStatus}
            </span>
          </div>
        </div>

        <div className="grid grid-cols-2 sm:grid-cols-4 lg:grid-cols-11 gap-2 text-xs">
          <div className="rounded-lg border border-slate-200 bg-slate-50 px-3 py-2">
            <span className="text-slate-500 block">Total</span>
            <strong className="text-slate-900 text-sm">{dashboardStats.total}</strong>
          </div>
          <div className="rounded-lg border border-slate-200 bg-slate-50 px-3 py-2">
            <span className="text-slate-500 block">Enabled</span>
            <strong className="text-blue-800 text-sm">{dashboardStats.enabled}</strong>
          </div>
          <div className="rounded-lg border border-slate-200 bg-slate-50 px-3 py-2">
            <span className="text-slate-500 block">Disabled</span>
            <strong className="text-slate-600 text-sm">{dashboardStats.disabled}</strong>
          </div>
          <div className="rounded-lg border border-slate-200 bg-slate-50 px-3 py-2">
            <span className="text-slate-500 block">Direct</span>
            <strong className="text-slate-900 text-sm">{dashboardStats.direct}</strong>
          </div>
          <div className="rounded-lg border border-slate-200 bg-slate-50 px-3 py-2">
            <span className="text-slate-500 block">Calculated</span>
            <strong className="text-blue-700 text-sm">{dashboardStats.calculatedPopulated}/{dashboardStats.calculatedTotal}</strong>
          </div>
          <div className="rounded-lg border border-slate-200 bg-slate-50 px-3 py-2">
            <span className="text-slate-500 block">Summaries</span>
            <strong className="text-indigo-700 text-sm">
              {dashboardStats.summariesGenerated}/{dashboardStats.summariesTotal}
            </strong>
          </div>
          <div className="rounded-lg border border-emerald-200 bg-emerald-50/70 px-3 py-2">
            <span className="text-emerald-700 block">Extracted</span>
            <strong className="text-emerald-800 text-sm">{dashboardStats.extracted}</strong>
          </div>
          <div className="rounded-lg border border-slate-200 bg-slate-50 px-3 py-2">
            <span className="text-slate-500 block">Missing</span>
            <strong className="text-slate-700 text-sm">{dashboardStats.missing}</strong>
          </div>
          <div className="rounded-lg border border-amber-200 bg-amber-50/70 px-3 py-2">
            <span className="text-amber-700 block">Ambiguous</span>
            <strong className="text-amber-800 text-sm">{dashboardStats.ambiguous}</strong>
          </div>
          <div className="rounded-lg border border-amber-300 bg-amber-50 px-3 py-2">
            <span className="text-amber-800 block">Conflicts</span>
            <strong className="text-amber-900 text-sm">{dashboardStats.conflicts}</strong>
          </div>
          <div className="rounded-lg border border-red-200 bg-red-50/70 px-3 py-2">
            <span className="text-red-700 block">Invalid</span>
            <strong className="text-red-800 text-sm">{dashboardStats.invalid}</strong>
          </div>
        </div>
        <div className="flex flex-wrap items-center gap-4 text-xs text-slate-600 border-t border-slate-100 pt-2">
          <span>
            Validated: <strong className="text-emerald-700">{dashboardStats.validated}</strong>
          </span>
          <span>
            Confirmed: <strong className="text-blue-700">{dashboardStats.confirmed}</strong>
          </span>
          <span>
            Needs Review: <strong className="text-amber-700">{dashboardStats.needsReview}</strong>
          </span>
          {summary && (
            <>
              <span>
                Corrections Logged: <strong>{summary.corrections_count ?? 0}</strong>
              </span>
              {summary.ocr_duration_ms != null && (
                <span title={`${summary.ocr_duration_ms} ms`}>
                  OCR Time: <strong>{formatDurationMs(summary.ocr_duration_ms)}</strong>
                </span>
              )}
              {summary.validation_duration_ms != null && (
                <span title={`${summary.validation_duration_ms} ms`}>
                  Validation Time: <strong>{formatDurationMs(summary.validation_duration_ms)}</strong>
                </span>
              )}
              {summary.summary_generation_duration_ms != null && (
                <span title={`${summary.summary_generation_duration_ms} ms`}>
                  Summary Time: <strong>{formatDurationMs(summary.summary_generation_duration_ms)}</strong>
                </span>
              )}
              {summary.firm_identity_verified != null && (
                <span>
                  Firm ID: <strong>{summary.firm_identity_verified ? 'Verified' : 'Unverified'}</strong>
                </span>
              )}
              {summary.proprietor_identity_verified != null && (
                <span>
                  Proprietor ID: <strong>{summary.proprietor_identity_verified ? 'Verified' : 'Unverified'}</strong>
                </span>
              )}
            </>
          )}
        </div>
      </div>

      <div className="bg-white border border-slate-200 rounded-xl shadow-sm overflow-hidden">
        <div className="border-b border-slate-200 p-4 bg-slate-50/70 space-y-3">
          <div className="flex flex-wrap items-center gap-2">
            {FILTERS.map((flt) => (
              <button
                key={flt.id}
                type="button"
                onClick={() => setFilterMode(flt.id)}
                className={`rounded-lg px-3 py-1.5 text-xs font-semibold border transition ${
                  filterMode === flt.id
                    ? 'border-blue-700 bg-blue-700 text-white'
                    : 'border-slate-300 bg-white text-slate-700 hover:bg-slate-100'
                }`}
              >
                {flt.label} ({filterCounts[flt.id]})
              </button>
            ))}
          </div>
          <div className="flex flex-wrap items-center justify-between gap-3">
            <input
              type="search"
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              placeholder="Search field code, description, extracted value, or source document..."
              className="w-full sm:w-96 rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-sm text-slate-900 focus:border-blue-600 focus:outline-none"
            />
            <span className="text-xs text-slate-500">
              Showing {unifiedFilteredCount} of {allScopeFields.length} fields (Base: {filtered.length}/{fields.length})
            </span>
          </div>
        </div>

        <div className="overflow-x-auto max-h-[600px] overflow-y-auto">
          <table className="min-w-full divide-y divide-slate-200 text-sm">
            <thead className="sticky top-0 bg-slate-100 text-left text-xs font-semibold uppercase tracking-wider text-slate-700">
              <tr>
                <th className="px-4 py-3">Row #</th>
                <th className="px-4 py-3">Field Code</th>
                <th className="px-4 py-3">Extracted Value</th>
                <th className="px-4 py-3">Source Document</th>
                <th className="px-4 py-3 text-center">Page</th>
                <th className="px-4 py-3 text-center">Confidence</th>
                <th className="px-4 py-3">Field Status</th>
                <th className="px-4 py-3">Verification</th>
                <th className="px-4 py-3 text-right">Evidence</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100 bg-white">
              {filtered.map((field) => {
                const isBlankLocked = !field.enabled || field.status === 'DEFERRED_SUMMARY';
                const displayVal = isBlankLocked ? '' : (field.value ?? '');
                const primaryCand = field.candidates[0];
                const primaryEv = primaryCand?.evidence;
                const pageNum = primaryEv?.pageNumber;
                const conf = field.confidenceScore ?? primaryCand?.confidenceScore ?? primaryEv?.ocrConfidence;
                return (
                  <tr
                    key={field.rowNumber}
                    className={
                      !field.enabled
                        ? 'bg-slate-50/70 text-slate-400'
                        : SUMMARY_FIELD_CODES.has(field.fieldCode)
                          ? summaryRowClass(field.fieldCode)
                          : 'hover:bg-slate-50/80'
                    }
                  >
                    <td className="px-4 py-2.5 font-mono text-xs text-slate-500 whitespace-nowrap">
                      {field.rowNumber}
                    </td>
                    <td className="px-4 py-2.5 whitespace-nowrap">
                      <span className="font-mono text-xs font-semibold text-blue-900 block">
                        {field.fieldCode}
                      </span>
                      <span className="text-[11px] text-slate-500">{field.description}</span>
                    </td>
                    <td className="px-4 py-2.5 font-medium text-slate-900 max-w-md">
                      {displayVal ? (
                        SUMMARY_FIELD_CODES.has(field.fieldCode) && displayVal.length > 140 ? (
                          <div className="space-y-1">
                            <p className="text-xs leading-relaxed text-slate-800 whitespace-pre-wrap">
                              {expandedRows[field.fieldCode] ? displayVal : `${displayVal.slice(0, 140)}...`}
                            </p>
                            <button
                              type="button"
                              onClick={() =>
                                setExpandedRows((prev) => ({
                                  ...prev,
                                  [field.fieldCode]: !prev[field.fieldCode],
                                }))
                              }
                              className="text-[11px] font-semibold text-blue-700 hover:underline"
                            >
                              {expandedRows[field.fieldCode] ? 'Collapse' : 'Expand'}
                            </button>
                          </div>
                        ) : (
                          <span>{displayVal}</span>
                        )
                      ) : (
                        <span className="text-slate-300" aria-label="blank">
                          —
                        </span>
                      )}
                    </td>
                    <td className="px-4 py-2.5 text-xs text-slate-600">
                      {field.sourceDocument ? (
                        <button
                          type="button"
                          onClick={() => void handleInspect(field)}
                          className="text-left text-blue-700 hover:underline font-medium"
                        >
                          {field.sourceDocument}
                        </button>
                      ) : (
                        <span className="text-slate-300">—</span>
                      )}
                    </td>
                    <td className="px-4 py-2.5 text-center font-mono text-xs text-slate-600 whitespace-nowrap">
                      {pageNum ?? <span className="text-slate-300">—</span>}
                    </td>
                    <td className="px-4 py-2.5 text-center font-mono text-xs text-slate-600 whitespace-nowrap">
                      {conf != null ? `${Math.round(conf * 100)}%` : <span className="text-slate-300">—</span>}
                    </td>
                    <td className="px-4 py-2.5 whitespace-nowrap">
                      <span
                        className={`inline-flex items-center rounded-full border px-2.5 py-0.5 text-xs font-medium ${statusBadgeClass(field.status)}`}
                      >
                        {field.status}
                      </span>
                      {field.validationStatus && field.validationStatus !== 'NOT_APPLICABLE' && (
                        <span className="block text-[10px] text-slate-500 mt-0.5 font-mono">
                          Val: {field.validationStatus}
                        </span>
                      )}
                    </td>
                    <td className="px-4 py-2.5 text-xs text-slate-600 whitespace-nowrap">
                      {field.employeeVerificationStatus ?? 'NOT_APPLICABLE'}
                    </td>
                    <td className="px-4 py-2.5 text-right whitespace-nowrap">
                      {SUMMARY_FIELD_CODES.has(field.fieldCode) ? (
                        <div className="inline-flex items-center gap-1.5">
                          {field.status === 'STALE' && onApplySummaryAction && (
                            <button
                              type="button"
                              onClick={() => void handleInspect(field)}
                              className="rounded-md border border-orange-300 bg-orange-50 px-2 py-1 text-[11px] font-semibold text-orange-900 hover:bg-orange-100 transition"
                            >
                              Regenerate
                            </button>
                          )}
                          {field.enabled && !isBlankLocked && (
                            <button
                              type="button"
                              onClick={() => void handleInspect(field)}
                              className="rounded-md border border-blue-200 bg-blue-50 px-2.5 py-1 text-xs font-medium text-blue-800 hover:bg-blue-100 transition"
                            >
                              Review Summary
                            </button>
                          )}
                        </div>
                      ) : field.enabled && !isBlankLocked && (field.candidates.length > 0 || onConfirmValue || onApplyFieldAction) ? (
                        <button
                          type="button"
                          onClick={() => void handleInspect(field)}
                          className="rounded-md border border-blue-200 bg-blue-50 px-2.5 py-1 text-xs font-medium text-blue-800 hover:bg-blue-100 transition"
                        >
                          {field.candidates.length > 0 ? `Inspect (${field.candidates.length})` : 'Review'}
                        </button>
                      ) : (
                        <span className="text-xs text-slate-300">—</span>
                      )}
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      </div>

      {modalField && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4">
          <div className="w-full max-w-3xl rounded-xl bg-white shadow-xl border border-slate-200 overflow-hidden">
            <div className="flex items-center justify-between border-b border-slate-200 px-5 py-4">
              <div>
                <h3 className="text-base font-bold text-slate-900">
                  Source Evidence — <span className="font-mono text-blue-800">{modalField.fieldCode}</span>
                </h3>
                <p className="text-xs text-slate-500">
                  {modalField.description} · Status: <strong>{modalField.status}</strong> · Validation:{' '}
                  <strong>{modalField.validationStatus ?? '—'}</strong> · Verification:{' '}
                  <strong>{modalField.employeeVerificationStatus ?? 'PENDING_REVIEW'}</strong>
                </p>
                {modalField.validationReason && (
                  <p className="text-[11px] text-slate-600 mt-0.5">{modalField.validationReason}</p>
                )}
              </div>
              <div className="flex items-center gap-2">
                {onReextractField && (
                  <button
                    type="button"
                    disabled={reextracting || modalField.fieldCode === "FFADD'"}
                    onClick={() => void handleReextract()}
                    className="rounded-lg border border-blue-300 bg-blue-50 px-3 py-1 text-xs font-semibold text-blue-800 hover:bg-blue-100 disabled:opacity-50"
                  >
                    {reextracting ? 'Re-extracting...' : 'Re-extract Field'}
                  </button>
                )}
                <button
                  type="button"
                  onClick={handleCloseModal}
                  className="rounded-lg border border-slate-300 px-3 py-1 text-xs font-semibold text-slate-700 hover:bg-slate-50"
                >
                  Close
                </button>
              </div>
            </div>
            <div className="max-h-[72vh] overflow-y-auto p-5 space-y-4">
              {(loadingEvidence || loadingPreview) && (
                <p className="text-xs text-slate-500">Loading evidence and rendered page preview...</p>
              )}
              {modalError && (
                <div className="rounded-lg border border-red-300 bg-red-50 p-3 text-xs text-red-900">
                  <strong>Validation Error:</strong> {modalError}
                </div>
              )}
              {modalWarnings.length > 0 && (
                <div className="rounded-lg border border-amber-200 bg-amber-50 p-3 text-xs text-amber-900">
                  <strong>Field Warnings:</strong> {modalWarnings.join('; ')}
                </div>
              )}
              {SUMMARY_FIELD_CODES.has(modalField.fieldCode) && modalSummaryEvidence && (
                <div className={`space-y-3 rounded-lg border p-4 text-xs ${summaryModalCardClass(modalField.fieldCode)}`}>
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <div className="flex flex-wrap items-center gap-2 font-mono text-[11px] text-slate-800">
                      <span>Template: {modalSummaryEvidence.templateVersion}</span>
                      {modalSummaryEvidence.confidenceScore != null && (
                        <span>· Reliability: {Math.round(modalSummaryEvidence.confidenceScore * 100)}%</span>
                      )}
                      {modalSummaryEvidence.dataOrigin && (
                        <span className="rounded bg-white/80 border border-slate-200 px-1.5 py-0.5 text-slate-700">
                          {modalSummaryEvidence.dataOrigin}
                        </span>
                      )}
                      {modalSummaryEvidence.manuallyEdited && (
                        <span className="rounded bg-amber-100 px-1.5 py-0.5 text-amber-900">Manually Edited</span>
                      )}
                      {modalSummaryEvidence.outdated && (
                        <span className="rounded bg-orange-100 border border-orange-300 px-1.5 py-0.5 text-orange-900">
                          Stale — Regenerate Offered
                        </span>
                      )}
                    </div>
                    {modalField.value && (
                      <button
                        type="button"
                        onClick={() => void handleCopySummary(modalField.value ?? '')}
                        className="rounded border border-slate-300 bg-white px-2.5 py-1 text-[11px] font-semibold text-slate-700 hover:bg-slate-50"
                      >
                        {copiedSummary ? 'Copied!' : 'Copy Summary'}
                      </button>
                    )}
                  </div>

                  {modalSummaryEvidence.calculationMethod && (
                    <p className="text-[11px] font-mono text-slate-600">
                      <strong>Calculation Method:</strong> {modalSummaryEvidence.calculationMethod}
                    </p>
                  )}

                  <div>
                    <p className="font-semibold text-slate-800 mb-1">Generated Paragraph</p>
                    <p className="rounded border border-slate-200 bg-white p-3 text-xs leading-relaxed text-slate-900 whitespace-pre-wrap">
                      {modalField.value || 'No summary generated (missing required source facts).'}
                    </p>
                  </div>

                  {modalSummaryEvidence.sourceDocuments.length > 0 && (
                    <div className="flex flex-wrap items-center gap-2">
                      <span className="font-semibold text-slate-700">Source Documents:</span>
                      {modalSummaryEvidence.sourceDocuments.map((docName) => {
                        const docId = modalResolvedDocIds[docName];
                        const pageNum = modalSummaryEvidence.sourcePageNumbers[0] ?? 1;
                        return (
                          <span key={docName} className="inline-flex items-center gap-1.5 rounded border border-slate-200 bg-white px-2 py-1">
                            <span>{docName}</span>
                            {docId && onLoadPageImage && (
                              <button
                                type="button"
                                onClick={() => void handleViewSourceDoc(docId, pageNum)}
                                className="text-[11px] font-semibold text-blue-700 hover:underline"
                              >
                                View Page {pageNum}
                              </button>
                            )}
                          </span>
                        );
                      })}
                      {modalSummaryEvidence.sourcePageNumbers.length > 0 && (
                        <span className="text-slate-500">
                          (Pages: {modalSummaryEvidence.sourcePageNumbers.join(', ')})
                        </span>
                      )}
                    </div>
                  )}

                  {Object.keys(modalSummaryEvidence.supportingFacts).length > 0 && (
                    <div>
                      <p className="font-semibold text-slate-800 mb-1">Extracted Supporting Facts</p>
                      <div className="grid grid-cols-1 sm:grid-cols-2 gap-1.5 rounded border border-slate-200 bg-white p-2.5">
                        {Object.entries(modalSummaryEvidence.supportingFacts).map(([k, v]) => (
                          <div key={k} className="text-[11px]">
                            <strong className="text-slate-700">{k}:</strong>{' '}
                            <span className="text-slate-900">{v}</span>
                          </div>
                        ))}
                      </div>
                    </div>
                  )}

                  {modalSummaryEvidence.rawEvidence.length > 0 && (
                    <div>
                      <p className="font-semibold text-slate-800 mb-1">Original Source Snippets</p>
                      <ul className="max-h-28 overflow-y-auto rounded border border-slate-200 bg-white p-2 space-y-1 font-mono text-[11px] text-slate-600">
                        {modalSummaryEvidence.rawEvidence.map((line, i) => (
                          <li key={i}>{line}</li>
                        ))}
                      </ul>
                    </div>
                  )}
                </div>
              )}
              {pagePreview && (
                <div className="rounded-lg border border-slate-200 bg-slate-100 p-2">
                  <p className="text-[11px] font-semibold text-slate-600 mb-1.5">
                    Rendered Page Preview (Page {modalCandidates[0]?.evidence?.pageNumber ?? 1})
                  </p>
                  <div className="relative inline-block max-w-full overflow-hidden rounded border border-slate-300 bg-white">
                    <img
                      src={pagePreview.objectUrl}
                      alt={`Page ${modalCandidates[0]?.evidence?.pageNumber ?? 1}`}
                      className="max-h-72 w-auto block"
                    />
                    {(() => {
                      const ev = modalCandidates[0]?.evidence;
                      const bbox = ev?.boundingBox;
                      const pw = ev?.pageWidth ?? pagePreview.pageWidth;
                      const ph = ev?.pageHeight ?? pagePreview.pageHeight;
                      if (!bbox || bbox.length !== 4 || !pw || !ph) return null;
                      const left = Math.max(0, Math.min(100, (bbox[0] / pw) * 100));
                      const top = Math.max(0, Math.min(100, (bbox[1] / ph) * 100));
                      const width = Math.max(2, Math.min(100 - left, ((bbox[2] - bbox[0]) / pw) * 100));
                      const height = Math.max(2, Math.min(100 - top, ((bbox[3] - bbox[1]) / ph) * 100));
                      return (
                        <div
                          aria-label="Evidence bounding box"
                          style={{ left: `${left}%`, top: `${top}%`, width: `${width}%`, height: `${height}%` }}
                          className="absolute border-2 border-red-600 bg-red-500/15 pointer-events-none"
                        />
                      );
                    })()}
                  </div>
                </div>
              )}
              {modalCandidates.map((cand) => (
                <div
                  key={cand.candidateId}
                  className="rounded-lg border border-slate-200 bg-slate-50 p-3.5 text-xs space-y-1.5"
                >
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <span className="font-semibold text-slate-900">
                      {cand.evidence?.documentName ?? 'Unknown Document'} · Page{' '}
                      {cand.evidence?.pageNumber ?? '—'}
                    </span>
                    <span className="rounded bg-white border border-slate-200 px-2 py-0.5 font-mono text-slate-700">
                      {cand.entityType} · {cand.validationStatus}
                      {cand.sourcePriority != null ? ` · Pri:${cand.sourcePriority}` : ''}
                      {cand.confidenceScore != null ? ` · Conf:${Math.round(cand.confidenceScore * 100)}%` : ''}
                      {cand.evidence?.identityMatchStatus ? ` · ${cand.evidence.identityMatchStatus}` : ''}
                    </span>
                  </div>
                  <p>
                    <strong>Original:</strong> {cand.originalValue} | <strong>Normalized:</strong>{' '}
                    {cand.normalizedValue}
                  </p>
                  {cand.validationReason && (
                    <p className="text-slate-600">
                      <strong>Validation Note:</strong> {cand.validationReason}
                    </p>
                  )}
                  <p className="text-slate-600">
                    <strong>Supporting Text:</strong>{' '}
                    <code>{cand.evidence?.supportingText ?? '—'}</code>
                  </p>
                  <p className="text-slate-500">
                    Method: {cand.evidence?.extractionMethod ?? '—'}
                    {cand.evidence?.sourceLabel ? ` · Label: ${cand.evidence.sourceLabel}` : ''}
                    {cand.evidence?.sourceTable ? ` · Table: ${cand.evidence.sourceTable}` : ''}
                    {cand.evidence?.sectionHeading ? ` · Section: ${cand.evidence.sectionHeading}` : ''}
                    {cand.evidence?.domPath ? ` · DOM: ${cand.evidence.domPath}` : ''}
                    {cand.evidence?.tableIndex != null ? ` · T${cand.evidence.tableIndex}` : ''}
                    {cand.evidence?.rowIndex != null ? `R${cand.evidence.rowIndex}` : ''}
                    {cand.evidence?.columnIndex != null ? `C${cand.evidence.columnIndex}` : ''}
                    {cand.evidence?.documentHash ? ` · Hash: ${cand.evidence.documentHash.slice(0, 10)}…` : ''}
                    {cand.evidence?.boundingBox ? ` · Region Box: [${cand.evidence.boundingBox.map((n) => Math.round(n)).join(', ')}]` : ''}
                  </p>
                  {(onApplyFieldAction || onConfirmValue) && cand.normalizedValue && (
                    <div className="pt-1">
                      <button
                        type="button"
                        disabled={saving || modalField.fieldCode === "FFADD'"}
                        onClick={() =>
                          void handleAction('SELECT_CANDIDATE', {
                            candidateId: cand.candidateId,
                            manualValue: cand.normalizedValue,
                          })
                        }
                        className="rounded border border-emerald-300 bg-emerald-50 px-2.5 py-1 text-[11px] font-semibold text-emerald-800 hover:bg-emerald-100 disabled:opacity-50"
                      >
                        Select Candidate
                      </button>
                    </div>
                  )}
                </div>
              ))}

              {SUMMARY_FIELD_CODES.has(modalField.fieldCode) && onApplySummaryAction ? (
                <div className="border-t border-slate-200 pt-3 space-y-2">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <label className="block text-xs font-semibold text-slate-700">
                      Summary Verification, Manual Edit &amp; Regeneration
                    </label>
                    <div className="flex items-center gap-2">
                      <button
                        type="button"
                        disabled={saving || modalField.fieldCode === "FFADD'"}
                        onClick={() => void handleSummaryAction('REGENERATE')}
                        className="rounded-lg border border-indigo-300 bg-indigo-50 px-3 py-1 text-xs font-semibold text-indigo-800 hover:bg-indigo-100 disabled:opacity-50"
                      >
                        Regenerate Summary
                      </button>
                      {modalField.value && (
                        <button
                          type="button"
                          disabled={saving || modalField.fieldCode === "FFADD'"}
                          onClick={() => void handleSummaryAction('CONFIRM')}
                          className="rounded-lg border border-emerald-600 bg-emerald-600 px-3 py-1 text-xs font-semibold text-white hover:bg-emerald-700 disabled:opacity-50"
                        >
                          Confirm Summary
                        </button>
                      )}
                    </div>
                  </div>
                  <textarea
                    rows={4}
                    value={manualValue}
                    onChange={(e) => setManualValue(e.target.value)}
                    placeholder="Edit generated summary paragraph..."
                    className="w-full rounded-lg border border-slate-300 px-3 py-2 text-xs text-slate-900 focus:border-blue-600 focus:outline-none"
                  />
                  <div className="flex flex-wrap items-center gap-2">
                    <input
                      type="text"
                      value={actionReason}
                      onChange={(e) => setActionReason(e.target.value)}
                      placeholder="Optional edit / confirmation reason..."
                      className="flex-1 rounded-lg border border-slate-300 px-3 py-1.5 text-xs text-slate-900 focus:border-blue-600 focus:outline-none"
                    />
                    <button
                      type="button"
                      disabled={saving || modalField.fieldCode === "FFADD'"}
                      onClick={() => void handleSummaryAction('EDIT', manualValue)}
                      className="rounded-lg bg-blue-700 px-4 py-1.5 text-xs font-semibold text-white hover:bg-blue-800 disabled:opacity-50"
                    >
                      {saving ? 'Saving...' : 'Save Edited Summary'}
                    </button>
                  </div>
                </div>
              ) : (onApplyFieldAction || onConfirmValue) && (
                <div className="border-t border-slate-200 pt-3 space-y-2">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <label className="block text-xs font-semibold text-slate-700">
                      Employee Verification &amp; Correction
                    </label>
                    <div className="flex items-center gap-2">
                      {onApplyFieldAction && modalField.value && (
                        <button
                          type="button"
                          disabled={saving || modalField.fieldCode === "FFADD'"}
                          onClick={() => void handleAction('CONFIRM')}
                          className="rounded-lg border border-emerald-600 bg-emerald-600 px-3 py-1 text-xs font-semibold text-white hover:bg-emerald-700 disabled:opacity-50"
                        >
                          Confirm Current
                        </button>
                      )}
                      {onApplyFieldAction && (
                        <button
                          type="button"
                          disabled={saving || modalField.fieldCode === "FFADD'"}
                          onClick={() => void handleAction('REJECT')}
                          className="rounded-lg border border-red-300 bg-red-50 px-3 py-1 text-xs font-semibold text-red-800 hover:bg-red-100 disabled:opacity-50"
                        >
                          Reject / Clear
                        </button>
                      )}
                    </div>
                  </div>
                  <div className="grid grid-cols-1 sm:grid-cols-2 gap-2">
                    <input
                      type="text"
                      value={manualValue}
                      onChange={(e) => setManualValue(e.target.value)}
                      placeholder="Enter verified / corrected value..."
                      className="rounded-lg border border-slate-300 px-3 py-1.5 text-xs text-slate-900 focus:border-blue-600 focus:outline-none"
                    />
                    <input
                      type="text"
                      value={actionReason}
                      onChange={(e) => setActionReason(e.target.value)}
                      placeholder="Optional correction reason..."
                      className="rounded-lg border border-slate-300 px-3 py-1.5 text-xs text-slate-900 focus:border-blue-600 focus:outline-none"
                    />
                  </div>
                  <div className="flex justify-end">
                    <button
                      type="button"
                      disabled={saving || modalField.fieldCode === "FFADD'"}
                      onClick={() => void handleAction('MANUAL_CORRECT', { manualValue })}
                      className="rounded-lg bg-blue-700 px-4 py-1.5 text-xs font-semibold text-white hover:bg-blue-800 disabled:opacity-50"
                    >
                      {saving ? 'Saving...' : 'Save Manual Correction'}
                    </button>
                  </div>
                </div>
              )}
            </div>
          </div>
        </div>
      )}
    </section>
  );
}
