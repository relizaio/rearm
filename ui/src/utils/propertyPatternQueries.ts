import gql from 'graphql-tag'

// Feature-set property patterns and repository properties. Every document is written out (no interpolation) so
// scripts/validate-graphql.mjs checks it. The repository property reads run with fetchPolicy 'no-cache' at every
// call site: clearRepositoryProperties answers a Boolean, so nothing would update a cached property list.

export const PREVIEW_DEPENDENCY_PATTERN_QUERY = gql`
query previewDependencyPattern($orgUuid: ID!, $pattern: DependencyPatternInput!) {
    previewDependencyPattern(orgUuid: $orgUuid, pattern: $pattern) {
        matches { component { uuid name } branch { uuid name } status matchedBy { key value source } }
        componentsInScope
        nearMisses { component { uuid name } entries { key value source } entriesTruncated }
        nearMissesTruncated
    }
}`

export const REPOSITORY_PROPERTY_KEYS_QUERY = gql`
query repositoryPropertyKeys($orgUuid: ID!) {
    repositoryPropertyKeys(orgUuid: $orgUuid) { keys { key source repositories } truncated }
}`

export const VCS_REPOSITORY_PROPERTIES_QUERY = gql`
query vcsRepositoryProperties($vcs: ID!) {
    vcsRepository(vcs: $vcs) { uuid org properties { key value source syncedAt } }
}`

export const COMPONENT_REPOSITORY_PROPERTIES_QUERY = gql`
query componentRepositoryProperties($componentUuid: ID!) {
    component(componentUuid: $componentUuid) {
        uuid
        vcsRepositoryDetails { uuid name uri }
        properties { key value source syncedAt }
    }
}`

export const CLEAR_REPOSITORY_PROPERTIES_MUTATION = gql`
mutation clearRepositoryProperties($vcsUuid: ID!, $source: PropertySource!) {
    clearRepositoryProperties(vcsUuid: $vcsUuid, source: $source)
}`
