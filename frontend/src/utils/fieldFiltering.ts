import type { JavaExtractedField } from '../types/api';

export const SUMMARY_FIELD_CODES = new Set([
  "FCBRIEF'",
  "FCRIFBRIEF'",
  "FBACKGROUND'",
  "PROPBACKGROUND'",
  "PCIBILBRIEF'",
  "PCRIFBRIEF'",
]);

export type FilterMode =
  | 'all'
  | 'EXTRACTED'
  | 'CALCULATED'
  | 'GENERATED'
  | 'VALIDATED'
  | 'PENDING_REVIEW'
  | 'CONFIRMED'
  | 'STALE'
  | 'MISSING'
  | 'AMBIGUOUS'
  | 'CONFLICT_PENDING'
  | 'INVALID'
  | 'DISABLED';

export interface UnifiedFieldEntry {
  sessionId: string;
  personId: string;
  personRole: 'FIRM' | 'PROPRIETOR' | 'GUARANTOR' | 'OTHER';
  guarantorNumber: number | null;
  field: JavaExtractedField;
}

export function isSummaryCode(fieldCode: string): boolean {
  return (
    SUMMARY_FIELD_CODES.has(fieldCode) ||
    /^G\d+(?:BACKGROUND|CIBILBRIEF|CRIFBRIEF)'$/i.test(fieldCode)
  );
}

export function isGuarantorActive(fields: JavaExtractedField[]): boolean {
  return fields.some(
    (f) =>
      Boolean(f.value && f.value.trim().length > 0) ||
      (f.candidates && f.candidates.length > 0) ||
      f.status === 'CONFLICT_PENDING' ||
      f.status === 'CONFIRMED' ||
      f.status === 'APPROVED',
  );
}

export function matchesFieldFilter(f: JavaExtractedField, mode: FilterMode): boolean {
  switch (mode) {
    case 'all':
      return true;
    case 'GENERATED':
      return (
        f.status === 'GENERATED' ||
        f.status === 'GENERATED_SUMMARY' ||
        (isSummaryCode(f.fieldCode) && Boolean(f.value) && f.status !== 'DEFERRED_SUMMARY')
      );
    case 'PENDING_REVIEW':
      return (
        f.enabled &&
        (f.employeeVerificationStatus === 'PENDING_REVIEW' ||
          f.employeeVerificationStatus === 'CONFIRMATION_REQUIRED' ||
          f.status === 'REVIEW_REQUIRED' ||
          f.status === 'STALE' ||
          f.status === 'CONFLICT_PENDING')
      );
    case 'STALE':
      return f.status === 'STALE';
    case 'VALIDATED':
      return f.validationStatus === 'VALIDATED';
    case 'CONFIRMED':
      return f.validationStatus === 'CONFIRMED' || f.status === 'CONFIRMED' || f.status === 'APPROVED';
    case 'MISSING':
      return f.status === 'MISSING' || f.status === 'MISSING_DATA';
    case 'INVALID':
      return f.validationStatus === 'INVALID' || f.status === 'INVALID';
    default:
      return f.status === mode;
  }
}

export function matchesFieldSearch(f: JavaExtractedField, query: string): boolean {
  const q = query.trim().toLowerCase();
  if (!q) return true;
  return (
    f.fieldCode.toLowerCase().includes(q) ||
    f.description.toLowerCase().includes(q) ||
    (f.value ?? '').toLowerCase().includes(q) ||
    (f.sourceDocument ?? '').toLowerCase().includes(q) ||
    (f.entityType ?? '').toLowerCase().includes(q)
  );
}

export function buildUnifiedFieldCollection(
  sessionId: string,
  baseFields: JavaExtractedField[],
  guarantorGroups: Array<{ num: number; fields: JavaExtractedField[] }>,
): UnifiedFieldEntry[] {
  const entries: UnifiedFieldEntry[] = baseFields.map((field) => {
    const et = (field.entityType ?? '').toUpperCase();
    const role: UnifiedFieldEntry['personRole'] =
      et === 'FIRM' ? 'FIRM' : et === 'PROPRIETOR' ? 'PROPRIETOR' : 'OTHER';
    return {
      sessionId,
      personId: role,
      personRole: role,
      guarantorNumber: null,
      field,
    };
  });

  for (const grp of guarantorGroups) {
    if (!isGuarantorActive(grp.fields)) continue;
    for (const field of grp.fields) {
      entries.push({
        sessionId,
        personId: `GUARANTOR_${grp.num}`,
        personRole: 'GUARANTOR',
        guarantorNumber: grp.num,
        field,
      });
    }
  }
  return entries;
}

