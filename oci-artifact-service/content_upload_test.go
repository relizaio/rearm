package main

import (
	"bufio"
	"bytes"
	"context"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"runtime"
	"slices"
	"strings"
	"sync"
	"testing"
	"testing/iotest"
	"time"

	"go.uber.org/zap/zaptest/observer"
)

const uploads = "/blobs/uploads/"

// startUploads starts a registry and the service in the mode that has the
// upload. settings are names and values of environment variables.
func startUploads(t *testing.T, settings ...string) (*memoryRegistry, *httptest.Server) {
	t.Helper()
	registry := newMemoryRegistry(t)
	t.Setenv(envContentAPIMode, "read-write")
	for i := 0; i < len(settings); i += 2 {
		t.Setenv(settings[i], settings[i+1])
	}
	return registry, startService(t)
}

func upload(t *testing.T, service *httptest.Server, content []byte) serviceAnswer {
	t.Helper()
	return send(t, service, http.MethodPut, fileTarget(digestOf(content)), "", bytes.NewReader(content))
}

// uploadWhenFree is upload, sent again while the service says that it is busy.
func uploadWhenFree(t *testing.T, service *httptest.Server, content []byte) serviceAnswer {
	t.Helper()
	for end := time.Now().Add(longWait); ; time.Sleep(5 * time.Millisecond) {
		answer := upload(t, service, content)
		if answer.header.Get("X-Error-Code") != string(codeBusy) || time.Now().After(end) {
			return answer
		}
	}
}

// waitFor waits for a sign from the registry, and not for ever.
func waitFor(t *testing.T, sign <-chan struct{}) {
	t.Helper()
	select {
	case <-sign:
	case <-time.After(longWait):
		t.Fatal("the upload did not get as far as expected at the registry")
	}
}

// openUpload sends the head of an upload on a connection of its own.
func openUpload(t *testing.T, service *httptest.Server, digest string, size int) *net.TCPConn {
	t.Helper()
	return openRequest(t, service, fmt.Sprintf("PUT %s HTTP/1.1\r\nHost: service\r\nContent-Length: %d", fileTarget(digest), size))
}

func assertStored(t *testing.T, answer serviceAnswer, digest string, size int) {
	t.Helper()
	want := fmt.Sprintf(`{"digest":"%s","size":%d}`, digest, size)
	if answer.status != http.StatusCreated || string(answer.body) != want {
		t.Fatalf("answer = %d %s, want 201 %s", answer.status, answer.body, want)
	}
	for name, value := range map[string]string{
		"Content-Type": "application/json", "Docker-Content-Digest": digest, "X-Content-Type-Options": "nosniff", "Connection": "",
	} {
		if got := answer.header.Get(name); got != value {
			t.Errorf("%s = %q, want %q", name, got, value)
		}
	}
}

func assertNothingStored(t *testing.T, registry *memoryRegistry) {
	t.Helper()
	if n := registry.storedFiles(); n != 0 {
		t.Errorf("%d files are stored", n)
	}
}

// assertClosing checks that the answer closes the connection.
func assertClosing(t *testing.T, answer serviceAnswer, reader *bufio.Reader) {
	t.Helper()
	if answer.header.Get("Connection") != "close" {
		t.Error("the answer has no Connection: close")
	}
	if _, err := reader.ReadByte(); err == nil {
		t.Error("bytes after the answer")
	} else if errors.Is(err, os.ErrDeadlineExceeded) {
		t.Error("the connection is still open")
	}
}

func TestUploadIsStoredAsSent(t *testing.T) {
	registry, service := startUploads(t)
	text := []byte(strings.Repeat("some text \r\n", 1000))
	for _, c := range []struct {
		name, contentType string
		content           []byte
	}{
		{"3 MiB", "", randomBytes(3 << 20)},
		{"one byte", "", []byte("x")},
		{"gzip", "application/gzip", compressed(t, gzipWriter, text)},
		{"zstd", "application/zstd", compressed(t, zstdWriter, text)},
		{"json", "application/json", []byte("{ \"a\" : 1.0,\n\"a\":2 }\n")},
		{"text", "text/plain", text},
		{"a type that is no type", "///", text[:100]},
		{"a form", "multipart/form-data; boundary=x", []byte("--x\r\n\r\na\r\n--x--\r\n")},
	} {
		t.Run(c.name, func(t *testing.T) {
			digest := digestOf(c.content)
			answer := send(t, service, http.MethodPut, fileTarget(digest), c.contentType, bytes.NewReader(c.content))
			assertStored(t, answer, digest, len(c.content))
			assertContent(t, get(t, service, fileTarget(digest)), fileMediaType, c.content)
			// The same file again gives the same answer.
			assertStored(t, upload(t, service, c.content), digest, len(c.content))
		})
	}
	for _, request := range registry.recorded() {
		if !strings.HasPrefix(request.path, "/v2/"+testRepo+"/blobs/") {
			t.Errorf("the registry was asked for %s", request.path)
		}
	}
}

func TestUploadWithTheLoginOfTheRegistry(t *testing.T) {
	registry, service := startUploads(t)
	registry.login = &registryLogin{"example-user", "example-word"}
	content := randomBytes(1 << 20)
	assertStored(t, upload(t, service, content), digestOf(content), len(content))
}

