package main

import (
	"errors"
	"net/http"

	"oras.land/oras-go/v2/registry/remote"
	"oras.land/oras-go/v2/registry/remote/auth"
	"oras.land/oras-go/v2/registry/remote/errcode"
)

// unanswered marks a registry call that ended without an answer to it. The
// client of the registry returns an answer whenever the request was answered,
// whatever the status. An error in its place means that nothing answered the
// request itself: no connection, a connection that broke, or a step before
// the request that failed, such as the request for a token. Such an error
// says nothing about the content that was asked for or sent.
type unanswered struct{ err error }

func (e *unanswered) Error() string { return e.err.Error() }
func (e *unanswered) Unwrap() error { return e.err }

// refusedStep gives the request before the call that was answered with an
// error status, nil when there is none. The client of the registry returns
// such a status as an error for a request of its own alone, such as the one
// for a token. The copy is without the text of that answer, so the log does
// not hold it.
func (e *unanswered) refusedStep() *errcode.ErrorResponse {
	var answer *errcode.ErrorResponse
	if !errors.As(e.err, &answer) {
		return nil
	}
	return &errcode.ErrorResponse{Method: answer.Method, URL: answer.URL, StatusCode: answer.StatusCode}
}

// answerMarker marks every error of the client below it as unanswered.
type answerMarker struct{ client remote.Client }

func (m *answerMarker) Do(req *http.Request) (*http.Response, error) {
	resp, err := m.client.Do(req)
	if err != nil {
		return nil, &unanswered{err}
	}
	return resp, nil
}

// contentRepository is the client of the content routes for one repository.
// Its errors are marked. The old routes have a client of their own.
type contentRepository struct {
	Repository *remote.Repository
	login      *auth.Client
}

// newContentRepository builds the client of the content routes on a repository
// value and a login that nothing else uses.
func newContentRepository(repository *remote.Repository, login *auth.Client) *contentRepository {
	repository.Client = &answerMarker{client: login}
	return &contentRepository{Repository: repository, login: login}
}
