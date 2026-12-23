package main

import (
	"bufio"
	"bytes"
	"compress/gzip"
	"context"
	"crypto/sha512"
	"encoding/hex"
	"fmt"
	"io"
	"math/rand"
	"net/http"
	"net/http/httptest"
	"os"
	"runtime"
	"slices"
	"strconv"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/gin-gonic/gin"
	"github.com/klauspost/compress/zstd"
	"go.uber.org/zap/zaptest/observer"
)

const (
	manifestType = "application/vnd.oci.image.manifest.v1+json"
	indexType    = "application/vnd.oci.image.index.v1+json"
)

// oddManifest would not survive being read and written again as JSON.
var oddManifest = []byte("{ \"mediaType\" :\t\"" + manifestType + "\",\n\n   \"schemaVersion\": 2, \"layers\":[ ],\r\n \"a\":1.0, \"config\":{}, \"a\":2 }\n ")

func manifestTarget(ref string) string { return "/v1/manifest?repo=" + testRepo + "&ref=" + ref }
func fileTarget(digest string) string  { return "/v1/blob?repo=" + testRepo + "&digest=" + digest }

func randomBytes(size int) []byte {
	content := make([]byte, size)
	rand.New(rand.NewSource(int64(size))).Read(content)
	return content
}

func head(t *testing.T, service *httptest.Server, target string) serviceAnswer {
	t.Helper()
	return send(t, service, http.MethodHead, target, "", nil)
}

func assertHeaders(t *testing.T, answer serviceAnswer, mediaType, digest string, size int) {
	t.Helper()
	if answer.status != http.StatusOK {
		t.Fatalf("answer = %d %s", answer.status, answer.body)
	}
	want := map[string]string{
		"Content-Type": mediaType, "Content-Length": strconv.Itoa(size), "Docker-Content-Digest": digest,
		"X-Content-Type-Options": "nosniff",
	}
	for name, value := range want {
		if got := answer.header.Get(name); got != value {
			t.Errorf("%s = %q, want %q", name, got, value)
		}
	}
	for name := range answer.header {
		if _, ok := want[name]; !ok {
			t.Errorf("unexpected header %s: %s", name, answer.header.Get(name))
		}
	}
}

func assertContent(t *testing.T, answer serviceAnswer, mediaType string, content []byte) {
	t.Helper()
	assertHeaders(t, answer, mediaType, digestOf(content), len(content))
	if !bytes.Equal(answer.body, content) {
		t.Errorf("the body (%d bytes) is not the stored content (%d bytes)", len(answer.body), len(content))
	}
}

// assertRefusedHead checks the answer to a HEAD: the code is in a header only.
func assertRefusedHead(t *testing.T, answer serviceAnswer, code apiErrorCode) {
	t.Helper()
	if answer.status != apiErrors[code].status || answer.header.Get("X-Error-Code") != string(code) {
		t.Errorf("answer = %d %s, want %d %s", answer.status, answer.header.Get("X-Error-Code"), apiErrors[code].status, code)
	}
	if len(answer.body) != 0 {
		t.Errorf("the answer to a HEAD has a body: %s", answer.body)
	}
}

// getCut reads an answer that is expected to end early.
func getCut(t *testing.T, service *httptest.Server, target string) serviceAnswer {
	t.Helper()
	resp, err := service.Client().Get(service.URL + target)
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	body, err := io.ReadAll(resp.Body)
	if err == nil {
		t.Errorf("the answer (%d, %d bytes) looks whole", resp.StatusCode, len(body))
	}
	if resp.StatusCode != http.StatusOK {
		t.Errorf("status = %d", resp.StatusCode)
	}
	return serviceAnswer{resp.StatusCode, resp.Header, body}
}

// getWhenFree sends the request again while the service says that it is busy:
// a caller may have the whole answer a moment before the handler returns.
func getWhenFree(t *testing.T, service *httptest.Server, target string) serviceAnswer {
	t.Helper()
	for end := time.Now().Add(longWait); ; time.Sleep(5 * time.Millisecond) {
		answer := get(t, service, target)
		if answer.header.Get("X-Error-Code") != string(codeBusy) || time.Now().After(end) {
			return answer
		}
	}
}

// waitForHandlers waits until no handler of the content routes is running.
func waitForHandlers(t *testing.T) {
	t.Helper()
	stacks := make([]byte, 1<<22)
	for end := time.Now().Add(longWait); ; time.Sleep(10 * time.Millisecond) {
		running := string(stacks[:runtime.Stack(stacks, true)])
		if !strings.Contains(running, "(*contentAPI)") {
			return
		}
		if time.Now().After(end) {
			t.Fatalf("a handler is still running:\n%s", running)
		}
	}
}

func assertOnlyFailure(t *testing.T, logs *observer.ObservedLogs, code apiErrorCode) {
	t.Helper()
	waitForFailure(t, logs, code)
	waitForHandlers(t)
	if lines := failureLines(logs); len(lines) != 1 {
		t.Errorf("%d log lines for one failed call: %v", len(lines), lines)
	}
}

func TestReadManifest(t *testing.T) {
	registry := newMemoryRegistry(t)
	index := []byte(`{"schemaVersion":2,"manifests":[]}`)
	registry.putManifest(testRepo, "v1", manifestType, oddManifest)
	registry.putManifest(testRepo, "stable", indexType, index)
	t.Setenv(envContentAPIMode, "read")
	service := startService(t)
	for _, c := range []struct {
		ref, mediaType string
		body           []byte
	}{
		{"v1", manifestType, oddManifest},
		{digestOf(oddManifest), manifestType, oddManifest},
		{"stable", indexType, index},
		{digestOf(index), indexType, index},
	} {
		t.Run(c.ref, func(t *testing.T) {
			assertContent(t, get(t, service, manifestTarget(c.ref)), c.mediaType, c.body)
			answer := head(t, service, manifestTarget(c.ref))
			assertHeaders(t, answer, c.mediaType, digestOf(c.body), len(c.body))
			if len(answer.body) != 0 {
				t.Error("the answer to a HEAD has a body")
			}
		})
	}
}

func TestReadWhatIsNotThere(t *testing.T) {
	registry := newMemoryRegistry(t)
	registry.putTags(testRepo, "v1")
	other := registry.putFile("example/other", []byte("some text"))
	t.Setenv(envContentAPIMode, "read")
	service := startService(t)
	for name, target := range map[string]string{
		"tag":                        manifestTarget("v2"),
		"manifest digest":            manifestTarget(digestOf([]byte("x"))),
		"repository, manifest":       "/v1/manifest?repo=example/none&ref=v1",
		"file":                       fileTarget(digestOf([]byte("x"))),
		"file of another repository": fileTarget(other),
		"repository, file":           "/v1/blob?repo=example/none&digest=" + other,
	} {
		t.Run(name, func(t *testing.T) {
			assertRefused(t, get(t, service, target), codeNotFound)
			assertRefusedHead(t, head(t, service, target), codeNotFound)
		})
	}
}