// A file has at least one byte. A stated length of zero is refused under any
// digest, before the registry is asked, and the connection can be used again.
func TestUploadOfLengthZeroIsRefused(t *testing.T) {
	const want = `{"error":{"code":"empty_file","message":"A file of length zero is not stored."}}`
	one := []byte("x")
	for _, c := range []struct{ name, digest, header string }{
		{"the digest of no bytes", digestOf(nil), "Content-Length: 0"},
		{"another digest", digestOf(one), "Content-Length: 0"},
		{"asks before it sends", digestOf(nil), "Expect: 100-continue\r\nContent-Length: 0"},
		{"zero with two digits", digestOf(nil), "Content-Length: 00"},
	} {
		t.Run(c.name, func(t *testing.T) {
			logs := observeLog(t)
			registry, service := startUploads(t)
			conn := openRequest(t, service, "PUT "+fileTarget(c.digest)+" HTTP/1.1\r\nHost: service\r\n"+c.header)
			reader := bufio.NewReader(conn)
			// The first answer is the refusal: no 100 comes before it.
			answer := readAnswer(t, reader)
			assertRefused(t, answer, codeEmptyFile)
			if answer.status != http.StatusBadRequest || string(answer.body) != want {
				t.Errorf("answer = %d %s, want 400 %s", answer.status, answer.body, want)
			}
			assertOnlyFailure(t, logs, codeEmptyFile)
			assertNothingAsked(t, registry)
			for _, entry := range logs.All() {
				all := fmt.Sprint(entry.Message, entry.ContextMap())
				for _, secret := range []string{registry.host, "example-user", "example-word"} {
					if strings.Contains(all, secret) {
						t.Errorf("the log holds %q: %s", secret, all)
					}
				}
			}

			// The next request on the same connection is answered as its own.
			fmt.Fprintf(conn, "PUT %s HTTP/1.1\r\nHost: service\r\nContent-Length: 1\r\n\r\nx", fileTarget(digestOf(one)))
			assertStored(t, readAnswer(t, reader), digestOf(one), 1)
		})
	}

	// The same from an HTTP client that sends no body.
	registry, service := startUploads(t)
	assertRefused(t, upload(t, service, nil), codeEmptyFile)
	assertNothingAsked(t, registry)
	assertRefusedHead(t, head(t, service, fileTarget(digestOf(nil))), codeNotFound)
	assertStored(t, upload(t, service, one), digestOf(one), 1)
	assertContent(t, get(t, service, fileTarget(digestOf(one))), fileMediaType, one)
}

func TestUploadIsAStreamWithoutACopy(t *testing.T) {
	folder := t.TempDir()
	registry, service := startUploads(t, "TMPDIR", folder)
	assertFolderEmpty := func() {
		t.Helper()
		if entries, err := os.ReadDir(folder); err != nil || len(entries) != 0 {
			t.Errorf("the folder for temporary files holds %v (%v)", entries, err)
		}
	}
	content := randomBytes(4 << 20)
	arrived := registry.tellNext(2 << 20)
	body, sender := io.Pipe()
	go func() {
		sender.Write(content[:3<<20])
		select {
		case <-arrived:
			assertFolderEmpty()
			sender.Write(content[3<<20:])
			sender.Close()
		case <-time.After(longWait):
			sender.CloseWithError(errors.New("the first bytes did not reach the registry before the last were sent"))
		}
	}()
	req, err := http.NewRequest(http.MethodPut, service.URL+fileTarget(digestOf(content)), body)
	if err != nil {
		t.Fatal(err)
	}
	req.ContentLength = int64(len(content))
	resp, err := service.Client().Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusCreated {
		t.Errorf("status = %d", resp.StatusCode)
	}
	assertFolderEmpty()
}

// The registry must not get the last bytes of a file whose digest is wrong. It
// is told here to store anything it gets whole.
func TestUploadWithAWrongDigest(t *testing.T) {
	for _, size := range []int{1, 1000, 32 << 10, 3<<20 + 1} {
		t.Run(fmt.Sprint(size), func(t *testing.T) {
			logs := observeLog(t)
			registry, service := startUploads(t, envContentMaxStreams, "1")
			registry.skipDigest = true
			content := randomBytes(size)
			stated := digestOf(append([]byte("x"), content...))
			answer := send(t, service, http.MethodPut, fileTarget(stated), "", bytes.NewReader(content))
			assertRefused(t, answer, codeDigestMismatch)
			if got := answer.header.Get("Connection"); got != "" {
				t.Errorf("Connection: %s after a body that was read to its end", got)
			}
			assertOnlyFailure(t, logs, codeDigestMismatch)
			assertNothingStored(t, registry)
			for _, request := range registry.recorded() {
				if request.method == http.MethodPut && request.bodyRead {
					t.Error("the registry got the whole file")
				}
			}
			assertStored(t, uploadWhenFree(t, service, content), digestOf(content), size)
		})
	}
}

// brokenUpload is an upload whose caller does something wrong.
type brokenUpload struct {
	name         string
	stated, sent int
}

var brokenUploads = []brokenUpload{{"small", 1000, 500}, {"large", 2 << 20, 1 << 20}, {"one byte missing", 1000, 999}, {"nothing sent", 1000, 0}}

// inTwoRounds makes 20 calls, 10 at a time, at a service with 10 slots: a call
// that kept its slot leaves too few for the second round. Each call must leave
// one log line, with the code.
func inTwoRounds(t *testing.T, logs *observer.ObservedLogs, code apiErrorCode, call func()) {
	t.Helper()
	for round := 1; round <= 2; round++ {
		var all sync.WaitGroup
		for range 10 {
			all.Go(call)
		}
		all.Wait()
		// A caller may be gone before the service has seen its request.
		for end := time.Now().Add(longWait); len(failureLines(logs)) < 10*round && time.Now().Before(end); {
			time.Sleep(10 * time.Millisecond)
		}
		waitForHandlers(t)
		if got := len(failureLines(logs)); got != 10*round {
			t.Errorf("%d log lines after %d failed calls", got, 10*round)
		}
	}
	for _, line := range failureLines(logs) {
		if line["code"] != string(code) {
			t.Errorf("log line %v, want the code %s", line, code)
		}
	}
}

