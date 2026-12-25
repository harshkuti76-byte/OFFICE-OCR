import { useCallback, useEffect, useRef, useState } from 'react';
import { apiClient } from '../services/api';
import type {
  DocumentMetadata,
  ExtractionSummaryResponse,
  FieldDefinition,
  FieldEvidenceResponse,
  HealthResponse,
  JavaExtractedField,
  SessionCreateResponse,
  SummaryActionType,
  SummaryEvidenceResponse,
  TemplateValidationReport,
} from '../types/api';

export interface UploadFeedback {
  type: 'success' | 'warning' | 'error';
  message: string;
  details?: string[];
}

const TERMINAL_STATES = new Set([
  'EXTRACTION_COMPLETED',
  'REVIEW_REQUIRED',
  'READY_FOR_EXPORT',
  'COMPLETED',
  'FAILED',
  'CANCELLED',
]);

export function useProcessingSession() {
  const [health, setHealth] = useState<HealthResponse | null>(null);
  const [session, setSession] = useState<SessionCreateResponse | null>(null);
  const [documents, setDocuments] = useState<DocumentMetadata[]>([]);
  const [fields, setFields] = useState<FieldDefinition[]>([]);
  const [extractedFields, setExtractedFields] = useState<JavaExtractedField[]>([]);
  const [extractionSummary, setExtractionSummary] = useState<ExtractionSummaryResponse | null>(null);
  const [validation, setValidation] = useState<TemplateValidationReport | null>(null);
  const [initializing, setInitializing] = useState(true);
  const [uploading, setUploading] = useState(false);
  const [processing, setProcessing] = useState(false);
  const [uploadProgress, setUploadProgress] = useState<number>(0);
  const [processingProgress, setProcessingProgress] = useState<number>(0);
  const [processingStage, setProcessingStage] = useState<string>('idle');
  const [feedback, setFeedback] = useState<UploadFeedback | null>(null);

  const initializedRef = useRef(false);
  const activeJobRef = useRef(false);

const SESSION_STORAGE_KEY = 'office_ocr_active_session_v1';

  const bootstrap = useCallback(async (forceNew = false) => {
    setInitializing(true);
    setFeedback(null);
    setProcessing(false);
    setProcessingProgress(0);
    setProcessingStage('idle');
    activeJobRef.current = false;
    try {
      const [healthRes, fieldsRes, validationRes] = await Promise.all([
        apiClient.getHealth(),
        apiClient.getTemplateFields(),
        apiClient.getTemplateValidation(),
      ]);
      setHealth(healthRes);
      setFields(fieldsRes.fields);
      setValidation(validationRes);

      let activeSession: SessionCreateResponse | null = null;
      if (!forceNew) {
        try {
          const raw = window.localStorage.getItem(SESSION_STORAGE_KEY);
          if (raw) {
            const saved = JSON.parse(raw) as { session_id: string; access_token: string };
            if (saved?.session_id && saved?.access_token) {
              const restored = await apiClient.getSession(saved.session_id, saved.access_token);
              const docsRes = await apiClient.getDocuments(saved.session_id, saved.access_token);
              activeSession = {
                ...restored,
                session_id: saved.session_id,
                access_token: saved.access_token,
                uploaded_documents: docsRes.documents ?? [],
              };
            }
          }
        } catch {
          window.localStorage.removeItem(SESSION_STORAGE_KEY);
        }
      } else {
        window.localStorage.removeItem(SESSION_STORAGE_KEY);
      }

      if (!activeSession) {
        activeSession = await apiClient.createSession();
        window.localStorage.setItem(
          SESSION_STORAGE_KEY,
          JSON.stringify({ session_id: activeSession.session_id, access_token: activeSession.access_token }),
        );
      }
      setSession(activeSession);
      setDocuments(activeSession.uploaded_documents ?? []);
      const [sessionFieldsRes, summaryRes] = await Promise.all([
        apiClient.getSessionFields(activeSession.session_id, activeSession.access_token),
        apiClient.getExtractionSummary(activeSession.session_id, activeSession.access_token),
      ]);
      setExtractedFields(sessionFieldsRes.fields);
      setExtractionSummary(summaryRes);
    } catch (err) {
      setFeedback({
        type: 'error',
        message: err instanceof Error ? err.message : 'Failed to initialize processing session.',
      });
    } finally {
      setInitializing(false);
    }
  }, []);

  useEffect(() => {
    if (initializedRef.current) return;
    initializedRef.current = true;
    void bootstrap();
  }, [bootstrap]);

  const startAndPollProcessing = useCallback(async (sessionId: string, token: string): Promise<boolean> => {
    if (activeJobRef.current) {
      return false;
    }
    activeJobRef.current = true;
    setProcessing(true);
    setProcessingProgress(5);
    setProcessingStage('queued');

    try {
      await apiClient.processSession(sessionId, token);

      let transientErrors = 0;
      for (let i = 0; i < 600; i += 1) {
        let prog;
        try {
          prog = await apiClient.getProgress(sessionId, token);
          transientErrors = 0;
        } catch (pollErr) {
          transientErrors += 1;
          if (transientErrors > 5) {
            throw pollErr;
          }
          await new Promise((resolve) => setTimeout(resolve, 1500));
          continue;
        }
        setProcessingProgress(prog.progress);
        setProcessingStage(prog.stage);

        if (TERMINAL_STATES.has(prog.status)) {
          const [docsRes, sessionFieldsRes, summaryRes] = await Promise.all([
            apiClient.getDocuments(sessionId, token),
            apiClient.getSessionFields(sessionId, token),
            apiClient.getExtractionSummary(sessionId, token),
          ]);
          setDocuments(docsRes.documents);
          setExtractedFields(sessionFieldsRes.fields);
          setExtractionSummary(summaryRes);

          if (prog.status === 'FAILED') {
            setFeedback({
              type: 'error',
              message: 'OCR processing failed.',
              details: prog.errors,
            });
            return false;
          }
          if (prog.status === 'CANCELLED') {
            setFeedback({
              type: 'warning',
              message: 'OCR processing was cancelled.',
            });
            return false;
          }
          setFeedback({
            type: 'success',
            message: `OCR processing completed (${prog.status}) for ${docsRes.documents.length} document(s).`,
          });
          return true;
        }
        await new Promise((resolve) => setTimeout(resolve, 1500));
      }

      setFeedback({
        type: 'error',
        message: 'OCR processing timed out while waiting for completion.',
      });
      return false;
    } catch (err) {
      setFeedback({
        type: 'error',
        message: err instanceof Error ? err.message : 'Failed to process documents.',
      });
      return false;
    } finally {
      activeJobRef.current = false;
      setProcessing(false);
    }
  }, []);

  const uploadFiles = useCallback(
    async (selectedFiles: File[]) => {
      if (!session || selectedFiles.length === 0) return;
      setUploading(true);
      setUploadProgress(0);
      setFeedback(null);

      try {
        const res = await apiClient.uploadDocuments(
          session.session_id,
          session.access_token,
          selectedFiles,
          setUploadProgress,
        );
        const docsRes = await apiClient.getDocuments(session.session_id, session.access_token);
        setDocuments(docsRes.documents);

        const details: string[] = [];
        if (res.duplicates.length > 0) {
          details.push(
            `Skipped ${res.duplicates.length} duplicate file(s) already present in this session.`,
          );
        }
        if (res.rejected.length > 0) {
          for (const item of res.rejected) {
            details.push(`Rejected ${item.filename}: ${item.reason}`);
          }
        }

        if (res.uploaded.length > 0) {
          setFeedback({
            type: 'success',
            message: `Uploaded ${res.uploaded.length} document(s). Starting automatic OCR processing...`,
            details: details.length > 0 ? details : undefined,
          });
          setUploading(false);
          await startAndPollProcessing(session.session_id, session.access_token);
          return;
        }

        if (res.duplicates.length > 0) {
          setFeedback({
            type: 'warning',
            message: `Skipped ${res.duplicates.length} duplicate file(s).`,
            details,
          });
        }
      } catch (err) {
        setFeedback({
          type: 'error',
          message: err instanceof Error ? err.message : 'Document upload failed.',
        });
      } finally {
        setUploading(false);
      }
    },
    [session, startAndPollProcessing],
  );

  const removeDocument = useCallback(
    async (documentId: string) => {
      if (!session) return;
      setFeedback(null);
      try {
        await apiClient.deleteDocument(session.session_id, documentId, session.access_token);
        setDocuments((prev) => prev.filter((d) => d.document_id !== documentId));
      } catch (err) {
        setFeedback({
          type: 'error',
          message: err instanceof Error ? err.message : 'Failed to remove document.',
        });
      }
    },
    [session],
  );

  const clearAllDocuments = useCallback(async () => {
    if (!session || documents.length === 0) return;
    setFeedback(null);
    try {
      for (const doc of documents) {
        await apiClient.deleteDocument(session.session_id, doc.document_id, session.access_token);
      }
      setDocuments([]);
      setProcessingProgress(0);
      setProcessingStage('idle');
      if (session) {
        const [sessionFieldsRes, summaryRes] = await Promise.all([
          apiClient.getSessionFields(session.session_id, session.access_token),
          apiClient.getExtractionSummary(session.session_id, session.access_token),
        ]);
        setExtractedFields(sessionFieldsRes.fields);
        setExtractionSummary(summaryRes);
      }
      setFeedback({
        type: 'success',
        message: 'Cleared all uploaded documents from the current session.',
      });
    } catch (err) {
      setFeedback({
        type: 'error',
        message: err instanceof Error ? err.message : 'Failed to clear all documents.',
      });
    }
  }, [session, documents]);

  const processAll = useCallback(async (): Promise<boolean> => {
    if (!session || documents.length === 0) return false;
    return startAndPollProcessing(session.session_id, session.access_token);
  }, [session, documents.length, startAndPollProcessing]);

  const startNewProcessing = useCallback(async () => {
    setFeedback(null);
    if (session) {
      try {
        await apiClient.deleteSession(session.session_id, session.access_token);
      } catch {
        // Ignore if session already expired.
      }
    }
    await bootstrap();
  }, [session, bootstrap]);

  const inspectFieldEvidence = useCallback(
    async (fieldCode: string): Promise<FieldEvidenceResponse | null> => {
      if (!session) return null;
      try {
        return await apiClient.getFieldEvidence(session.session_id, session.access_token, fieldCode);
      } catch {
        return null;
      }
    },
    [session],
  );

  const confirmFieldValue = useCallback(
    async (fieldCode: string, value: string): Promise<boolean> => {
      if (!session) return false;
      try {
        await apiClient.submitFieldReview(session.session_id, session.access_token, {
          [fieldCode]: value,
        });
        const [sessionFieldsRes, summaryRes] = await Promise.all([
          apiClient.getSessionFields(session.session_id, session.access_token),
          apiClient.getExtractionSummary(session.session_id, session.access_token),
        ]);
        setExtractedFields(sessionFieldsRes.fields);
        setExtractionSummary(summaryRes);
        return true;
      } catch (err) {
        setFeedback({
          type: 'error',
          message: err instanceof Error ? err.message : 'Failed to confirm field value.',
        });
        return false;
      }
    },
    [session],
  );

  const applyFieldAction = useCallback(
    async (
      fieldCode: string,
      action: 'CONFIRM' | 'SELECT_CANDIDATE' | 'MANUAL_CORRECT' | 'REJECT',
      options?: { candidateId?: string; manualValue?: string; reason?: string },
    ): Promise<{ ok: boolean; error?: string; field?: JavaExtractedField }> => {
      if (!session) return { ok: false, error: 'Session is not active.' };
      try {
        const res = await apiClient.applyFieldAction(session.session_id, session.access_token, {
          fieldCode,
          action,
          candidateId: options?.candidateId,
          manualValue: options?.manualValue,
          reason: options?.reason,
        });
        const [sessionFieldsRes, summaryRes] = await Promise.all([
          apiClient.getSessionFields(session.session_id, session.access_token),
          apiClient.getExtractionSummary(session.session_id, session.access_token),
        ]);
        setExtractedFields(sessionFieldsRes.fields);
        setExtractionSummary(summaryRes);
        return { ok: true, field: res.field };
      } catch (err) {
        const msg = err instanceof Error ? err.message : 'Failed to apply field action.';
        setFeedback({ type: 'error', message: msg });
        return { ok: false, error: msg };
      }
    },
    [session],
  );

  const reextractField = useCallback(
    async (
      fieldCode: string,
      options?: { documentId?: string; pageNumber?: number; bbox?: number[] },
    ): Promise<{ ok: boolean; error?: string; field?: JavaExtractedField }> => {
      if (!session) return { ok: false, error: 'Session is not active.' };
      try {
        const res = await apiClient.reextractField(session.session_id, session.access_token, {
          fieldCode,
          documentId: options?.documentId,
          pageNumber: options?.pageNumber,
          bbox: options?.bbox,
        });
        const [sessionFieldsRes, summaryRes] = await Promise.all([
          apiClient.getSessionFields(session.session_id, session.access_token),
          apiClient.getExtractionSummary(session.session_id, session.access_token),
        ]);
        setExtractedFields(sessionFieldsRes.fields);
        setExtractionSummary(summaryRes);
        return { ok: true, field: res.field };
      } catch (err) {
        const msg = err instanceof Error ? err.message : 'Re-extraction failed.';
        return { ok: false, error: msg };
      }
    },
    [session],
  );

  const loadDocumentPageImage = useCallback(
    async (documentId: string, pageNumber: number) => {
      if (!session) return null;
      return apiClient.fetchDocumentPageImage(
        session.session_id,
        session.access_token,
        documentId,
        pageNumber,
      );
    },
    [session],
  );

  const inspectSummaryEvidence = useCallback(
    async (fieldCode: string): Promise<SummaryEvidenceResponse | null> => {
      if (!session) return null;
      try {
        return await apiClient.getSummaryEvidence(session.session_id, session.access_token, fieldCode);
      } catch {
        return null;
      }
    },
    [session],
  );

  const generateAllSummaries = useCallback(
    async (force = false): Promise<boolean> => {
      if (!session) return false;
      try {
        await apiClient.generateAllSummaries(session.session_id, session.access_token, force);
        const [sessionFieldsRes, summaryRes] = await Promise.all([
          apiClient.getSessionFields(session.session_id, session.access_token),
          apiClient.getExtractionSummary(session.session_id, session.access_token),
        ]);
        setExtractedFields(sessionFieldsRes.fields);
        setExtractionSummary(summaryRes);
        return true;
      } catch (err) {
        setFeedback({
          type: 'error',
          message: err instanceof Error ? err.message : 'Failed to generate summaries.',
        });
        return false;
      }
    },
    [session],
  );

  const applySummaryAction = useCallback(
    async (
      fieldCode: string,
      action: SummaryActionType,
      options?: { editedText?: string; reason?: string },
    ): Promise<{ ok: boolean; error?: string; res?: Awaited<ReturnType<typeof apiClient.applySummaryAction>> }> => {
      if (!session) return { ok: false, error: 'Session is not active.' };
      try {
        const res = await apiClient.applySummaryAction(session.session_id, session.access_token, {
          fieldCode,
          action,
          editedText: options?.editedText,
          reason: options?.reason,
        });
        const [sessionFieldsRes, summaryRes] = await Promise.all([
          apiClient.getSessionFields(session.session_id, session.access_token),
          apiClient.getExtractionSummary(session.session_id, session.access_token),
        ]);
        setExtractedFields(sessionFieldsRes.fields);
        setExtractionSummary(summaryRes);
        return { ok: true, res };
      } catch (err) {
        const msg = err instanceof Error ? err.message : 'Failed to apply summary action.';
        setFeedback({ type: 'error', message: msg });
        return { ok: false, error: msg };
      }
    },
    [session],
  );

  const refreshSession = useCallback(async () => {
    if (!session) return;
    try {
      const [sessionFieldsRes, summaryRes, docsRes] = await Promise.all([
        apiClient.getSessionFields(session.session_id, session.access_token),
        apiClient.getExtractionSummary(session.session_id, session.access_token),
        apiClient.getDocuments(session.session_id, session.access_token),
      ]);
      setExtractedFields(sessionFieldsRes.fields);
      setExtractionSummary(summaryRes);
      setDocuments(docsRes.documents ?? []);
    } catch {
      // ignore transient refresh failure
    }
  }, [session]);

  return {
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
    clearFeedback: () => setFeedback(null),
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
  };
}
