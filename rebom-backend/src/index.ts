import { logger } from './logger';
import { stopEnrichmentScheduler } from './services/enrichmentScheduler';
import { shutdownTea } from './services/tea/teaService';
import { handleStartupFailure, startApolloServer } from './startup';

// Global error handlers to prevent process crashes (like Spring Boot)
// These ensure the service stays running even when unexpected errors occur
process.on('uncaughtException', (error: Error) => {
  logger.error({ 
    err: error,
    stack: error.stack 
  }, 'Uncaught Exception - Service will continue running');
  // Don't exit - let the service continue (unlike default Node.js behavior)
});

process.on('unhandledRejection', (reason: any, promise: Promise<any>) => {
  logger.error({ 
    err: reason,
    promise: promise 
  }, 'Unhandled Promise Rejection - Service will continue running');
  // Don't exit - let the service continue
});

// Handle graceful shutdown
process.on('SIGTERM', () => {
  logger.info('SIGTERM signal received - shutting down gracefully');
  stopEnrichmentScheduler();
  // kill running TEA runs and remove their files before exit
  shutdownTea();
  process.exit(0);
});

process.on('SIGINT', () => {
  logger.info('SIGINT signal received - shutting down gracefully');
  stopEnrichmentScheduler();
  shutdownTea();
  process.exit(0);
});

// The start path is in src/startup.ts (FDAW-538 design 3.3); a failed start logs and exits 1.
startApolloServer().catch(handleStartupFailure);
