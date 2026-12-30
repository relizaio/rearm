import pino from 'pino';
import pinoPretty from 'pino-pretty';
import { stripPurlQualifierCredentials, stripUrlCredentials } from './services/bom/urlCredentials';

// The levels LOG_LEVEL may name. The value is checked against this list before
// pino sees it: pino throws on an unknown level and accepts some names that are
// not levels (constructor, toString) as a level that prints nothing.
export const LOG_LEVELS: readonly pino.LevelWithSilent[] = ['trace', 'debug', 'info', 'warn', 'error', 'fatal', 'silent'];

// Logged once at start when LOG_LEVEL is not one of LOG_LEVELS. A constant: the
// value itself is never logged.
export const UNKNOWN_LOG_LEVEL_LINE = 'LOG_LEVEL is set to a value that is not a log level; using info. Log levels: trace, debug, info, warn, error, fatal, silent.';

export interface LogLevelChoice {
  level: pino.LevelWithSilent;
  unknownValue: boolean;
}

// LOG_LEVEL, trimmed and in any letter case, is the level. Absent, empty or
// whitespace only: debug when NODE_ENV is development, else info. Any other
// value: info, also under development, and unknownValue is true.
export function resolveLogLevel(env: { LOG_LEVEL?: string; NODE_ENV?: string }): LogLevelChoice {
  const given = (env.LOG_LEVEL ?? '').trim().toLowerCase();
  if (given === '') {
    return { level: env.NODE_ENV === 'development' ? 'debug' : 'info', unknownValue: false };
  }
  const known = LOG_LEVELS.find((l) => l === given);
  if (known === undefined) {
    return { level: 'info', unknownValue: true };
  }
  return { level: known, unknownValue: false };
}

// FDAW-472 3.3.6: a purl token, at the start of a string or after whitespace, a quote or a comma.
const PURL_TOKEN = /(^|[\s"',])(pkg:[^\s"',]+)/g;

function scrubString(value: string): string {
  if (!value.includes('pkg:') && !value.includes('://')) return value;
  let changed = false;
  const purlsDone = value.replace(PURL_TOKEN, (whole: string, before: string, purl: string) => {
    const stripped = stripPurlQualifierCredentials(purl);
    if (stripped === purl) return whole;
    changed = true;
    return before + stripped;
  });
  const done = stripUrlCredentials(changed ? purlsDone : value);
  return done === value ? value : done;
}

/**
 * FDAW-472 3.3.6: one log argument with URL credentials removed by the S10 rule: a string, and the string fields one
 * level deep of a plain object (an Error, an array and deeper objects are left as they are; a stated residual). Purl
 * tokens go through stripPurlQualifierCredentials, then the whole string through stripUrlCredentials. The value
 * itself when nothing changes.
 */
export function scrubLogValue(value: unknown): unknown {
  if (typeof value === 'string') return scrubString(value);
  if (value !== null && typeof value === 'object' && !Array.isArray(value) && !(value instanceof Error)) {
    let copy: Record<string, unknown> | null = null;
    for (const [key, field] of Object.entries(value as Record<string, unknown>)) {
      if (typeof field !== 'string') continue;
      const scrubbed = scrubString(field);
      if (scrubbed === field) continue;
      if (copy === null) copy = { ...(value as Record<string, unknown>) };
      copy[key] = scrubbed;
    }
    return copy ?? value;
  }
  return value;
}

/** The pino hook that passes every argument of a log call through scrubLogValue (FDAW-472 3.3.6). */
export const scrubHooks = {
  logMethod(this: pino.Logger, args: Parameters<pino.LogFn>, method: pino.LogFn) {
    return method.apply(this, args.map(scrubLogValue) as Parameters<pino.LogFn>);
  }
};

const logLevelChoice = resolveLogLevel(process.env);
const logLevel = logLevelChoice.level;
const logType = process.env.LOG_TYPE || 'plain';

export let logger = logType === 'json'
  ? pino({
      level: logLevel,
      hooks: scrubHooks,
      formatters: {
        // Uppercase, as the ReARM backend writes it: one log query covers all services.
        level: (label) => {
          return { level: label.toUpperCase() };
        }
      },
      timestamp: pino.stdTimeFunctions.isoTime
    })
  : pino(
      {
        level: logLevel,
        hooks: scrubHooks
      },
      pinoPretty({
        colorize: true,
        translateTime: 'yyyy-mm-dd HH:MM:ss.l',
        ignore: 'pid,hostname'
      })
    );

if (logLevelChoice.unknownValue) {
  logger.warn(UNKNOWN_LOG_LEVEL_LINE);
}

export type Logger = typeof logger;
