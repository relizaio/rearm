package main

import (
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"oras.land/oras-go/v2/registry/remote/errcode"
)

// The tests of this file go through each call that the content routes make to
// the registry. The registry asks for a token at that call, or answers it, and
// the test looks at the answer of the service and at what the registry got.

const tableTag = "v1"

// tableContent is what the registry holds before a case, and what is written.
type tableContent struct {
	config  []byte
	files   [][]byte
	entries [][]byte
	old     []byte // the manifest the tag names in the state "stored"
	image   string // an image manifest that names the three files
	index   string // an index that names the three entries
}

func newTableContent() tableContent {
	c := tableContent{config: []byte(`{"a":1}`)}
	var layers []string
	for _, name := range []string{"one", "two", "three"} {
		file := []byte("file " + name)
		c.files = append(c.files, file)
		layers = append(layers, descriptorOf(dataType, file))
		c.entries = append(c.entries, []byte(imageManifest(descriptorOf(configType, c.config), "", title("entry "+name))))
	}
	c.old = []byte(imageManifest(descriptorOf(configType, c.config), "", title("old")))
	c.image = imageManifest(descriptorOf(configType, c.config), strings.Join(layers, ","))
	c.index = indexManifest(entriesOf(c.entries...))
	return c
}

// fill stores the content. With stored, the tag names the old manifest.
// Without it the tag names nothing and the digest missing is not stored.
func (c tableContent) fill(registry *memoryRegistry, stored bool, missing string) {
	for _, file := range append([][]byte{c.config}, c.files...) {
		if stored || digestOf(file) != missing {
			registry.putFile(testRepo, file)
		}
	}
	for _, entry := range c.entries {
		if stored || digestOf(entry) != missing {
			registry.putManifest(testRepo, digestOf(entry), manifestType, entry)
		}
	}
	if stored {
		registry.putManifest(testRepo, tableTag, manifestType, c.old)
	} else {
		registry.putManifest(testRepo, digestOf(c.old), manifestType, c.old)
	}
}

func (r *memoryRegistry) storedManifests() int {
	r.mu.Lock()
	defer r.mu.Unlock()
	count := 0
	for _, manifests := range r.manifests {
		count += len(manifests)
	}
	return count
}

// tableCall is one call of the service to the registry.
type tableCall struct {
	name       string
	method     string // of the request to the registry
	pathPart   string // of the request to the registry
	missing    string // the digest that is not stored in the state "not stored"
	noBody     bool   // the caller sent a HEAD
	sideBySide bool   // other lookups of the same write run beside this one
	states     []bool // stored, not stored
	send       func(t *testing.T, service *httptest.Server) serviceAnswer
}

