/**
 * Structured error types for rebom-backend
 * These errors are designed to cross the GraphQL boundary with structured information
 */

export class BomValidationError extends Error {
    constructor(
        message: string,
        public details?: {
            field?: string;
            value?: any;
            constraint?: string;
            [key: string]: any;
        }
    ) {
        super(message);
        this.name = 'BomValidationError';
        Error.captureStackTrace(this, this.constructor);
    }
}

export class BomStorageError extends Error {
    constructor(
        message: string,
        public cause?: Error,
        public context?: {
            bomId?: string;
            operation?: string;
            [key: string]: any;
        }
    ) {
        super(message);
        this.name = 'BomStorageError';
        Error.captureStackTrace(this, this.constructor);
    }
}

export class BomNotFoundError extends Error {
    constructor(
        message: string,
        public bomId?: string,
        public searchCriteria?: Record<string, any>
    ) {
        super(message);
        this.name = 'BomNotFoundError';
        Error.captureStackTrace(this, this.constructor);
    }
}

export class BomConversionError extends Error {
    constructor(
        message: string,
        public sourceFormat?: string,
        public targetFormat?: string,
        public cause?: Error
    ) {
        super(message);
        this.name = 'BomConversionError';
        Error.captureStackTrace(this, this.constructor);
    }
}

export class BomMergeError extends Error {
    constructor(
        message: string,
        public bomIds?: string[],
        public cause?: Error
    ) {
        super(message);
        this.name = 'BomMergeError';
        Error.captureStackTrace(this, this.constructor);
    }
}

export class OciStorageError extends Error {
    constructor(
        message: string,
        public operation?: 'push' | 'fetch',
        public uuid?: string,
        public cause?: Error
    ) {
        super(message);
        this.name = 'OciStorageError';
        Error.captureStackTrace(this, this.constructor);
    }
}

/**
 * Artifact/tag does not exist in the OCI registry (authoritative HTTP 404 from
 * the OCI artifact service). Distinct from transport/server errors so callers
 * can make durable decisions (e.g. probe another repository, stamp a
 * raw-missing marker) ONLY on a definitive not-found.
 */
export class OciNotFoundError extends Error {
    constructor(
        message: string,
        public tag?: string,
        public repository?: string
    ) {
        super(message);
        this.name = 'OciNotFoundError';
        Error.captureStackTrace(this, this.constructor);
    }
}

/**
 * Downloaded artifact bytes do not hash to the stored digest. Must NEVER be
 * swallowed or retried against a different artifact -- it names the exact
 * artifact whose integrity check failed.
 */
export class DigestValidationError extends Error {
    constructor(
        message: string,
        public tag?: string,
        public repository?: string,
        public expectedDigest?: string,
        public actualDigest?: string
    ) {
        super(message);
        this.name = 'DigestValidationError';
        Error.captureStackTrace(this, this.constructor);
    }
}

/**
 * An upload names a serialNumber that already exists at the same or a higher
 * version, with different bytes.
 *
 * There used to be a "replacement" path for this: it re-pushed both the raw and
 * the processed artifact at the existing uuid, mutating two stored artifacts and
 * the bytes behind an artifact row ReARM had already recorded and scanned. The
 * backend's own update path refuses the same upload; the create path a release
 * rebuild takes did not, so the rule depended on which door you came through.
 * Raw artifacts are immutable, so the answer is a refusal.
 */
export class BomVersionConflictError extends Error {
    constructor(
        message: string,
        public serialNumber: string,
        public storedVersion: string | number,
        public newVersion: string | number,
        public existingUuid: string
    ) {
        super(message);
        this.name = 'BomVersionConflictError';
        Error.captureStackTrace(this, this.constructor);
    }
}

/**
 * A document would continue a lineage (a serialNumber the organization already holds) that the
 * caller did not name. Raised only under the NEW_OR_NAMED lineage policy, which the TEA store passes
 * for documents fetched from a TEA source: who may continue a lineage is the ReARM backend's
 * decision, and rebom only refuses to do it unasked.
 */
export class BomLineageNotPermittedError extends Error {
    constructor(
        message: string,
        public serialNumber: string,
        public storedVersion: string | number | null,
        public newVersion: string | number | null,
        public existingUuid: string
    ) {
        super(message);
        this.name = 'BomLineageNotPermittedError';
        Error.captureStackTrace(this, this.constructor);
    }
}

/**
 * The raw copy of a stored upload is not there (meta.rawBomMissing, or no candidate repository holds
 * it) and the caller refused the processed substitute (FDAW-510 3.4 step 2): a merge input whose root
 * must be re-derived for another release from the raw copy fails the merge instead of using the
 * processed copy, which carries the first uploader's root. Names the serialNumber only.
 */
export class RawBomUnavailableError extends Error {
    constructor(public serialNumber: string) {
        super(`Raw BOM unavailable for ${serialNumber}: the processed substitute is not used here`);
        this.name = 'RawBomUnavailableError';
        Error.captureStackTrace(this, this.constructor);
    }
}

export class BomDataIntegrityError extends Error {
    constructor(
        message: string,
        public identifier: string,
        public count: number,
        public context?: {
            org?: string;
            version?: number;
            searchType?: string;
            [key: string]: any;
        }
    ) {
        super(message);
        this.name = 'BomDataIntegrityError';
        Error.captureStackTrace(this, this.constructor);
    }
}

/**
 * Why scoreBomProbe could not return a report. Callers (the ReARM backend) decide
 * on this value, never on the message text.
 */