func TestReadManifestThatPushStored(t *testing.T) {
	registry := newMemoryRegistry(t)
	t.Setenv(envContentAPIMode, "read")
	service := startService(t)
	contentType, form := pushForm(t, testRepo, "v1", randomBytes(3000))
	if answer := send(t, service, http.MethodPost, "/push", contentType, form); answer.status != http.StatusOK {
		t.Fatalf("push = %d %s", answer.status, answer.body)
	}
	registry.mu.Lock()
	stored := registry.manifests[testRepo][registry.tags[testRepo]["v1"]]
	registry.mu.Unlock()
	if stored.mediaType != manifestType || len(stored.body) == 0 {
		t.Fatalf("stored: %s %s", stored.mediaType, stored.body)
	}
	assertContent(t, get(t, service, manifestTarget("v1")), manifestType, stored.body)
}

func gzipWriter(to io.Writer) (io.WriteCloser, error) { return gzip.NewWriter(to), nil }
func zstdWriter(to io.Writer) (io.WriteCloser, error) { return zstd.NewWriter(to) }

func compressed(t *testing.T, open func(io.Writer) (io.WriteCloser, error), content []byte) []byte {
	t.Helper()
	var to bytes.Buffer
	writer, err := open(&to)
	if err != nil {
		t.Fatal(err)
	}
	writer.Write(content)
	if err := writer.Close(); err != nil {
		t.Fatal(err)
	}
	return to.Bytes()
}

func TestReadFile(t *testing.T) {
	registry := newMemoryRegistry(t)
	t.Setenv(envContentAPIMode, "read")
	service := startService(t)
	for name, content := range map[string][]byte{
		"3 MiB":            randomBytes(3 << 20),
		"one piece":        randomBytes(filePieceBytes),
		"one byte less":    randomBytes(filePieceBytes - 1),
		"one byte more":    randomBytes(filePieceBytes + 1),
		"one byte":         []byte("x"),
		"starts like zstd": append([]byte{0x28, 0xb5, 0x2f, 0xfd}, randomBytes(5000)...),
		"zstd":             compressed(t, zstdWriter, bytes.Repeat([]byte("some text "), 500)),
		"gzip":             compressed(t, gzipWriter, bytes.Repeat([]byte("some text "), 500)),
		"JSON":             []byte("{ \"b\":1,\n\"a\" : 2}\n"),
		"length zero":      {},
	} {
		t.Run(name, func(t *testing.T) {
			target := fileTarget(registry.putFile(testRepo, content))
			answer := get(t, service, target)
			assertContent(t, answer, fileMediaType, content)
			answer = head(t, service, target)
			assertHeaders(t, answer, fileMediaType, digestOf(content), len(content))
			if len(answer.body) != 0 {
				t.Error("the answer to a HEAD has a body")
			}
		})
	}
}

func TestReadFileIgnoresRange(t *testing.T) {
	registry := newMemoryRegistry(t)
	content := randomBytes(3000)
	target := fileTarget(registry.putFile(testRepo, content))
	t.Setenv(envContentAPIMode, "read")
	service := startService(t)
	for _, value := range []string{"bytes=0-9", "bytes=100-", "bytes=-5", "bytes=5000-6000"} {
		conn := openRequest(t, service, "GET "+target+" HTTP/1.1\r\nHost: service\r\nRange: "+value)
		answer := readAnswer(t, bufio.NewReader(conn))
		answer.header.Del("Date")
		assertContent(t, answer, fileMediaType, content)
	}
}

func TestReadFileIsAStreamWithoutACopy(t *testing.T) {
	registry := newMemoryRegistry(t)
	content := randomBytes(4 << 20)
	arrived, release := registry.pauseNext(t, content, 2<<20)
	temporary := t.TempDir()
	t.Setenv("TMPDIR", temporary)
	t.Setenv(envContentAPIMode, "read")
	service := startService(t)

	resp, err := service.Client().Get(service.URL + fileTarget(digestOf(content)))
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	first := make([]byte, 1<<20)
	if _, err := io.ReadFull(resp.Body, first); err != nil {
		t.Fatalf("the first MiB while the registry waits: %v", err)
	}
	<-arrived
	release()
	rest, err := io.ReadAll(resp.Body)
	if err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(append(first, rest...), content) {
		t.Error("the bytes differ")
	}
	entries, err := os.ReadDir(temporary)
	if err != nil || len(entries) != 0 {
		t.Errorf("the temporary directory holds %v, %v", entries, err)
	}
}

// A file that is wrong at the registry gives an answer that ends early, and
// its last piece never arrives.
func TestReadFileThatIsWrongEndsEarly(t *testing.T) {
	const mib = 1 << 20
	for _, c := range []struct {
		name   string
		size   int
		serve  func(content []byte) http.HandlerFunc
		passed int // bytes that may arrive
		code   apiErrorCode
	}{
		{"last byte differs", 3*mib + 5, wrongAt(3*mib + 4), 3 * mib, codeDigestMismatch},
		{"last byte differs, whole pieces", 3 * mib, wrongAt(3*mib - 1), 2 * mib, codeDigestMismatch},
		{"first byte differs", 3 * mib, wrongAt(0), 2 * mib, codeDigestMismatch},
		{"small file differs", 100, wrongAt(50), 0, codeDigestMismatch},
		{"one piece differs", mib, wrongAt(50), 0, codeDigestMismatch},
		{"ends in a later piece", 3 * mib, cutAt(2*mib + 7), 2 * mib, codeRegistryUnavailable},
		{"ends between pieces", 3 * mib, cutAt(mib), mib, codeRegistryUnavailable},
		{"last byte is missing", 3 * mib, cutAt(3*mib - 1), 2 * mib, codeRegistryUnavailable},
		{"ends before the first byte", 3 * mib, cutAt(0), 0, codeRegistryUnavailable},
		{"small file ends early", 100, cutAt(99), 0, codeRegistryUnavailable},
	} {
		t.Run(c.name, func(t *testing.T) {
			logs := observeLog(t)
			registry := newMemoryRegistry(t)
			content := randomBytes(c.size)
			target := fileTarget(registry.putFile(testRepo, content))
			registry.addRule(&registryRule{method: http.MethodGet, pathPart: "/blobs/", handle: c.serve(content)})
			t.Setenv(envContentAPIMode, "read")
			t.Setenv(envContentMaxStreams, "1")
			service := startService(t)

			answer := getCut(t, service, target)
			if got := answer.header.Get("Content-Length"); got != strconv.Itoa(c.size) {
				t.Errorf("Content-Length = %q, want %d", got, c.size)
			}
			if len(answer.body) != c.passed {
				t.Errorf("%d bytes arrived, want %d", len(answer.body), c.passed)
			}
			assertOnlyFailure(t, logs, c.code)
			assertContent(t, getWhenFree(t, service, target), fileMediaType, content)
		})
	}
}