export function formatDurationMs(ms: number): string {
  if (!Number.isFinite(ms) || ms < 0) return '0 ms';
  if (ms < 1000) return `${Math.round(ms)} ms`;
  const totalSec = Math.floor(ms / 1000);
  if (totalSec < 60) return `${totalSec} sec`;
  const mins = Math.floor(totalSec / 60);
  const secs = totalSec % 60;
  return secs > 0 ? `${mins} min ${secs} sec` : `${mins} min`;
}

export interface UnifiedDashboardStats {
  total: number;
  baseCount: number;
  guarantorCount: number;
  enabled: number;
  disabled: number;
  direct: number;
  calculatedTotal: number;
  calculatedPopulated: number;
  summariesTotal: number;
  summariesGenerated: number;
  extracted: number;
  missing: number;
  ambiguous: number;
  conflicts: number;
  invalid: number;
  validated: number;
  confirmed: number;
  needsReview: number;
  populatedEnabled: number;
  hasPendingReadinessIssues: boolean;
}

export function computeUnifiedDashboardStats(
  baseFields: JavaExtractedField[],
  unifiedFields: JavaExtractedField[],
): UnifiedDashboardStats {
  const scope = unifiedFields.length > 0 ? unifiedFields : baseFields;
  const baseCount = baseFields.length;
  const guarantorCount = Math.max(0, scope.length - baseCount);

  let enabled = 0;
  let disabled = 0;
  let direct = 0;
  let calculatedTotal = 0;
  let calculatedPopulated = 0;
  let summariesTotal = 0;
  let summariesGenerated = 0;
  let extracted = 0;
  let missing = 0;
  let ambiguous = 0;
  let conflicts = 0;
  let invalid = 0;
  let validated = 0;
  let confirmed = 0;
  let needsReview = 0;
  let populatedEnabled = 0;
  let hasPendingReadinessIssues = false;

  for (const f of scope) {
    if (!f.enabled || f.status === 'DISABLED') {
      disabled += 1;
      continue;
    }
    enabled += 1;

    const summaryField = isSummaryCode(f.fieldCode) || f.extractionStrategy === 'DEFERRED_SUMMARY';
    const calcField = f.extractionStrategy === 'CALCULATED';
    if (summaryField) {
      summariesTotal += 1;
      if (matchesFieldFilter(f, 'GENERATED')) summariesGenerated += 1;
    } else if (calcField) {
      calculatedTotal += 1;
      if (f.status === 'CALCULATED' || Boolean(f.value && f.value.trim())) calculatedPopulated += 1;
    } else {
      direct += 1;
    }

    if (matchesFieldFilter(f, 'EXTRACTED')) extracted += 1;
    if (matchesFieldFilter(f, 'MISSING')) missing += 1;
    if (f.status === 'AMBIGUOUS') ambiguous += 1;
    if (f.status === 'CONFLICT_PENDING') conflicts += 1;
    if (matchesFieldFilter(f, 'INVALID')) invalid += 1;
    if (matchesFieldFilter(f, 'VALIDATED')) validated += 1;
    if (matchesFieldFilter(f, 'CONFIRMED')) confirmed += 1;
    if (
      f.validationStatus === 'NEEDS_REVIEW' ||
      f.status === 'STALE' ||
      f.status === 'REVIEW_REQUIRED' ||
      f.status === 'DEFAULT' ||
      f.employeeVerificationStatus === 'CONFIRMATION_REQUIRED'
    ) {
      needsReview += 1;
    }

    if (Boolean(f.value && f.value.trim())) {
      populatedEnabled += 1;
    }

    if (
      f.status === 'CONFLICT_PENDING' ||
      f.status === 'AMBIGUOUS' ||
      f.status === 'INVALID' ||
      f.validationStatus === 'INVALID' ||
      f.status === 'REVIEW_REQUIRED' ||
      f.status === 'STALE' ||
      f.status === 'DEFAULT' ||
      f.status === 'MISSING' ||
      f.status === 'MISSING_DATA' ||
      f.validationStatus === 'NEEDS_REVIEW' ||
      f.employeeVerificationStatus === 'CONFIRMATION_REQUIRED'
    ) {
      hasPendingReadinessIssues = true;
    }
  }

  return {
    total: scope.length,
    baseCount,
    guarantorCount,
    enabled,
    disabled,
    direct,
    calculatedTotal,
    calculatedPopulated,
    summariesTotal,
    summariesGenerated,
    extracted,
    missing,
    ambiguous,
    conflicts,
    invalid,
    validated,
    confirmed,
    needsReview,
    populatedEnabled,
    hasPendingReadinessIssues,
  };
}

