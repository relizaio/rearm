package main

import (
	"context"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"testing"

	"oras.land/oras-go/v2/errdef"
	"oras.land/oras-go/v2/registry/remote/errcode"
)

// unansweredStatusCode is the code for a call that ended because a request
// before it was answered with the status.
func unansweredStatusCode(status int) apiErrorCode {
	switch {
	case status < 400:
		return codeRegistryResponseInvalid
	case status == 401, status == 403:
		return codeRegistryDenied
	case status == 404, status == 408:
		return codeRegistryUnavailable
	case status == 429:
		return codeRegistryBusy
	case status < 500:
		return codeRegistryRefused
	}
	return codeRegistryUnavailable
}

// The code for a call without an answer speaks about the registry, whatever
// the error holds.
func TestCodeOfACallWithoutAnAnswer(t *testing.T) {
	contentCodes := map[apiErrorCode]bool{
		codeNotFound: true, codeBlobUnknown: true, codeManifestUnknown: true, codeDigestMismatch: true,
		codeTooLarge: true, codeTagExists: true, codeTagChanged: true,
	}
	operations := map[registryOperation]string{registryRead: "read", registryWrite: "write"}
	check := func(t *testing.T, op registryOperation, name string, err error, want apiErrorCode) {
		t.Helper()
		got := mapRegistryError(op, nil, contextState{}, fmt.Errorf("call failed: %w", &unanswered{err}))
		if got != want {
			t.Errorf("%s, %s: code = %s, want %s", operations[op], name, got, want)
		}
		if contentCodes[got] || got == codeRegistryUnsupported {
			t.Errorf("%s, %s: %s does not speak about the call", operations[op], name, got)
		}
	}
	for op := range operations {
		for status := 100; status < 600; status++ {
			if status == http.StatusOK {
				continue
			}
			want := unansweredStatusCode(status)
			check(t, op, fmt.Sprint(status), registryAnswer(status), want)
			for _, code := range []string{errcode.ErrorCodeDigestInvalid, errcode.ErrorCodeBlobUnknown,
				errcode.ErrorCodeManifestBlobUnknown, errcode.ErrorCodeUnsupported} {
				check(t, op, fmt.Sprint(status, " ", code), registryAnswer(status, code), want)
			}
		}
		check(t, op, "network error", &net.OpError{Op: "dial", Err: errors.New("no route")}, codeRegistryUnavailable)
		check(t, op, "unexpected end", io.ErrUnexpectedEOF, codeRegistryUnavailable)
		check(t, op, "plain error", errors.New("plain"), codeRegistryResponseInvalid)
		check(t, op, "not found", errdef.ErrNotFound, codeRegistryUnavailable)
	}
	check(t, registryRead, "over the size", errdef.ErrSizeExceedsLimit, codeRegistryResponseInvalid)
	check(t, registryWrite, "over the size", errdef.ErrSizeExceedsLimit, codeRegistryRefused)
}

// What ended the call from the side of the caller or of the service comes first.
func TestOrderOfTheReasonsForACallWithoutAnAnswer(t *testing.T) {
	notFound := &unanswered{registryAnswer(http.StatusNotFound)}
	for _, c := range []struct {
		name  string
		body  error
		state contextState
		err   error
		want  apiErrorCode
	}{
		{"body too short", errBodyTooShort, contextState{}, notFound, codeSizeMismatch},
		{"body too short, inside the mark", nil, contextState{}, &unanswered{errBodyTooShort}, codeSizeMismatch},
		{"limit", nil, contextState{context.Canceled, errRegistryLimit}, notFound, codeRegistryTimeout},
		{"caller gone", nil, contextState{context.Canceled, context.Canceled}, notFound, codeClientClosed},
		{"fault of the service", nil, contextState{}, &unanswered{&serviceError{errors.New("no client")}}, codeInternal},
		{"nothing of these", nil, contextState{}, notFound, codeRegistryUnavailable},
	} {
		if got := mapRegistryError(registryWrite, c.body, c.state, c.err); got != c.want {
			t.Errorf("%s: code = %s, want %s", c.name, got, c.want)
		}
	}
}

// carryOutThen makes the registry take the next matching write to its end,
// store it, and then go on with then in place of its own answer.
func carryOutThen(registry *memoryRegistry, method, pathPart string, store func(*http.Request, []byte), then http.HandlerFunc) {
	registry.addRule(&registryRule{method: method, pathPart: pathPart, handle: func(w http.ResponseWriter, req *http.Request) {
		body, err := io.ReadAll(req.Body)
		if err != nil {
			return
		}
		store(req, body)
		then(w, req)
	}})
}

func countOf(registry *memoryRegistry, method string) int {
	count := 0
	for _, request := range registry.recorded() {
		if request.method == method {
			count++
		}
	}
	return count
}

// A manifest write whose answer is lost is answered with a code about the
// registry. It may be stored, and the tag read back tells.
func TestManifestWriteWithoutAnAnswer(t *testing.T) {
	content := newTableContent()
	for _, c := range []struct {
		name   string
		expect string
		then   http.HandlerFunc
		writes int // the client sends the write again after a 500, six times in all
	}{
		{"connection closed", "", hangUp, 1},
		{"connection closed, digest expected", "&expect=" + digestOf(content.old), hangUp, 1},
		{"500", "", plainStatus(500), 6},
	} {
		t.Run(c.name, func(t *testing.T) {
			logs := observeLog(t)
			registry, service := startUploads(t)
			content.fill(registry, true, "")
			for range c.writes {
				carryOutThen(registry, http.MethodPut, "/manifests/"+tableTag, func(req *http.Request, body []byte) {
					registry.putManifest(testRepo, tableTag, req.Header.Get("Content-Type"), body)
				}, c.then)
			}
			before := registry.storedManifests()

			assertRefusedWith(t, write(t, service, writeTarget(tableTag, c.expect), content.image), codeRegistryUnavailable, "")
			assertOnlyFailure(t, logs, codeRegistryUnavailable)
			if got := countOf(registry, http.MethodPut); got != c.writes {
				t.Errorf("%d write requests, want %d", got, c.writes)
			}
			if got, want := registry.tagNames(testRepo, tableTag), digestOf([]byte(content.image)); got != want {
				t.Errorf("the tag names %s, want the manifest that was sent, %s", got, want)
			}
			// The registry drops the old manifest when no tag holds it.
			if got := registry.storedManifests(); got != before {
				t.Errorf("%d manifests stored, want %d", got, before)
			}
		})
	}
}

// The same for a file: a lookup tells that it is stored.
func TestUploadWithoutAnAnswer(t *testing.T) {
	logs := observeLog(t)
	registry, service := startUploads(t)
	file := []byte("file one")
	carryOutThen(registry, http.MethodPut, uploads, func(_ *http.Request, body []byte) {
		registry.putFile(testRepo, body)
	}, hangUp)

	assertRefusedWith(t, upload(t, service, file), codeRegistryUnavailable, "")
	assertOnlyFailure(t, logs, codeRegistryUnavailable)
	if answer := head(t, service, fileTarget(digestOf(file))); answer.status != http.StatusOK {
		t.Errorf("lookup of the file: status = %d, want 200", answer.status)
	}
}