// wrongAt serves the content with another byte at the given place, cutAt only
// its first bytes. Both state the length and digest of the content.
func wrongAt(place int) func([]byte) http.HandlerFunc {
	return func(content []byte) http.HandlerFunc {
		wrong := bytes.Clone(content)
		wrong[place] ^= 1
		return func(w http.ResponseWriter, req *http.Request) {
			serveContent(w, req, fileMediaType, digestOf(content), wrong)
		}
	}
}

func cutAt(place int) func([]byte) http.HandlerFunc {
	return func(content []byte) http.HandlerFunc {
		return func(w http.ResponseWriter, _ *http.Request) {
			w.Header().Set("Content-Length", strconv.Itoa(len(content)))
			w.Header().Set("Docker-Content-Digest", digestOf(content))
			w.Write(content[:place])
			w.(http.Flusher).Flush()
		}
	}
}

// chunked serves the body without stating its length.
func chunked(body []byte) http.HandlerFunc {
	return func(w http.ResponseWriter, _ *http.Request) {
		w.WriteHeader(http.StatusOK)
		w.(http.Flusher).Flush()
		w.Write(body)
	}
}

// answerWith serves the body with the given headers beside its length. A
// header that is empty is not sent.
func answerWith(body []byte, headers map[string]string) http.HandlerFunc {
	return func(w http.ResponseWriter, req *http.Request) {
		w.Header()["Content-Type"] = nil
		w.Header().Set("Content-Length", strconv.Itoa(len(body)))
		for name, value := range headers {
			w.Header().Set(name, value)
		}
		if req.Method == http.MethodGet {
			w.Write(body)
		}
	}
}

// What a registry may leave out or say wrong about a file.
func TestReadFileWithOddRegistryHeaders(t *testing.T) {
	content := randomBytes(2<<20 + 9)
	digest, other := digestOf(content), digestOf([]byte("x"))
	length := func(n int) http.HandlerFunc {
		return func(w http.ResponseWriter, _ *http.Request) { w.Header().Set("Content-Length", strconv.Itoa(n)) }
	}
	for _, c := range []struct {
		name       string
		asked, get http.HandlerFunc // for the HEAD, if one comes, and the GET
		code       apiErrorCode     // of an error answer, empty for the file
		cut        apiErrorCode     // of an answer that ends early
	}{
		{name: "no digest", get: answerWith(content, nil)},
		{name: "ranges are offered", get: answerWith(content, map[string]string{"Accept-Ranges": "bytes"})},
		{name: "another media type", get: answerWith(content, map[string]string{"Content-Type": "text/html"})},
		{name: "another digest", get: answerWith(content, map[string]string{"Docker-Content-Digest": other}), code: codeRegistryResponseInvalid},
		{name: "a digest that is none", get: answerWith(content, map[string]string{"Docker-Content-Digest": "x"}), code: codeRegistryResponseInvalid},
		{name: "no length", get: chunked(content)},
		{name: "no length, more bytes than the lookup states", get: chunked(append(bytes.Clone(content), "more"...))},
		{name: "no length, lookup states less", asked: length(len(content) - 1), get: chunked(content), cut: codeDigestMismatch},
		{name: "no length, lookup states more", asked: length(len(content) + 1), get: chunked(content), cut: codeRegistryUnavailable},
		{name: "no length, lookup finds nothing", asked: func(w http.ResponseWriter, _ *http.Request) { w.WriteHeader(404) }, get: chunked(content), code: codeNotFound},
		{name: "length zero", get: answerWith(nil, nil), code: codeRegistryResponseInvalid},
		{name: "status 206", get: func(w http.ResponseWriter, _ *http.Request) { w.WriteHeader(206); w.Write(content) }, code: codeRegistryResponseInvalid},
	} {
		t.Run(c.name, func(t *testing.T) {
			logs := observeLog(t)
			registry := newMemoryRegistry(t)
			target := fileTarget(registry.putFile(testRepo, content))
			registry.addRule(&registryRule{method: http.MethodGet, pathPart: "/blobs/", handle: c.get})
			if c.asked != nil {
				registry.addRule(&registryRule{method: http.MethodHead, pathPart: "/blobs/", handle: c.asked})
			}
			t.Setenv(envContentAPIMode, "read")
			service := startService(t)
			switch {
			case c.code != "":
				answer := get(t, service, target)
				assertRefused(t, answer, c.code)
				if got := answer.header.Get("Docker-Content-Digest"); got != "" {
					t.Errorf("the error answer has the digest %s", got)
				}
				assertOnlyFailure(t, logs, c.code)
			case c.cut != "":
				getCut(t, service, target)
				assertOnlyFailure(t, logs, c.cut)
			default:
				answer := get(t, service, target)
				if answer.header.Get("Docker-Content-Digest") != digest {
					t.Error("the digest asked for is not in the answer")
				}
				assertContent(t, answer, fileMediaType, content)
			}
		})
	}
	t.Run("lookup states length zero", func(t *testing.T) {
		registry := newMemoryRegistry(t)
		registry.addRule(&registryRule{method: http.MethodHead, pathPart: "/blobs/", handle: length(0)})
		t.Setenv(envContentAPIMode, "read")
		assertRefusedHead(t, head(t, startService(t), fileTarget(digest)), codeRegistryResponseInvalid)
	})
}

