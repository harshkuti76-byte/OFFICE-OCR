import { useCallback, useEffect, useState } from 'react';
import { apiClient } from '../services/api';
import type { DocumentMetadata, FieldActionType, GuarantorsResponse, JavaExtractedField } from '../types/api';
import { isGuarantorActive, matchesFieldFilter, matchesFieldSearch, type FilterMode } from '../utils/fieldFiltering';

interface GuarantorSectionsProps {
  sessionId: string;
  accessToken: string;
  documents: DocumentMetadata[];
  refreshToken: string;
  filterMode?: FilterMode;
  search?: string;
  onDataLoaded?: (data: GuarantorsResponse) => void;
  onFieldUpdated?: () => Promise<void> | void;
}

function maskSensitiveDisplay(fieldCode: string, value: string | null, revealed: boolean): string {
  if (!value) return '';
  if (revealed) return value;
  if (fieldCode.endsWith("PAN'") && value.length >= 10) {
    return `${value.slice(0, 2)}******${value.slice(-2)}`;
  }
  if (fieldCode.endsWith("ADHAR'")) {
    const digits = value.replace(/\D/g, '');
    if (digits.length === 12) return `XXXX XXXX ${digits.slice(8)}`;
  }
  return value;
}

function badgeClass(status: string): string {
  switch (status) {
    case 'EXTRACTED':
    case 'CONFIRMED':
    case 'APPROVED':
      return 'bg-emerald-50 border-emerald-200 text-emerald-800';
    case 'CONFLICT_PENDING':
    case 'REVIEW_REQUIRED':
      return 'bg-amber-50 border-amber-200 text-amber-800';
    case 'INVALID':
      return 'bg-red-50 border-red-200 text-red-800';
    default:
      return 'bg-slate-50 border-slate-200 text-slate-600';
  }
}

