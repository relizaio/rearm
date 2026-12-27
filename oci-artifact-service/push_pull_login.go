package main

import (
	"context"
	"errors"
	"net/http"
	"net/url"
	"strings"
	"time"

	"oras.land/oras-go/v2/registry/remote/auth"
)

// pushPullTokens holds the tokens of /push and /pull for every repository.
// The content routes keep theirs elsewhere: calls that ask for the same token
// at the same time share one request and its result, and the two kinds of
// routes have time limits of their own.
var pushPullTokens = auth.NewCache()

// limitedTokens is a token cache with a time limit on fetching a token. The
// client of the registry calls Set to fetch one, and for the header of a basic
// login, which sends nothing. The time covers the request for the token with
// its retries, its answer, and the wait for another call that fetches the same
// token. The time of a transfer does not count.
type limitedTokens struct {
	auth.Cache
	limit time.Duration
}

func (t limitedTokens) Set(ctx context.Context, registry string, scheme auth.Scheme, key string, fetch func(context.Context) (string, error)) (string, error) {
	ctx, cancel := context.WithTimeout(ctx, t.limit)
	defer cancel()
	return t.Cache.Set(ctx, registry, scheme, key, fetch)
}

// tokenStepError is a failed token step whose text names an address by its
// scheme, host and port. The error itself is the one of the client below.
type tokenStepError struct {
	err  error
	text string
}

func (e *tokenStepError) Error() string { return e.text }
func (e *tokenStepError) Unwrap() error { return e.err }

// pushPullLogin is the client of /push and /pull.
type pushPullLogin struct{ login *auth.Client }

// newPushPullLogin builds the client on a login that nothing else uses.
func newPushPullLogin(login *auth.Client, limit time.Duration) *pushPullLogin {
	login.Cache = limitedTokens{pushPullTokens, limit}
	return &pushPullLogin{login}
}

// Do cuts the addresses in the error of a token step. The client below gives
// an error of the transport as it is, and puts the method and address of the
// registry request before the error of a token step. That part stays.
func (p *pushPullLogin) Do(req *http.Request) (*http.Response, error) {
	resp, err := p.login.Do(req)
	if err == nil {
		return resp, nil
	}
	step := errors.Unwrap(err)
	if _, transport := err.(*url.Error); transport || step == nil {
		return nil, err
	}
	return nil, &tokenStepError{err: err, text: tokenStepText(err.Error(), step.Error())}
}

// tokenStepText cuts the addresses in the text of the step at the end of the
// text of an error, or in all of it when the step does not stand there.
func tokenStepText(text, step string) string {
	request, found := strings.CutSuffix(text, step)
	if !found {
		return withoutPaths(text)
	}
	return request + withoutPaths(step)
}