// What a registry may leave out or say wrong about a manifest. None of the
// bytes of an answer that fails a check may reach the caller.
func TestReadManifestWithOddRegistryAnswers(t *testing.T) {
	body := []byte(`{"schemaVersion":2,"marker":"markerword"}`)
	digest := digestOf(body)
	sum := sha512.Sum512(body)
	with := func(mediaType, digest string) map[string]string {
		headers := map[string]string{}
		if mediaType != "" {
			headers["Content-Type"] = mediaType
		}
		if digest != "" {
			headers["Docker-Content-Digest"] = digest
		}
		return headers
	}
	const invalid = codeRegistryResponseInvalid
	for _, c := range []struct {
		name     string
		ref      string
		serve    http.HandlerFunc
		get, ask apiErrorCode // codes of GET and HEAD, empty for an answer
	}{
		{"as it should be", "v1", answerWith(body, with(manifestType, digest)), "", ""},
		{"no digest, by tag", "v1", answerWith(body, with(manifestType, "")), "", invalid},
		{"no digest, by digest", digest, answerWith(body, with(manifestType, "")), "", ""},
		{"another digest, by tag", "v1", answerWith(body, with(manifestType, digestOf([]byte("x")))), invalid, ""},
		{"another digest, by digest", digest, answerWith(body, with(manifestType, digestOf([]byte("x")))), invalid, invalid},
		{"other bytes, by digest", digest, answerWith([]byte(`{"marker":"markerword"}`), with(manifestType, digest)), invalid, ""},
		{"other bytes, no digest, by digest", digest, answerWith([]byte(`{"marker":"markerword"}`), with(manifestType, "")), invalid, ""},
		{"digest of another kind", "v1", answerWith(body, with(manifestType, "sha512:"+hex.EncodeToString(sum[:]))), invalid, invalid},
		{"no media type", "v1", answerWith(body, with("", digest)), invalid, invalid},
		{"media type too long", "v1", answerWith(body, with("application/"+strings.Repeat("a", 200), digest)), invalid, invalid},
		{"media type that is none", "v1", answerWith(body, with("text", digest)), invalid, invalid},
		{"cut", "v1", func(w http.ResponseWriter, req *http.Request) {
			w.Header().Set("Content-Type", manifestType)
			w.Header().Set("Docker-Content-Digest", digest)
			w.Header().Set("Content-Length", strconv.Itoa(len(body)))
			if req.Method == http.MethodGet {
				w.Write(body[:30])
			}
		}, codeRegistryUnavailable, ""},
		{"cut before the first byte", "v1", func(w http.ResponseWriter, _ *http.Request) {
			w.Header().Set("Content-Type", manifestType)
			w.Header().Set("Docker-Content-Digest", digest)
			w.Header().Set("Content-Length", strconv.Itoa(len(body)))
			w.WriteHeader(http.StatusOK)
			w.(http.Flusher).Flush()
		}, codeRegistryUnavailable, ""},
	} {
		t.Run(c.name, func(t *testing.T) {
			registry := newMemoryRegistry(t)
			for _, method := range []string{http.MethodGet, http.MethodHead} {
				registry.addRule(&registryRule{method: method, pathPart: "/manifests/", handle: c.serve})
			}
			t.Setenv(envContentAPIMode, "read")
			service := startService(t)
			answer := get(t, service, manifestTarget(c.ref))
			if c.get == "" {
				assertContent(t, answer, manifestType, body)
			} else {
				assertRefused(t, answer, c.get)
				if sent := fmt.Sprint(answer.header) + string(answer.body); strings.Contains(sent, "markerword") {
					t.Errorf("the answer holds bytes of the registry: %s", sent)
				}
			}
			answer = head(t, service, manifestTarget(c.ref))
			if c.ask == "" {
				if answer.status != http.StatusOK || answer.header.Get("Content-Length") != strconv.Itoa(len(body)) &&
					!strings.HasPrefix(c.name, "other bytes") {
					t.Errorf("HEAD = %d %v", answer.status, answer.header)
				}
			} else {
				assertRefusedHead(t, answer, c.ask)
			}
		})
	}
}

func TestReadManifestAtTheSizeLimit(t *testing.T) {
	registry := newMemoryRegistry(t)
	registry.putManifest(testRepo, "v1", manifestType, bytes.Repeat([]byte("a"), 100))
	registry.putManifest(testRepo, "v2", manifestType, bytes.Repeat([]byte("a"), 101))
	t.Setenv(envContentAPIMode, "read")
	t.Setenv(envContentMaxManifestBytes, "100")
	service := startService(t)
	assertContent(t, get(t, service, manifestTarget("v1")), manifestType, bytes.Repeat([]byte("a"), 100))
	if answer := head(t, service, manifestTarget("v1")); answer.status != http.StatusOK {
		t.Errorf("HEAD = %d", answer.status)
	}
	answer := get(t, service, manifestTarget("v2"))
	assertRefused(t, answer, codeRegistryResponseInvalid)
	if strings.Contains(string(answer.body), "aaa") {
		t.Error("the answer holds bytes of the manifest")
	}
	assertRefusedHead(t, head(t, service, manifestTarget("v2")), codeRegistryResponseInvalid)
}

func TestFileSlots(t *testing.T) {
	registry := newMemoryRegistry(t)
	content := randomBytes(3 << 20)
	registry.putFile(testRepo, content)
	small := registry.putFile(testRepo, []byte("small"))
	registry.putTags(testRepo, "v1")
	arrived, release := registry.pauseNext(t, content, 2<<20)
	t.Setenv(envContentAPIMode, "read")
	t.Setenv(envContentMaxStreams, "1")
	service := startService(t)

	first := make(chan serviceAnswer, 1)
	go func() { first <- get(t, service, fileTarget(digestOf(content))) }()
	<-arrived
	before := len(registry.recorded())
	answer := get(t, service, fileTarget(small))
	assertRefused(t, answer, codeBusy)
	if got := answer.header.Get("Retry-After"); got != "1" {
		t.Errorf("Retry-After = %q", got)
	}
	if got := len(registry.recorded()); got != before {
		t.Error("the registry was asked for a call that found no slot")
	}
	// A bad request is told so, also while no slot is free, and calls that
	// move no file need none.
	assertRefused(t, get(t, service, fileTarget("x")), codeInvalidDigest)
	assertHeaders(t, head(t, service, fileTarget(small)), fileMediaType, small, 5)
	if answer := get(t, service, manifestTarget("v1")); answer.status != http.StatusOK {
		t.Errorf("manifest = %d", answer.status)
	}
	release()
	assertContent(t, <-first, fileMediaType, content)
	for range 5 {
		assertContent(t, getWhenFree(t, service, fileTarget(small)), fileMediaType, []byte("small"))
	}
}

