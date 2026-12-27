package main

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"io"
	"math/rand/v2"
	"net/http"
	"net/http/httptest"
	"path"
	"strconv"
	"strings"
	"testing"
	"time"

	"go.uber.org/zap/zaptest/observer"
	"oras.land/oras-go/v2/errdef"
	"oras.land/oras-go/v2/registry/remote/errcode"
)

const (
	tokenPause = 400 * time.Millisecond // three of them are longer than a limit of one second
	pieces     = 12
	piecePause = 100 * time.Millisecond // all of them are longer than a limit of one second
)

func lateToken(w http.ResponseWriter, req *http.Request) {
	time.Sleep(tokenPause)
	giveToken(w, req)
}

// quietToken gives no token while the service waits for it, and gives one
// when the service waits for longer than a test may take.
func quietToken(w http.ResponseWriter, req *http.Request) {
	select {
	case <-req.Context().Done():
	case <-time.After(longWait):
		giveToken(w, req)
	}
}

// tokenInDrops starts an answer and then sends it in single bytes, with the
// same end as quietToken.
func tokenInDrops(w http.ResponseWriter, req *http.Request) {
	w.Header().Set("Content-Type", "application/json")
	for end := time.Now().Add(longWait); req.Context().Err() == nil && time.Now().Before(end); time.Sleep(piecePause) {
		w.Write([]byte(" "))
		w.(http.Flusher).Flush()
	}
	giveToken(w, req)
}

func pushContent(t *testing.T, service *httptest.Server, content []byte) serviceAnswer {
	t.Helper()
	contentType, body := pushForm(t, testRepo, "v1", content)
	return send(t, service, http.MethodPost, "/push", contentType, body)
}

// assertHostsOnly checks that each line with an error names the registry by
// its host and holds no path, and gives the number of these lines.
func assertHostsOnly(t *testing.T, logs *observer.ObservedLogs, registry *memoryRegistry) int {
	t.Helper()
	count := 0
	for _, entry := range logs.All() {
		text, ok := entry.ContextMap()["error"].(string)
		if !ok {
			continue
		}
		count++
		if !strings.Contains(text, `"http://`+registry.host+`/..."`) {
			t.Errorf("%s: the line does not name the host: %s", entry.Message, text)
		}
		for _, part := range []string{"/v2/", tokenPath, movedPath, "scope"} {
			if strings.Contains(text, part) {
				t.Errorf("%s: the line holds %q: %s", entry.Message, part, text)
			}
		}
	}
	return count
}

func TestPushWaitsForATokenUpToTheLimit(t *testing.T) {
	t.Setenv(envPushPullTokenTimeout, "1")
	for name, handle := range map[string]http.HandlerFunc{"no answer": quietToken, "single bytes": tokenInDrops} {
		t.Run(name, func(t *testing.T) {
			logs := observeLog(t)
			registry := newMemoryRegistry(t)
			service := startService(t)
			challenge(registry, http.MethodHead, "/manifests/")
			registry.addRule(&registryRule{method: http.MethodGet, pathPart: tokenPath, handle: handle})

			start := time.Now()
			answer := pushContent(t, service, []byte("a file"))
			if took := time.Since(start); took < time.Second || took > longWait/2 {
				t.Errorf("the answer came after %s, the limit is one second", took)
			}
			if answer.status != http.StatusBadRequest {
				t.Errorf("status = %d, want 400", answer.status)
			}
			text := string(answer.body)
			if !strings.Contains(text, `"http://`+registry.host+`/...": `) || !strings.Contains(text, context.DeadlineExceeded.Error()) ||
				strings.Contains(text, tokenPath) {
				t.Errorf("answer = %s", text)
			}
			if lines := assertHostsOnly(t, logs, registry); lines != 2 {
				t.Errorf("%d log lines with an error, want 2", lines)
			}
		})
	}
}

// Each of the five tries of /pull has a limit of its own. The second one
// here gets the answer of the registry that the tag is not there.
func TestPullWaitsForATokenUpToTheLimit(t *testing.T) {
	t.Setenv(envPushPullTokenTimeout, "1")
	logs := observeLog(t)
	registry := newMemoryRegistry(t)
	service := startService(t)
	challenge(registry, http.MethodGet, "/manifests/")
	registry.addRule(&registryRule{method: http.MethodGet, pathPart: tokenPath, handle: quietToken})

	start := time.Now()
	answer := get(t, service, pullTarget(testRepo, "v1"))
	if took := time.Since(start); took < time.Second || took > longWait/2 {
		t.Errorf("the answer came after %s, the limit is one second", took)
	}
	if answer.status != http.StatusNotFound {
		t.Errorf("answer = %d %s, want 404", answer.status, answer.body)
	}
	tries := logs.FilterFieldKey("attempt").All()
	if len(tries) != 1 || !strings.Contains(tries[0].ContextMap()["error"].(string), context.DeadlineExceeded.Error()) {
		t.Errorf("lines of a failed try: %v", tries)
	}
}