func tableCalls(c tableContent) []tableCall {
	both := []bool{true, false}
	file, entry, old := digestOf(c.files[1]), digestOf(c.entries[1]), digestOf(c.old)
	tagPath := "/manifests/" + tableTag
	writeImage := func(more ...string) func(*testing.T, *httptest.Server) serviceAnswer {
		return func(t *testing.T, service *httptest.Server) serviceAnswer {
			return write(t, service, writeTarget(tableTag, more...), c.image)
		}
	}
	writeTheIndex := func(more ...string) func(*testing.T, *httptest.Server) serviceAnswer {
		return func(t *testing.T, service *httptest.Server) serviceAnswer {
			return writeIndex(t, service, writeTarget(tableTag, more...), c.index)
		}
	}
	return []tableCall{
		{name: "tag list", method: http.MethodGet, pathPart: "/tags/list", states: both,
			send: func(t *testing.T, service *httptest.Server) serviceAnswer {
				return get(t, service, "/v1/tags?repo="+testRepo)
			}},
		{name: "manifest read", method: http.MethodGet, pathPart: tagPath, states: both,
			send: func(t *testing.T, service *httptest.Server) serviceAnswer {
				return get(t, service, manifestTarget(tableTag))
			}},
		{name: "manifest lookup", method: http.MethodHead, pathPart: tagPath, noBody: true, states: both,
			send: func(t *testing.T, service *httptest.Server) serviceAnswer {
				return head(t, service, manifestTarget(tableTag))
			}},
		{name: "file lookup", method: http.MethodHead, pathPart: "/blobs/" + file, missing: file, noBody: true, states: both,
			send: func(t *testing.T, service *httptest.Server) serviceAnswer {
				return head(t, service, fileTarget(file))
			}},
		{name: "file read", method: http.MethodGet, pathPart: "/blobs/" + file, missing: file, states: both,
			send: func(t *testing.T, service *httptest.Server) serviceAnswer {
				return get(t, service, fileTarget(file))
			}},
		{name: "upload", method: http.MethodPost, pathPart: uploads, missing: file, states: both,
			send: func(t *testing.T, service *httptest.Server) serviceAnswer {
				return upload(t, service, c.files[1])
			}},
		{name: "image write, lookup of a file", method: http.MethodHead, pathPart: "/blobs/" + file, missing: file,
			sideBySide: true, states: both, send: writeImage()},
		{name: "image write, absent expected, lookup of the tag", method: http.MethodHead, pathPart: tagPath, states: both,
			send: writeImage("&expect=absent")},
		{name: "image write, digest expected, lookup of the tag", method: http.MethodHead, pathPart: tagPath, states: both,
			send: writeImage("&expect=" + old)},
		{name: "image write, the write", method: http.MethodPut, pathPart: tagPath, states: both, send: writeImage()},
		// With the tag stored, a write that expects none ends at the lookup
		// of the tag. With no tag, so does a write that expects a digest.
		{name: "image write, absent expected, the write", method: http.MethodPut, pathPart: tagPath, states: []bool{false},
			send: writeImage("&expect=absent")},
		{name: "image write, digest expected, the write", method: http.MethodPut, pathPart: tagPath, states: []bool{true},
			send: writeImage("&expect=" + old)},
		{name: "index write, lookup of an entry", method: http.MethodHead, pathPart: "/manifests/" + entry, missing: entry,
			sideBySide: true, states: both, send: writeTheIndex()},
		{name: "index write, absent expected, lookup of the tag", method: http.MethodHead, pathPart: tagPath, states: both,
			send: writeTheIndex("&expect=absent")},
		{name: "index write, digest expected, lookup of the tag", method: http.MethodHead, pathPart: tagPath, states: both,
			send: writeTheIndex("&expect=" + old)},
		{name: "index write, the write", method: http.MethodPut, pathPart: tagPath, states: both, send: writeTheIndex()},
	}
}

// takesSixTries says whether the slow cases run on this call: one read, one
// lookup before a write and one write, with the tag stored.
func takesSixTries(call tableCall, stored bool) bool {
	switch call.name {
	case "manifest lookup", "image write, absent expected, lookup of the tag", "image write, the write":
		return stored
	}
	return false
}

func stateName(stored bool) string {
	if stored {
		return "stored"
	}
	return "not stored"
}

// fileWrite is the second request of an upload, the one with the file. The
// registry has given a token for the first one by then.
func fileWrite(c tableContent) tableCall {
	return tableCall{name: "upload, the file", method: http.MethodPut, pathPart: uploads, missing: digestOf(c.files[1]), states: []bool{true, false},
		send: func(t *testing.T, service *httptest.Server) serviceAnswer {
			return upload(t, service, c.files[1])
		}}
}

func isWrite(method string) bool {
	switch method {
	case http.MethodPost, http.MethodPut, http.MethodPatch, http.MethodDelete:
		return true
	}
	return false
}

func writeRequests(requests []registryRequest) int {
	count := 0
	for _, request := range requests {
		if isWrite(request.method) {
			count++
		}
	}
	return count
}