func TestManifestPlaces(t *testing.T) {
	registry := newMemoryRegistry(t)
	registry.putManifest(testRepo, "v1", manifestType, oddManifest)
	small := registry.putFile(testRepo, []byte("small"))
	t.Setenv(envContentAPIMode, "read")
	service := startService(t)

	var releases []func()
	var arrivals []<-chan struct{}
	for range maxManifestCalls {
		arrived, release := registry.holdNext(t, http.MethodGet, "/manifests/")
		arrivals, releases = append(arrivals, arrived), append(releases, release)
	}
	answers := make(chan serviceAnswer, maxManifestCalls)
	for range maxManifestCalls {
		go func() { answers <- get(t, service, manifestTarget("v1")) }()
	}
	for _, arrived := range arrivals {
		<-arrived
	}
	answer := get(t, service, manifestTarget("v1"))
	assertRefused(t, answer, codeBusy)
	if got := answer.header.Get("Retry-After"); got != "1" {
		t.Errorf("Retry-After = %q", got)
	}
	if answer := head(t, service, manifestTarget("v1")); answer.status != http.StatusOK {
		t.Errorf("HEAD = %d", answer.status)
	}
	assertContent(t, get(t, service, fileTarget(small)), fileMediaType, []byte("small"))
	for _, release := range releases {
		release()
	}
	for range maxManifestCalls {
		assertContent(t, <-answers, manifestType, oddManifest)
	}
	assertContent(t, getWhenFree(t, service, manifestTarget("v1")), manifestType, oddManifest)
}

func TestRegistryThatStallsInTheMiddleOfAFile(t *testing.T) {
	logs := observeLog(t)
	registry := newMemoryRegistry(t)
	content := randomBytes(4 << 20)
	target := fileTarget(registry.putFile(testRepo, content))
	registry.pauseNext(t, content, 2<<20+100)
	t.Setenv(envContentAPIMode, "read")
	t.Setenv(envContentIdleTimeout, "1")
	t.Setenv(envContentMaxStreams, "1")
	service := startService(t)
	start := time.Now()
	if answer := getCut(t, service, target); !bytes.Equal(answer.body, content[:2<<20]) {
		t.Errorf("%d bytes arrived, want the first two pieces", len(answer.body))
	}
	if took := time.Since(start); took < time.Second || took > longWait {
		t.Errorf("the answer took %v, want the idle time and little more", took)
	}
	assertOnlyFailure(t, logs, codeRegistryTimeout)
	assertContent(t, getWhenFree(t, service, target), fileMediaType, content)
}

// A registry that sends little at a time, but keeps sending, is not idle.
func TestRegistryThatIsSlowButNotIdle(t *testing.T) {
	registry := newMemoryRegistry(t)
	content := randomBytes(1000)
	digest := registry.putFile(testRepo, content)
	registry.addRule(&registryRule{method: http.MethodGet, pathPart: "/blobs/", handle: func(w http.ResponseWriter, _ *http.Request) {
		w.Header().Set("Content-Length", strconv.Itoa(len(content)))
		for part := 0; part < len(content); part += 100 {
			w.Write(content[part : part+100])
			w.(http.Flusher).Flush()
			time.Sleep(300 * time.Millisecond)
		}
	}})
	t.Setenv(envContentAPIMode, "read")
	t.Setenv(envContentIdleTimeout, "2")
	t.Setenv(envContentRegistryTimeout, "1")
	start := time.Now()
	assertContent(t, get(t, startService(t), fileTarget(digest)), fileMediaType, content)
	if took := time.Since(start); took < 2500*time.Millisecond {
		t.Errorf("the read took %v, which shows nothing about the limits", took)
	}
}

func TestCallerThatStopsReadingAFile(t *testing.T) {
	logs := observeLog(t)
	registry := newMemoryRegistry(t)
	content := make([]byte, 64<<20)
	registry.serveNext("/blobs/", fileMediaType, digestOf(content), content)
	small := registry.putFile(testRepo, []byte("small"))
	t.Setenv(envContentAPIMode, "read")
	t.Setenv(envContentIdleTimeout, "1")
	t.Setenv(envContentMaxStreams, "1")
	service := startService(t)
	resp, err := service.Client().Get(service.URL + fileTarget(digestOf(content)))
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	assertOnlyFailure(t, logs, codeClientTimeout)
	assertContent(t, getWhenFree(t, service, fileTarget(small)), fileMediaType, []byte("small"))
	if n, err := io.Copy(io.Discard, resp.Body); err == nil {
		t.Errorf("the answer looks whole, %d bytes", n)
	}
}

func TestSlowCallerMeetsTheLimitOfTheTransfer(t *testing.T) {
	logs := observeLog(t)
	registry := newMemoryRegistry(t)
	content := make([]byte, 64<<20)
	registry.serveNext("/blobs/", fileMediaType, digestOf(content), content)
	small := registry.putFile(testRepo, []byte("small"))
	t.Setenv(envContentAPIMode, "read")
	t.Setenv(envContentStreamTimeout, "2")
	t.Setenv(envContentIdleTimeout, "5")
	t.Setenv(envContentMaxStreams, "1")
	service := startService(t)
	start := time.Now()
	resp, err := service.Client().Get(service.URL + fileTarget(digestOf(content)))
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	for len(failureLines(logs)) == 0 && time.Since(start) < longWait {
		if _, err := io.CopyN(io.Discard, resp.Body, 256<<10); err != nil {
			break
		}
		time.Sleep(300 * time.Millisecond)
	}
	assertOnlyFailure(t, logs, codeRegistryTimeout)
	if took := time.Since(start); took < 2*time.Second {
		t.Errorf("the transfer ended after %v, before its limit", took)
	}
	if _, err := io.Copy(io.Discard, resp.Body); err == nil {
		t.Error("the answer looks whole")
	}
	assertContent(t, getWhenFree(t, service, fileTarget(small)), fileMediaType, []byte("small"))
}

func TestCallerThatTakesNothingOfAManifest(t *testing.T) {
	logs := observeLog(t)
	registry := newMemoryRegistry(t)
	body := bytes.Repeat([]byte("a"), 4<<20)
	registry.putManifest(testRepo, "v1", manifestType, body)
	registry.putManifest(testRepo, "v2", manifestType, oddManifest)
	t.Setenv(envContentAPIMode, "read")
	t.Setenv(envContentIdleTimeout, "1")
	service := startServiceSmall(t)
	conn := dialSmall(t, service)
	io.WriteString(conn, "GET "+manifestTarget("v1")+" HTTP/1.1\r\nHost: service\r\n\r\n")
	if _, err := http.ReadResponse(bufio.NewReaderSize(conn, 16), nil); err != nil {
		t.Fatalf("headers: %v", err)
	}
	assertOnlyFailure(t, logs, codeClientTimeout)
	// A small one: with the small buffers a large one can take longer than the
	// idle time, even when the caller reads as fast as it can.
	assertContent(t, get(t, service, manifestTarget("v2")), manifestType, oddManifest)
}