func TestUploadThatEndsEarly(t *testing.T) {
	for _, c := range brokenUploads {
		for _, leave := range []struct {
			name  string
			leave func(*net.TCPConn) error
			reads bool
		}{
			{"closes its sending side", (*net.TCPConn).CloseWrite, true},
			{"closes the connection", (*net.TCPConn).Close, false},
		} {
			t.Run(c.name+", "+leave.name, func(t *testing.T) {
				logs := observeLog(t)
				registry, service := startUploads(t, envContentMaxStreams, "10")
				registry.skipDigest = true
				content := randomBytes(c.stated)
				inTwoRounds(t, logs, codeSizeMismatch, func() {
					conn := openUpload(t, service, digestOf(content), c.stated)
					conn.Write(content[:c.sent])
					if err := leave.leave(conn); err != nil {
						t.Error(err)
					}
					if leave.reads {
						reader := bufio.NewReader(conn)
						answer := readAnswer(t, reader)
						assertRefused(t, answer, codeSizeMismatch)
						assertClosing(t, answer, reader)
					}
				})
				assertNothingStored(t, registry)
			})
		}
	}
}

func TestUploadWhoseCallerStalls(t *testing.T) {
	for _, c := range brokenUploads {
		t.Run(c.name, func(t *testing.T) {
			logs := observeLog(t)
			// The same limit bounds the registry between two pieces, and the
			// answer. On a busy machine the whole process can stand still for
			// seconds, and more so with large bodies in memory.
			idle := 3 * time.Second
			if c.stated > 1000 {
				idle = 8 * time.Second
			}
			registry, service := startUploads(t, envContentMaxStreams, "10", envContentIdleTimeout, fmt.Sprint(idle.Seconds()))
			registry.skipDigest = true
			content := randomBytes(c.stated)
			inTwoRounds(t, logs, codeClientTimeout, func() {
				start := time.Now()
				conn := openUpload(t, service, digestOf(content), c.stated)
				conn.Write(content[:c.sent])
				reader := bufio.NewReader(conn)
				answer := readAnswer(t, reader)
				if took := time.Since(start); took < idle {
					t.Errorf("the answer took %v, less than the idle time", took)
				}
				assertRefused(t, answer, codeClientTimeout)
				assertClosing(t, answer, reader)
			})
			assertNothingStored(t, registry)
		})
	}
}

// Bytes after the stated length are not part of the file.
func TestUploadThatIsLongerThanStated(t *testing.T) {
	registry, service := startUploads(t)
	content := randomBytes(1000)
	conn := openUpload(t, service, digestOf(content), len(content))
	conn.Write(append(slices.Clone(content), "more bytes\r\n\r\n"...))
	reader := bufio.NewReader(conn)
	assertStored(t, readAnswer(t, reader), digestOf(content), len(content))
	if answer := readAnswer(t, reader); answer.status != http.StatusBadRequest {
		t.Errorf("the bytes after the file gave %d", answer.status)
	}
	assertContent(t, get(t, service, fileTarget(digestOf(content))), fileMediaType, content)
	if n := registry.storedFiles(); n != 1 {
		t.Errorf("%d files are stored", n)
	}
}

func TestUploadRefusalsAskNothingOfTheRegistry(t *testing.T) {
	registry, service := startUploads(t,
		envContentMaxBlobBytes, "1024", "OCIARTIFACTS_REGISTRY_NAMESPACE", "example", envContentIdleTimeout, "1")
	digest := digestOf([]byte("x"))
	const repo = "repo=" + testRepo
	const stated = "Content-Length: 1000"
	for _, c := range []struct {
		name, query, header string
		code                apiErrorCode
		detail              string
	}{
		{"no repo", "digest=" + digest, stated, codeInvalidRepo, "repo"},
		{"repo outside the namespace", "repo=other/files&digest=" + digest, stated, codeInvalidRepo, "repo"},
		{"no digest", repo, stated, codeInvalidDigest, "digest"},
		{"digest cut short", repo + "&digest=" + digest[:70], stated, codeInvalidDigest, "digest"},
		{"digest in upper case", repo + "&digest=sha256:" + strings.ToUpper(digest[7:]), stated, codeInvalidDigest, "digest"},
		{"another kind of digest", repo + "&digest=sha512:" + strings.Repeat("0", 128), stated, codeInvalidDigest, "digest"},
		{"digest twice", repo + "&digest=" + digest + "&digest=" + digest, stated, codeInvalidParameter, "digest"},
		{"repo twice", repo + "&" + repo + "&digest=" + digest, stated, codeInvalidParameter, "repo"},
		{"query of 2049 bytes", repo + "&digest=" + digest + "&x=" + strings.Repeat("x", 2049-len(repo+"&digest="+digest+"&x=")), stated, codeInvalidParameter, "query"},
		{"in chunks", repo + "&digest=" + digest, "Transfer-Encoding: chunked", codeLengthRequired, ""},
		{"one byte more than allowed", repo + "&digest=" + digest, "Content-Length: 1025", codeTooLarge, ""},
		{"far more than allowed", repo + "&digest=" + digest, "Content-Length: 9223372036854775807", codeTooLarge, ""},
		{"asks before it sends", repo + "&digest=" + digest, "Expect: 100-continue\r\nContent-Length: 1025", codeTooLarge, ""},
	} {
		t.Run(c.name, func(t *testing.T) {
			// The body is not sent, and the service must not wait for it.
			logs := observeLog(t)
			conn := openRequest(t, service, "PUT /v1/blob?"+c.query+" HTTP/1.1\r\nHost: service\r\n"+c.header)
			reader := bufio.NewReader(conn)
			answer := readAnswer(t, reader)
			if detail := assertRefused(t, answer, c.code); detail != c.detail {
				t.Errorf("detail = %q, want %q", detail, c.detail)
			}
			assertClosing(t, answer, reader)
			assertOnlyFailure(t, logs, c.code)
		})
	}
	t.Run("no length and no body", func(t *testing.T) {
		conn := openRequest(t, service, "PUT "+fileTarget(digestOf(nil))+" HTTP/1.1\r\nHost: service")
		assertRefused(t, readAnswer(t, bufio.NewReader(conn)), codeLengthRequired)
	})
	t.Run("in chunks and no byte", func(t *testing.T) {
		conn := openRequest(t, service, "PUT "+fileTarget(digestOf(nil))+" HTTP/1.1\r\nHost: service\r\nTransfer-Encoding: chunked")
		io.WriteString(conn, "0\r\n\r\n")
		assertRefused(t, readAnswer(t, bufio.NewReader(conn)), codeLengthRequired)
	})
	assertNothingAsked(t, registry)

	content := randomBytes(1024)
	assertStored(t, upload(t, service, content), digestOf(content), 1024)
}

