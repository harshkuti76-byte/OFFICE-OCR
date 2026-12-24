export interface ApiErrorPayload {
  error?: {
    code: string;
    message: string;
    details?: unknown;
  };
  detail?: string;
}

export interface HealthResponse {
  status: string;
  app_name: string;
  offline_only: boolean;
  ocr_enabled: boolean;
  local_ai_enabled: boolean;
  template_loaded: boolean;
  template_field_count: number;
}

export interface FieldDefinition {
  row_number: number;
  field_code: string;
  description: string;
  raw_description: string | null;
  default_value: string | null;
  entity_type: string;
  data_type: 'text' | 'date' | 'number' | 'score' | 'summary';
  extraction_strategy: string | null;
  validation_rules: string[];
  summary_required: boolean;
}

export interface TemplateFieldsResponse {
  template_file: string;
  sheet_name: string;
  total_fields: number;
  expected_fields: number;
  is_valid_count: boolean;
  fields: FieldDefinition[];
}

export interface WorkbookInspectionSummary {
  filename: string;
  exists: boolean;
  path: string;
  sheet_names: string[];
  active_sheet: string | null;
  total_rows_scanned: number;
  non_empty_field_rows: number;
  column_count: number;
  error: string | null;
}

export interface TemplateInconsistency {
  severity: 'info' | 'warning' | 'error';
  category: string;
  row_number: number | null;
  field_code: string | null;
  message: string;
}

export interface TemplateValidationReport {
  valid: boolean;
  master_workbook: WorkbookInspectionSummary;
  output_workbook: WorkbookInspectionSummary;
  total_fields: number;
  expected_fields: number;
  row_sequence_intact: boolean;
  trailing_apostrophe_count: number;
  fields_without_trailing_apostrophe: string[];
  fields_with_spaces_or_punctuation: string[];
  existing_defaults: Record<string, string>;
  duplicate_field_codes: string[];
  missing_descriptions: number[];
  formula_descriptions: Array<Record<string, string | number>>;
  inconsistent_descriptions: Array<Record<string, string | number>>;
  issues: TemplateInconsistency[];
}

export interface DocumentMetadata {
  document_id: string;
  session_id: string;
  original_filename: string;
  file_type: string;
  file_size: number;
  sha256: string;
  uploaded_at: string;
  status: 'UPLOADED' | 'REJECTED' | 'FAILED' | 'OCR_COMPLETED' | 'REVIEW_REQUIRED';
  document_type: string | null;
  page_count: number | null;
  extraction_method?: string | null;
  validation_status?: string | null;
  sanitized_preview?: string | null;
  warnings?: string[];
  error: string | null;
}

export interface RejectedFileItem {
  filename: string;
  reason: string;
  code: string;
}

export interface DocumentUploadResponse {
  session_id: string;
  uploaded: DocumentMetadata[];
  duplicates: DocumentMetadata[];
  rejected: RejectedFileItem[];
  total_documents: number;
}

export interface DocumentDeleteResponse {
  session_id: string;
  document_id: string;
  deleted: boolean;
  total_documents: number;
}

export interface SessionState {
  session_id: string;
  created_at: string;
  status: 'CREATED' | 'READY' | 'CANCELLED';
  uploaded_documents: DocumentMetadata[];
  extracted_fields: Record<string, string | null>;
  errors: Array<Record<string, unknown>>;
  conflict_questions: Array<Record<string, unknown>>;
  approved_values: Record<string, string | null>;
}

export interface SessionCreateResponse extends SessionState {
  access_token: string;
}

export interface SessionDeleteResponse {
  session_id: string;
  deleted: boolean;
  cleaned_storage: boolean;
}

export type FieldStatus =
  | 'EXTRACTED'
  | 'CALCULATED'
  | 'APPROVED'
  | 'MISSING'
  | 'AMBIGUOUS'
  | 'CONFLICT_PENDING'
  | 'DISABLED'
  | 'DEFERRED_SUMMARY'
  | 'EXTRACTION_FAILED'
  | 'DEFAULT'
  | 'VALIDATED'
  | 'MULTIPLE_CANDIDATES'
  | 'LOW_CONFIDENCE'
  | 'INVALID'
  | 'ENTITY_UNRESOLVED'
  | 'MANUAL_REQUIRED'
  | 'GENERATED_SUMMARY'
  | 'GENERATED'
  | 'CONFIRMED'
  | 'MISSING_DATA'
  | 'STALE'
  | 'REVIEW_REQUIRED'
  | 'SUMMARY_PENDING';