// assertAnswerOf checks the status, the code and the detail. The answer to a
// HEAD has a code only.
func assertAnswerOf(t *testing.T, call tableCall, answer serviceAnswer, code apiErrorCode, detail string) {
	t.Helper()
	if call.noBody {
		assertRefusedHead(t, answer, code)
	} else {
		assertRefusedWith(t, answer, code, detail)
	}
}

// registryState is what a failed call must leave as it is.
type registryState struct {
	tag              string
	files, manifests int
}

func (r *memoryRegistry) state() registryState {
	return registryState{r.tagNames(testRepo, tableTag), r.storedFiles(), r.storedManifests()}
}

func assertSameState(t *testing.T, registry *memoryRegistry, before registryState) {
	t.Helper()
	if got := registry.state(); got != before {
		t.Errorf("the registry holds %+v, before %+v", got, before)
	}
}

// When the registry wants a token and the token place does not give one, the
// registry has not said anything about the content, and no answer says
// anything about it. After the first request at the token place no write
// arrives, and the tag, the files and the manifests are as before. The write
// that was answered with the request for a token has arrived by then.
func TestCallsWithoutAToken(t *testing.T) {
	content := newTableContent()
	for _, call := range tableCalls(content) {
		for _, stored := range call.states {
			for _, kind := range tokenAnswers(takesSixTries(call, stored)) {
				t.Run(call.name+", "+stateName(stored)+", "+kind.name, func(t *testing.T) {
					logs := observeLog(t)
					var settings []string
					if kind.limit != "" {
						settings = []string{envContentRegistryTimeout, kind.limit}
					}
					registry, service := startUploads(t, settings...)
					content.fill(registry, stored, call.missing)
					before := registry.state()
					challenge(registry, call.method, call.pathPart)
					failToken(registry, kind)
					rules := registry.rulesLeft()

					assertAnswerOf(t, call, call.send(t, service), kind.code, "")
					assertOnlyFailure(t, logs, kind.code)

					// The list is read when the handler has returned.
					assertTokenRequests(t, registry, kind, 1, rules)
					requests := registry.recorded()
					_, first, last := tokenPlaceRequests(requests)
					want := 0
					if isWrite(call.method) {
						want = 1 // the write that was answered with the request for a token
					}
					if got := writeRequests(requests[:first]); got != want {
						t.Errorf("%d writes before the first request at the token place, want %d", got, want)
					}
					if got := writeRequests(requests[first:]); got != 0 {
						t.Errorf("%d writes after the first request at the token place: %v", got, requests[first:])
					}
					// Lookups that run side by side may arrive later, and are no fault.
					if later := requests[last+1:]; !call.sideBySide && len(later) != 0 {
						t.Errorf("requests after the last one at the token place: %v", later)
					}
					assertSameState(t, registry, before)
				})
			}
		}
	}
}