export enum BomScoreErrorReason {
    UNKNOWN_PROFILE = 'UNKNOWN_PROFILE',
    INPUT_TOO_LARGE = 'INPUT_TOO_LARGE',
    INPUT_REFUSED = 'INPUT_REFUSED',
    TIMEOUT = 'TIMEOUT',
    CLI_UNAVAILABLE = 'CLI_UNAVAILABLE',
    CLI_FAILED = 'CLI_FAILED',
    REPORT_INVALID = 'REPORT_INVALID'
}

export class BomScoreError extends Error {
    constructor(
        public reason: BomScoreErrorReason,
        message: string
    ) {
        super(message);
        this.name = 'BomScoreError';
        Error.captureStackTrace(this, this.constructor);
    }
}

/**
 * Error code mapping for GraphQL responses
 */
export const ERROR_CODES = {
    BOM_VALIDATION_ERROR: 'BOM_VALIDATION_ERROR',
    BOM_STORAGE_ERROR: 'BOM_STORAGE_ERROR',
    BOM_NOT_FOUND: 'BOM_NOT_FOUND',
    BOM_CONVERSION_ERROR: 'BOM_CONVERSION_ERROR',
    BOM_MERGE_ERROR: 'BOM_MERGE_ERROR',
    OCI_STORAGE_ERROR: 'OCI_STORAGE_ERROR',
    BOM_DATA_INTEGRITY_ERROR: 'BOM_DATA_INTEGRITY_ERROR',
    BOM_VERSION_CONFLICT: 'BOM_VERSION_CONFLICT',
    BOM_LINEAGE_NOT_PERMITTED: 'BOM_LINEAGE_NOT_PERMITTED',
    BOM_SCORE_ERROR: 'BOM_SCORE_ERROR',
    // FDAW-513 3.2: the raw copy a holder-context read needs is not there (RawBomUnavailableError).
    RAW_BOM_UNAVAILABLE: 'RAW_BOM_UNAVAILABLE',
    INTERNAL_ERROR: 'INTERNAL_ERROR',
} as const;

export type ErrorCode = typeof ERROR_CODES[keyof typeof ERROR_CODES];

/**
 * Convert error to GraphQL error format
 */
export function toGraphQLError(error: Error): {
    message: string;
    extensions: {
        code: ErrorCode;
        details?: any;
    };
} {
    if (error instanceof BomValidationError) {
        return {
            message: error.message,
            extensions: {
                code: ERROR_CODES.BOM_VALIDATION_ERROR,
                details: error.details,
            },
        };
    }

    if (error instanceof BomStorageError) {
        return {
            message: error.message,
            extensions: {
                code: ERROR_CODES.BOM_STORAGE_ERROR,
                details: {
                    context: error.context,
                    cause: error.cause?.message,
                },
            },
        };
    }

    if (error instanceof BomNotFoundError) {
        return {
            message: error.message,
            extensions: {
                code: ERROR_CODES.BOM_NOT_FOUND,
                details: {
                    bomId: error.bomId,
                    searchCriteria: error.searchCriteria,
                },
            },
        };
    }

    if (error instanceof BomConversionError) {
        return {
            message: error.message,
            extensions: {
                code: ERROR_CODES.BOM_CONVERSION_ERROR,
                details: {
                    sourceFormat: error.sourceFormat,
                    targetFormat: error.targetFormat,
                    cause: error.cause?.message,
                },
            },
        };
    }

    if (error instanceof BomMergeError) {
        return {
            message: error.message,
            extensions: {
                code: ERROR_CODES.BOM_MERGE_ERROR,
                details: {
                    bomIds: error.bomIds,
                    cause: error.cause?.message,
                },
            },
        };
    }

    if (error instanceof OciStorageError) {
        return {
            message: error.message,
            extensions: {
                code: ERROR_CODES.OCI_STORAGE_ERROR,
                details: {
                    operation: error.operation,
                    uuid: error.uuid,
                    cause: error.cause?.message,
                },
            },
        };
    }

    if (error instanceof BomVersionConflictError) {
        return {
            message: error.message,
            extensions: {
                code: ERROR_CODES.BOM_VERSION_CONFLICT,
                details: {
                    serialNumber: error.serialNumber,
                    storedVersion: error.storedVersion,
                    newVersion: error.newVersion,
                    existingUuid: error.existingUuid,
                },
            },
        };
    }

    if (error instanceof BomLineageNotPermittedError) {
        return {
            message: error.message,
            extensions: {
                code: ERROR_CODES.BOM_LINEAGE_NOT_PERMITTED,
                details: {
                    serialNumber: error.serialNumber,
                    storedVersion: error.storedVersion,
                    newVersion: error.newVersion,
                    existingUuid: error.existingUuid,
                },
            },
        };
    }

    if (error instanceof BomDataIntegrityError) {
        return {
            message: error.message,
            extensions: {
                code: ERROR_CODES.BOM_DATA_INTEGRITY_ERROR,
                details: {
                    identifier: error.identifier,
                    count: error.count,
                    context: error.context,
                },
            },
        };
    }

    if (error instanceof RawBomUnavailableError) {
        return {
            message: error.message,
            extensions: {
                code: ERROR_CODES.RAW_BOM_UNAVAILABLE,
                details: {
                    serialNumber: error.serialNumber,
                },
            },
        };
    }

    if (error instanceof BomScoreError) {
        return {
            message: error.message,
            extensions: {
                code: ERROR_CODES.BOM_SCORE_ERROR,
                details: {
                    reason: error.reason,
                },
            },
        };
    }

    // Generic error
    return {
        message: error.message || 'An unexpected error occurred',
        extensions: {
            code: ERROR_CODES.INTERNAL_ERROR,
            details: {
                name: error.name,
            },
        },
    };
}