// slowUploads makes the next two uploads, of the file and of the config, be
// read in pieces with a pause.
func slowUploads(registry *memoryRegistry) {
	for range 2 {
		registry.addRule(&registryRule{method: http.MethodPut, pathPart: "/blobs/uploads/", goOn: true, handle: func(_ http.ResponseWriter, req *http.Request) {
			var body bytes.Buffer
			for range pieces {
				io.CopyN(&body, req.Body, req.ContentLength/pieces)
				time.Sleep(piecePause)
			}
			io.Copy(&body, req.Body)
			req.Body = io.NopCloser(&body)
		}})
	}
}

// slowDownloads sends the file and the config in the same way.
func slowDownloads(registry *memoryRegistry) {
	for range 2 {
		registry.addRule(&registryRule{method: http.MethodGet, pathPart: "/blobs/", handle: func(w http.ResponseWriter, req *http.Request) {
			digest := path.Base(req.URL.Path)
			registry.mu.Lock()
			content := registry.files[testRepo][digest]
			registry.mu.Unlock()
			w.Header().Set("Docker-Content-Digest", digest)
			w.Header().Set("Content-Length", strconv.Itoa(len(content)))
			size := len(content) / pieces
			for i := range pieces {
				w.Write(content[i*size : (i+1)*size])
				w.(http.Flusher).Flush()
				time.Sleep(piecePause)
			}
			w.Write(content[pieces*size:])
		}})
	}
}

// The limit is for one token. It does not run while a file is on its way, and
// what one token took does not count for the next one.
func TestTransfersOutlastTheTokenLimit(t *testing.T) {
	t.Setenv(envPushPullTokenTimeout, "1")
	registry := newMemoryRegistry(t)
	service := startService(t)
	content := make([]byte, 8<<20) // more than a connection holds in its buffers
	rand.NewChaCha8([32]byte{}).Read(content)

	timed := func(name string, tokens int, atLeast time.Duration, call func() serviceAnswer) serviceAnswer {
		t.Helper()
		before, _, _ := tokenPlaceRequests(registry.recorded())
		start := time.Now()
		answer := call()
		if took := time.Since(start); took < atLeast {
			t.Errorf("%s took %s, want %s or more", name, took, atLeast)
		}
		if answer.status != http.StatusOK {
			t.Errorf("%s: status = %d: %.300s", name, answer.status, answer.body)
		}
		if after, _, _ := tokenPlaceRequests(registry.recorded()); after-before != tokens {
			t.Errorf("%s: %d tokens, want %d", name, after-before, tokens)
		}
		if left := registry.rulesLeft(); left != 0 {
			t.Errorf("%s: %d rules left", name, left)
		}
		return answer
	}

	// A token for the lookup, one for writing, and a new one after the upload.
	challenge(registry, http.MethodHead, "/manifests/")
	registry.addRule(&registryRule{method: http.MethodPost, pathPart: "/blobs/uploads/", handle: answerThen(401, "Www-Authenticate",
		tokenChallenge(registry, tokenPath)+`,scope="repository:`+testRepo+`:pull,push"`)})
	challenge(registry, http.MethodPut, "/manifests/")
	for range 3 {
		registry.addRule(&registryRule{method: http.MethodGet, pathPart: tokenPath, handle: lateToken})
	}
	slowUploads(registry)
	timed("push", 3, 3*tokenPause+pieces*piecePause, func() serviceAnswer { return pushContent(t, service, content) })

	challenge(registry, http.MethodGet, "/manifests/")
	challenge(registry, http.MethodGet, "/blobs/")
	for range 2 {
		registry.addRule(&registryRule{method: http.MethodGet, pathPart: tokenPath, handle: lateToken})
	}
	slowDownloads(registry)
	answer := timed("pull", 2, 2*tokenPause+pieces*piecePause, func() serviceAnswer { return get(t, service, pullTarget(testRepo, "v1")) })
	assertPulled(t, answer, content)
}