func TestUploadThatAsksBeforeItSends(t *testing.T) {
	_, service := startUploads(t)
	content := randomBytes(1000)
	conn := openRequest(t, service, "PUT "+fileTarget(digestOf(content))+
		" HTTP/1.1\r\nHost: service\r\nContent-Length: 1000\r\nExpect: 100-continue")
	reader := bufio.NewReader(conn)
	if answer := readAnswer(t, reader); answer.status != http.StatusContinue {
		t.Fatalf("status = %d before the body", answer.status)
	}
	conn.Write(content)
	assertStored(t, readAnswer(t, reader), digestOf(content), len(content))
}

// answerThen gives a handler that answers with the headers and the status.
func answerThen(status int, headers ...string) http.HandlerFunc {
	return func(w http.ResponseWriter, _ *http.Request) {
		for i := 0; i < len(headers); i += 2 {
			w.Header().Set(headers[i], headers[i+1])
		}
		w.WriteHeader(status)
		if status >= 400 {
			io.WriteString(w, `{"errors":[{"code":"DENIED","message":"words of the registry"}]}`)
		}
	}
}

// hangUp closes the connection without an answer.
func hangUp(w http.ResponseWriter, _ *http.Request) {
	conn, _, err := w.(http.Hijacker).Hijack()
	if err == nil {
		conn.Close()
	}
}

// sendSlowly sends small pieces until the connection is closed.
func sendSlowly(conn net.Conn, content []byte) {
	for piece := range slices.Chunk(content, 4<<10) {
		if _, err := conn.Write(piece); err != nil {
			return
		}
		time.Sleep(20 * time.Millisecond)
	}
}

func TestUploadThatTheRegistryRefuses(t *testing.T) {
	content := randomBytes(3 << 20)
	digest := digestOf(content)
	digestInvalid := func(w http.ResponseWriter, _ *http.Request) {
		registryFailure(w, http.StatusBadRequest, "DIGEST_INVALID")
	}
	post := func(handle http.HandlerFunc) func(*memoryRegistry) {
		return func(r *memoryRegistry) {
			r.addRule(&registryRule{method: http.MethodPost, pathPart: uploads, handle: handle})
		}
	}
	put := func(count int64, handle http.HandlerFunc) func(*memoryRegistry) {
		return func(r *memoryRegistry) { r.takeNext(count, handle) }
	}
	for _, c := range []struct {
		name   string
		change func(*memoryRegistry)
		code   apiErrorCode
		unread bool // the body was not read to its end
		goOn   bool // the caller sends on, slowly, in place of holding back
	}{
		{"writes denied", func(r *memoryRegistry) { r.refuseWrites = true }, codeRegistryDenied, true, false},
		{"wrong login", func(r *memoryRegistry) { r.login = &registryLogin{"example-user", "another-word"} }, codeRegistryDenied, true, false},
		{"500 at the start", func(r *memoryRegistry) {
			for range 6 { // the library tries a request without a body again
				post(answerThen(500))(r)
			}
		}, codeRegistryUnavailable, true, false},
		{"405 at the start", post(answerThen(405)), codeRegistryUnsupported, true, false},
		{"404 at the start", post(answerThen(404)), codeNotFound, true, false},
		{"200 at the start", post(answerThen(200)), codeRegistryResponseInvalid, true, false},
		{"no location", post(answerThen(202)), codeRegistryResponseInvalid, true, false},
		{"hangs up at the start", post(hangUp), codeRegistryUnavailable, true, false},
		{"500 at the end", put(-1, answerThen(500)), codeRegistryUnavailable, false, false},
		{"429 at the end", put(-1, answerThen(429)), codeRegistryBusy, false, false},
		{"denied at the end", put(-1, answerThen(403)), codeRegistryDenied, false, false},
		{"digest refused at the end", put(-1, digestInvalid), codeDigestMismatch, false, false},
		{"202 at the end", put(-1, answerThen(202)), codeRegistryResponseInvalid, false, false},
		{"hangs up at the end", put(-1, hangUp), codeRegistryUnavailable, false, false},
		{"hangs up in the middle", put(1<<20, hangUp), codeRegistryUnavailable, true, true},
		{"success under another digest", put(-1, answerThen(201, "Docker-Content-Digest", digestOf(nil))), codeRegistryResponseInvalid, false, false},
		{"success before it has the file", put(256<<10, answerThen(201, "Docker-Content-Digest", digest)), codeRegistryResponseInvalid, true, false},
	} {
		t.Run(c.name, func(t *testing.T) {
			logs := observeLog(t)
			registry, service := startUploads(t, envContentMaxStreams, "1")
			c.change(registry)
			// Half of the body is held back where the registry does not take
			// all of it, so that the caller does not get to its end first.
			sent := len(content)
			if c.unread {
				sent /= 2
			}
			conn := openUpload(t, service, digest, len(content))
			go func() {
				conn.Write(content[:sent])
				if c.goOn {
					sendSlowly(conn, content[sent:])
				}
			}()
			reader := bufio.NewReader(conn)
			answer := readAnswer(t, reader)
			assertRefused(t, answer, c.code)
			if got := answer.header.Get("Connection") == "close"; got != c.unread {
				t.Errorf("the answer closes the connection: %v, want %v", got, c.unread)
			}
			for _, secret := range []string{"words", registry.host, "example-user", "example-word"} {
				if strings.Contains(fmt.Sprint(answer.header, string(answer.body)), secret) {
					t.Errorf("the answer holds %q: %s", secret, answer.body)
				}
			}
			assertOnlyFailure(t, logs, c.code)
			assertNothingStored(t, registry)
			if registry.refuseWrites || registry.login != nil {
				return
			}
			assertStored(t, uploadWhenFree(t, service, content), digest, len(content))
		})
	}
	t.Run("shut", func(t *testing.T) {
		_, service := startUploads(t, "REGISTRY_HOST", closedAddress)
		assertRefused(t, upload(t, service, content[:1000]), codeRegistryUnavailable)
	})
}