func TestRegistryThatNeverAnswersARead(t *testing.T) {
	for _, c := range []struct{ name, method, pathPart string }{
		{"manifest", http.MethodGet, "/manifests/"},
		{"manifest lookup", http.MethodHead, "/manifests/"},
		{"file", http.MethodGet, "/blobs/"},
		{"file lookup", http.MethodHead, "/blobs/"},
	} {
		t.Run(c.name, func(t *testing.T) {
			logs := observeLog(t)
			registry := newMemoryRegistry(t)
			digest := registry.putFile(testRepo, []byte("small"))
			registry.putManifest(testRepo, "v1", manifestType, oddManifest)
			registry.holdNext(t, c.method, c.pathPart)
			t.Setenv(envContentAPIMode, "read")
			t.Setenv(envContentRegistryTimeout, "1")
			t.Setenv(envContentIdleTimeout, "30")
			t.Setenv(envContentStreamTimeout, "30")
			t.Setenv(envContentMaxStreams, "1")
			service := startService(t)
			target := manifestTarget("v1")
			if c.pathPart == "/blobs/" {
				target = fileTarget(digest)
			}
			start := time.Now()
			answer := send(t, service, c.method, target, "", nil)
			if c.method == http.MethodHead {
				assertRefusedHead(t, answer, codeRegistryTimeout)
			} else {
				assertRefused(t, answer, codeRegistryTimeout)
			}
			if took := time.Since(start); took < time.Second || took > longWait {
				t.Errorf("the answer took %v, want the limit of 1s and little more", took)
			}
			assertOnlyFailure(t, logs, codeRegistryTimeout)
			if answer := getWhenFree(t, service, target); answer.status != http.StatusOK {
				t.Errorf("the next read = %d", answer.status)
			}
		})
	}
}

// The registry limit covers the body of a manifest too.
func TestRegistryThatStallsInTheMiddleOfAManifest(t *testing.T) {
	registry := newMemoryRegistry(t)
	done := make(chan struct{})
	defer close(done)
	registry.addRule(&registryRule{method: http.MethodGet, pathPart: "/manifests/", handle: func(w http.ResponseWriter, req *http.Request) {
		w.Header().Set("Content-Type", manifestType)
		w.Header().Set("Content-Length", "100")
		w.Header().Set("Docker-Content-Digest", digestOf(oddManifest))
		w.Write(oddManifest[:20])
		w.(http.Flusher).Flush()
		select {
		case <-done:
		case <-req.Context().Done():
		}
	}})
	t.Setenv(envContentAPIMode, "read")
	t.Setenv(envContentRegistryTimeout, "1")
	assertRefused(t, get(t, startService(t), manifestTarget("v1")), codeRegistryTimeout)
}

// A caller that leaves, at any point of a read, ends the work for it.
func TestCallerThatLeavesARead(t *testing.T) {
	content := randomBytes(4 << 20)
	for _, c := range []struct {
		name   string
		target string
		hold   func(*testing.T, *memoryRegistry) <-chan struct{}
	}{
		{"before the manifest", manifestTarget("v1"), func(t *testing.T, r *memoryRegistry) <-chan struct{} {
			arrived, _ := r.holdNext(t, http.MethodGet, "/manifests/")
			return arrived
		}},
		{"before the file", fileTarget(digestOf(content)), func(t *testing.T, r *memoryRegistry) <-chan struct{} {
			arrived, _ := r.holdNext(t, http.MethodGet, "/blobs/")
			return arrived
		}},
		{"in the middle of the file", fileTarget(digestOf(content)), func(t *testing.T, r *memoryRegistry) <-chan struct{} {
			arrived, _ := r.pauseNext(t, content, 1<<20+5)
			return arrived
		}},
	} {
		t.Run(c.name, func(t *testing.T) {
			logs := observeLog(t)
			registry := newMemoryRegistry(t)
			registry.putFile(testRepo, content)
			registry.putManifest(testRepo, "v1", manifestType, oddManifest)
			arrived := c.hold(t, registry)
			t.Setenv(envContentAPIMode, "read")
			t.Setenv(envContentMaxStreams, "1")
			service := startService(t)
			conn := openRequest(t, service, "GET "+c.target+" HTTP/1.1\r\nHost: service")
			<-arrived
			conn.Close()
			assertOnlyFailure(t, logs, codeClientClosed)
			if answer := getWhenFree(t, service, c.target); answer.status != http.StatusOK {
				t.Errorf("the next read = %d", answer.status)
			}
		})
	}
	t.Run("while the file is written", func(t *testing.T) {
		logs := observeLog(t)
		registry := newMemoryRegistry(t)
		large := make([]byte, 64<<20)
		registry.serveNext("/blobs/", fileMediaType, digestOf(large), large)
		t.Setenv(envContentAPIMode, "read")
		service := startService(t)
		conn := openRequest(t, service, "GET "+fileTarget(digestOf(large))+" HTTP/1.1\r\nHost: service")
		if _, err := io.ReadFull(conn, make([]byte, 100<<10)); err != nil {
			t.Fatal(err)
		}
		conn.Close()
		assertOnlyFailure(t, logs, codeClientClosed)
	})
}

// A connection that is kept open serves the next request after a read, and
// carries no deadline of the read into it.
func TestReadLeavesNoDeadlineOnTheConnection(t *testing.T) {
	registry := newMemoryRegistry(t)
	content := randomBytes(2<<20 + 1)
	digest := registry.putFile(testRepo, content)
	registry.putManifest(testRepo, "v1", manifestType, oddManifest)
	t.Setenv(envContentAPIMode, "read")
	t.Setenv(envContentIdleTimeout, "1")
	conn := openRequest(t, startService(t), "GET "+fileTarget(digest)+" HTTP/1.1\r\nHost: service")
	reader := bufio.NewReader(conn)
	for _, next := range []string{manifestTarget("v1"), fileTarget(digest), "/health"} {
		if answer := readAnswer(t, reader); answer.status != http.StatusOK {
			t.Errorf("before %s: status = %d", next, answer.status)
		}
		time.Sleep(1200 * time.Millisecond)
		io.WriteString(conn, "GET "+next+" HTTP/1.1\r\nHost: service\r\n\r\n")
	}
	if answer := readAnswer(t, reader); answer.status != http.StatusOK {
		t.Errorf("/health = %d", answer.status)
	}
}

// recordingWriter keeps the order of the calls that reach the connection.
type recordingWriter struct {
	*httptest.ResponseRecorder
	calls   []string
	onWrite func()
}

func (w *recordingWriter) Write(p []byte) (int, error) {
	w.calls = append(w.calls, fmt.Sprintf("write %d", len(p)))
	if w.onWrite != nil {
		w.onWrite()
	}
	return w.ResponseRecorder.Write(p)
}

func (w *recordingWriter) Flush() { w.calls = append(w.calls, "flush") }

