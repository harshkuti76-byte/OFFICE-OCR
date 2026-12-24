package com.officeocr.entity;

public enum ProcessingState {
    UPLOADED,
    QUEUED,
    PROCESSING,
    OCR_COMPLETED,
    EXTRACTION_COMPLETED,
    REVIEW_REQUIRED,
    READY_FOR_EXPORT,
    COMPLETED,
    FAILED,
    CANCELLED
}