export type ValidationStatus =
  | 'VALIDATED'
  | 'CONFIRMED'
  | 'NEEDS_REVIEW'
  | 'INVALID'
  | 'MISSING'
  | 'NOT_APPLICABLE';

export interface JavaSourceEvidence {
  documentId: string;
  documentName: string;
  pageNumber: number | null;
  supportingText: string;
  extractionMethod: string;
  ocrConfidence: number | null;
  boundingBox: number[] | null;
  documentType?: string | null;
  sourceLabel?: string | null;
  sourceTable?: string | null;
  identityMatchStatus?: string | null;
  pageWidth?: number | null;
  pageHeight?: number | null;
  documentHash?: string | null;
  sectionHeading?: string | null;
  domPath?: string | null;
  tableIndex?: number | null;
  rowIndex?: number | null;
  columnIndex?: number | null;
}

export interface JavaFieldCandidate {
  candidateId: string;
  fieldCode: string;
  semanticField: string;
  entityType: string;
  originalValue: string;
  normalizedValue: string;
  evidence: JavaSourceEvidence | null;
  validationStatus: string;
  warnings: string[];
  sourcePriority?: number;
  confidenceScore?: number | null;
  validationReason?: string | null;
  matchedEntity?: string | null;
}

export interface JavaExtractedField {
  rowNumber: number;
  fieldCode: string;
  description: string;
  entityType: string;
  enabled: boolean;
  processingPhase: number;
  extractionStrategy: string;
  value: string | null;
  status: FieldStatus;
  validationStatus?: ValidationStatus | string | null;
  validationReason?: string | null;
  confidenceScore?: number | null;
  matchedEntity?: string | null;
  sourceDocument: string | null;
  employeeVerificationStatus?: string;
  candidates: JavaFieldCandidate[];
  warnings: string[];
}

export interface JavaSessionFieldsResponse {
  session_id: string;
  status: string;
  total_fields: number;
  fields: JavaExtractedField[];
}

export interface ExtractionSummaryResponse {
  session_id: string;
  status: string;
  total_fields: number;
  enabled_fields: number;
  disabled_fields: number;
  direct_extraction_fields: number;
  calculated_fields: number;
  deferred_summary_fields: number;
  extracted_fields: number;
  calculated_fields_populated: number;
  missing_fields: number;
  ambiguous_fields: number;
  conflict_pending_fields: number;
  extraction_failed_fields: number;
  total_documents: number;
  failed_documents: number;
  total_candidates: number;
  credit_facts_count: number;
  background_facts_count: number;
  validated_fields?: number;
  confirmed_fields?: number;
  invalid_fields?: number;
  needs_review_fields?: number;
  summary_fields_total?: number;
  generated_summary_fields?: number;
  summary_pending_review_fields?: number;
  stale_summary_fields?: number;
  corrections_count?: number;
  ocr_duration_ms?: number | null;
  validation_duration_ms?: number | null;
  summary_generation_duration_ms?: number | null;
  firm_identity_verified?: boolean;
  proprietor_identity_verified?: boolean;
  firm_name_resolved?: string | null;
  factory_address_follows_registered?: boolean;
  original_personal_cibil_date?: string | null;
  original_personal_crif_date?: string | null;
  proprietor_name_resolved?: string | null;
}

export interface FieldEvidenceResponse {
  session_id: string;
  row_number: number;
  field_code: string;
  description: string;
  status: FieldStatus;
  validation_status?: string | null;
  validation_reason?: string | null;
  confidence_score?: number | null;
  matched_entity?: string | null;
  employee_verification_status?: string | null;
  resolved_document_id?: string | null;
  value: string | null;
  source_document: string | null;
  warnings: string[];
  candidates: JavaFieldCandidate[];
}

export type FieldActionType = 'CONFIRM' | 'SELECT_CANDIDATE' | 'MANUAL_CORRECT' | 'REJECT';

export interface FieldActionRequest {
  fieldCode: string;
  action: FieldActionType;
  candidateId?: string;
  manualValue?: string;
  reason?: string;
}

export interface FieldActionResponse {
  session_id: string;
  status: string;
  remaining_conflicts: number;
  field: JavaExtractedField;
}