func (w *recordingWriter) SetWriteDeadline(deadline time.Time) error {
	if deadline.IsZero() {
		w.calls = append(w.calls, "clear")
	} else {
		w.calls = append(w.calls, "deadline")
	}
	return nil
}

func recordingContext() (*gin.Context, *recordingWriter) {
	writer := &recordingWriter{ResponseRecorder: httptest.NewRecorder()}
	c, _ := gin.CreateTestContext(writer)
	return c, writer
}

func assertCalls(t *testing.T, writer *recordingWriter, want ...string) {
	t.Helper()
	if !slices.Equal(writer.calls, want) {
		t.Errorf("calls = %q, want %q", writer.calls, want)
	}
}

// Each write to the caller has its own deadline, the last bytes leave while it
// stands, and none is left when the answer is whole.
func TestDeadlinesAroundTheWritesOfAnAnswer(t *testing.T) {
	api := newContentAPI(contentLimits{idleTimeout: time.Minute, maxStreams: 1})
	source := func(content []byte) (*watchedStream, context.CancelCauseFunc) {
		ctx, cancel := context.WithCancelCause(context.Background())
		return &watchedStream{ctx: ctx, cancel: cancel, stream: bytes.NewReader(content), idle: time.Minute}, cancel
	}

	c, writer := recordingContext()
	if err := api.writeWhole(c, http.StatusOK, manifestType, 5, []byte("whole")); err != nil {
		t.Error(err)
	}
	assertCalls(t, writer, "deadline", "write 5", "flush", "clear")

	// A piece of 1 MiB goes out in 16 writes.
	content := randomBytes(1<<20 + 100)
	stream, _ := source(content)
	c, writer = recordingContext()
	if code, err := api.sendFile(c, stream, int64(len(content)), digestOf(content)); err != nil {
		t.Error(code, err)
	}
	want := []string{"deadline", "flush"}
	for range 16 {
		want = append(want, "deadline", "write 65536")
	}
	assertCalls(t, writer, append(want, "flush", "deadline", "write 100", "flush", "clear")...)
	if !bytes.Equal(writer.Body.Bytes(), content) {
		t.Error("the file arrived changed")
	}

	// The time limit of the transfer ends it in the middle of a piece, and the
	// deadline stays, so that the connection cannot hang.
	stream, cancel := source(content)
	c, writer = recordingContext()
	writer.onWrite = func() { cancel(errStreamLimit) }
	if code, err := api.sendFile(c, stream, int64(len(content)), digestOf(content)); code != codeRegistryTimeout || err == nil {
		t.Errorf("code = %q, error = %v", code, err)
	}
	assertCalls(t, writer, "deadline", "flush", "deadline", "write 65536")
}

// The headers do not wait for the first bytes of the file.
func TestHeadersOfAFileComeBeforeItsBytes(t *testing.T) {
	registry := newMemoryRegistry(t)
	content := []byte("small")
	arrived, release := registry.pauseNext(t, content, 0)
	t.Setenv(envContentAPIMode, "read")
	service := startService(t)
	client := &http.Client{Timeout: longWait}
	resp, err := client.Get(service.URL + fileTarget(digestOf(content)))
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	<-arrived
	release()
	if body, err := io.ReadAll(resp.Body); err != nil || !bytes.Equal(body, content) {
		t.Errorf("body = %q, %v", body, err)
	}
}

func TestReadRefusalsAskNothingOfTheRegistry(t *testing.T) {
	registry := newMemoryRegistry(t)
	digest := registry.putFile(testRepo, []byte("small"))
	registry.putManifest(testRepo, "v1", manifestType, oddManifest)
	t.Setenv("OCIARTIFACTS_REGISTRY_NAMESPACE", "example")
	t.Setenv(envContentAPIMode, "read")
	service := startService(t)
	const manifest, file = "/v1/manifest?", "/v1/blob?"
	repo := "repo=" + testRepo
	for _, c := range []struct {
		name, target string
		code         apiErrorCode
		detail       string
	}{
		{"manifest, no repo", manifest + "ref=v1", codeInvalidRepo, "repo"},
		{"manifest, bad repo", manifest + "repo=example/../files&ref=v1", codeInvalidRepo, "repo"},
		{"manifest, repo outside", manifest + "repo=other/files&ref=v1", codeInvalidRepo, "repo"},
		{"manifest, repo twice", manifest + repo + "&" + repo + "&ref=v1", codeInvalidParameter, "repo"},
		{"manifest, no ref", manifest + repo, codeInvalidReference, "ref"},
		{"manifest, empty ref", manifest + repo + "&ref=", codeInvalidReference, "ref"},
		{"manifest, ref twice", manifest + repo + "&ref=v1&ref=v1", codeInvalidParameter, "ref"},
		{"manifest, ref of 63 characters", manifest + repo + "&ref=" + digest[:len(digest)-1], codeInvalidReference, "ref"},
		{"manifest, ref in upper case", manifest + repo + "&ref=sha256:" + strings.ToUpper(digest[7:]), codeInvalidReference, "ref"},
		{"manifest, ref of another kind", manifest + repo + "&ref=sha512:" + digest[7:] + digest[7:], codeInvalidReference, "ref"},
		{"manifest, tag and digest", manifest + repo + "&ref=v1@" + digest, codeInvalidReference, "ref"},
		{"manifest, ref with a slash", manifest + repo + "&ref=../blobs/x", codeInvalidReference, "ref"},
		{"manifest, tag too long", manifest + repo + "&ref=" + strings.Repeat("a", 129), codeInvalidReference, "ref"},
		{"manifest, long query", manifest + repo + "&ref=v1&x=" + strings.Repeat("x", 2048), codeInvalidParameter, "query"},
		{"file, no repo", file + "digest=" + digest, codeInvalidRepo, "repo"},
		{"file, bad repo", file + "repo=example/Files&digest=" + digest, codeInvalidRepo, "repo"},
		{"file, no digest", file + repo, codeInvalidDigest, "digest"},
		{"file, 63 characters", file + repo + "&digest=" + digest[:len(digest)-1], codeInvalidDigest, "digest"},
		{"file, a tag", file + repo + "&digest=v1", codeInvalidDigest, "digest"},
		{"file, digest with a line break", file + repo + "&digest=" + digest + "%0A", codeInvalidDigest, "digest"},
		{"file, digest twice", file + repo + "&digest=" + digest + "&digest=" + digest, codeInvalidParameter, "digest"},
		{"file, query that cannot be decoded", file + repo + "&digest=%zz", codeInvalidParameter, "query"},
	} {
		t.Run(c.name, func(t *testing.T) {
			if detail := assertRefused(t, get(t, service, c.target), c.code); detail != c.detail {
				t.Errorf("detail = %q, want %q", detail, c.detail)
			}
			assertRefusedHead(t, head(t, service, c.target), c.code)
			assertNothingAsked(t, registry)
		})
	}
}