// The answer of a registry that does not take the whole file is the one the
// caller hears of, also while it goes on sending.
func TestUploadThatTheRegistryRefusesInTheMiddle(t *testing.T) {
	for _, c := range []struct {
		status int
		code   apiErrorCode
	}{{403, codeRegistryDenied}, {413, codeTooLarge}, {500, codeRegistryUnavailable}} {
		t.Run(fmt.Sprint(c.status), func(t *testing.T) {
			logs := observeLog(t)
			registry, service := startUploads(t, envContentMaxStreams, "10")
			content := randomBytes(4 << 20)
			for range 20 {
				registry.takeNext(256<<10, answerThen(c.status))
			}
			inTwoRounds(t, logs, c.code, func() {
				conn := openUpload(t, service, digestOf(content), len(content))
				for piece := range slices.Chunk(content, 64<<10) {
					if _, err := conn.Write(piece); err != nil {
						return
					}
					time.Sleep(20 * time.Millisecond)
				}
			})
			assertNothingStored(t, registry)
		})
	}
}

// A connection that is used again could carry the end of one upload into
// another request.
func TestUploadHasItsConnectionsForItself(t *testing.T) {
	registry, service := startUploads(t)
	content := randomBytes(1000)
	for _, method := range []string{http.MethodPost, http.MethodPut} {
		registry.addRule(&registryRule{method: method, pathPart: uploads, goOn: true, handle: func(_ http.ResponseWriter, req *http.Request) {
			if !req.Close {
				t.Errorf("the connection of the %s stays open for others", method)
			}
		}})
	}
	assertStored(t, upload(t, service, content), digestOf(content), len(content))
	if left := registry.rulesLeft(); left != 0 {
		t.Errorf("%d requests did not come", left)
	}
}

// A registry that is gone while the service waits for the caller is noticed
// when the caller sends on. A caller that does not has its own time limit.
func TestUploadWhoseRegistryLeavesWhileTheCallerStalls(t *testing.T) {
	logs := observeLog(t)
	registry, service := startUploads(t, envContentMaxStreams, "1", envContentIdleTimeout, "3")
	gone := registry.takeNext(1000, hangUp)
	content := randomBytes(2000)
	conn := openUpload(t, service, digestOf(content), len(content))
	conn.Write(content[:1000])
	waitFor(t, gone)
	answer := readAnswer(t, bufio.NewReader(conn))
	assertRefused(t, answer, codeClientTimeout)
	assertOnlyFailure(t, logs, codeClientTimeout)
	assertNothingStored(t, registry)
	assertStored(t, uploadWhenFree(t, service, content), digestOf(content), len(content))
}

// A refusal that comes before the body is answered at once, whether or not
// the caller sends the body.
func TestUploadRefusedBeforeItsBody(t *testing.T) {
	content := randomBytes(1000)
	for _, sent := range []int{0, 1000} {
		t.Run(fmt.Sprint(sent), func(t *testing.T) {
			logs := observeLog(t)
			registry, service := startUploads(t, envContentMaxStreams, "10")
			registry.refuseWrites = true
			inTwoRounds(t, logs, codeRegistryDenied, func() {
				start := time.Now()
				conn := openUpload(t, service, digestOf(content), len(content))
				conn.Write(content[:sent])
				reader := bufio.NewReader(conn)
				answer := readAnswer(t, reader)
				assertRefused(t, answer, codeRegistryDenied)
				if took := time.Since(start); took > longWait {
					t.Errorf("the answer took %v", took)
				}
				assertClosing(t, answer, reader)
			})
		})
	}
}

// The library follows the registry to the same host only.
func TestUploadIsNotSentToAnotherHost(t *testing.T) {
	other := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		t.Error("another host was asked")
		w.WriteHeader(http.StatusCreated)
	}))
	defer other.Close()
	registry, service := startUploads(t)
	registry.location = other.URL + "/v2/example/files/blobs/uploads/session"
	assertRefused(t, upload(t, service, randomBytes(1000)), codeRegistryResponseInvalid)
	assertNothingStored(t, registry)
}

// The place of an open upload, and a signature in its query, work for anyone
// who has them, so they stay out of the log.
func TestUploadLocationStaysOutOfTheLog(t *testing.T) {
	const query = "?_state=hidden-words&X-Signature=hidden-words"
	for _, c := range []struct {
		name, location string
		handle         http.HandlerFunc
		code           apiErrorCode
	}{
		{"an answer", "/v2/example/files/blobs/uploads/hidden-words" + query, answerThen(500), codeRegistryUnavailable},
		{"no answer", "/v2/example/files/blobs/uploads/hidden-words" + query, hangUp, codeRegistryUnavailable},
		{"a location that is not valid", "/v2/hidden%zz" + query, nil, codeRegistryUnavailable},
		{"another host", "http://user:hidden-words@other.invalid/hidden-words" + query, nil, codeRegistryResponseInvalid},
	} {
		t.Run(c.name, func(t *testing.T) {
			logs := observeLog(t)
			registry, service := startUploads(t)
			registry.location = c.location
			if c.handle != nil {
				registry.takeNext(-1, c.handle)
			}
			assertRefused(t, upload(t, service, randomBytes(1000)), c.code)
			assertOnlyFailure(t, logs, c.code)
			for _, entry := range logs.All() {
				if all := fmt.Sprint(entry.Message, entry.ContextMap()); strings.Contains(all, "hidden-words") {
					t.Errorf("the log holds the location: %s", all)
				}
			}
		})
	}
}