// The same at the places a reader looks for first: content that is there.
func TestStoredContentWithoutAToken(t *testing.T) {
	content := newTableContent()
	for _, c := range []struct {
		name, pathPart string
		send           func(*testing.T, *httptest.Server) serviceAnswer
		noBody         bool
	}{
		{name: "write that expects no tag", pathPart: "/manifests/" + tableTag,
			send: func(t *testing.T, service *httptest.Server) serviceAnswer {
				return write(t, service, writeTarget(tableTag, "&expect=absent"), content.image)
			}},
		{name: "write that expects the digest of the tag", pathPart: "/manifests/" + tableTag,
			send: func(t *testing.T, service *httptest.Server) serviceAnswer {
				return write(t, service, writeTarget(tableTag, "&expect="+digestOf(content.old)), content.image)
			}},
		{name: "write of a manifest whose files are stored", pathPart: "/blobs/" + digestOf(content.config),
			send: func(t *testing.T, service *httptest.Server) serviceAnswer {
				return write(t, service, writeTarget(tableTag), content.image)
			}},
		{name: "lookup of a manifest", pathPart: "/manifests/" + tableTag, noBody: true,
			send: func(t *testing.T, service *httptest.Server) serviceAnswer {
				return head(t, service, manifestTarget(tableTag))
			}},
	} {
		t.Run(c.name, func(t *testing.T) {
			logs := observeLog(t)
			registry, service := startUploads(t)
			content.fill(registry, true, "")
			before := registry.state()
			challenge(registry, http.MethodHead, c.pathPart)
			registry.addRule(&registryRule{method: http.MethodGet, pathPart: tokenPath, handle: plainStatus(404)})

			assertAnswerOf(t, tableCall{noBody: c.noBody}, c.send(t, service), codeRegistryUnavailable, "")
			assertOnlyFailure(t, logs, codeRegistryUnavailable)
			if left := registry.rulesLeft(); left != 0 {
				t.Errorf("%d rules left", left)
			}
			if got := writeRequests(registry.recorded()); got != 0 {
				t.Errorf("%d write requests", got)
			}
			assertSameState(t, registry, before)
		})
	}
}

// The answer "not found" of the registry itself speaks about the content, also
// when it comes after a token was given.
func TestCallsTheRegistryAnswersNotFound(t *testing.T) {
	content := newTableContent()
	file, entry := digestOf(content.files[1]), digestOf(content.entries[1])
	for _, call := range append(tableCalls(content), fileWrite(content)) {
		code, detail := codeNotFound, ""
		written := "" // the manifest the tag names afterwards, when the write goes on
		switch call.name {
		case "image write, lookup of a file":
			code, detail = codeBlobUnknown, file
		case "index write, lookup of an entry":
			code, detail = codeManifestUnknown, entry
		case "image write, absent expected, lookup of the tag":
			written = content.image
		case "index write, absent expected, lookup of the tag":
			written = content.index
		case "image write, digest expected, lookup of the tag", "index write, digest expected, lookup of the tag":
			code = codeTagChanged
		}
		for _, withToken := range []bool{false, true} {
			if withToken && call.name == fileWrite(content).name {
				continue // it is sent with the token of the first request
			}
			name := call.name
			if withToken {
				name += ", after a token"
			}
			t.Run(name, func(t *testing.T) {
				logs := observeLog(t)
				registry, service := startUploads(t)
				content.fill(registry, call.states[0], "")
				before := registry.state()
				if withToken {
					challenge(registry, call.method, call.pathPart)
					registry.addRule(&registryRule{method: http.MethodGet, pathPart: tokenPath, handle: giveToken})
				}
				registry.addRule(&registryRule{method: call.method, pathPart: call.pathPart, handle: statusWithCode(404, errcode.ErrorCodeNameUnknown)})

				answer := call.send(t, service)
				if left := registry.rulesLeft(); left != 0 {
					t.Errorf("%d rules left", left)
				}
				if written != "" {
					if answer.status != http.StatusCreated {
						t.Errorf("answer = %d %s, want 201", answer.status, answer.body)
					}
					if got, want := registry.tagNames(testRepo, tableTag), digestOf([]byte(written)); got != want {
						t.Errorf("the tag names %q, want %q", got, want)
					}
					return
				}
				assertAnswerOf(t, call, answer, code, detail)
				assertOnlyFailure(t, logs, code)
				assertSameState(t, registry, before)
			})
		}
	}
}