func TestReadThatTheRegistryDenies(t *testing.T) {
	registry := newMemoryRegistry(t)
	t.Setenv(envContentAPIMode, "read")
	service := startService(t)
	for _, target := range []string{manifestTarget("v1"), fileTarget(digestOf(nil))} {
		for _, method := range []string{http.MethodGet, http.MethodHead} {
			registry.answerNext(method, "/v2/", http.StatusForbidden, `{"errors":[{"code":"DENIED"}]}`)
			answer := send(t, service, method, target, "", nil)
			if method == http.MethodHead {
				assertRefusedHead(t, answer, codeRegistryDenied)
			} else {
				assertRefused(t, answer, codeRegistryDenied)
			}
			if _, cached := clientCache.Load(testRepo); cached {
				t.Errorf("%s %s: the client is still cached after the registry denied it", method, target)
			}
		}
	}
}

func TestReadWithAStatedBodyIsRefused(t *testing.T) {
	registry := newMemoryRegistry(t)
	content := randomBytes(3 << 20)
	file := fileTarget(registry.putFile(testRepo, content))
	registry.putManifest(testRepo, "v1", manifestType, oddManifest)
	t.Setenv(envContentAPIMode, "read")
	t.Setenv(envContentMaxStreams, "1")
	service := startService(t)

	refused := func(t *testing.T, method, target string, slow bool) {
		t.Helper()
		before := len(registry.recorded())
		conn := openRequest(t, service, method+" "+target+" HTTP/1.1\r\nHost: service\r\nContent-Length: 1000")
		conn.Write(make([]byte, 1000))
		var source io.Reader = conn
		if slow {
			source = &slowReader{conn}
		}
		reader := bufio.NewReader(source)
		if method == http.MethodHead {
			resp, err := http.ReadResponse(reader, &http.Request{Method: method})
			if err != nil {
				t.Fatal(err)
			}
			if resp.StatusCode != http.StatusBadRequest || resp.Header.Get("X-Error-Code") != string(codeInvalidParameter) || !resp.Close {
				t.Errorf("answer = %d %v", resp.StatusCode, resp.Header)
			}
		} else {
			answer := readAnswer(t, reader)
			if detail := assertRefused(t, answer, codeInvalidParameter); detail != "body" {
				t.Errorf("detail = %q", detail)
			}
			if answer.header.Get("Connection") != "close" {
				t.Error("the answer has no Connection: close")
			}
		}
		if got := len(registry.recorded()); got != before {
			t.Error("the registry was asked")
		}
	}
	all := func(t *testing.T) {
		for _, target := range []string{file, manifestTarget("v1")} {
			for _, method := range []string{http.MethodGet, http.MethodHead} {
				refused(t, method, target, false)
				refused(t, method, target, true)
			}
		}
	}
	t.Run("slot free", all)
	arrived, release := registry.pauseNext(t, content, 2<<20)
	first := make(chan serviceAnswer, 1)
	go func() { first <- get(t, service, file) }()
	<-arrived
	t.Run("slot taken", all)
	release()
	assertContent(t, <-first, fileMediaType, content)
}

// slowReader gives a few bytes at a time, with a pause before each.
type slowReader struct{ source io.Reader }

func (r *slowReader) Read(p []byte) (int, error) {
	time.Sleep(5 * time.Millisecond)
	return r.source.Read(p[:min(len(p), 20)])
}

// Many reads at once, some of which fail, give each caller its own bytes and
// leave no slot taken and no handler behind.
func TestManyReadsAtOnce(t *testing.T) {
	registry := newMemoryRegistry(t)
	var contents [][]byte
	for i := range 6 {
		contents = append(contents, randomBytes(300<<10*i+i+1))
	}
	for _, content := range contents {
		registry.putFile(testRepo, content)
	}
	wrong := bytes.Clone(contents[5])
	wrong[len(wrong)-1] ^= 1
	registry.mu.Lock()
	registry.files[testRepo][digestOf(contents[5])] = wrong
	registry.mu.Unlock()
	t.Setenv(envContentAPIMode, "read")
	t.Setenv(envContentMaxStreams, "4")
	service := startService(t)
	var all sync.WaitGroup
	for caller := range 12 {
		all.Go(func() {
			for i := range 12 {
				content := contents[(caller+i)%len(contents)]
				resp, err := service.Client().Get(service.URL + fileTarget(digestOf(content)))
				if err != nil {
					t.Error(err)
					return
				}
				body, err := io.ReadAll(resp.Body)
				resp.Body.Close()
				switch broken := &content[0] == &contents[5][0]; {
				case resp.StatusCode == http.StatusServiceUnavailable:
				case broken && err == nil:
					t.Error("a wrong file looks whole")
				case !broken && (err != nil || !bytes.Equal(body, content)):
					t.Errorf("%d bytes, want %d: %v", len(body), len(content), err)
				}
			}
		})
	}
	all.Wait()
	waitForHandlers(t)
	// All four slots are free again.
	var releases []func()
	for range 4 {
		arrived, release := registry.pauseNext(t, contents[4], 10)
		releases = append(releases, release)
		all.Go(func() { get(t, service, fileTarget(digestOf(contents[4]))) })
		<-arrived
	}
	assertRefused(t, get(t, service, fileTarget(digestOf(contents[1]))), codeBusy)
	for _, release := range releases {
		release()
	}
	all.Wait()
}

// A registry may send a read on to a store, with a signature in the address.
func TestSignedAddressStaysOutOfTheLog(t *testing.T) {
	logs := observeLog(t)
	registry := newMemoryRegistry(t)
	registry.addRule(&registryRule{method: http.MethodGet, pathPart: "/blobs/", handle: func(w http.ResponseWriter, req *http.Request) {
		http.Redirect(w, req, "http://"+closedAddress+"/hidden-words?X-Signature=hidden-words", http.StatusTemporaryRedirect)
	}})
	t.Setenv(envContentAPIMode, "read")
	t.Setenv(envContentRegistryTimeout, "1")
	answer := get(t, startService(t), fileTarget(digestOf(nil)))
	if answer.status != http.StatusBadGateway && answer.status != http.StatusGatewayTimeout {
		t.Errorf("status = %d", answer.status)
	}
	waitForHandlers(t)
	for _, line := range failureLines(logs) {
		if text := fmt.Sprint(line); strings.Contains(text, "hidden-words") || !strings.Contains(text, closedAddress) {
			t.Errorf("log line = %s, want the host of the store and no more of its address", text)
		}
	}
}
