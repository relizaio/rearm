package main

import (
	"context"
	"errors"
	"net/http"
	"net/url"
	"slices"

	"github.com/gin-gonic/gin"
	"oras.land/oras-go/v2/errdef"
	"oras.land/oras-go/v2/registry/remote"
)

const (
	defaultTagPageSize = 100
	maxQueryBytes      = 2048
)

// contentAPI holds what the handlers of the content routes share.
type contentAPI struct {
	limits        contentLimits
	streams       slots // file transfers in work
	manifestCalls slots // manifest reads and writes in work
	tagLocks      tagLocks
}

func newContentAPI(limits contentLimits) *contentAPI {
	return &contentAPI{
		limits:        limits,
		streams:       make(slots, limits.maxStreams),
		manifestCalls: make(slots, maxManifestCalls),
	}
}

type tagListAnswer struct {
	Tags []string `json:"tags"`
	Next string   `json:"next,omitempty"`
}

// tagPage is one page of the tags of a repository. next is empty on the last
// page, else the value for the last parameter of the call for the next page.
type tagPage struct {
	tags []string
	next string
}

// listTags answers GET /v1/tags with one page of the tags of a repository, in
// the order of the registry.
func (a *contentAPI) listTags(c *gin.Context) {
	query, failure := parseContentQuery(c.Request, "repo", "n", "last")
	if failure != nil {
		a.writeError(c, *failure)
		return
	}
	repo, err := validateRepo(query.Get("repo"))
	if err != nil {
		a.writeError(c, apiFailure{code: codeInvalidRepo, detail: "repo", err: err})
		return
	}
	size := min(defaultTagPageSize, a.limits.maxPageSize)
	if query.Has("n") {
		n, err := parseWholeNumber(query.Get("n"), 1, int64(a.limits.maxPageSize))
		if err != nil {
			a.writeError(c, apiFailure{code: codeInvalidParameter, detail: "n", err: err})
			return
		}
		size = int(n)
	}
	last := query.Get("last")
	if query.Has("last") {
		if err := validateTag(last); err != nil {
			a.writeError(c, apiFailure{code: codeInvalidTag, detail: "last", err: err})
			return
		}
	}

	page, code, err := a.fetchTagPage(c.Request.Context(), repo, size, last)
	if err != nil {
		a.writeRegistryError(c, repo, code, err)
		return
	}
	a.writeAnswer(c, http.StatusOK, tagListAnswer{Tags: page.tags, Next: page.next})
}

// writeRegistryError answers a failed registry call. A cached client whose
// login was denied is dropped, so that the next call builds it again.
func (a *contentAPI) writeRegistryError(c *gin.Context, repo string, code apiErrorCode, err error) {
	a.writeRegistryFailure(c, repo, apiFailure{code: code, err: err})
}

func (a *contentAPI) writeRegistryFailure(c *gin.Context, repo string, failure apiFailure) {
	if failure.code == codeRegistryDenied {
		invalidateOrasClient(repo)
	}
	a.writeError(c, failure)
}

// parseContentQuery checks what the reading routes have in common: no request
// body, and a query that parseQuery accepts.
func parseContentQuery(r *http.Request, known ...string) (url.Values, *apiFailure) {
	if statesBody(r) {
		return nil, &apiFailure{code: codeInvalidParameter, detail: "body",
			err: errors.New("the route takes no request body")}
	}
	return parseQuery(r, known...)
}

// parseQuery checks what all content routes have in common: a query of limited
// length that can be decoded, and each of the parameters the route knows at
// most once. Other parameters are ignored.
func parseQuery(r *http.Request, known ...string) (url.Values, *apiFailure) {
	if len(r.URL.RawQuery) > maxQueryBytes {
		return nil, &apiFailure{code: codeInvalidParameter, detail: "query",
			err: errors.New("the query string is too long")}
	}
	query, err := url.ParseQuery(r.URL.RawQuery)
	if err != nil {
		return nil, &apiFailure{code: codeInvalidParameter, detail: "query", err: err}
	}
	for _, name := range known {
		if len(query[name]) > 1 {
			return nil, &apiFailure{code: codeInvalidParameter, detail: name,
				err: errors.New("the parameter is given more than once")}
		}
	}
	return query, nil
}

// fetchTagPage asks the registry for one page of at most size tags after last,
// with one tag list request. The code is set when the error is.
func (a *contentAPI) fetchTagPage(parent context.Context, repo string, size int, last string) (tagPage, apiErrorCode, error) {
	repository, err := newTagListRepository(repo, size)
	if err != nil {
		err = &serviceError{err}
		return tagPage{}, mapRegistryError(registryRead, nil, contextState{}, err), err
	}
	page := tagPage{tags: []string{}}
	ctx, cancel := context.WithTimeoutCause(parent, a.limits.registryTimeout, errRegistryLimit)
	defer cancel()
	err = repository.Tags(ctx, last, func(tags []string) error {
		page.tags = append(page.tags, tags...)
		return nil
	})
	state := stateOf(ctx)

	more := errors.Is(err, errdef.ErrTooManyPages)
	if err != nil && !more {
		return tagPage{}, mapRegistryError(registryRead, nil, state, err), err
	}
	// A page after last never holds last itself. A registry that ignores last
	// gives the same tags each time, and a caller that follows next would never
	// come to an end. The whole page counts, not what is left of it below.
	if last != "" && slices.Contains(page.tags, last) {
		return tagPage{}, codeRegistryResponseInvalid,
			errors.New("the registry ignored last: its page holds the tag it should start after")
	}
	// Not every registry keeps to the page size it was asked for.
	if len(page.tags) > size {
		page.tags = page.tags[:size]
		more = true
	}
	if more {
		if len(page.tags) == 0 {
			// Without a tag there is no way to ask for the next page, and an
			// answer without next would say that the list is complete.
			return tagPage{}, codeRegistryResponseInvalid,
				errors.New("the registry named a further page after an empty one")
		}
		page.next = page.tags[len(page.tags)-1]
	}
	return page, "", nil
}

// newTagListRepository builds a repository value for one tag list request. It
// has the host, login and client of NewOrasClient. The page settings are fields
// of the value, so the cached clients, which other requests use, are not
// touched. With one page at most, the library reports a further page as
// errdef.ErrTooManyPages without asking for it.
func newTagListRepository(repo string, pageSize int) (*remote.Repository, error) {
	client, err := NewOrasClient(repo)
	if err != nil {
		return nil, err
	}
	client.content.Repository.TagListPageSize = pageSize
	client.content.Repository.TagListMaxPages = 1
	return client.content.Repository, nil
}
