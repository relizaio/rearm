import { readFileSync, readdirSync, existsSync } from 'fs'
import { join } from 'path'
import { fileURLToPath } from 'url'
import { buildSchema, extendSchema, parse, GraphQLEnumType, type GraphQLSchema } from 'graphql'

/**
 * TEST-ONLY (it reads the backend schema off disk with `fs`): the CE and Pro GraphQL schemas
 * the *SchemaDrift / *Coercion specs validate UI documents against. One loader for all of
 * them. Each spec used to carry its own copy, and eleven read `schema.graphqls` alone: when
 * the schema was split into several files all eleven broke together, at module load, so
 * every test in them stopped running and nothing said so.
 *
 * A schema is every `.graphql` / `.graphqls` file under the directory, joined -- the set the
 * backend loads (`schema/**` + `*.graphql*`) and serves on /graphql, the endpoint the UI talks
 * to. Globbing rather than naming the files is deliberate: the next split needs no change
 * here. scripts/validate-graphql.mjs reads the same set.
 *
 * CE ships in this repo, so it loads eagerly and a missing or unbuildable CE schema fails the
 * suite. Pro lives in the sibling rearm-core checkout: absent means null, and the Pro checks
 * gate on it with `it.runIf(proSchema)` so they report SKIPPED rather than a silent pass.
 *
 * The CE backend sources are read here as well, for the one spec that asks whether CE resolves a
 * field its schema declares (teaProfileSchemaDrift.spec.ts, the TPF-257 canary): a schema file that
 * is synced alone declares a field the backend cannot answer. `ceSchemaSdl` is the joined schema
 * text `ceSchema` is built from, `ceDgsSources()` the Java sources of the CE data fetchers, read
 * lazily on the first call (45 specs import this module and one needs them), and `bindsDgsField`
 * the pure reader of a data fetcher binding.
 */
const CE_SCHEMA_DIR = fileURLToPath(new URL(
    '../../../backend/src/main/resources/schema/', import.meta.url))
const PRO_SCHEMA_DIR = process.env.REARM_PRO_SCHEMA || fileURLToPath(new URL(
    '../../../../rearm-core/backend/src/main/resources/schema/', import.meta.url))

/** The joined text of the schema files under `dir`, or null when it holds none. */
function readSchemaSdl (dir: string): string | null {
    if (!existsSync(dir)) return null
    const files = readdirSync(dir, { recursive: true, encoding: 'utf8' })
        .filter(f => /\.graphqls?$/.test(f)).sort()
    return files.length ? files.map(f => readFileSync(join(dir, f), 'utf8')).join('\n') : null
}

/** The schema under `dir`, or null when it holds no schema files. Throws if they do not build. */
function loadSchemaDir (dir: string): GraphQLSchema | null {
    const sdl = readSchemaSdl(dir)
    return sdl === null ? null : buildSchema(sdl)
}

const ceSdl = readSchemaSdl(CE_SCHEMA_DIR)
if (ceSdl === null) throw new Error(`CE mirror schema not found at ${CE_SCHEMA_DIR}`)
/** The joined text `ceSchema` is built from, for specs that derive a variant of it. */
export const ceSchemaSdl: string = ceSdl

/**
 * Fields of shared documents that the CE schema declares only after its next backend sync. The UI is built against
 * the Pro schema and ships ahead of that sync, so the CE checks assume them; once CE declares them this adds nothing
 * and can be removed.
 */
function withFieldsAwaitingSync (schema: GraphQLSchema): GraphQLSchema {
    if (schema.getType('ComponentsNotScanned')) return schema
    const counts = parse(`
        type ComponentsNotScanned { at: DateTime notScanned: Int! partlyLookedUp: Int! }
        extend type DependencyTrackMetrics { componentsNotScanned: ComponentsNotScanned }`)
    if (schema.getType('DtrackScanState')) return extendSchema(schema, counts)
    return extendSchema(extendSchema(schema, counts), parse(`
        enum DtrackScanState { NOT_SUBMITTED SUBMITTED SCANNED SCAN_INCOMPLETE NOT_SCANNABLE SUBMISSION_FAILED FETCH_FAILED }
        enum BucketRestReason { INGEST_ABORTED PASS_ABORTED INGEST_FAILED RUN_NOT_COMPLETED RUN_NOT_ENDED DATA_NOT_LOADED }
        type ArtifactScanIncomplete { reason: BucketRestReason! at: DateTime! components: Int! }
        extend type DependencyTrackMetrics { dependencyTrackProject: ID scanState: DtrackScanState scanIncomplete: ArtifactScanIncomplete }`))
}
export const ceSchema: GraphQLSchema = withFieldsAwaitingSync(buildSchema(ceSdl))
export const proSchema: GraphQLSchema | null = loadSchemaDir(PRO_SCHEMA_DIR)

const CE_DGS_DIR = fileURLToPath(new URL(
    '../../../backend/src/main/java/io/reliza/ws/', import.meta.url))
let ceDgsSourcesCache: readonly string[] | null | undefined

/**
 * The text of every `.java` file under the CE data fetcher directory, recursively, in sorted order;
 * null when the directory does not exist or holds no Java file. Read on the first call and kept.
 */
export function ceDgsSources (): readonly string[] | null {
    if (ceDgsSourcesCache !== undefined) return ceDgsSourcesCache
    let texts: string[] | null = null
    if (existsSync(CE_DGS_DIR)) {
        const files = readdirSync(CE_DGS_DIR, { recursive: true, encoding: 'utf8' })
            .filter(f => f.endsWith('.java')).sort()
        if (files.length) texts = files.map(f => readFileSync(join(CE_DGS_DIR, f), 'utf8'))
    }
    ceDgsSourcesCache = texts
    return texts
}

/** Java source without block comments and without lines that hold only a `//` comment. */
function stripJavaComments (src: string): string {
    return src.replace(/\/\*[\s\S]*?\*\//g, '').replace(/^\s*\/\/.*$/gm, '')
}

function escapeRegExp (text: string): string {
    return text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
}

/**
 * Whether any of the Java sources binds a data fetcher to `parentType.field`: an `@DgsData(...)`
 * annotation with exactly those two names as its `parentType` and `field` attributes, in either
 * order, with any white space between the tokens. Comments are ignored, the two names are matched
 * whole, and null or an empty list answers false.
 */
export function bindsDgsField (javaSources: readonly string[] | null, parentType: string, field: string): boolean {
    if (!javaSources) return false
    const p = `parentType\\s*=\\s*"${escapeRegExp(parentType)}"`
    const f = `field\\s*=\\s*"${escapeRegExp(field)}"`
    const binding = new RegExp(`@DgsData\\(\\s*(?:${p}\\s*,\\s*${f}|${f}\\s*,\\s*${p})\\s*\\)`)
    return javaSources.some(src => binding.test(stripJavaComments(src)))
}

/** The member names of enum `name` in `schema`, in declaration order. */
export function enumValuesOf (schema: GraphQLSchema, name: string): string[] {
    const type = schema.getType(name)
    if (!(type instanceof GraphQLEnumType)) throw new Error(`${name} is not an enum in this schema`)
    return type.getValues().map(v => v.name)
}
