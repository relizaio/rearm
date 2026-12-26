package main

import (
	"fmt"
	"io"
	"net/http"
	"testing"

	"oras.land/oras-go/v2/registry/remote/errcode"
)

// A registry may ask for a token before it answers a call. The place that
// gives tokens is a path of the registry of the tests, and it can fail in each
// of the ways of tokenAnswers.

const movedPath = "/moved" // where the token place sends a request on to

// spareRules is the number of rules for a token place that closes the
// connection without an answer. The client may ask again on another
// connection, and nobody says how often. Each such request takes a rule, and a
// request that finds no rule would get the 404 of the registry itself. So
// there are far more rules than requests, and a test fails when none is left.
const spareRules = 64

// tokenAnswer is one way in which the token place fails.
type tokenAnswer struct {
	name     string
	rules    int    // rules at the token path
	requests int    // requests at the token place; 0 stands for "one or more"
	moved    bool   // the token place sends the request on to movedPath
	limit    string // the registry limit in seconds, empty for the default
	handle   http.HandlerFunc
	code     apiErrorCode // the answer of the content routes
}

func tokenAnswers(sixTries bool) []tokenAnswer {
	all := []tokenAnswer{
		{name: "404", rules: 1, requests: 1, handle: plainStatus(404), code: codeRegistryUnavailable},
		{name: "404 with a registry code", rules: 1, requests: 1, handle: statusWithCode(404, errcode.ErrorCodeManifestUnknown), code: codeRegistryUnavailable},
		{name: "404 with a page", rules: 1, requests: 1, handle: statusWithBody(404, "text/html", "<html><body>nothing here</body></html>"), code: codeRegistryUnavailable},
		{name: "307 to a path that answers 404", rules: 1, requests: 2, moved: true, handle: answerThen(307, "Location", movedPath), code: codeRegistryUnavailable},
		{name: "400", rules: 1, requests: 1, handle: plainStatus(400), code: codeRegistryRefused},
		{name: "400 with the code of a missing file", rules: 1, requests: 1, handle: statusWithCode(400, errcode.ErrorCodeBlobUnknown), code: codeRegistryRefused},
		{name: "400 with the code of a missing file of a manifest", rules: 1, requests: 1, handle: statusWithCode(400, errcode.ErrorCodeManifestBlobUnknown), code: codeRegistryRefused},
		{name: "400 with the code of a wrong digest", rules: 1, requests: 1, handle: statusWithCode(400, errcode.ErrorCodeDigestInvalid), code: codeRegistryRefused},
		{name: "400 with the code of a call that is not supported", rules: 1, requests: 1, handle: statusWithCode(400, errcode.ErrorCodeUnsupported), code: codeRegistryRefused},
		{name: "401", rules: 1, requests: 1, handle: plainStatus(401), code: codeRegistryDenied},
		{name: "403", rules: 1, requests: 1, handle: plainStatus(403), code: codeRegistryDenied},
		{name: "405", rules: 1, requests: 1, handle: plainStatus(405), code: codeRegistryRefused},
		{name: "413", rules: 1, requests: 1, handle: plainStatus(413), code: codeRegistryRefused},
		{name: "422", rules: 1, requests: 1, handle: plainStatus(422), code: codeRegistryRefused},
		{name: "204", rules: 1, requests: 1, handle: plainStatus(204), code: codeRegistryResponseInvalid},
		{name: "200 without a token", rules: 1, requests: 1, handle: statusWithBody(200, "application/json", "{}"), code: codeRegistryResponseInvalid},
		{name: "200 with text", rules: 1, requests: 1, handle: statusWithBody(200, "text/plain", "no token here"), code: codeRegistryResponseInvalid},
		{name: "200 with no body", rules: 1, requests: 1, handle: plainStatus(200), code: codeRegistryResponseInvalid},
		{name: "200 with a cut body", rules: 1, requests: 1, handle: cutBody, code: codeRegistryUnavailable},
		{name: "connection closed", rules: spareRules, handle: hangUp, code: codeRegistryUnavailable},
		{name: "silent", rules: 1, requests: 1, limit: "1", handle: staySilent, code: codeRegistryTimeout},
	}
	if sixTries {
		// The client tries these statuses again, six times in all.
		all = append(all,
			tokenAnswer{name: "408", rules: 6, requests: 6, handle: plainStatus(408), code: codeRegistryUnavailable},
			tokenAnswer{name: "429", rules: 6, requests: 6, handle: plainStatus(429), code: codeRegistryBusy},
			tokenAnswer{name: "500", rules: 6, requests: 6, handle: plainStatus(500), code: codeRegistryUnavailable},
		)
	}
	return all
}