// The registry may want a new token for the manifest, also after it has said
// in an earlier answer that it lists the referrers of a manifest.
func TestPushSendsTheManifestAgainWithANewToken(t *testing.T) {
	registry := newMemoryRegistry(t)
	service := startService(t)
	// After this header the client library hands a manifest on without a copy.
	registry.addRule(&registryRule{method: http.MethodPut, pathPart: "/manifests/", goOn: true, handle: func(w http.ResponseWriter, _ *http.Request) {
		w.Header().Set("OCI-Subject", digestOf(nil))
	}})
	manifestRequests := []int{1, 2, 2}
	// The last file is there already: only its manifest is sent.
	for i, content := range []string{"one file", "another file", "another file"} {
		if i > 0 {
			challenge(registry, http.MethodPut, "/manifests/")
			registry.addRule(&registryRule{method: http.MethodGet, pathPart: tokenPath, handle: giveToken})
		}
		before := len(registry.recorded())
		answer := pushContent(t, service, []byte(content))
		if answer.status != http.StatusOK {
			t.Errorf("push %d: answer = %d %s", i, answer.status, answer.body)
		}
		puts := 0
		for _, request := range registry.recorded()[before:] {
			if request.method == http.MethodPut && strings.Contains(request.path, "/manifests/") {
				puts++
			}
		}
		if puts != manifestRequests[i] {
			t.Errorf("push %d sent the manifest %d times, want %d", i, puts, manifestRequests[i])
		}
		assertPulled(t, get(t, service, pullTarget(testRepo, "v1")), []byte(content))
	}
}

// The answer of /push holds the error as it is, but for the addresses in what
// went wrong with a token.
func TestPushAnswerNamesTheTokenPlaceByItsHost(t *testing.T) {
	const (
		start  = `Error Pushing Artifact: %!(EXTRA *oras.CopyError=failed to perform `
		lookup = start + `"Exists" on destination: HEAD "http://registry/v2/example/files/manifests/sha256:c7d850237bb8a867fb20c6210ff9fc1c78b369cbac942aa2bf0b51d2f4278784": `
		words  = `see "https://made.example/one/two?three=four" and /five?six, "seven/eight" or "nine"`
	)
	tokenGives := func(handle http.HandlerFunc) func(*memoryRegistry) {
		return func(registry *memoryRegistry) {
			challenge(registry, http.MethodHead, "/manifests/")
			registry.addRule(&registryRule{method: http.MethodGet, pathPart: tokenPath, handle: handle})
		}
	}
	realm := func(realm string) func(*memoryRegistry) {
		return func(registry *memoryRegistry) {
			registry.addRule(&registryRule{method: http.MethodHead, pathPart: "/manifests/",
				handle: answerThen(401, "Www-Authenticate", `Bearer realm="`+realm+`",service="example"`)})
		}
	}
	for _, c := range []struct {
		name string
		set  func(*memoryRegistry)
		want string
	}{
		{"a token place that refuses", tokenGives(statusWithBody(403, "application/json", errorBody(errcode.ErrorCodeDenied, words))),
			lookup + `GET "http://registry/...": response status code 403: denied: see "https://made.example/..." and ... "..." or "...")`},
		{"a token place that sends the request on", tokenGives(answerThen(307, "Location", "http://user:word@127.0.0.1:1/one?two=three")),
			lookup + `Get "http://127.0.0.1:1/...": dial tcp 127.0.0.1:1: connect: connection refused)`},
		{"an address that is not asked", realm("example:one/two?three=four"),
			lookup + `bearer realm "..." uses unsupported scheme "...")`},
		{"an address without a scheme", realm("user:word@made.example/one"),
			lookup + `bearer realm "..." uses unsupported scheme "...")`},
		{"an address that cannot be read", realm("http://user:one/two@made.example/three"),
			lookup + `failed to parse bearer realm "...": parse "...": invalid port "..." after host)`},
		{"a lookup without an answer", func(registry *memoryRegistry) {
			registry.addRule(&registryRule{method: http.MethodHead, pathPart: "/manifests/", handle: hangUp})
		}, strings.Replace(lookup, "HEAD", "Head", 1) + `EOF)`},
		{"a write that the registry refuses", func(registry *memoryRegistry) {
			for range 2 { // of the file and of the config
				registry.addRule(&registryRule{method: http.MethodPost, pathPart: "/blobs/uploads/",
					handle: statusWithBody(403, "application/json", errorBody(errcode.ErrorCodeDenied, words))})
			}
		}, start + `"Push" on destination: POST "http://registry/v2/example/files/blobs/uploads/": response status code 403: denied: ` + words + `)`},
	} {
		t.Run(c.name, func(t *testing.T) {
			logs := observeLog(t)
			registry := newMemoryRegistry(t)
			service := startService(t)
			c.set(registry)
			answer := pushContent(t, service, []byte("a file"))
			if answer.status != http.StatusBadRequest {
				t.Errorf("status = %d, want 400", answer.status)
			}
			if got := strings.ReplaceAll(string(answer.body), registry.host, "registry"); got != c.want {
				t.Errorf("answer = %s\nwant %s", got, c.want)
			}
			if lines := assertHostsOnly(t, logs, registry); lines != 2 {
				t.Errorf("%d log lines with an error, want 2", lines)
			}
		})
	}
}

