import { useState } from 'react';
import { DocumentUploadArea } from '../components/DocumentUploadArea';
import { FieldExtractionPreview } from '../components/FieldExtractionPreview';
import { FieldRegistryPreview } from '../components/FieldRegistryPreview';
import { GuarantorSections } from '../components/GuarantorSections';
import { WorkflowStepper } from '../components/WorkflowStepper';
import { useProcessingSession } from '../hooks/useProcessingSession';
import { apiClient } from '../services/api';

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
  const [exporting, setExporting] = useState<'xlsx' | 'txt' | null>(null);

  const downloadExport = async (format: 'xlsx' | 'txt') => {
    if (!session || exporting) return;
    setExporting(format);
    try {
      const result = await apiClient.downloadExport(session.session_id, session.access_token, format);
      const url = URL.createObjectURL(result.blob);
      const anchor = document.createElement('a');
      anchor.href = url;
      anchor.download = result.filename;
      document.body.appendChild(anchor);
      anchor.click();
      anchor.remove();
      URL.revokeObjectURL(url);
    } catch (error) {
      window.alert(error instanceof Error ? error.message : 'Export failed');
    } finally {
      setExporting(null);
    }
  };

  return (
    <div className="min-h-screen flex flex-col bg-slate-50 text-slate-900">
      <header className="bg-white border-b border-slate-200 shadow-sm">
        <div className="mx-auto max-w-6xl px-4 sm:px-6 py-4 flex flex-wrap items-center justify-between gap-4">
          <div>
            <h1 className="text-xl font-bold text-blue-900 tracking-tight">
              Office OCR — Intelligent Document Processing
            </h1>
            <p className="text-xs text-slate-500 mt-0.5">
              Offline Local Workspace · Java Spring Boot (:8080) · Python OCR (:8000)
            </p>
          </div>

          <div className="flex flex-wrap items-center gap-2.5 text-xs">
            <span className="rounded-full border border-emerald-200 bg-emerald-50 px-3 py-1 font-medium text-emerald-800">
              {health?.offline_only ? 'Offline Mode Active' : 'Connecting...'}
            </span>
            {session && (
              <span
                title={session.session_id}
                className="rounded-full border border-blue-200 bg-blue-50 px-3 py-1 font-mono font-medium text-blue-800"
              >
                Session: {session.session_id.slice(0, 8)}
              </span>
            )}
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
            Extraction Preview ({extractionSummary ? `${extractionSummary.extracted_fields + extractionSummary.calculated_fields_populated + (extractionSummary.generated_summary_fields ?? 0)}/${extractionSummary.enabled_fields}` : '56 Fields'})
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
                  <p className="text-sm font-semibold text-slate-800">Export extracted data</p>
                  <p className="text-xs text-slate-500">Final exports keep the original field-code apostrophes and use one DATA sheet.</p>
                </div>
                <div className="flex gap-2">
                  <button
                    type="button"
                    disabled={Boolean(exporting)}
                    onClick={() => void downloadExport('xlsx')}
                    className="rounded-lg bg-blue-700 px-3 py-2 text-xs font-semibold text-white hover:bg-blue-800 disabled:cursor-not-allowed disabled:opacity-50"
                  >
                    {exporting === 'xlsx' ? 'Preparing Excel…' : 'Download Excel'}
                  </button>
                  <button
                    type="button"
                    disabled={Boolean(exporting)}
                    onClick={() => void downloadExport('txt')}
                    className="rounded-lg border border-slate-300 bg-white px-3 py-2 text-xs font-semibold text-slate-700 hover:bg-slate-50 disabled:cursor-not-allowed disabled:opacity-50"
                  >
                    {exporting === 'txt' ? 'Preparing TXT…' : 'Download Notepad TXT'}
                  </button>
                </div>
              </div>
            )}
            <FieldExtractionPreview
              fields={extractedFields}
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
    </div>
  );
}