func TestUploadsAndReadsShareTheSlots(t *testing.T) {
	registry, service := startUploads(t, envContentMaxStreams, "1")
	stored := randomBytes(500)
	target := fileTarget(registry.putFile(testRepo, stored))
	content := randomBytes(1000)
	arrived, release := registry.waitAtEnd(t, content)
	first := make(chan serviceAnswer, 1)
	go func() { first <- upload(t, service, content) }()
	waitFor(t, arrived)
	assertRefused(t, upload(t, service, content), codeBusy)
	assertRefused(t, get(t, service, target), codeBusy)
	// A file of length zero needs no slot to be refused.
	asked := len(registry.recorded())
	assertRefused(t, upload(t, service, nil), codeEmptyFile)
	if got := len(registry.recorded()); got != asked {
		t.Errorf("%d requests at the registry for a file of length zero", got-asked)
	}
	release()
	assertStored(t, <-first, digestOf(content), len(content))
	assertContent(t, getWhenFree(t, service, target), fileMediaType, stored)

	// A read holds an upload off as well.
	arrived, release = registry.pauseNext(t, stored, 10)
	read := make(chan serviceAnswer, 1)
	go func() { read <- get(t, service, target) }()
	waitFor(t, arrived)
	assertRefused(t, upload(t, service, content), codeBusy)
	release()
	assertContent(t, <-read, fileMediaType, stored)
}

// Which time limit counts depends on whom the upload is waiting for. The limits
// that must not run out are longer than longWait.
func TestTimeLimitsOfAnUpload(t *testing.T) {
	small, large := randomBytes(1000), randomBytes(2<<20)
	wait := func(limit time.Duration) func(*testing.T, *memoryRegistry) {
		return func(t *testing.T, r *memoryRegistry) {
			_, release := r.waitAtEnd(t, small)
			time.AfterFunc(limit, release)
		}
	}
	for _, c := range []struct {
		name                   string
		content                []byte
		idle, registry, stream string
		change                 func(*testing.T, *memoryRegistry)
		stored                 bool
		atLeast                time.Duration
	}{
		{"the end answer takes longer than the idle time", small, "1", "30", "60", wait(2 * time.Second), true, 2 * time.Second},
		{"the end answer takes longer than the registry limit", small, "30", "1", "60", wait(longWait), false, time.Second},
		{"the end answer takes longer than the stream limit", small, "30", "30", "1", wait(longWait), false, time.Second},
		{"no answer at the start", large, "30", "1", "60", func(t *testing.T, r *memoryRegistry) {
			r.holdNext(t, http.MethodPost, uploads)
		}, false, time.Second},
	} {
		t.Run(c.name, func(t *testing.T) {
			logs := observeLog(t)
			registry, service := startUploads(t, envContentMaxStreams, "1", envContentIdleTimeout, c.idle,
				envContentRegistryTimeout, c.registry, envContentStreamTimeout, c.stream)
			start := time.Now() // before change, which may start a wait
			c.change(t, registry)
			answer := upload(t, service, c.content)
			if took := time.Since(start); took < c.atLeast || took > longWait {
				t.Errorf("the answer took %v", took)
			}
			if c.stored {
				assertStored(t, answer, digestOf(c.content), len(c.content))
				return
			}
			assertRefused(t, answer, codeRegistryTimeout)
			assertOnlyFailure(t, logs, codeRegistryTimeout)
			assertStored(t, uploadWhenFree(t, service, c.content), digestOf(c.content), len(c.content))
		})
	}
}

func TestUploadThatTheRegistryStopsTaking(t *testing.T) {
	logs := observeLog(t)
	registry, service := startUploads(t, envContentMaxStreams, "1", envContentIdleTimeout, "1")
	done := make(chan struct{})
	t.Cleanup(func() { close(done) })
	registry.takeNext(256<<10, func(http.ResponseWriter, *http.Request) { <-done })
	content := make([]byte, 64<<20)
	conn := openUpload(t, service, digestOf(content), len(content))
	start := time.Now()
	go conn.Write(content)
	reader := bufio.NewReader(conn)
	answer := readAnswer(t, reader)
	if took := time.Since(start); took < time.Second || took > longWait {
		t.Errorf("the answer took %v", took)
	}
	assertRefused(t, answer, codeRegistryTimeout)
	if answer.header.Get("Connection") != "close" {
		t.Error("the answer has no Connection: close")
	}
	assertOnlyFailure(t, logs, codeRegistryTimeout)
	assertStored(t, uploadWhenFree(t, service, content[:1000]), digestOf(content[:1000]), 1000)
}

// A caller that sends little at a time, but keeps sending, is not idle, and
// its time does not count against the registry. The limit of the whole
// transfer still holds for it.
func TestUploadOfASlowCaller(t *testing.T) {
	content := randomBytes(8 << 20)
	send := func(conn net.Conn, count int) {
		for piece := range slices.Chunk(content[:count], 64<<10) {
			if _, err := conn.Write(piece); err != nil {
				return
			}
			time.Sleep(300 * time.Millisecond)
		}
	}
	t.Run("stored", func(t *testing.T) {
		_, service := startUploads(t, envContentIdleTimeout, "5", envContentRegistryTimeout, "1")
		part := content[:512<<10]
		conn := openUpload(t, service, digestOf(part), len(part))
		go send(conn, len(part))
		assertStored(t, readAnswer(t, bufio.NewReader(conn)), digestOf(part), len(part))
	})
	t.Run("too slow for the whole", func(t *testing.T) {
		logs := observeLog(t)
		registry, service := startUploads(t, envContentMaxStreams, "1", envContentIdleTimeout, "1", envContentStreamTimeout, "2")
		conn := openUpload(t, service, digestOf(content), len(content))
		go send(conn, len(content))
		assertOnlyFailure(t, logs, codeRegistryTimeout)
		assertNothingStored(t, registry)
		assertStored(t, uploadWhenFree(t, service, content[:1000]), digestOf(content[:1000]), 1000)
	})
}

