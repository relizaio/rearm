import { createGraphqlServer, startGraphqlHttp } from './graphqlServer';
import { logger } from './logger';
import { initEncryption } from './services/encryptionService';
import { reencryptStoredSecrets } from './services/secretReencryptionService';
import { startEnrichmentScheduler } from './services/enrichmentScheduler';
import { logRawRepositoryCensus } from './services/oci';
import { productVersionWarning } from './services/bom/bomProcessingService';
import { configureTea } from './services/tea/teaService';
import { configureChildEnv } from './childEnv';

// The start path, apart from src/index.ts so a test can import it: importing this module registers no
// handler and starts nothing (FDAW-538 design 3.3).

export async function startApolloServer() {
  // Initialize encryption service: ENCRYPTION_PASSWORD/ENCRYPTION_SALT, else ENCRYPTION_KEY_DIR, else the
  // public default with an error line. Throws (rebom does not start) on a half-set pair or an unusable key file.
  initEncryption();

  // One line per process start when the deployment names no ReARM version
  const w = productVersionWarning(); if (w) logger.warn(w);

  // TEA operations: settings, the scratch root and its sweep (read once)
  configureTea(process.env);

  // Extra variable names for the tools rebom runs (REBOM_CHILD_ENV_PASSTHROUGH): read once, one log line
  configureChildEnv(process.env);

  // Start GraphQL server separately
  const server = createGraphqlServer();
  const { url } = await startGraphqlHttp(server, 4000);

  logger.info(`🚀 GraphQL Server ready at ${url}`);

  // Move stored secrets off the old keys (not awaited: decrypt reads them under an old key meanwhile)
  reencryptStoredSecrets().catch((err) => logger.error({ err }, 'Re-encryption of stored secrets failed'));

  // Start enrichment scheduler after server is ready
  startEnrichmentScheduler();

  // SQL-only census: rows still pending on-demand raw-repository resolution
  // (no OCI traffic; resolution itself happens lazily on raw fetches).
  logRawRepositoryCensus().catch((err) => {
    logger.error({ err }, 'Raw-repository census failed');
  });
}

/** What a failed start does: log it and exit 1 (`exit` is a parameter for the tests). */
export function handleStartupFailure(error: unknown, exit: (code: number) => void = (c) => process.exit(c)): void {
  logger.error({ err: error }, 'Failed to start Apollo Server');
  exit(1); // Only exit on startup failure
}
