import { ApolloClient, HttpLink, InMemoryCache } from '@apollo/client/core'
import { ErrorLink } from '@apollo/client/link/error'
import UploadHttpLink from "apollo-upload-client/UploadHttpLink.mjs";
import { onSeatRefusalError } from './seatRefusalModal'
import { authHeaderLink, sessionExpiryLink } from './graphqlAuthLinks'

const uploadLink = new UploadHttpLink({ uri: '/graphql', credentials: 'same-origin' })

// A license seat refusal (extensions.code LICENSE_SEAT_REFUSED) from any operation opens the
// blocking Sign-in refused dialog (TPF-168); the operation's own result still reaches its caller.
const seatRefusalLink = new ErrorLink(onSeatRefusalError)

export default new ApolloClient({
    // FDAW-176: the token is refreshed before every operation, and an HTTP 401 opens the session
    // dialog and holds the operation instead of reaching the caller's own error modal.
    link: authHeaderLink.concat(sessionExpiryLink).concat(seatRefusalLink).concat(uploadLink),
    cache: new InMemoryCache({})
})