func TestCallerThatLeavesAfterTheLastByte(t *testing.T) {
	content := randomBytes(1000)
	for _, c := range []struct {
		name  string
		leave func(*net.TCPConn) error
		reads bool
	}{
		{"closes its sending side", (*net.TCPConn).CloseWrite, true},
		{"closes the connection", (*net.TCPConn).Close, false},
	} {
		t.Run(c.name, func(t *testing.T) {
			logs := observeLog(t)
			registry, service := startUploads(t, envContentMaxStreams, "1")
			arrived, _ := registry.waitAtEnd(t, content)
			conn := openUpload(t, service, digestOf(content), len(content))
			conn.Write(content)
			waitFor(t, arrived)
			if err := c.leave(conn); err != nil {
				t.Fatal(err)
			}
			if c.reads {
				assertRefused(t, readAnswer(t, bufio.NewReader(conn)), codeClientClosed)
			}
			assertOnlyFailure(t, logs, codeClientClosed)
			assertStored(t, uploadWhenFree(t, service, content), digestOf(content), len(content))
		})
	}
}

// A connection serves the next request after an upload whose body was read to
// its end, stored or not, and carries no deadline into it.
func TestUploadLeavesNoDeadlineOnTheConnection(t *testing.T) {
	_, service := startUploads(t, envContentIdleTimeout, "1")
	content, other := randomBytes(1<<20), digestOf([]byte("x"))
	conn := openUpload(t, service, digestOf(content), len(content))
	conn.Write(content)
	reader := bufio.NewReader(conn)
	assertStored(t, readAnswer(t, reader), digestOf(content), len(content))
	time.Sleep(1200 * time.Millisecond)
	fmt.Fprintf(conn, "PUT %s HTTP/1.1\r\nHost: service\r\nContent-Length: %d\r\n\r\n", fileTarget(other), len(content))
	conn.Write(content)
	assertRefused(t, readAnswer(t, reader), codeDigestMismatch)
	time.Sleep(1200 * time.Millisecond)
	io.WriteString(conn, "GET /health HTTP/1.1\r\nHost: service\r\n\r\n")
	if answer := readAnswer(t, reader); answer.status != http.StatusOK {
		t.Errorf("/health = %d", answer.status)
	}
}

// Many uploads at once, some of which are broken, store what they should and
// leave no slot taken and no goroutine behind.
func TestManyUploadsAtOnce(t *testing.T) {
	registry, service := startUploads(t, envContentMaxStreams, "4")
	registry.skipDigest = true
	var stored sync.Map
	var all sync.WaitGroup
	for caller := range 12 {
		all.Go(func() {
			for i := range 12 {
				content := randomBytes(100<<10*(i%4) + 100*caller + i + 1)
				digest, sent, status := digestOf(content), content, http.StatusCreated
				switch i % 3 {
				case 1:
					digest, status = digestOf(content[1:]), http.StatusBadRequest
				case 2:
					sent, status = content[:len(content)-1], http.StatusBadRequest
				}
				conn := openUpload(t, service, digest, len(content))
				conn.Write(sent)
				conn.CloseWrite()
				answer := readAnswer(t, bufio.NewReader(conn))
				conn.Close()
				switch {
				case answer.header.Get("X-Error-Code") == string(codeBusy):
				case answer.header.Get("X-Error-Code") == string(codeClientClosed) && i%3 == 0:
					// The caller closed its sending side.
				case answer.status != status:
					t.Errorf("answer = %d %s, want %d", answer.status, answer.body, status)
				case status == http.StatusCreated:
					stored.Store(digest, true)
				}
			}
		})
	}
	all.Wait()
	waitForHandlers(t)
	registry.mu.Lock()
	for digest, content := range registry.files[testRepo] {
		if digest != digestOf(content) {
			t.Errorf("a file of %d bytes is stored under a digest it does not have", len(content))
		}
	}
	stored.Range(func(digest, _ any) bool {
		if _, ok := registry.files[testRepo][digest.(string)]; !ok {
			t.Errorf("%s was reported as stored and is not", digest)
		}
		return true
	})
	registry.mu.Unlock()
	stacks := make([]byte, 1<<22)
	if running := string(stacks[:runtime.Stack(stacks, true)]); strings.Contains(running, "verifyingReader") {
		t.Errorf("a body is still read:\n%s", running)
	}

	// All four slots are free again.
	content := randomBytes(1000)
	var releases []func()
	for range 4 {
		arrived, release := registry.waitAtEnd(t, content)
		releases = append(releases, release)
		all.Go(func() { upload(t, service, content) })
		waitFor(t, arrived)
	}
	assertRefused(t, upload(t, service, content), codeBusy)
	for _, release := range releases {
		release()
	}
	all.Wait()
}

// readerUnderTest is a verifyingReader that records what it does to the
// connection.
type readerUnderTest struct {
	*verifyingReader
	ctx       context.Context
	mu        sync.Mutex
	deadlines []time.Time
}

func newReaderUnderTest(t *testing.T, body io.Reader, content []byte) *readerUnderTest {
	ctx, cancel := context.WithCancelCause(context.Background())
	t.Cleanup(func() { cancel(nil) })
	r := &readerUnderTest{verifyingReader: newVerifyingReader(body, int64(len(content)), digestOf(content)), ctx: ctx}
	r.idle, r.registryLimit, r.cancel = time.Hour, time.Hour, cancel
	r.setReadDeadline = func(deadline time.Time) {
		r.mu.Lock()
		defer r.mu.Unlock()
		r.deadlines = append(r.deadlines, deadline)
	}
	t.Cleanup(r.shut)
	return r
}

func (r *readerUnderTest) assertDeadlines(t *testing.T, want ...string) {
	t.Helper()
	r.mu.Lock()
	defer r.mu.Unlock()
	var got []string
	for _, deadline := range r.deadlines {
		switch {
		case deadline.IsZero():
			got = append(got, "none")
		case deadline.Before(time.Now()):
			got = append(got, "past")
		default:
			got = append(got, "ahead")
		}
	}
	if !slices.Equal(got, want) {
		t.Errorf("deadlines = %q, want %q", got, want)
	}
}