export function GuarantorSections({
  sessionId,
  accessToken,
  documents,
  refreshToken,
  filterMode = 'all',
  search = '',
  onDataLoaded,
  onFieldUpdated,
}: GuarantorSectionsProps) {
  const [data, setData] = useState<GuarantorsResponse | null>(null);
  const [openSections, setOpenSections] = useState<Record<number, boolean>>({ 1: true, 2: true, 3: false });
  const [revealedKeys, setRevealedKeys] = useState<Record<string, boolean>>({});
  const [modalField, setModalField] = useState<JavaExtractedField | null>(null);
  const [manualValue, setManualValue] = useState('');
  const [reason, setReason] = useState('');
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const [previewUrl, setPreviewUrl] = useState<string | null>(null);
  const [previewLabel, setPreviewLabel] = useState<string | null>(null);
  const [loadingPreview, setLoadingPreview] = useState(false);

  const loadGuarantors = useCallback(async () => {
    try {
      const res = await apiClient.getGuarantors(sessionId, accessToken);
      setData(res);
      if (onDataLoaded) {
        onDataLoaded(res);
      }
    } catch {
      // Keep UI quiet if session hasn't initialized guarantor state yet
    }
  }, [sessionId, accessToken, onDataLoaded]);

  useEffect(() => {
    void loadGuarantors();
  }, [loadGuarantors, refreshToken]);

  const handleAssign = async (documentId: string, gNum: number) => {
    setErrorMsg(null);
    try {
      await apiClient.assignGuarantorDocument(sessionId, accessToken, documentId, gNum);
      await loadGuarantors();
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : 'Failed to assign guarantor document.');
    }
  };

  const openReviewModal = (field: JavaExtractedField) => {
    setErrorMsg(null);
    setReason('');
    setPreviewUrl(null);
    setPreviewLabel(null);
    setModalField(field);
    setManualValue(field.value ?? '');
  };

  const handleViewSource = async (docName?: string | null, pageNum?: number | null) => {
    if (!docName) return;
    const matched = documents.find((d) => d.original_filename.toLowerCase() === docName.toLowerCase());
    if (!matched) {
      setErrorMsg(`Source document '${docName}' is not available for image preview.`);
      return;
    }
    setLoadingPreview(true);
    setErrorMsg(null);
    try {
      const rendered = await apiClient.fetchDocumentPageImage(sessionId, accessToken, matched.document_id, pageNum ?? 1, 1.5);
      setPreviewUrl(rendered.objectUrl);
      setPreviewLabel(`${docName}${pageNum != null ? ` · Page ${pageNum}` : ''}`);
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : 'Failed to load source document preview.');
    } finally {
      setLoadingPreview(false);
    }
  };

  const handleAction = async (action: FieldActionType, candidateId?: string, overrideVal?: string) => {
    if (!modalField) return;
    setSaving(true);
    setErrorMsg(null);
    try {
      await apiClient.applyGuarantorFieldAction(sessionId, accessToken, {
        fieldCode: modalField.fieldCode,
        action,
        candidateId,
        manualValue: overrideVal ?? manualValue,
        reason: reason || undefined,
      });
      await loadGuarantors();
      if (onFieldUpdated) {
        await onFieldUpdated();
      }
      // The server has already persisted the correction and removed its conflict;
      // close the review dialog so the refreshed row is the single source of truth.
      setModalField(null);
      setManualValue('');
      setPreviewUrl(null);
      setPreviewLabel(null);
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : 'Action failed.');
    } finally {
      setSaving(false);
    }
  };

  if (!data) return null;

  const sections: Array<{ num: number; title: string; fields: JavaExtractedField[] }> = [
    { num: 1, title: 'GUARANTOR 1', fields: data.g1_fields ?? [] },
    { num: 2, title: 'GUARANTOR 2', fields: data.g2_fields ?? [] },
    { num: 3, title: 'GUARANTOR 3', fields: data.g3_fields ?? [] },
  ];

  return (
    <section className="space-y-4 pt-2">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div>
          <h3 className="text-base font-bold text-slate-900">
            Guarantor Extractions (G1, G2, G3 — {data.total_fields} Fields)
          </h3>
          <p className="text-xs text-slate-500">
            Strictly isolated per guarantor. Sensitive PAN and Aadhaar numbers are masked by default.
          </p>
        </div>
      </div>

      {data.unassigned_documents.length > 0 && (
        <div className="rounded-xl border border-amber-300 bg-amber-50 p-4 space-y-2 text-xs text-amber-900">
          <p className="font-semibold">
            Unassigned / Ambiguous Guarantor Documents — Please Select Guarantor:
          </p>
          {data.unassigned_documents.map((docId) => {
            const doc = documents.find((d) => d.document_id === docId);
            return (
              <div key={docId} className="flex flex-wrap items-center justify-between gap-2 bg-white border border-amber-200 rounded-lg px-3 py-2">
                <span className="font-mono font-medium">{doc?.original_filename ?? docId}</span>
                <div className="flex items-center gap-1.5">
                  {[1, 2, 3].map((n) => (
                    <button
                      key={n}
                      type="button"
                      onClick={() => void handleAssign(docId, n)}
                      className="rounded border border-blue-300 bg-blue-50 px-2.5 py-1 text-[11px] font-semibold text-blue-800 hover:bg-blue-100"
                    >
                      Assign G{n}
                    </button>
                  ))}
                </div>
              </div>
            );
          })}
        </div>
      )}

      {sections.map((sec) => {
        const isFiltering = filterMode !== 'all' || search.trim().length > 0;
        const active = isGuarantorActive(sec.fields);
        const visibleFields = isFiltering
          ? sec.fields.filter((f) => matchesFieldFilter(f, filterMode) && matchesFieldSearch(f, search))
          : sec.fields;
        // During active global filtering/search, hide inactive guarantors or sections with 0 matches, and auto-expand sections that have matches
        if (isFiltering && (!active || visibleFields.length === 0)) {
          return null;
        }
        const isOpen = isFiltering ? true : Boolean(openSections[sec.num]);
        const extractedCount = sec.fields.filter((f) => f.value && f.value.trim().length > 0).length;
        return (
          <div key={sec.num} className="bg-white border border-slate-200 rounded-xl shadow-sm overflow-hidden">
            <button
              type="button"
              onClick={() => setOpenSections((prev) => ({ ...prev, [sec.num]: !prev[sec.num] }))}
              className="w-full flex items-center justify-between px-5 py-3.5 bg-slate-50 hover:bg-slate-100 transition text-left"
            >
              <div className="flex items-center gap-3">
                <span className="text-sm font-bold text-blue-900">{sec.title}</span>
                <span className="rounded-full bg-blue-100 px-2.5 py-0.5 text-xs font-semibold text-blue-800">
                  {extractedCount}/{sec.fields.length} Populated
                </span>
                {isFiltering && (
                  <span className="rounded-full bg-amber-100 px-2.5 py-0.5 text-xs font-semibold text-amber-900">
                    {visibleFields.length} Matching
                  </span>
                )}
              </div>
              <span className="text-xs font-semibold text-slate-600">
                {isOpen ? 'Collapse ▲' : 'Expand ▼'}
              </span>
            </button>

            {isOpen && (
              <div className="overflow-x-auto">
                <table className="min-w-full divide-y divide-slate-200 text-sm">
                  <thead className="bg-slate-100 text-left text-xs font-semibold uppercase tracking-wider text-slate-700">
                    <tr>
                      <th className="px-4 py-2.5">Row #</th>
                      <th className="px-4 py-2.5">Field Code</th>
                      <th className="px-4 py-2.5">Extracted Value</th>
                      <th className="px-4 py-2.5">Source Document</th>
                      <th className="px-4 py-2.5 text-center">Page</th>
                      <th className="px-4 py-2.5 text-center">Confidence</th>
                      <th className="px-4 py-2.5">Field Status</th>
                      <th className="px-4 py-2.5">Verification</th>
                      <th className="px-4 py-2.5 text-right">Evidence</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-slate-100 bg-white">
                    {visibleFields.map((field) => {
                      const sensitive = field.fieldCode.endsWith("PAN'") || field.fieldCode.endsWith("ADHAR'");
                      const revealed = Boolean(revealedKeys[field.fieldCode]);
                      const displayVal = maskSensitiveDisplay(field.fieldCode, field.value, revealed);
                      const primaryEv = field.candidates[0]?.evidence;
                      const isAccepted = Boolean(field.value && field.value.trim().length > 0) && field.validationStatus !== 'INVALID';
                      const conf = isAccepted ? (field.confidenceScore ?? field.candidates[0]?.confidenceScore) : null;
                      return (
                        <tr key={field.fieldCode} className="hover:bg-slate-50/80">
                          <td className="px-4 py-2 font-mono text-xs text-slate-500">{field.rowNumber}</td>
                          <td className="px-4 py-2 whitespace-nowrap">
                            <span className="font-mono text-xs font-semibold text-blue-900 block">
                              {field.fieldCode}
                            </span>
                            <span className="text-[11px] text-slate-500">{field.description}</span>
                          </td>
                          <td className="px-4 py-2 text-xs text-slate-900 max-w-md whitespace-pre-wrap">
                            {displayVal ? (
                              <span className="inline-flex items-start gap-2">
                                <span>{displayVal}</span>
                                {sensitive && (
                                  <button
                                    type="button"
                                    onClick={() =>
                                      setRevealedKeys((prev) => ({
                                        ...prev,
                                        [field.fieldCode]: !prev[field.fieldCode],
                                      }))
                                    }
                                    className="text-[10px] font-semibold text-blue-700 underline shrink-0"
                                  >
                                    {revealed ? 'Hide' : 'Show'}
                                  </button>
                                )}
                              </span>
                            ) : (
                              <span className="text-slate-300">—</span>
                            )}
                          </td>
                          <td className="px-4 py-2 text-xs text-slate-600">
                            {field.sourceDocument ?? <span className="text-slate-300">—</span>}
                          </td>
                          <td className="px-4 py-2 text-center font-mono text-xs text-slate-600">
                            {primaryEv?.pageNumber ?? <span className="text-slate-300">—</span>}
                          </td>
                          <td className="px-4 py-2 text-center font-mono text-xs text-slate-600">
                            {conf != null ? `${Math.round(conf * 100)}%` : <span className="text-slate-300">—</span>}
                          </td>
                          <td className="px-4 py-2 whitespace-nowrap">
                            <button
                              type="button"
                              onClick={() => openReviewModal(field)}
                              title="Click to review or resolve this field"
                              className={`inline-flex items-center rounded-full border px-2 py-0.5 text-[11px] font-medium cursor-pointer hover:opacity-80 transition ${badgeClass(field.status)}`}
                            >
                              {field.status}
                            </button>
                          </td>
                          <td className="px-4 py-2 text-xs text-slate-600 whitespace-nowrap">
                            {field.employeeVerificationStatus ?? 'PENDING_REVIEW'}
                          </td>
                          <td className="px-4 py-2 text-right whitespace-nowrap">
                            <button
                              type="button"
                              onClick={() => openReviewModal(field)}
                              className="rounded-md border border-blue-200 bg-blue-50 px-2.5 py-1 text-xs font-medium text-blue-800 hover:bg-blue-100"
                            >
                              {field.candidates.length > 0 ? `Review (${field.candidates.length})` : 'Review'}
                            </button>
                          </td>
                        </tr>
                      );
                    })}
                  </tbody>
                </table>
              </div>
            )}
          </div>
        );
      })}

      {modalField && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4">
          <div className="w-full max-w-2xl rounded-xl bg-white shadow-xl border border-slate-200 overflow-hidden">
            <div className="flex items-center justify-between border-b border-slate-200 px-5 py-4">
              <div>
                <h4 className="text-sm font-bold text-slate-900">
                  Guarantor Field Review — <span className="font-mono text-blue-800">{modalField.fieldCode}</span>
                </h4>
                <p className="text-xs text-slate-500">
                  {modalField.description} · Status: <strong>{modalField.status}</strong> · Verification: <strong>{modalField.employeeVerificationStatus ?? 'PENDING_REVIEW'}</strong>
                </p>
              </div>
              <button
                type="button"
                onClick={() => setModalField(null)}
                className="rounded-lg border border-slate-300 px-3 py-1 text-xs font-medium text-slate-700 hover:bg-slate-50"
              >
                Close
              </button>
            </div>
            <div className="p-5 space-y-4 max-h-[70vh] overflow-y-auto text-xs">
              {errorMsg && (
                <div className="rounded-lg border border-red-200 bg-red-50 p-2.5 text-red-800">
                  {errorMsg}
                </div>
              )}
              {modalField.warnings && modalField.warnings.length > 0 && (
                <div className="rounded-lg border border-amber-200 bg-amber-50 p-2.5 text-amber-900">
                  <strong>Warnings:</strong> {modalField.warnings.join('; ')}
                </div>
              )}

              {modalField.candidates.length > 0 && (
                <div className="space-y-2">
                  <p className="font-semibold text-slate-800">Extracted Candidates &amp; Evidence</p>
                  {modalField.candidates.map((cand) => (
                    <div key={cand.candidateId} className="rounded-lg border border-slate-200 bg-slate-50 p-3 space-y-1">
                      <div className="flex items-center justify-between gap-2">
                        <span className="font-semibold text-slate-900">
                          {cand.evidence?.documentName ?? 'Unknown'}
                          {cand.evidence?.pageNumber != null ? ` · Page ${cand.evidence.pageNumber}` : ''}
                        </span>
                        <span className="font-mono text-[11px] text-slate-600">
                          {cand.validationStatus} · Pri:{cand.sourcePriority ?? '—'}
                        </span>
                      </div>
                      <p><strong>Value:</strong> {maskSensitiveDisplay(modalField.fieldCode, cand.normalizedValue, Boolean(revealedKeys[modalField.fieldCode]))}</p>
                      <p className="text-slate-600 font-mono text-[11px]">
                        {cand.evidence?.supportingText ?? '—'}
                        {cand.evidence?.sectionHeading ? ` [Section: ${cand.evidence.sectionHeading}]` : ''}
                        {cand.evidence?.domPath ? ` [DOM: ${cand.evidence.domPath}]` : ''}
                      </p>
                      <div className="flex flex-wrap items-center gap-2 pt-1">
                        <button
                          type="button"
                          disabled={saving}
                          onClick={() => void handleAction('SELECT_CANDIDATE', cand.candidateId, cand.normalizedValue)}
                          className="rounded border border-emerald-300 bg-emerald-50 px-2.5 py-1 text-[11px] font-semibold text-emerald-800 hover:bg-emerald-100"
                        >
                          Select Candidate
                        </button>
                        {cand.evidence?.documentName && (
                          <button
                            type="button"
                            disabled={loadingPreview}
                            onClick={() => void handleViewSource(cand.evidence?.documentName, cand.evidence?.pageNumber)}
                            className="rounded border border-blue-200 bg-white px-2.5 py-1 text-[11px] font-semibold text-blue-800 hover:bg-blue-50"
                          >
                            {loadingPreview ? 'Loading Preview...' : 'View Source'}
                          </button>
                        )}
                      </div>
                    </div>
                  ))}
                  {previewUrl && (
                    <div className="rounded-lg border border-slate-300 bg-slate-100 p-2 space-y-1.5">
                      <div className="flex items-center justify-between text-[11px] font-semibold text-slate-700">
                        <span>Source Preview: {previewLabel}</span>
                        <button type="button" onClick={() => setPreviewUrl(null)} className="text-blue-700 underline">
                          Hide Preview
                        </button>
                      </div>
                      <img src={previewUrl} alt={previewLabel ?? 'Source Preview'} className="max-h-72 w-auto mx-auto rounded border border-slate-200 bg-white" />
                    </div>
                  )}
                </div>
              )}

              <div className="border-t border-slate-200 pt-3 space-y-2">
                <p className="font-semibold text-slate-800">Employee Verification &amp; Manual Correction</p>
                <p className="text-[11px] text-slate-500">
                  Confirmed or manually corrected values are protected and will not be overwritten on reprocess.
                </p>
                <textarea
                  rows={2}
                  value={manualValue}
                  onChange={(e) => setManualValue(e.target.value)}
                  placeholder="Enter verified value..."
                  className="w-full rounded-lg border border-slate-300 px-3 py-1.5 text-xs focus:border-blue-600 focus:outline-none"
                />
                <input
                  type="text"
                  value={reason}
                  onChange={(e) => setReason(e.target.value)}
                  placeholder="Optional reason..."
                  className="w-full rounded-lg border border-slate-300 px-3 py-1.5 text-xs focus:border-blue-600 focus:outline-none"
                />
                <div className="flex flex-wrap items-center justify-end gap-2">
                  {modalField.value && (
                    <button
                      type="button"
                      disabled={saving}
                      onClick={() => void handleAction('CONFIRM')}
                      className="rounded-lg bg-emerald-600 px-3.5 py-1.5 text-xs font-semibold text-white hover:bg-emerald-700 disabled:opacity-50"
                    >
                      Confirm Current
                    </button>
                  )}
                  <button
                    type="button"
                    disabled={saving}
                    onClick={() => void handleAction('MANUAL_CORRECT')}
                    className="rounded-lg bg-blue-700 px-3.5 py-1.5 text-xs font-semibold text-white hover:bg-blue-800 disabled:opacity-50"
                  >
                    {saving ? 'Saving...' : 'Save Correction'}
                  </button>
                </div>
              </div>
            </div>
          </div>
        </div>
      )}
    </section>
  );
}

