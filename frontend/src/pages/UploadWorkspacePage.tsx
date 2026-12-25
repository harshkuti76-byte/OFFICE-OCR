import { useCallback, useMemo, useState } from 'react';
import { DocumentUploadArea } from '../components/DocumentUploadArea';
import { FieldExtractionPreview } from '../components/FieldExtractionPreview';
import { FieldRegistryPreview } from '../components/FieldRegistryPreview';
import { GuarantorSections } from '../components/GuarantorSections';
import { WorkflowStepper } from '../components/WorkflowStepper';
import { useProcessingSession } from '../hooks/useProcessingSession';
import { apiClient } from '../services/api';
import type { GuarantorsResponse } from '../types/api';
import { buildUnifiedFieldCollection, computeUnifiedDashboardStats, type FilterMode } from '../utils/fieldFiltering';

export function UploadWorkspacePage() {
  const {
    health,
    session,
    documents,
    fields,
    extractedFields,
    extractionSummary,
    validation,
    initializing,
    uploading,
    processing,
    uploadProgress,
    processingProgress,
    processingStage,
    feedback,
    clearFeedback,
    refreshSession,
    uploadFiles,
    removeDocument,
    clearAllDocuments,
    processAll,
    startNewProcessing,
    inspectFieldEvidence,
    confirmFieldValue,
    applyFieldAction,
    reextractField,
    loadDocumentPageImage,
    inspectSummaryEvidence,
    generateAllSummaries,
    applySummaryAction,
  } = useProcessingSession();

  const [activeTab, setActiveTab] = useState<'upload' | 'extraction' | 'registry'>('upload');
  const [exporting, setExporting] = useState<'xlsx-draft' | 'txt-draft' | null>(null);
  const [filterMode, setFilterMode] = useState<FilterMode>('all');
  const [search, setSearch] = useState('');
  const [guarantorData, setGuarantorData] = useState<GuarantorsResponse | null>(null);
  const [showAbout, setShowAbout] = useState(false);

  const downloadDraft = async (format: 'xlsx' | 'txt') => {
    if (!session || exporting) return;
    setExporting(`${format}-draft`);
    try {
      const result = await apiClient.downloadExport(session.session_id, session.access_token, format, true);
      const url = URL.createObjectURL(result.blob);
      const anchor = document.createElement('a');
      anchor.href = url;
      anchor.download = result.filename;
      document.body.appendChild(anchor);
      anchor.click();
      anchor.remove();
      URL.revokeObjectURL(url);
    } catch (error) {
      window.alert(error instanceof Error ? error.message : 'Draft export failed');
    } finally {
      setExporting(null);
    }
  };

  const handleGuarantorsLoaded = useCallback((res: GuarantorsResponse) => {
    setGuarantorData(res);
  }, []);

  const unifiedFields = useMemo(() => {
    const groups = guarantorData
      ? [
        { num: 1, fields: guarantorData.g1_fields ?? [] },
        { num: 2, fields: guarantorData.g2_fields ?? [] },
        { num: 3, fields: guarantorData.g3_fields ?? [] },
      ]
      : [];
    return buildUnifiedFieldCollection(session?.session_id ?? '', extractedFields, groups).map((e) => e.field);
  }, [session?.session_id, extractedFields, guarantorData]);

  const unifiedStats = useMemo(
    () => computeUnifiedDashboardStats(extractedFields, unifiedFields),
    [extractedFields, unifiedFields],
  );

  return (
    <div className="min-h-screen flex flex-col bg-slate-50 text-slate-900">
      <header className="bg-white border-b border-slate-200 shadow-sm">
        <div className="mx-auto max-w-6xl px-4 sm:px-6 py-3.5 flex flex-wrap items-center justify-between gap-4">
          <div className="flex items-center gap-3">
            <img
              src="./office-ocr-icon.png"
              alt="Office OCR"
              className="h-10 w-10 object-contain shrink-0"
            />
            <div>
              <h1 className="text-xl font-bold text-emerald-900 tracking-tight leading-tight">
                Office OCR
              </h1>
              <p className="text-xs text-slate-600 mt-0.5">
                Document Extraction &amp; Data Capture
              </p>
            </div>
          </div>

          <div className="flex flex-wrap items-center gap-2 text-xs">
            <span className={`rounded-full border px-3 py-1 font-medium ${health?.offline_only ? 'border-emerald-200 bg-emerald-50 text-emerald-800' : 'border-amber-200 bg-amber-50 text-amber-800'}`}>
              {health?.offline_only ? 'Connected (Offline)' : 'Connecting...'}
            </span>
            {session && (
              <span
                title={session.session_id}
                className="rounded-full border border-blue-200 bg-blue-50 px-3 py-1 font-mono font-medium text-blue-800"
              >
                Session: {session.session_id.slice(0, 8)}
              </span>
            )}
            <button
              type="button"
              onClick={() => setShowAbout(true)}
              className="rounded-lg border border-slate-300 bg-white px-2.5 py-1 font-medium text-slate-700 hover:bg-slate-50"
            >
              About
            </button>
          </div>
        </div>
      </header>

      <main className="mx-auto w-full max-w-6xl flex-1 px-4 sm:px-6 py-6 space-y-6">
        <WorkflowStepper />

        <div className="flex items-center gap-2 border-b border-slate-200">
          <button
            type="button"
            onClick={() => setActiveTab('upload')}
            className={`px-4 py-2.5 text-sm font-semibold border-b-2 transition ${activeTab === 'upload'
              ? 'border-blue-700 text-blue-800'
              : 'border-transparent text-slate-600 hover:text-slate-900'
              }`}
          >
            Document Upload ({documents.length})
          </button>
          <button
            type="button"
            onClick={() => setActiveTab('extraction')}
            className={`px-4 py-2.5 text-sm font-semibold border-b-2 transition ${activeTab === 'extraction'
              ? 'border-blue-700 text-blue-800'
              : 'border-transparent text-slate-600 hover:text-slate-900'
              }`}
          >
            Extraction Preview ({unifiedStats.enabled > 0 ? `${unifiedStats.populatedEnabled}/${unifiedStats.enabled}` : `${unifiedStats.total} Fields`})
          </button>
          <button
            type="button"
            onClick={() => setActiveTab('registry')}
            className={`px-4 py-2.5 text-sm font-semibold border-b-2 transition ${activeTab === 'registry'
              ? 'border-blue-700 text-blue-800'
              : 'border-transparent text-slate-600 hover:text-slate-900'
              }`}
          >
            Field Registry ({fields.length} Fields)
          </button>
        </div>

        {initializing ? (
          <div className="bg-white border border-slate-200 rounded-xl p-10 text-center text-sm text-slate-600">
            Initializing local processing session and loading 56-field registry...
          </div>
        ) : activeTab === 'upload' ? (
          <DocumentUploadArea
            documents={documents}
            uploading={uploading}
            processing={processing}
            uploadProgress={uploadProgress}
            processingProgress={processingProgress}
            processingStage={processingStage}
            feedback={feedback}
            onDismissFeedback={clearFeedback}
            onUploadFiles={uploadFiles}
            onRemoveDocument={removeDocument}
            onClearAll={clearAllDocuments}
            onProcessAll={async () => {
              await processAll();
            }}
            onNewProcessing={startNewProcessing}
          />
        ) : activeTab === 'extraction' ? (
          <div className="space-y-6">
            {session && (
              <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-slate-200 bg-white px-4 py-3 shadow-sm">
                <div>
                  <p className="text-sm font-semibold text-slate-800">Draft Export</p>
                  <p className="text-xs text-slate-500">Download draft Excel (.xlsx) or Notepad (.txt) snapshot with original field codes.</p>
                </div>
                <div className="flex flex-wrap gap-2">
                  <button
                    type="button"
                    disabled={Boolean(exporting)}
                    onClick={() => void downloadDraft('xlsx')}
                    className="rounded-lg border border-amber-300 bg-amber-50 px-3 py-2 text-xs font-semibold text-amber-900 hover:bg-amber-100 disabled:cursor-not-allowed disabled:opacity-50"
                  >
                    {exporting === 'xlsx-draft' ? 'Preparing Draft…' : 'Draft Excel'}
                  </button>
                  <button
                    type="button"
                    disabled={Boolean(exporting)}
                    onClick={() => void downloadDraft('txt')}
                    className="rounded-lg border border-amber-300 bg-amber-50 px-3 py-2 text-xs font-semibold text-amber-900 hover:bg-amber-100 disabled:cursor-not-allowed disabled:opacity-50"
                  >
                    {exporting === 'txt-draft' ? 'Preparing Draft…' : 'Draft TXT'}
                  </button>
                </div>
              </div>
            )}
            <FieldExtractionPreview
              fields={extractedFields}
              unifiedFields={unifiedFields}
              filterMode={filterMode}
              onFilterModeChange={setFilterMode}
              search={search}
              onSearchChange={setSearch}
              documents={documents}
              summary={extractionSummary}
              onInspectEvidence={inspectFieldEvidence}
              onConfirmValue={confirmFieldValue}
              onApplyFieldAction={applyFieldAction}
              onReextractField={reextractField}
              onLoadPageImage={loadDocumentPageImage}
              onInspectSummaryEvidence={inspectSummaryEvidence}
              onGenerateAllSummaries={generateAllSummaries}
              onApplySummaryAction={applySummaryAction}
            />
            {session && (
              <GuarantorSections
                sessionId={session.session_id}
                accessToken={session.access_token}
                documents={documents}
                refreshToken={`${documents.length}-${extractionSummary?.ocr_duration_ms ?? 0}-${processingStage}`}
                filterMode={filterMode}
                search={search}
                onDataLoaded={handleGuarantorsLoaded}
                onFieldUpdated={refreshSession}
              />
            )}
          </div>
        ) : (
          <FieldRegistryPreview
            fields={fields}
            extractedFields={session?.extracted_fields ?? {}}
            validation={validation}
          />
        )}
      </main>

      {showAbout && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4">
          <div className="w-full max-w-md rounded-xl bg-white border border-slate-200 shadow-xl p-6 text-center space-y-3">
            <img src="./office-ocr-logo.png" alt="Office OCR" className="mx-auto h-32 object-contain" />
            <h3 className="text-lg font-bold text-emerald-900">Office OCR</h3>
            <p className="text-xs text-slate-600">Document Extraction &amp; Data Capture</p>
            <p className="text-xs font-mono text-slate-500">Version {window.officeOcr?.appVersion ?? '2.0.0'} · Standalone Offline Desktop Software</p>
            <button
              type="button"
              onClick={() => setShowAbout(false)}
              className="mt-2 rounded-lg bg-emerald-700 px-4 py-1.5 text-xs font-semibold text-white hover:bg-emerald-800"
            >
              Close
            </button>
          </div>
        </div>
      )}
    </div>
  );
}