// challenge makes the registry answer the next request that matches with a
// request for a token.
func challenge(registry *memoryRegistry, method, pathPart string) {
	registry.addRule(&registryRule{method: method, pathPart: pathPart, handle: answerThen(401, "Www-Authenticate", tokenChallenge(registry, tokenPath))})
}

func tokenChallenge(registry *memoryRegistry, path string) string {
	return fmt.Sprintf(`Bearer realm="http://%s%s",service="example"`, registry.host, path)
}

// failToken makes the token place fail once in the way of kind.
func failToken(registry *memoryRegistry, kind tokenAnswer) {
	for range kind.rules {
		registry.addRule(&registryRule{method: http.MethodGet, pathPart: tokenPath, handle: kind.handle})
	}
	if kind.moved {
		registry.addRule(&registryRule{method: http.MethodGet, pathPart: movedPath, handle: plainStatus(404)})
	}
}

// tokenPlaceRequests counts the requests at the token place and gives the
// place of the first and of the last one in the list of the registry.
func tokenPlaceRequests(requests []registryRequest) (count, first, last int) {
	first, last = -1, -1
	for i, request := range requests {
		if request.method == http.MethodGet && (request.path == tokenPath || request.path == movedPath) {
			if first < 0 {
				first = i
			}
			last = i
			count++
		}
	}
	return count, first, last
}

// assertTokenRequests checks the requests at the token place, which was asked
// for a token rounds times, and that none of them found no rule. rules is the
// number of rules at the start; one of them in each round is the challenge.
func assertTokenRequests(t *testing.T, registry *memoryRegistry, kind tokenAnswer, rounds, rules int) {
	t.Helper()
	count, _, _ := tokenPlaceRequests(registry.recorded())
	left := registry.rulesLeft()
	switch {
	case count == 0:
		t.Fatal("no request at the token place")
	case kind.requests == 0:
		// One or more. Each took a rule, and rules are left, so none was
		// answered by the registry itself.
		if left == 0 || rules-left != count+rounds {
			t.Errorf("%d requests at the token place, %d of %d rules used", count, rules-left, rules)
		}
	case count != kind.requests*rounds || left != 0:
		t.Errorf("%d requests at the token place, want %d; %d rules left", count, kind.requests*rounds, left)
	}
}

func plainStatus(status int) http.HandlerFunc {
	return func(w http.ResponseWriter, _ *http.Request) { w.WriteHeader(status) }
}

func statusWithCode(status int, code string) http.HandlerFunc {
	return func(w http.ResponseWriter, _ *http.Request) { registryFailure(w, status, code) }
}

func statusWithBody(status int, contentType, body string) http.HandlerFunc {
	return func(w http.ResponseWriter, _ *http.Request) {
		w.Header().Set("Content-Type", contentType)
		w.WriteHeader(status)
		io.WriteString(w, body)
	}
}

// cutBody promises more bytes than it writes, so the answer ends early.
func cutBody(w http.ResponseWriter, _ *http.Request) {
	w.Header().Set("Content-Type", "application/json")
	w.Header().Set("Content-Length", "100")
	io.WriteString(w, `{"token":"exam`)
}

func staySilent(_ http.ResponseWriter, req *http.Request) { <-req.Context().Done() }