// When the registry itself refuses the call, the answer speaks about the
// registry, and the tag stays.
func TestCallsTheRegistryRefuses(t *testing.T) {
	content := newTableContent()
	type refusal struct {
		name   string
		token  bool // the registry asks for a token first, gets one, and asks again
		tries  int
		status int
		code   apiErrorCode
	}
	for _, call := range append(tableCalls(content), fileWrite(content)) {
		for _, stored := range call.states {
			kinds := []refusal{{name: "403", tries: 1, status: 403, code: codeRegistryDenied}}
			if call.name != fileWrite(content).name {
				kinds = append(kinds, refusal{name: "401 again after a token", token: true, tries: 1, status: 401, code: codeRegistryDenied})
			}
			if takesSixTries(call, stored) {
				kinds = append(kinds,
					refusal{name: "429", tries: 6, status: 429, code: codeRegistryBusy},
					refusal{name: "500", tries: 6, status: 500, code: codeRegistryUnavailable},
				)
			}
			for _, kind := range kinds {
				t.Run(call.name+", "+stateName(stored)+", "+kind.name, func(t *testing.T) {
					logs := observeLog(t)
					registry, service := startUploads(t)
					content.fill(registry, stored, call.missing)
					before := registry.state()
					if kind.token {
						challenge(registry, call.method, call.pathPart)
						registry.addRule(&registryRule{method: http.MethodGet, pathPart: tokenPath, handle: giveToken})
						challenge(registry, call.method, call.pathPart)
					} else {
						for range kind.tries {
							registry.addRule(&registryRule{method: call.method, pathPart: call.pathPart, handle: plainStatus(kind.status)})
						}
					}

					assertAnswerOf(t, call, call.send(t, service), kind.code, "")
					assertOnlyFailure(t, logs, kind.code)
					if left := registry.rulesLeft(); left != 0 {
						t.Errorf("%d rules left", left)
					}
					assertSameState(t, registry, before)
				})
			}
		}
	}
}

// A registry that calls the content too large or wrong speaks about the content
// of a write. A call that sends no content is refused.
func TestCallsTheRegistryRefusesForTheirContent(t *testing.T) {
	content := newTableContent()
	for _, call := range append(tableCalls(content), fileWrite(content)) {
		for _, c := range []struct {
			name   string
			handle http.HandlerFunc
			write  apiErrorCode
		}{
			{"413", plainStatus(413), codeTooLarge},
			{"400 with the code of a wrong digest", statusWithCode(400, errcode.ErrorCodeDigestInvalid), codeDigestMismatch},
			{"400 with the code of a missing file", statusWithCode(400, errcode.ErrorCodeBlobUnknown), codeBlobUnknown},
		} {
			t.Run(call.name+", "+c.name, func(t *testing.T) {
				logs := observeLog(t)
				registry, service := startUploads(t)
				content.fill(registry, call.states[0], call.missing)
				before := registry.state()
				registry.addRule(&registryRule{method: call.method, pathPart: call.pathPart, handle: c.handle})
				code := codeRegistryRefused
				if isWrite(call.method) {
					code = c.write
				}

				assertAnswerOf(t, call, call.send(t, service), code, "")
				assertOnlyFailure(t, logs, code)
				if left := registry.rulesLeft(); left != 0 {
					t.Errorf("%d rules left", left)
				}
				assertSameState(t, registry, before)
			})
		}
	}
}

// A manifest write that needs a token is sent a second time when the token is
// there, and only then.
func TestManifestWriteThatNeedsAToken(t *testing.T) {
	content := newTableContent()
	start := func(t *testing.T, token http.HandlerFunc) (*memoryRegistry, serviceAnswer, registryState) {
		registry, service := startUploads(t)
		content.fill(registry, true, "")
		before := registry.state()
		challenge(registry, http.MethodPut, "/manifests/"+tableTag)
		registry.addRule(&registryRule{method: http.MethodGet, pathPart: tokenPath, handle: token})
		return registry, write(t, service, writeTarget(tableTag), content.image), before
	}
	assertRequests := func(t *testing.T, registry *memoryRegistry, writes int) {
		t.Helper()
		waitForHandlers(t)
		requests := registry.recorded()
		tokens, _, _ := tokenPlaceRequests(requests)
		if got := writeRequests(requests); got != writes || tokens != 1 || registry.rulesLeft() != 0 {
			t.Errorf("%d writes and %d requests for a token, want %d and 1; %d rules left", got, tokens, writes, registry.rulesLeft())
		}
	}
	t.Run("token given", func(t *testing.T) {
		registry, answer, _ := start(t, giveToken)
		assertWritten(t, answer, content.image, manifestType, tableTag)
		assertRequests(t, registry, 2)
		if got, want := registry.tagNames(testRepo, tableTag), digestOf([]byte(content.image)); got != want {
			t.Errorf("the tag names %q, want %q", got, want)
		}
	})
	t.Run("no token", func(t *testing.T) {
		registry, answer, before := start(t, plainStatus(404))
		assertRefusedWith(t, answer, codeRegistryUnavailable, "")
		assertRequests(t, registry, 1)
		assertSameState(t, registry, before)
	})
}

