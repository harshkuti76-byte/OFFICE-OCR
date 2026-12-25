import type {
  ApiErrorPayload,
  DocumentDeleteResponse,
  DocumentUploadResponse,
  ExtractionSummaryResponse,
  FieldActionRequest,
  FieldActionResponse,
  GuarantorsResponse,
  FieldEvidenceResponse,
  HealthResponse,
  JavaExtractedField,
  JavaSessionFieldsResponse,
  ProcessSessionResponse,
  ProgressResponse,
  ReextractFieldRequest,
  ReextractFieldResponse,
  RenderedPageImage,
  SessionCreateResponse,
  SessionDeleteResponse,
  SessionState,
  SummaryActionRequest,
  SummaryActionResponse,
  SummaryEvidenceResponse,
  TemplateFieldsResponse,
  TemplateValidationReport,
} from '../types/api';

declare global {
  interface Window {
    officeOcr?: {
      appVersion?: string;
      getDiagnostics?: () => Promise<Record<string, unknown>>;
    };
  }
}

const DEFAULT_API_BASE = (import.meta.env.VITE_API_BASE_URL ?? '').replace(/\/+$/, '');
let runtimeApiBase: string | null = null;
let runtimeDeviceId: string | null = null;
let runtimeDeviceToken: string | null = null;

export function getApiBase(): string {
  if (runtimeApiBase !== null) return runtimeApiBase;
  try {
    const fromDesktop = new URLSearchParams(window.location.search).get('apiBase');
    if (fromDesktop && /^https?:\/\/127\.0\.0\.1:\d+$/.test(fromDesktop)) {
      return fromDesktop.replace(/\/+$/, '');
    }
  } catch {
    // Browser startup without a query string uses the Vite proxy/env base.
  }
  try {
    const stored = window.localStorage.getItem('office_ocr_server_url');
    if (stored && /^https?:\/\/127\.0\.0\.1:\d+$/.test(stored.trim())) {
      return stored.trim().replace(/\/+$/, '');
    }
  } catch {
    // ignore storage errors
  }
  return DEFAULT_API_BASE;
}

export function setRuntimeServerConfig(url: string, deviceId?: string | null, deviceToken?: string | null) {
  runtimeApiBase = url.trim().replace(/\/+$/, '');
  if (deviceId !== undefined) runtimeDeviceId = deviceId;
  if (deviceToken !== undefined) runtimeDeviceToken = deviceToken;
  try {
    if (runtimeApiBase) window.localStorage.setItem('office_ocr_server_url', runtimeApiBase);
    else window.localStorage.removeItem('office_ocr_server_url');
    if (deviceId) window.localStorage.setItem('office_ocr_device_id', deviceId);
    if (deviceToken) window.localStorage.setItem('office_ocr_device_token', deviceToken);
  } catch {
    // ignore storage errors
  }
}

function getDeviceHeaders(): Record<string, string> {
  const out: Record<string, string> = {};
  try {
    const did = runtimeDeviceId ?? window.localStorage.getItem('office_ocr_device_id');
    const dtok = runtimeDeviceToken ?? window.localStorage.getItem('office_ocr_device_token');
    if (did) out['X-Device-Id'] = did;
    if (dtok) out['X-Device-Token'] = dtok;
  } catch {
    // ignore
  }
  return out;
}

function extractErrorMessage(payload: unknown, fallback: string): string {
  if (payload && typeof payload === 'object') {
    const typed = payload as ApiErrorPayload;
    if (typed.error?.message) {
      return typed.error.message;
    }
    if (typeof typed.detail === 'string' && typed.detail.trim()) {
      return typed.detail;
    }
  }
  return fallback;
}

async function requestJson<T>(
  path: string,
  options: RequestInit = {},
  token?: string,
): Promise<T> {
  const headers = new Headers(options.headers);
  const devHeaders = getDeviceHeaders();
  Object.entries(devHeaders).forEach(([k, v]) => headers.set(k, v));
  if (token) {
    headers.set('X-Session-Token', token);
  }
  const response = await fetch(`${getApiBase()}${path}`, {
    ...options,
    headers,
  });

  let data: unknown = null;
  const contentType = response.headers.get('content-type') ?? '';
  if (contentType.includes('application/json')) {
    data = await response.json();
  }

  if (!response.ok) {
    throw new Error(extractErrorMessage(data, `Request failed (${response.status})`));
  }
  return data as T;
}