func errorBody(code, message string) string {
	body, _ := json.Marshal(map[string]any{"errors": []errcode.Error{{Code: code, Message: message}}})
	return string(body)
}

// The error of a token place is still the one of the library below its text.
func TestTokenErrorKeepsWhatItWraps(t *testing.T) {
	registry := newMemoryRegistry(t)
	client, err := NewOrasClient(testRepo)
	if err != nil {
		t.Fatal(err)
	}
	challenge(registry, http.MethodHead, "/manifests/")
	registry.addRule(&registryRule{method: http.MethodGet, pathPart: tokenPath, handle: statusWithCode(404, errcode.ErrorCodeManifestUnknown)})
	_, err = client.Repository.Resolve(context.Background(), "v1")
	var answer *errcode.ErrorResponse
	if !errors.As(err, &answer) || answer.StatusCode != http.StatusNotFound || answer.URL.Path != tokenPath {
		t.Errorf("the answer of the token place is not in %#v", err)
	}
	if errors.Is(err, errdef.ErrNotFound) {
		t.Errorf("%v is taken for a missing manifest", err)
	}
	if _, err = client.Repository.Resolve(context.Background(), "v1"); !errors.Is(err, errdef.ErrNotFound) {
		t.Errorf("err = %v, want the answer of the registry that nothing is stored", err)
	}
}

// The text of the step is looked for at the end of the text of the error.
func TestTokenStepText(t *testing.T) {
	const step = `Get "http://made.example/one": EOF`
	for text, want := range map[string]string{
		`GET "http://registry.example/two": ` + step:       `GET "http://registry.example/two": Get "http://made.example/...": EOF`,
		step + ` for GET "http://registry.example/two"`:    `Get "http://made.example/...": EOF for GET "http://registry.example/..."`,
		`GET "http://registry.example/two" had no success`: `GET "http://registry.example/..." had no success`,
	} {
		if got := tokenStepText(text, step); got != want {
			t.Errorf("tokenStepText(%s) = %s, want %s", text, got, want)
		}
	}
}

// The tokens of /push and /pull are not used for the content routes.
func TestContentRoutesHaveTokensOfTheirOwn(t *testing.T) {
	registry, service := startUploads(t)
	if answer := pushContent(t, service, []byte("a file")); answer.status != http.StatusOK {
		t.Fatalf("answer = %d %s", answer.status, answer.body)
	}
	challenge(registry, http.MethodGet, "/manifests/")
	registry.addRule(&registryRule{method: http.MethodGet, pathPart: tokenPath, handle: giveToken})
	authorized := func(target string) bool {
		t.Helper()
		before := len(registry.recorded())
		if answer := get(t, service, target); answer.status != http.StatusOK {
			t.Fatalf("%s: answer = %d %s", target, answer.status, answer.body)
		}
		return registry.recorded()[before].authorized
	}
	pull, read := pullTarget(testRepo, "v1"), "/v1/manifest?repo=example/files&ref=v1"
	if authorized(pull) {
		t.Error("the first request had a token")
	}
	if !authorized(pull) {
		t.Error("the token is not used again")
	}
	if authorized(read) {
		t.Error("a content route used the token of /pull")
	}
}

func TestPushPullTokenTimeoutSetting(t *testing.T) {
	newMemoryRegistry(t)
	for value, want := range map[string]time.Duration{
		"": 30 * time.Second, "1": time.Second, "3600": time.Hour, "0": 0, "3601": 0, "-1": 0, "1.5": 0, "x": 0,
	} {
		t.Run("value="+value, func(t *testing.T) {
			t.Setenv(envPushPullTokenTimeout, value)
			got, err := pushPullTokenTimeout()
			_, settingsErr := loadServiceSettings()
			_, clientErr := NewOrasClient(testRepo)
			for _, err := range []error{err, settingsErr, clientErr} {
				if want > 0 && err != nil {
					t.Errorf("err = %v", err)
				}
				if want == 0 && (err == nil || !strings.Contains(err.Error(), envPushPullTokenTimeout)) {
					t.Errorf("err = %v, want one that names the setting", err)
				}
			}
			if want > 0 && got != want {
				t.Errorf("limit = %s, want %s", got, want)
			}
		})
	}
}