export interface ReextractFieldRequest {
  fieldCode: string;
  documentId?: string;
  pageNumber?: number;
  bbox?: number[];
}

export interface ReextractFieldResponse {
  session_id: string;
  field_code: string;
  document_id: string;
  document_name: string;
  candidates_added: number;
  reused_cache: boolean;
  duration_ms: number;
  warnings: string[];
  field: JavaExtractedField;
}

export interface RenderedPageImage {
  objectUrl: string;
  pageWidth: number | null;
  pageHeight: number | null;
}

export interface SummaryEvidenceDto {
  fieldCode: string;
  generatedText: string | null;
  sourceDocuments: string[];
  sourcePageNumbers: number[];
  supportingFacts: Record<string, string>;
  rawEvidence: string[];
  boundingBoxes: number[][];
  sourceFieldDependencies: string[];
  validationStatus: string;
  templateVersion: string;
  generatedAt: string | null;
  confidenceScore: number | null;
  manuallyEdited: boolean;
  outdated: boolean;
  calculationMethod?: string | null;
  dataOrigin?: string | null;
  warnings: string[];
}

export interface SummaryEvidenceResponse {
  session_id: string;
  field: JavaExtractedField;
  summary_evidence: SummaryEvidenceDto;
  resolved_document_ids: Record<string, string>;
}

export type SummaryActionType = 'CONFIRM' | 'EDIT' | 'REGENERATE';

export interface SummaryActionRequest {
  fieldCode: string;
  action: SummaryActionType;
  editedText?: string;
  reason?: string;
}

export interface GuarantorsResponse {
  session_id: string;
  total_fields: number;
  g1_fields: JavaExtractedField[];
  g2_fields: JavaExtractedField[];
  g3_fields: JavaExtractedField[];
  unassigned_documents: string[];
}

export interface SummaryActionResponse {
  session_id: string;
  status: string;
  field: JavaExtractedField;
  summary_evidence: SummaryEvidenceDto;
}

export interface EntityRecord {
  entity_id: string;
  role: string;
  display_name: string;
  identifiers: Record<string, string>;
  addresses: string[];
  dates_of_birth: string[];
  relationships: string[];
  supporting_document_ids: string[];
  supporting_document_names: string[];
  confidence: number;
  unresolved_reason: string | null;
}

export interface FieldCandidate {
  candidate_id: string;
  field_code: string;
  entity_id: string;
  entity_role: string;
  original_value: string;
  normalized_value: string;
  unit: string | null;
  source_document_id: string;
  source_document_name: string;
  page_number: number | null;
  worksheet: string | null;
  cell_reference: string | null;
  supporting_text: string;
  bounding_box: number[] | null;
  extraction_method: string;
  ocr_confidence: number | null;
  validation_status: string;
  confidence_score: number | null;
  warnings: string[];
}

export interface StructuredFieldResult {
  row_number: number;
  field_code: string;
  description: string;
  entity_type: string;
  default_value: string | null;
  selected_value: string | null;
  normalized_value: string | null;
  status: FieldStatus;
  entity_id: string | null;
  entity_role: string | null;
  source_document_id: string | null;
  source_document_name: string | null;
  page_number: number | null;
  worksheet: string | null;
  cell_reference: string | null;
  validation_status: string | null;
  confidence_score: number | null;
  candidate_count: number;
  candidates: FieldCandidate[];
  warnings: string[];
}

export interface ExtractionDiagnostics {
  uploaded_documents: number;
  processed_documents: number;
  failed_documents: number;
  extracted_text_chars: number;
  extracted_tables: number;
  classified_documents: Record<string, number>;
  extractors_executed: string[];
  entities_identified: number;
  raw_candidates_generated: number;
  candidates_flagged_or_rejected: number;
  candidates_mapped: number;
  fields_populated_from_documents: number;
  default_fields: number;
  missing_fields: number;
  multiple_candidate_fields: number;
}

export interface SessionFieldsResponse {
  session_id: string;
  total_fields: number;
  processing_ms: number;
  reused_cached_ocr: boolean;
  fields: StructuredFieldResult[];
  entities: EntityRecord[];
  diagnostics?: ExtractionDiagnostics;
}

export interface ProcessSessionResponse {
  session_id: string;
  status: string;
}

export interface ProgressResponse {
  session_id: string;
  status: string;
  progress: number;
  stage: string;
  cancelled: boolean;
  errors: string[];
}