export const apiClient = {
  getHealth(): Promise<HealthResponse> {
    return requestJson<HealthResponse>('/api/health');
  },

  getTemplateFields(): Promise<TemplateFieldsResponse> {
    return requestJson<TemplateFieldsResponse>('/api/template/fields');
  },

  getTemplateValidation(): Promise<TemplateValidationReport> {
    return requestJson<TemplateValidationReport>('/api/template/validation');
  },

  createSession(): Promise<SessionCreateResponse> {
    return requestJson<SessionCreateResponse>('/api/sessions', { method: 'POST' });
  },

  getSession(sessionId: string, token: string): Promise<SessionState> {
    return requestJson<SessionState>(`/api/sessions/${encodeURIComponent(sessionId)}`, {}, token);
  },

  deleteSession(sessionId: string, token: string): Promise<SessionDeleteResponse> {
    return requestJson<SessionDeleteResponse>(
      `/api/sessions/${encodeURIComponent(sessionId)}`,
      { method: 'DELETE' },
      token,
    );
  },

  deleteDocument(
    sessionId: string,
    documentId: string,
    token: string,
  ): Promise<DocumentDeleteResponse> {
    return requestJson<DocumentDeleteResponse>(
      `/api/sessions/${encodeURIComponent(sessionId)}/documents/${encodeURIComponent(documentId)}`,
      { method: 'DELETE' },
      token,
    );
  },

  processSession(sessionId: string, token: string): Promise<ProcessSessionResponse> {
    return requestJson<ProcessSessionResponse>(
      `/api/sessions/${encodeURIComponent(sessionId)}/process`,
      { method: 'POST' },
      token,
    );
  },

  getProgress(sessionId: string, token: string): Promise<ProgressResponse> {
    return requestJson<ProgressResponse>(
      `/api/sessions/${encodeURIComponent(sessionId)}/progress`,
      {},
      token,
    );
  },

  getDocuments(sessionId: string, token: string): Promise<{ documents: import('../types/api').DocumentMetadata[] }> {
    return requestJson<{ documents: import('../types/api').DocumentMetadata[] }>(
      `/api/sessions/${encodeURIComponent(sessionId)}/documents`,
      {},
      token,
    );
  },

  getSessionFields(sessionId: string, token: string): Promise<JavaSessionFieldsResponse> {
    return requestJson<JavaSessionFieldsResponse>(
      `/api/sessions/${encodeURIComponent(sessionId)}/fields`,
      {},
      token,
    );
  },

  async downloadExport(
    sessionId: string,
    token: string,
    format: 'xlsx' | 'txt',
    draft = false,
  ): Promise<{ blob: Blob; filename: string }> {
    const suffix = format === 'txt' ? '.txt' : '';
    const response = await fetch(
      `${getApiBase()}/api/sessions/${encodeURIComponent(sessionId)}/export${suffix}?draft=${draft ? 'true' : 'false'}`,
      { headers: { ...getDeviceHeaders(), 'X-Session-Token': token } },
    );
    if (!response.ok) {
      let parsed: unknown = null;
      try {
        parsed = await response.json();
      } catch {
        parsed = null;
      }
      throw new Error(extractErrorMessage(parsed, `Export failed (${response.status})`));
    }
    const disposition = response.headers.get('content-disposition') ?? '';
    const match = disposition.match(/filename="?([^";]+)"?/i);
    return {
      blob: await response.blob(),
      filename: match?.[1] ?? `office-ocr.${format}`,
    };
  },

  getExtractionSummary(sessionId: string, token: string): Promise<ExtractionSummaryResponse> {
    return requestJson<ExtractionSummaryResponse>(
      `/api/sessions/${encodeURIComponent(sessionId)}/extraction-summary`,
      {},
      token,
    );
  },

  getFieldEvidence(
    sessionId: string,
    token: string,
    fieldCode: string,
  ): Promise<FieldEvidenceResponse> {
    return requestJson<FieldEvidenceResponse>(
      `/api/sessions/${encodeURIComponent(sessionId)}/fields/evidence?fieldCode=${encodeURIComponent(fieldCode)}`,
      {},
      token,
    );
  },

  submitFieldReview(
    sessionId: string,
    token: string,
    values: Record<string, string>,
  ): Promise<{ saved: boolean; status: string }> {
    return requestJson<{ saved: boolean; status: string }>(
      `/api/sessions/${encodeURIComponent(sessionId)}/review`,
      {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ values }),
      },
      token,
    );
  },

  applyFieldAction(
    sessionId: string,
    token: string,
    payload: FieldActionRequest,
  ): Promise<FieldActionResponse> {
    return requestJson<FieldActionResponse>(
      `/api/sessions/${encodeURIComponent(sessionId)}/fields/action`,
      {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(payload),
      },
      token,
    );
  },

  reextractField(
    sessionId: string,
    token: string,
    payload: ReextractFieldRequest,
  ): Promise<ReextractFieldResponse> {
    return requestJson<ReextractFieldResponse>(
      `/api/sessions/${encodeURIComponent(sessionId)}/fields/reextract`,
      {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(payload),
      },
      token,
    );
  },

  async fetchDocumentPageImage(
    sessionId: string,
    token: string,
    documentId: string,
    pageNumber: number,
    scale = 1.6,
  ): Promise<RenderedPageImage> {
    const response = await fetch(
      `${getApiBase()}/api/sessions/${encodeURIComponent(sessionId)}/documents/${encodeURIComponent(documentId)}/pages/${encodeURIComponent(String(pageNumber))}/image?scale=${encodeURIComponent(String(scale))}`,
      {
        headers: { ...getDeviceHeaders(), 'X-Session-Token': token },
      },
    );
    if (!response.ok) {
      let parsed: unknown = null;
      try {
        parsed = await response.json();
      } catch {
        parsed = null;
      }
      throw new Error(extractErrorMessage(parsed, `Page preview failed (${response.status})`));
    }
    const blob = await response.blob();
    const wHeader = response.headers.get('X-Page-Width');
    const hHeader = response.headers.get('X-Page-Height');
    return {
      objectUrl: URL.createObjectURL(blob),
      pageWidth: wHeader ? Number(wHeader) : null,
      pageHeight: hHeader ? Number(hHeader) : null,
    };
  },

  getSessionCorrections(
    sessionId: string,
    token: string,
  ): Promise<{ session_id: string; corrections: unknown[] }> {
    return requestJson<{ session_id: string; corrections: unknown[] }>(
      `/api/sessions/${encodeURIComponent(sessionId)}/corrections`,
      {},
      token,
    );
  },

  generateAllSummaries(
    sessionId: string,
    token: string,
    force = false,
  ): Promise<{ session_id: string; status: string; summary_generation_duration_ms: number }> {
    return requestJson<{ session_id: string; status: string; summary_generation_duration_ms: number }>(
      `/api/sessions/${encodeURIComponent(sessionId)}/summaries/generate?force=${force ? 'true' : 'false'}`,
      { method: 'POST' },
      token,
    );
  },

  getSummaryEvidence(
    sessionId: string,
    token: string,
    fieldCode: string,
  ): Promise<SummaryEvidenceResponse> {
    return requestJson<SummaryEvidenceResponse>(
      `/api/sessions/${encodeURIComponent(sessionId)}/summaries/evidence?fieldCode=${encodeURIComponent(fieldCode)}`,
      {},
      token,
    );
  },

  applySummaryAction(
    sessionId: string,
    token: string,
    payload: SummaryActionRequest,
  ): Promise<SummaryActionResponse> {
    return requestJson<SummaryActionResponse>(
      `/api/sessions/${encodeURIComponent(sessionId)}/summaries/action`,
      {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(payload),
      },
      token,
    );
  },

  getGuarantors(sessionId: string, token: string): Promise<GuarantorsResponse> {
    return requestJson<GuarantorsResponse>(
      `/api/sessions/${encodeURIComponent(sessionId)}/guarantors`,
      {},
      token,
    );
  },

  assignGuarantorDocument(
    sessionId: string,
    token: string,
    documentId: string,
    guarantorNumber: number,
  ): Promise<{ session_id: string; document_id: string; guarantor_number: number; assigned: boolean }> {
    return requestJson(
      `/api/sessions/${encodeURIComponent(sessionId)}/guarantors/assign`,
      {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ documentId, guarantorNumber }),
      },
      token,
    );
  },

  applyGuarantorFieldAction(
    sessionId: string,
    token: string,
    payload: FieldActionRequest,
  ): Promise<{ session_id: string; field: JavaExtractedField }> {
    return requestJson(
      `/api/sessions/${encodeURIComponent(sessionId)}/guarantors/action`,
      {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(payload),
      },
      token,
    );
  },

  uploadDocuments(
    sessionId: string,
    token: string,
    files: File[],
    onProgress: (percent: number) => void,
  ): Promise<DocumentUploadResponse> {
    return new Promise((resolve, reject) => {
      const formData = new FormData();
      for (const file of files) {
        formData.append('files', file);
      }

      const xhr = new XMLHttpRequest();
      xhr.open('POST', `${getApiBase()}/api/sessions/${encodeURIComponent(sessionId)}/documents`);
      Object.entries(getDeviceHeaders()).forEach(([k, v]) => xhr.setRequestHeader(k, v));
      xhr.setRequestHeader('X-Session-Token', token);

      xhr.upload.onprogress = (event) => {
        if (event.lengthComputable && event.total > 0) {
          onProgress(Math.round((event.loaded / event.total) * 100));
        }
      };

      xhr.onload = () => {
        let parsed: unknown = null;
        try {
          parsed = JSON.parse(xhr.responseText);
        } catch {
          parsed = null;
        }
        if (xhr.status >= 200 && xhr.status < 300 && parsed) {
          onProgress(100);
          resolve(parsed as DocumentUploadResponse);
        } else {
          reject(new Error(extractErrorMessage(parsed, `Upload failed (${xhr.status})`)));
        }
      };

      xhr.onerror = () => {
        reject(new Error('Network error while uploading documents to local server.'));
      };

      xhr.send(formData);
    });
  },
};

