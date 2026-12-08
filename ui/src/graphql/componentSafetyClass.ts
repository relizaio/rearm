import gql from 'graphql-tag'

// The manufacturer-assigned safety class of a component or product: the current class per scheme
// and every declaration, newest first. User schema only (a signed-in user, never an API key).

const CLASS_FIELDS = `
    scheme level reason riskFileReference declaredBy declaredByName declaredAt
`

const CLASSES_FIELDS = `
    component canDeclare current { ${CLASS_FIELDS} } history { ${CLASS_FIELDS} }
`

export const COMPONENT_SAFETY_CLASSES = gql`
    query ComponentSafetyClasses($component: ID!) {
        componentSafetyClasses(component: $component) { ${CLASSES_FIELDS} }
    }
`

export const RELEASE_COMPONENT_SAFETY_CLASSES = gql`
    query ComponentSafetyClassesOfRelease($release: ID!) {
        componentSafetyClassesOfRelease(release: $release) { ${CLASSES_FIELDS} }
    }
`

export const DECLARE_COMPONENT_SAFETY_CLASS = gql`
    mutation DeclareComponentSafetyClass($component: ID!, $declaration: SafetyClassDeclarationInput!) {
        declareComponentSafetyClass(component: $component, declaration: $declaration) { ${CLASSES_FIELDS} }
    }
`