// A token place that says nothing is waited for as long as the registry
// itself, and the place of the call is free afterwards.
func TestSilentTokenPlaceOnEachRoute(t *testing.T) {
	content := newTableContent()
	for _, call := range tableCalls(content) {
		switch call.name {
		case "tag list", "manifest read", "manifest lookup", "file lookup", "file read", "upload", "image write, the write":
		default:
			continue // another call of a route that is in the list
		}
		t.Run(call.name, func(t *testing.T) {
			logs := observeLog(t)
			registry, service := startUploads(t, envContentRegistryTimeout, "1", envContentMaxStreams, "1")
			content.fill(registry, true, "")
			challenge(registry, call.method, call.pathPart)
			registry.addRule(&registryRule{method: http.MethodGet, pathPart: tokenPath, handle: staySilent})

			start := time.Now()
			assertAnswerOf(t, call, call.send(t, service), codeRegistryTimeout, "")
			if took := time.Since(start); took < time.Second {
				t.Errorf("the answer came after %s, before the limit", took)
			}
			assertOnlyFailure(t, logs, codeRegistryTimeout) // the handler has returned
			if answer := call.send(t, service); answer.status >= 300 {
				t.Errorf("the next request: answer = %d %s", answer.status, answer.body)
			}
		})
	}
}

// The log line for a token place that refuses holds its status and its host,
// and neither its path, its query nor what it answered.
func TestTokenPlaceInTheLog(t *testing.T) {
	content := newTableContent()
	for _, call := range tableCalls(content) {
		if call.name != "manifest read" && call.name != "image write, the write" {
			continue
		}
		t.Run(call.name, func(t *testing.T) {
			logs := observeLog(t)
			registry, service := startUploads(t)
			content.fill(registry, true, "")
			registry.addRule(&registryRule{method: call.method, pathPart: call.pathPart,
				handle: answerThen(401, "Www-Authenticate", tokenChallenge(registry, tokenPath+"/office?desk=seven"))})
			registry.addRule(&registryRule{method: http.MethodGet, pathPart: tokenPath, handle: statusWithCode(400, errcode.ErrorCodeDigestInvalid)})

			assertAnswerOf(t, call, call.send(t, service), codeRegistryRefused, "")
			assertOnlyFailure(t, logs, codeRegistryRefused)
			line := failureLines(logs)[0]
			if got := fmt.Sprint(line["token_status"]); got != "400" {
				t.Errorf("token_status = %s, want 400", got)
			}
			for _, name := range []string{"registry_status", "registry_code"} {
				if got, ok := line[name]; ok {
					t.Errorf("%s = %v in the line of a token place", name, got)
				}
			}
			text := fmt.Sprint(line["error"])
			if !strings.Contains(text, registry.host) {
				t.Errorf("the line does not name the host: %s", text)
			}
			for _, part := range []string{tokenPath, "office", "desk", "seven", "scope", "digest invalid", "refused", errcode.ErrorCodeDigestInvalid} {
				if strings.Contains(text, part) {
					t.Errorf("the line holds %q: %s", part, text)
				}
			}
		})
	}
}