func TestReaderStopsAtTheStatedLength(t *testing.T) {
	source := strings.NewReader("abcdefgh")
	r := newReaderUnderTest(t, source, []byte("abcde"))
	piece := make([]byte, 3)
	for _, want := range []string{"abc", "de"} {
		if n, err := r.Read(piece); err != nil || string(piece[:n]) != want {
			t.Fatalf("read %q, %v, want %q", piece[:n], err, want)
		}
	}
	for range 3 {
		if n, err := r.Read(piece); n != 0 || err != io.EOF {
			t.Errorf("a read after the end gives %d, %v", n, err)
		}
	}
	if source.Len() != 3 {
		t.Errorf("%d bytes are left in the body, want 3", source.Len())
	}
	r.assertDeadlines(t, "ahead", "ahead", "none")
	r.shut()
	r.assertDeadlines(t, "ahead", "ahead", "none")
	if !r.atEnd() || r.firstFailure() != nil {
		t.Errorf("at the end = %v, failure = %v", r.atEnd(), r.firstFailure())
	}
}

func TestReaderKeepsItsFirstFailure(t *testing.T) {
	content := []byte("abcde")
	for _, c := range []struct {
		name string
		body io.Reader
		want error
	}{
		{"wrong digest", strings.NewReader("abcdx"), errBodyDigest},
		{"wrong digest, end with the last bytes", iotest.DataErrReader(strings.NewReader("abcdx")), errBodyDigest},
		{"end", strings.NewReader("abcd"), errBodyTooShort},
		{"end with the last bytes", iotest.DataErrReader(strings.NewReader("abcd")), errBodyTooShort},
		{"another error", io.MultiReader(strings.NewReader("abcd"), iotest.ErrReader(net.ErrClosed)), errBodyTooShort},
		{"deadline", io.MultiReader(strings.NewReader("abcd"), iotest.ErrReader(os.ErrDeadlineExceeded)), errClientIdle},
	} {
		t.Run(c.name, func(t *testing.T) {
			r := newReaderUnderTest(t, iotest.OneByteReader(c.body), content)
			got, err := io.ReadAll(r)
			if err != c.want || len(got) >= len(content) {
				t.Errorf("read %q, %v, want %v before the last byte", got, err, c.want)
			}
			if _, err := r.Read(make([]byte, 9)); err != c.want {
				t.Errorf("the next read gives %v", err)
			}
			r.shut()
			if r.firstFailure() != c.want || r.atEnd() != (c.want == errBodyDigest) {
				t.Errorf("failure = %v, at the end = %v", r.firstFailure(), r.atEnd())
			}
		})
	}
}

// A good last piece that comes together with an error is still good.
func TestReaderTakesTheLastPieceWithAnError(t *testing.T) {
	r := newReaderUnderTest(t, iotest.DataErrReader(strings.NewReader("abcde")), []byte("abcde"))
	if got, err := io.ReadAll(r); err != nil || string(got) != "abcde" {
		t.Errorf("read %q, %v", got, err)
	}
}

func TestShutReaderTouchesNothing(t *testing.T) {
	source := strings.NewReader("abcde")
	r := newReaderUnderTest(t, source, []byte("abcde"))
	r.shut()
	r.shut()
	if n, err := r.Read(make([]byte, 5)); n != 0 || err == nil || err == io.EOF {
		t.Errorf("a read after shut gives %d, %v", n, err)
	}
	if source.Len() != 5 || r.firstFailure() != nil || r.atEnd() {
		t.Errorf("%d bytes left, failure = %v, at the end = %v", source.Len(), r.firstFailure(), r.atEnd())
	}
	r.assertDeadlines(t)
}

// shut ends a read that is in work, waits for it and does not take its error
// for a failure of the caller.
func TestShutEndsAReadInWork(t *testing.T) {
	service, caller := net.Pipe()
	defer caller.Close()
	r := newReaderUnderTest(t, service, []byte("abcde"))
	reading := make(chan struct{})
	r.setReadDeadline = func(deadline time.Time) {
		service.SetReadDeadline(deadline)
		if deadline.After(time.Now()) {
			close(reading)
		}
	}
	result := make(chan error, 1)
	go func() {
		_, err := r.Read(make([]byte, 5))
		result <- err
	}()
	<-reading
	r.shut()
	if err := <-result; err != errReaderShut {
		t.Errorf("the read gives %v", err)
	}
	if r.firstFailure() != nil || r.atEnd() {
		t.Errorf("failure = %v, at the end = %v", r.firstFailure(), r.atEnd())
	}
}

func TestReaderEndsTheCallOfAnIdleRegistry(t *testing.T) {
	for _, c := range []struct {
		name        string
		reads       int
		idle, limit time.Duration
		want        error
	}{
		{"before the first read", 0, time.Hour, time.Millisecond, errRegistryLimit},
		{"between two reads", 1, time.Millisecond, time.Hour, errRegistryIdle},
		{"after the last byte", 5, time.Hour, time.Millisecond, errRegistryLimit},
	} {
		t.Run(c.name, func(t *testing.T) {
			r := newReaderUnderTest(t, strings.NewReader("abcde"), []byte("abcde"))
			r.registryLimit = time.Hour
			if c.reads == 0 {
				r.registryLimit = c.limit
			}
			r.waitForRegistry()
			r.idle, r.registryLimit = time.Hour, c.limit
			for i := range c.reads {
				if i == c.reads-1 {
					r.idle = c.idle
				}
				if _, err := r.Read(make([]byte, 1)); err != nil {
					t.Fatal(err)
				}
			}
			select {
			case <-r.ctx.Done():
				if got := context.Cause(r.ctx); got != c.want {
					t.Errorf("the call ended with %v, want %v", got, c.want)
				}
			case <-time.After(longWait):
				t.Error("the call goes on")
			}
		})
	}
}
