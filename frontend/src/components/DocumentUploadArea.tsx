import React, { useRef, useState } from 'react';
import type { UploadFeedback } from '../hooks/useProcessingSession';
import type { DocumentMetadata } from '../types/api';

const SUPPORTED_FORMATS = ['PDF', 'JPG', 'JPEG', 'PNG', 'TIFF', 'BMP', 'TXT', 'HTML', 'HTM', 'DOCX', 'XLS', 'XLSX'];
const ACCEPT_ATTR = '.pdf,.jpg,.jpeg,.png,.tiff,.bmp,.txt,.html,.htm,.HTML,.HTM,.docx,.xls,.xlsx';

function formatBytes(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
}

interface DocumentUploadAreaProps {
  documents: DocumentMetadata[];
  uploading: boolean;
  processing: boolean;
  uploadProgress: number;
  processingProgress: number;
  processingStage: string;
  feedback: UploadFeedback | null;
  onDismissFeedback: () => void;
  onUploadFiles: (files: File[]) => Promise<void>;
  onRemoveDocument: (documentId: string) => Promise<void>;
  onClearAll: () => Promise<void>;
  onProcessAll: () => Promise<void>;
  onNewProcessing: () => Promise<void>;
}

export function DocumentUploadArea({
  documents,
  uploading,
  processing,
  uploadProgress,
  processingProgress,
  processingStage,
  feedback,
  onDismissFeedback,
  onUploadFiles,
  onRemoveDocument,
  onClearAll,
  onProcessAll,
  onNewProcessing,
}: DocumentUploadAreaProps) {
  const inputRef = useRef<HTMLInputElement | null>(null);
  const [dragActive, setDragActive] = useState(false);
  const [previewDoc, setPreviewDoc] = useState<DocumentMetadata | null>(null);

  const handleFiles = (fileList: FileList | null) => {
    if (!fileList || fileList.length === 0) return;
    void onUploadFiles(Array.from(fileList));
  };

  const handleDrop = (e: React.DragEvent<HTMLDivElement>) => {
    e.preventDefault();
    e.stopPropagation();
    setDragActive(false);
    handleFiles(e.dataTransfer.files);
  };

  return (
    <section className="space-y-6">
      {/* Feedback Alert */}
      {feedback && (
        <div
          role="alert"
          className={`rounded-xl border px-4 py-3 text-sm flex items-start justify-between gap-4 ${
            feedback.type === 'error'
              ? 'border-red-200 bg-red-50 text-red-900'
              : feedback.type === 'warning'
                ? 'border-amber-200 bg-amber-50 text-amber-900'
                : 'border-emerald-200 bg-emerald-50 text-emerald-900'
          }`}
        >
          <div className="space-y-1">
            <p className="font-semibold">{feedback.message}</p>
            {feedback.details && feedback.details.length > 0 && (
              <ul className="list-disc pl-5 text-xs space-y-0.5">
                {feedback.details.map((line, idx) => (
                  <li key={idx}>{line}</li>
                ))}
              </ul>
            )}
          </div>
          <button
            type="button"
            onClick={onDismissFeedback}
            className="text-xs font-medium underline opacity-75 hover:opacity-100 shrink-0"
          >
            Dismiss
          </button>
        </div>
      )}

      {/* Drag and Drop Zone */}
      <div className="bg-white border border-slate-200 rounded-xl p-6 shadow-sm space-y-5">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div>
            <h2 className="text-lg font-semibold text-slate-900">Upload Customer &amp; Office Documents</h2>
            <p className="text-sm text-slate-600">
              Files are stored locally in an isolated processing session on this computer.
            </p>
          </div>
          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={() => void onNewProcessing()}
              className="rounded-lg border border-slate-300 bg-white px-3.5 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 transition"
            >
              New Processing
            </button>
          </div>
        </div>

        <div
          onDragEnter={(e) => {
            e.preventDefault();
            setDragActive(true);
          }}
          onDragOver={(e) => {
            e.preventDefault();
            setDragActive(true);
          }}
          onDragLeave={(e) => {
            e.preventDefault();
            setDragActive(false);
          }}
          onDrop={handleDrop}
          className={`rounded-xl border-2 border-dashed p-8 text-center transition ${
            dragActive
              ? 'border-blue-600 bg-blue-50/70'
              : 'border-slate-300 bg-slate-50/60 hover:border-blue-400'
          }`}
        >
          <input
            ref={inputRef}
            type="file"
            multiple
            accept={ACCEPT_ATTR}
            className="hidden"
            onChange={(e) => {
              handleFiles(e.target.files);
              e.target.value = '';
            }}
          />

          <div className="mx-auto max-w-lg space-y-3">
            <div className="mx-auto flex h-12 w-12 items-center justify-center rounded-full bg-blue-100 text-blue-700 font-semibold text-lg">
              ↑
            </div>
            <p className="text-base font-medium text-slate-800">
              Drag and drop multiple documents here
            </p>
            <p className="text-sm text-slate-500">
              Duplicate files (SHA-256) and unsupported formats are automatically detected and blocked.
            </p>
            <div>
              <button
                type="button"
                disabled={uploading}
                onClick={() => inputRef.current?.click()}
                className="inline-flex items-center rounded-lg bg-blue-700 px-5 py-2.5 text-sm font-semibold text-white shadow-sm hover:bg-blue-800 disabled:opacity-50 transition"
              >
                {uploading ? 'Uploading...' : 'Browse Files'}
              </button>
            </div>
          </div>
        </div>

        {/* Real HTTP Upload & OCR Processing Progress */}
        {uploading && (
          <div className="space-y-1.5">
            <div className="flex justify-between text-xs font-medium text-slate-700">
              <span>Uploading files to Java backend session storage...</span>
              <span>{uploadProgress}%</span>
            </div>
            <div className="h-2 w-full rounded-full bg-slate-200 overflow-hidden">
              <div
                className="h-full bg-blue-600 transition-all duration-150"
                style={{ width: `${uploadProgress}%` }}
              />
            </div>
          </div>
        )}

        {processing && (
          <div className="space-y-1.5">
            <div className="flex justify-between text-xs font-medium text-blue-800">
              <span>Running OCR processing ({processingStage})...</span>
              <span>{processingProgress}%</span>
            </div>
            <div className="h-2 w-full rounded-full bg-blue-100 overflow-hidden">
              <div
                className="h-full bg-blue-700 transition-all duration-200"
                style={{ width: `${processingProgress}%` }}
              />
            </div>
          </div>
        )}

        {/* Supported Formats */}
        <div className="flex flex-wrap items-center gap-2 pt-1">
          <span className="text-xs font-medium text-slate-500 uppercase tracking-wide">
            Supported formats:
          </span>
          {SUPPORTED_FORMATS.map((fmt) => (
            <span
              key={fmt}
              className="rounded-md border border-slate-200 bg-slate-100 px-2 py-0.5 text-xs font-medium text-slate-700"
            >
              {fmt}
            </span>
          ))}
        </div>
      </div>

      {/* Uploaded Document List */}
      <div className="bg-white border border-slate-200 rounded-xl shadow-sm overflow-hidden">
        <div className="flex flex-wrap items-center justify-between gap-3 border-b border-slate-200 px-6 py-4">
          <div className="flex items-center gap-3">
            <h3 className="text-base font-semibold text-slate-900">Uploaded Documents</h3>
            <span className="rounded-full bg-blue-100 px-2.5 py-0.5 text-xs font-semibold text-blue-800">
              Total: {documents.length}
            </span>
          </div>

          <div className="flex flex-wrap items-center gap-2.5">
            <button
              type="button"
              disabled={documents.length === 0 || uploading}
              onClick={() => void onClearAll()}
              className="rounded-lg border border-slate-300 bg-white px-3.5 py-2 text-sm font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-40 disabled:cursor-not-allowed transition"
            >
              Clear All
            </button>
            <button
              type="button"
              disabled={documents.length === 0 || uploading || processing}
              onClick={() => void onProcessAll()}
              className="rounded-lg bg-blue-700 px-4 py-2 text-sm font-semibold text-white hover:bg-blue-800 disabled:opacity-45 disabled:cursor-not-allowed transition"
            >
              {processing ? 'Extracting Fields...' : 'Process All Documents'}
            </button>
          </div>
        </div>

        {documents.length === 0 ? (
          <div className="px-6 py-10 text-center text-sm text-slate-500">
            No documents uploaded in this session yet. Drag files above or click <strong>Browse Files</strong>.
          </div>
        ) : (
          <div className="overflow-x-auto">
            <table className="min-w-full divide-y divide-slate-200 text-sm">
              <thead className="bg-slate-50 text-left text-xs font-semibold uppercase tracking-wider text-slate-600">
                <tr>
                  <th className="px-6 py-3">File Name</th>
                  <th className="px-4 py-3">Type</th>
                  <th className="px-4 py-3">Report Type</th>
                  <th className="px-4 py-3">Method</th>
                  <th className="px-4 py-3">Size</th>
                  <th className="px-4 py-3">Status</th>
                  <th className="px-4 py-3">SHA-256</th>
                  <th className="px-6 py-3 text-right">Action</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100 bg-white">
                {documents.map((doc) => (
                  <tr key={doc.document_id} className="hover:bg-slate-50/70">
                    <td className="px-6 py-3 font-medium text-slate-900">{doc.original_filename}</td>
                    <td className="px-4 py-3">
                      <span className="rounded bg-slate-100 px-2 py-0.5 text-xs font-medium text-slate-700">
                        {doc.file_type}
                      </span>
                    </td>
                    <td className="px-4 py-3 text-xs text-slate-700">
                      {doc.document_type ?? <span className="text-slate-300">—</span>}
                    </td>
                    <td className="px-4 py-3 font-mono text-[11px] text-slate-600">
                      {doc.extraction_method ?? <span className="text-slate-300">—</span>}
                    </td>
                    <td className="px-4 py-3 text-slate-600">{formatBytes(doc.file_size)}</td>
                    <td className="px-4 py-3">
                      <span className={`inline-flex items-center rounded-full border px-2.5 py-0.5 text-xs font-medium ${
                        doc.status === 'REVIEW_REQUIRED'
                          ? 'bg-amber-50 border-amber-200 text-amber-800'
                          : doc.status === 'FAILED'
                            ? 'bg-red-50 border-red-200 text-red-700'
                            : 'bg-emerald-50 border-emerald-200 text-emerald-700'
                      }`}>
                        {doc.status}
                      </span>
                    </td>
                    <td className="px-4 py-3 font-mono text-xs text-slate-500">
                      {doc.sha256.slice(0, 12)}…
                    </td>
                    <td className="px-6 py-3 text-right whitespace-nowrap space-x-1.5">
                      {doc.sanitized_preview && (
                        <button
                          type="button"
                          onClick={() => setPreviewDoc(doc)}
                          className="rounded-md border border-blue-200 bg-blue-50 px-2.5 py-1 text-xs font-medium text-blue-800 hover:bg-blue-100 transition"
                        >
                          Preview
                        </button>
                      )}
                      <button
                        type="button"
                        onClick={() => void onRemoveDocument(doc.document_id)}
                        className="rounded-md border border-red-200 bg-red-50 px-2.5 py-1 text-xs font-medium text-red-700 hover:bg-red-100 transition"
                      >
                        Remove
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}

        <div className="border-t border-slate-200 bg-slate-50 px-6 py-3 text-xs text-slate-500">
          Mixed document uploads supported: PDF, JPG, JPEG, PNG, TXT, HTML, HTM, DOCX, XLS, XLSX. HTML files are parsed safely using Jsoup without executing scripts or loading remote resources.
        </div>
      </div>

      {previewDoc && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4">
          <div className="w-full max-w-3xl rounded-xl bg-white shadow-xl border border-slate-200 overflow-hidden">
            <div className="flex items-center justify-between border-b border-slate-200 px-5 py-4">
              <div>
                <h3 className="text-sm font-bold text-slate-900">
                  Sanitized Structured Preview — {previewDoc.original_filename}
                </h3>
                <p className="text-xs text-slate-500">
                  Type: {previewDoc.document_type ?? '—'} · Method: {previewDoc.extraction_method ?? '—'} · Status: {previewDoc.validation_status ?? previewDoc.status}
                </p>
              </div>
              <button
                type="button"
                onClick={() => setPreviewDoc(null)}
                className="rounded-lg border border-slate-300 px-3 py-1 text-xs font-medium text-slate-700 hover:bg-slate-50"
              >
                Close
              </button>
            </div>
            <div className="p-5 space-y-3 max-h-[70vh] overflow-y-auto">
              {previewDoc.warnings && previewDoc.warnings.length > 0 && (
                <div className="rounded-lg border border-amber-200 bg-amber-50 p-3 text-xs text-amber-900">
                  <strong>Warnings:</strong> {previewDoc.warnings.join(' | ')}
                </div>
              )}
              <pre className="whitespace-pre-wrap rounded-lg border border-slate-200 bg-slate-50 p-4 text-xs text-slate-800 font-mono leading-relaxed">
                {previewDoc.sanitized_preview}
              </pre>
            </div>
          </div>
        </div>
      )}
    </section>
  );
}

