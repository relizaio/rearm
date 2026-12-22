package main

import (
	"bufio"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"net/url"
	"reflect"
	"slices"
	"strings"
	"testing"
	"time"

	"go.uber.org/zap/zaptest/observer"
)

const testRepo = "example/files"

// closedAddress refuses connections. The system gives out port 1 to nobody who
// asks for a free port, unlike a port that a test has just closed.
const closedAddress = "127.0.0.1:1"

// longWait ends a wait for something that never comes. It is long, so that a
// busy machine does not fail a test, and shorter than the default time limits
// of the service, so that those cannot pass for the limit a test has set.
const longWait = 20 * time.Second

type serviceAnswer struct {
	status int
	header http.Header
	body   []byte
}

// startService runs the service with the settings of the environment. Cached
// clients of other tests are dropped, since they point at other registries. The
// log is set up before the first request, as main does it.
func startService(t *testing.T) *httptest.Server {
	t.Helper()
	getLogger()
	for _, repo := range []string{testRepo, "example/other"} {
		invalidateOrasClient(repo)
	}
	server := httptest.NewServer(newRouter())
	t.Cleanup(server.Close)
	return server
}

func send(t *testing.T, server *httptest.Server, method, target, contentType string, body io.Reader) serviceAnswer {
	t.Helper()
	req, err := http.NewRequest(method, server.URL+target, body)
	if err != nil {
		t.Fatal(err)
	}
	if contentType != "" {
		req.Header.Set("Content-Type", contentType)
	}
	resp, err := server.Client().Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	content, err := io.ReadAll(resp.Body)
	if err != nil {
		t.Fatal(err)
	}
	resp.Header.Del("Date")
	return serviceAnswer{resp.StatusCode, resp.Header, content}
}

func get(t *testing.T, server *httptest.Server, target string) serviceAnswer {
	t.Helper()
	return send(t, server, http.MethodGet, target, "", nil)
}

func assertRefused(t *testing.T, answer serviceAnswer, code apiErrorCode) string {
	t.Helper()
	return assertErrorAnswer(t, answer.status, answer.header, answer.body, code)
}

func assertTags(t *testing.T, answer serviceAnswer, want string) {
	t.Helper()
	if answer.status != http.StatusOK || string(answer.body) != want {
		t.Errorf("answer = %d %s, want 200 %s", answer.status, answer.body, want)
	}
	for name, value := range map[string]string{"Content-Type": "application/json", "X-Content-Type-Options": "nosniff"} {
		if got := answer.header.Get(name); got != value {
			t.Errorf("%s = %q, want %q", name, got, value)
		}
	}
}

func assertNothingAsked(t *testing.T, registry *memoryRegistry) {
	t.Helper()
	if got := registry.recorded(); len(got) != 0 {
		t.Errorf("the registry was asked: %v", got)
	}
}

func TestTagListInPages(t *testing.T) {
	registry := newMemoryRegistry(t)
	registry.putTags(testRepo, "e", "c", "a", "d", "b")
	t.Setenv(envContentAPIMode, "read")
	service := startService(t)

	for i, c := range []struct{ query, want, registryQuery string }{
		{"n=2", `{"tags":["a","b"],"next":"b"}`, "n=2"},
		{"n=2&last=b", `{"tags":["c","d"],"next":"d"}`, "last=b&n=2"},
		{"n=2&last=d", `{"tags":["e"]}`, "last=d&n=2"},
		{"n=5", `{"tags":["a","b","c","d","e"]}`, "n=5"},
		{"n=05&unknown=1&unknown=2", `{"tags":["a","b","c","d","e"]}`, "n=5"},
		{"last=c", `{"tags":["d","e"]}`, "last=c&n=100"},
	} {
		assertTags(t, get(t, service, "/v1/tags?repo="+testRepo+"&"+c.query), c.want)
		requests := registry.recorded()
		if len(requests) != i+1 {
			t.Fatalf("%s: %d requests at the registry, want %d", c.query, len(requests), i+1)
		}
		got := requests[i]
		if got.method != http.MethodGet || got.path != "/v2/"+testRepo+"/tags/list" || got.query != c.registryQuery {
			t.Errorf("%s: the registry got %+v, want the query %s", c.query, got, c.registryQuery)
		}
	}
}

func TestTagListKeepsToThePageSize(t *testing.T) {
	registry := newMemoryRegistry(t)
	registry.ignorePageSize = true
	registry.putTags(testRepo, "a", "b", "c", "d", "e")
	registry.putTags("example/other")
	t.Setenv(envContentAPIMode, "read")
	service := startService(t)

	assertTags(t, get(t, service, "/v1/tags?repo="+testRepo), `{"tags":["a","b","c","d","e"]}`)
	if got := registry.recorded()[0].query; got != "n=100" {
		t.Errorf("without n the registry was asked for %q, want n=100", got)
	}
	assertTags(t, get(t, service, "/v1/tags?n=2&repo="+testRepo), `{"tags":["a","b"],"next":"b"}`)
	assertTags(t, get(t, service, "/v1/tags?n=5&repo="+testRepo), `{"tags":["a","b","c","d","e"]}`)
	assertTags(t, get(t, service, "/v1/tags?repo=example/other"), `{"tags":[]}`)
}

// A registry that ignores last would lead a caller in a circle.
func TestTagListRefusesAPageThatHoldsLast(t *testing.T) {
	for _, c := range []struct {
		name           string
		ignorePageSize bool
		order          []string
		first, next    string // the first page of two tags, and its next
	}{
		{"last ends a page of n", false, []string{"a", "b", "c", "d", "e"}, `{"tags":["a","b"],"next":"b"}`, "b"},
		{"last is inside the whole list", true, []string{"a", "c", "b", "e", "d"}, `{"tags":["a","c"],"next":"c"}`, "c"},
	} {
		t.Run(c.name, func(t *testing.T) {
			registry := newMemoryRegistry(t)
			registry.ignoreLast = true
			registry.ignorePageSize = c.ignorePageSize
			registry.tagOrder = c.order
			registry.putTags(testRepo)
			t.Setenv(envContentAPIMode, "read")
			service := startService(t)

			assertTags(t, get(t, service, "/v1/tags?n=2&repo="+testRepo), c.first)
			assertRefused(t, get(t, service, "/v1/tags?n=2&repo="+testRepo+"&last="+c.next), codeRegistryResponseInvalid)
			if !c.ignorePageSize {
				return
			}
			// Each place in the page counts, also behind the first n tags.
			for _, last := range c.order {
				for _, n := range []string{"1", "2", "5"} {
					target := "/v1/tags?repo=" + testRepo + "&n=" + n + "&last=" + last
					assertRefused(t, get(t, service, target), codeRegistryResponseInvalid)
				}
			}
		})
	}
}

// Following next gives each tag once and ends, on a registry that keeps to n
// and on one that does not, for each page size and also when no tag has the
// name given as last.
func TestTagListFollowedToTheEnd(t *testing.T) {
	want := []string{"a", "b", "c", "d", "e"}
	for _, ignorePageSize := range []bool{false, true} {
		registry := newMemoryRegistry(t)
		registry.ignorePageSize = ignorePageSize
		registry.putTags(testRepo, want...)
		t.Setenv(envContentAPIMode, "read")
		service := startService(t)
		for n := 1; n <= len(want)+1; n++ {
			var all []string
			target := fmt.Sprintf("/v1/tags?repo=%s&n=%d", testRepo, n)
			for last, pages := "", 0; ; pages++ {
				if pages > len(want) {
					t.Fatalf("n=%d: no end after %d pages: %v", n, pages, all)
				}
				query := target
				if last != "" {
					query += "&last=" + last
				}
				answer := get(t, service, query)
				var page tagListAnswer
				if err := json.Unmarshal(answer.body, &page); err != nil || answer.status != http.StatusOK {
					t.Fatalf("%s = %d %s", query, answer.status, answer.body)
				}
				all = append(all, page.Tags...)
				if last = page.Next; last == "" {
					break
				}
			}
			if !slices.Equal(all, want) {
				t.Errorf("n=%d: all pages hold %v, want %v", n, all, want)
			}
		}
		assertTags(t, get(t, service, "/v1/tags?n=2&last=bb&repo="+testRepo), `{"tags":["c","d"],"next":"d"}`)
	}
}

func TestTagListDefaultStaysUnderTheCap(t *testing.T) {
	registry := newMemoryRegistry(t)
	registry.putTags(testRepo, "a", "b", "c")
	t.Setenv(envContentAPIMode, "read")
	t.Setenv(envContentMaxPageSize, "2")
	service := startService(t)

	assertTags(t, get(t, service, "/v1/tags?repo="+testRepo), `{"tags":["a","b"],"next":"b"}`)
	assertTags(t, get(t, service, "/v1/tags?n=2&repo="+testRepo), `{"tags":["a","b"],"next":"b"}`)
	if detail := assertRefused(t, get(t, service, "/v1/tags?n=3&repo="+testRepo), codeInvalidParameter); detail != "n" {
		t.Errorf("detail = %q", detail)
	}
}

func TestTagListRefusesAFurtherPageAfterAnEmptyOne(t *testing.T) {
	registry := newMemoryRegistry(t)
	registry.addRule(&registryRule{method: http.MethodGet, pathPart: "/tags/list", handle: func(w http.ResponseWriter, _ *http.Request) {
		w.Header().Set("Link", `</v2/example/files/tags/list?n=2&last=b>; rel="next"`)
		io.WriteString(w, `{"tags":[]}`)
	}})
	t.Setenv(envContentAPIMode, "read")
	assertRefused(t, get(t, startService(t), "/v1/tags?n=2&repo="+testRepo), codeRegistryResponseInvalid)
}

func TestTagListKeepsTheOrderOfTheRegistry(t *testing.T) {
	registry := newMemoryRegistry(t)
	registry.tagOrder = []string{"b", "a", "c"}
	registry.putTags("example/files/data", "a", "b", "c")
	t.Setenv(envContentAPIMode, "read")
	t.Setenv("OCIARTIFACTS_REGISTRY_NAMESPACE", testRepo)
	service := startService(t)

	assertTags(t, get(t, service, "/v1/tags?repo=example/files/data"), `{"tags":["b","a","c"]}`)
	if got := registry.recorded()[0].path; got != "/v2/example/files/data/tags/list" {
		t.Errorf("registry path = %q", got)
	}
	assertRefused(t, get(t, service, "/v1/tags?repo=example/other"), codeInvalidRepo)
	assertRefused(t, get(t, service, "/v1/tags?repo=example/files-too"), codeInvalidRepo)
	if got := len(registry.recorded()); got != 1 {
		t.Errorf("%d requests at the registry, want 1", got)
	}
}

func TestTagListRefusalsAskNothingOfTheRegistry(t *testing.T) {
	registry := newMemoryRegistry(t)
	registry.putTags(testRepo, "v1")
	t.Setenv("OCIARTIFACTS_REGISTRY_NAMESPACE", "example")
	t.Setenv(envContentAPIMode, "read")
	service := startService(t)

	// A query of the given length that is good but for the length.
	long := func(length int) string {
		query := "repo=" + testRepo + "&x="
		return query + strings.Repeat("x", length-len(query))
	}
	for _, c := range []struct {
		name, query string
		code        apiErrorCode
		detail      string
	}{
		{"no repo", "", codeInvalidRepo, "repo"},
		{"empty repo", "repo=", codeInvalidRepo, "repo"},
		{"repo outside the namespace", "repo=other/files", codeInvalidRepo, "repo"},
		{"repo with a tag", "repo=example/files:v1", codeInvalidRepo, "repo"},
		{"repo with dots", "repo=example/../files", codeInvalidRepo, "repo"},
		{"repo in upper case", "repo=example/Files", codeInvalidRepo, "repo"},
		{"n zero", "n=0", codeInvalidParameter, "n"},
		{"n negative", "n=-1", codeInvalidParameter, "n"},
		{"n with a sign", "n=%2B1", codeInvalidParameter, "n"},
		{"n a fraction", "n=1.5", codeInvalidParameter, "n"},
		{"n a word", "n=abc", codeInvalidParameter, "n"},
		{"n empty", "n=", codeInvalidParameter, "n"},
		{"n above the cap", "n=1001", codeInvalidParameter, "n"},
		{"n too large for a number", "n=99999999999999999999", codeInvalidParameter, "n"},
		{"bad last", "last=a/b", codeInvalidTag, "last"},
		{"last with a line break", "last=v1%0A", codeInvalidTag, "last"},
		{"empty last", "last=", codeInvalidTag, "last"},
		{"repo twice", "repo=" + testRepo, codeInvalidParameter, "repo"},
		{"n twice", "n=1&n=1", codeInvalidParameter, "n"},
		{"last twice", "last=a&last=a", codeInvalidParameter, "last"},
		{"query that cannot be decoded", "n=%zz", codeInvalidParameter, "query"},
		{"query of 2049 bytes", long(2049), codeInvalidParameter, "query"},
	} {
		t.Run(c.name, func(t *testing.T) {
			query := c.query
			if c.code != codeInvalidRepo && c.detail != "query" || c.name == "query that cannot be decoded" {
				query = "repo=" + testRepo + "&" + query
			}
			if detail := assertRefused(t, get(t, service, "/v1/tags?"+query), c.code); detail != c.detail {
				t.Errorf("detail = %q, want %q", detail, c.detail)
			}
			assertNothingAsked(t, registry)
		})
	}

	// Just inside the bounds.
	assertTags(t, get(t, service, "/v1/tags?"+long(2048)), `{"tags":["v1"]}`)
	assertTags(t, get(t, service, "/v1/tags?n=1000&repo="+testRepo), `{"tags":["v1"]}`)
}

func TestTagListFailures(t *testing.T) {
	t.Run("unknown repository", func(t *testing.T) {
		newMemoryRegistry(t)
		t.Setenv(envContentAPIMode, "read")
		assertRefused(t, get(t, startService(t), "/v1/tags?repo="+testRepo), codeNotFound)
	})
	t.Run("wrong login", func(t *testing.T) {
		registry := newMemoryRegistry(t)
		registry.login = &registryLogin{"example-user", "another-word"}
		registry.putTags(testRepo, "v1")
		t.Setenv(envContentAPIMode, "read")
		service := startService(t)
		if _, err := GetOrasClient(testRepo); err != nil {
			t.Fatal(err)
		}
		assertRefused(t, get(t, service, "/v1/tags?repo="+testRepo), codeRegistryDenied)
		if _, cached := clientCache.Load(testRepo); cached {
			t.Error("the client is still cached after the registry denied its login")
		}
	})
	t.Run("right login", func(t *testing.T) {
		registry := newMemoryRegistry(t)
		registry.login = &registryLogin{"example-user", "example-word"}
		registry.putTags(testRepo, "v1")
		t.Setenv(envContentAPIMode, "read")
		assertTags(t, get(t, startService(t), "/v1/tags?repo="+testRepo), `{"tags":["v1"]}`)
	})
	t.Run("registry is down", func(t *testing.T) {
		newMemoryRegistry(t)
		t.Setenv("REGISTRY_HOST", closedAddress)
		t.Setenv(envContentAPIMode, "read")
		service := startService(t)
		if _, err := GetOrasClient(testRepo); err != nil {
			t.Fatal(err)
		}
		assertRefused(t, get(t, service, "/v1/tags?repo="+testRepo), codeRegistryUnavailable)
		if _, cached := clientCache.Load(testRepo); !cached {
			t.Error("the cached client was dropped without a denied login")
		}
	})
	t.Run("answer that is no tag list", func(t *testing.T) {
		registry := newMemoryRegistry(t)
		registry.answerNext(http.MethodGet, "/tags/list", http.StatusOK, "<html>")
		t.Setenv(envContentAPIMode, "read")
		assertRefused(t, get(t, startService(t), "/v1/tags?repo="+testRepo), codeRegistryResponseInvalid)
	})
	t.Run("registry address that cannot be used", func(t *testing.T) {
		newMemoryRegistry(t)
		t.Setenv("REGISTRY_HOST", "not a host")
		t.Setenv(envContentAPIMode, "read")
		assertRefused(t, get(t, startService(t), "/v1/tags?repo="+testRepo), codeInternal)
	})
	t.Run("registry is too slow", func(t *testing.T) {
		registry := newMemoryRegistry(t)
		registry.putTags(testRepo, "v1")
		registry.holdNext(t, http.MethodGet, "/tags/list")
		t.Setenv(envContentAPIMode, "read")
		t.Setenv(envContentRegistryTimeout, "1")
		service := startService(t)
		start := time.Now()
		assertRefused(t, get(t, service, "/v1/tags?repo="+testRepo), codeRegistryTimeout)
		if took := time.Since(start); took < time.Second || took > longWait {
			t.Errorf("the answer took %v, want the limit of 1s and little more", took)
		}
	})
}

func TestRegistryTextStaysOutOfTheAnswerAndOnOneLogLine(t *testing.T) {
	logs := observeLog(t)
	registry := newMemoryRegistry(t)
	registry.answerNext(http.MethodGet, "/tags/list", http.StatusBadRequest,
		`{"errors":[{"code":"MARKERCODE","message":"markerword\n<b>next line</b>"}]}`)
	registry.login = &registryLogin{"example-user", "example-word"}
	t.Setenv(envContentAPIMode, "read")
	answer := get(t, startService(t), "/v1/tags?repo="+testRepo)
	assertRefused(t, answer, codeRegistryRefused)

	sent := fmt.Sprint(answer.header) + string(answer.body)
	for _, word := range []string{"marker", "MARKER", "<b>", registry.host, "example-user", "example-word"} {
		if strings.Contains(sent, word) {
			t.Errorf("the answer holds %q: %s", word, sent)
		}
	}
	lines := failureLines(logs)
	if len(lines) != 1 {
		t.Fatalf("%d log lines for one failed call: %v", len(lines), lines)
	}
	line := lines[0]
	text, _ := line["error"].(string)
	if !strings.Contains(text, "markerword <b>next line</b>") || strings.ContainsAny(text, "\r\n") {
		t.Errorf("logged error = %q", text)
	}
	delete(line, "error")
	want := map[string]any{
		"route": "GET /v1/tags", "code": "registry_refused", "registry_status": int64(400), "registry_code": "other",
	}
	if !reflect.DeepEqual(line, want) {
		t.Errorf("log line = %v, want %v", line, want)
	}
	for _, entry := range logs.All() {
		if all := fmt.Sprint(entry.Message, entry.ContextMap()); strings.Contains(all, "example-word") {
			t.Errorf("the log holds the password: %s", all)
		}
	}
}

// openRequest sends the head of a request on a connection of its own.
func openRequest(t *testing.T, service *httptest.Server, head string) *net.TCPConn {
	t.Helper()
	conn, err := net.Dial("tcp", strings.TrimPrefix(service.URL, "http://"))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { conn.Close() })
	conn.SetDeadline(time.Now().Add(longWait))
	if _, err := io.WriteString(conn, head+"\r\n\r\n"); err != nil {
		t.Fatal(err)
	}
	return conn.(*net.TCPConn)
}

func readAnswer(t *testing.T, reader *bufio.Reader) serviceAnswer {
	t.Helper()
	resp, err := http.ReadResponse(reader, nil)
	if err != nil {
		t.Fatalf("no answer: %v", err)
	}
	defer resp.Body.Close()
	body, err := io.ReadAll(resp.Body)
	if err != nil {
		t.Fatalf("answer cut short: %v", err)
	}
	if resp.Close {
		resp.Header.Set("Connection", "close")
	}
	return serviceAnswer{resp.StatusCode, resp.Header, body}
}

func waitForFailure(t *testing.T, logs *observer.ObservedLogs, code apiErrorCode) {
	t.Helper()
	for end := time.Now().Add(longWait); time.Now().Before(end); time.Sleep(10 * time.Millisecond) {
		for _, line := range failureLines(logs) {
			if line["code"] == string(code) {
				return
			}
		}
	}
	t.Errorf("no log line with %s: %v", code, failureLines(logs))
}

func TestCallerThatLeavesIsAnswered(t *testing.T) {
	const head = "GET /v1/tags?repo=example/files HTTP/1.1\r\nHost: service"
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
			registry := newMemoryRegistry(t)
			registry.putTags(testRepo, "v1")
			arrived, _ := registry.holdNext(t, http.MethodGet, "/tags/list")
			t.Setenv(envContentAPIMode, "read")
			conn := openRequest(t, startService(t), head)
			<-arrived
			if err := c.leave(conn); err != nil {
				t.Fatal(err)
			}
			if c.reads {
				assertRefused(t, readAnswer(t, bufio.NewReader(conn)), codeClientClosed)
			}
			waitForFailure(t, logs, codeClientClosed)
		})
	}
}

func TestStatedBodyIsRefusedAtOnce(t *testing.T) {
	registry := newMemoryRegistry(t)
	registry.putTags(testRepo, "v1")
	t.Setenv(envContentAPIMode, "read")
	service := startService(t)
	for _, c := range []struct{ name, header, body string }{
		{"length, body not sent", "Content-Length: 1000", ""},
		{"length, body sent", "Content-Length: 5", "hello"},
		{"chunks, body not sent", "Transfer-Encoding: chunked", ""},
		{"chunks, body sent", "Transfer-Encoding: chunked", "5\r\nhello\r\n0\r\n\r\n"},
	} {
		t.Run(c.name, func(t *testing.T) {
			start := time.Now()
			conn := openRequest(t, service, "GET /v1/tags?repo=example/files HTTP/1.1\r\nHost: service\r\n"+c.header)
			io.WriteString(conn, c.body)
			reader := bufio.NewReader(conn)
			answer := readAnswer(t, reader)
			if detail := assertRefused(t, answer, codeInvalidParameter); detail != "body" {
				t.Errorf("detail = %q", detail)
			}
			if answer.header.Get("Connection") != "close" {
				t.Error("the answer has no Connection: close")
			}
			if took := time.Since(start); took > longWait/2 {
				t.Errorf("the answer took %v", took)
			}
			if _, err := reader.ReadByte(); err == nil {
				t.Error("the connection is still open")
			}
			assertNothingAsked(t, registry)
		})
	}
}

// startServiceSmall is startService with small send buffers, so that a caller
// that reads nothing is noticed after a few bytes.
func startServiceSmall(t *testing.T) *httptest.Server {
	t.Helper()
	getLogger()
	invalidateOrasClient(testRepo)
	service := httptest.NewUnstartedServer(newRouter())
	service.Config.ConnState = func(conn net.Conn, state http.ConnState) {
		if state == http.StateNew {
			conn.(*net.TCPConn).SetWriteBuffer(4096)
		}
	}
	service.Start()
	t.Cleanup(service.Close)
	return service
}

// dialSmall opens a connection with a small receive buffer.
func dialSmall(t *testing.T, service *httptest.Server) net.Conn {
	t.Helper()
	conn, err := net.Dial("tcp", strings.TrimPrefix(service.URL, "http://"))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { conn.Close() })
	conn.(*net.TCPConn).SetReadBuffer(4096)
	return conn
}

func TestCallerThatTakesNothingIsLetGo(t *testing.T) {
	logs := observeLog(t)
	registry := newMemoryRegistry(t)
	// 10000 tags of 128 characters are more than the buffers set below hold.
	for i := range 10000 {
		registry.tagOrder = append(registry.tagOrder, fmt.Sprintf("v%0127d", i))
	}
	registry.putTags(testRepo)
	t.Setenv(envContentAPIMode, "read")
	t.Setenv(envContentMaxPageSize, "10000")
	t.Setenv(envContentIdleTimeout, "1")
	conn := dialSmall(t, startServiceSmall(t))
	start := time.Now()
	io.WriteString(conn, "GET /v1/tags?n=10000&repo=example/files HTTP/1.1\r\nHost: service\r\n\r\n")
	waitForFailure(t, logs, codeClientTimeout)
	if took := time.Since(start); took < time.Second {
		t.Errorf("the caller was let go after %v, before the idle time", took)
	}
}

func TestAnswerLeavesNoDeadlineOnTheConnection(t *testing.T) {
	registry := newMemoryRegistry(t)
	registry.putTags(testRepo, "v1")
	t.Setenv(envContentAPIMode, "read")
	t.Setenv(envContentIdleTimeout, "1")
	conn := openRequest(t, startService(t), "GET /v1/tags?repo=example/files HTTP/1.1\r\nHost: service")
	reader := bufio.NewReader(conn)
	assertTags(t, readAnswer(t, reader), `{"tags":["v1"]}`)
	time.Sleep(1200 * time.Millisecond)
	io.WriteString(conn, "GET /health HTTP/1.1\r\nHost: service\r\n\r\n")
	if answer := readAnswer(t, reader); answer.status != http.StatusOK {
		t.Errorf("status = %d on the same connection after the idle time", answer.status)
	}
}

func TestTagRule(t *testing.T) {
	for _, tag := range []string{"v1", "2", "_a", "a.b-c_d", "a", strings.Repeat("a", 128)} {
		if err := validateTag(tag); err != nil {
			t.Errorf("%q was refused", tag)
		}
	}
	for _, tag := range []string{"", strings.Repeat("a", 129), ".a", "-a", "a/b", "a:b", "a b", "a\tb", "a\nb", "a\n", "a\x00", "\u00e4", "a\u00e4"} {
		if err := validateTag(tag); err == nil {
			t.Errorf("%q was accepted", tag)
		}
	}
}

func TestDigestRule(t *testing.T) {
	hex := strings.Repeat("0123456789abcdef", 4)
	if err := validateDigest("sha256:" + hex); err != nil {
		t.Error("a good digest was refused")
	}
	for _, digest := range []string{
		"", "sha256:", "sha256:" + strings.ToUpper(hex), "sha256:" + hex[1:], "sha256:" + hex + "0", "sha512:" + hex,
		"sha512:" + hex + hex, hex, "sha256:" + hex + "\n", " sha256:" + hex, "SHA256:" + hex, "sha256:" + hex[1:] + "g",
	} {
		if err := validateDigest(digest); err == nil {
			t.Errorf("%q was accepted", digest)
		}
	}
}

func TestMediaTypeRule(t *testing.T) {
	side := strings.Repeat("a", 127)
	for _, mediaType := range []string{
		"application/vnd.example.config.v1+json", "application/vnd.example.data.layer.v1.tar+gzip",
		"application/vnd.example.notes.v1+json", "application/vnd.oci.image.manifest.v1+json",
		"application/vnd.oci.image.index.v1+json", side + "/" + side,
	} {
		if err := validateMediaType(mediaType); err != nil {
			t.Errorf("%q was refused", mediaType)
		}
	}
	for _, mediaType := range []string{
		"", "application", "/json", "application/", "a/b/c", "application/vnd example", "text/plain;charset=utf-8",
		"text/plain; charset=utf-8", "text/pl\x01ain", "text/plain\n", "text/.plain", side + "a/b", "a/" + side + "a",
	} {
		if err := validateMediaType(mediaType); err == nil {
			t.Errorf("%q was accepted", mediaType)
		}
	}
}

// goodTargets are requests to the content routes that have nothing wrong.
func goodTargets() map[string]string {
	digest := url.QueryEscape("sha256:" + strings.Repeat("0", 64))
	return map[string]string{
		"/v1/blob":     "/v1/blob?repo=example/files&digest=" + digest,
		"/v1/manifest": "/v1/manifest?repo=example/files&tag=v1&ref=v1",
		"/v1/tags":     "/v1/tags?repo=example/files",
	}
}

func assertUnknownPath(t *testing.T, service *httptest.Server, method, target string) {
	t.Helper()
	got := send(t, service, method, target, "", nil)
	want := send(t, service, method, "/no-such-route", "", nil)
	if want.status != http.StatusNotFound {
		t.Fatalf("an unknown path gives %d", want.status)
	}
	if !reflect.DeepEqual(got, want) {
		t.Errorf("%s %s = %v, want the answer of an unknown path %v", method, target, got, want)
	}
}

func TestContentRoutesDoNotExistWhileOff(t *testing.T) {
	registry := newMemoryRegistry(t)
	registry.putTags(testRepo, "v1")
	service := startService(t)
	for _, target := range goodTargets() {
		for _, method := range []string{http.MethodGet, http.MethodHead, http.MethodPut, http.MethodDelete} {
			assertUnknownPath(t, service, method, target)
		}
	}
	assertNothingAsked(t, registry)
}

func TestReadModeHasNoWritingRoute(t *testing.T) {
	registry := newMemoryRegistry(t)
	registry.putTags(testRepo, "v1")
	t.Setenv(envContentAPIMode, "read")
	service := startService(t)
	for _, target := range goodTargets() {
		assertUnknownPath(t, service, http.MethodPut, target)
	}
	assertNothingAsked(t, registry)
}

func TestNoModeHasADeleteRoute(t *testing.T) {
	for _, mode := range []string{"off", "read", "read-write"} {
		t.Run(mode, func(t *testing.T) {
			registry := newMemoryRegistry(t)
			registry.putTags(testRepo, "v1")
			t.Setenv(envContentAPIMode, mode)
			service := startService(t)
			for _, target := range goodTargets() {
				assertUnknownPath(t, service, http.MethodDelete, target)
			}
			assertNothingAsked(t, registry)
		})
	}
}

func TestPushPullOffLeavesHealthAndTheTagList(t *testing.T) {
	registry := newMemoryRegistry(t)
	registry.putTags(testRepo, "v1")
	t.Setenv(envPushPullRoutes, "off")
	t.Setenv(envContentAPIMode, "read")
	service := startService(t)
	assertUnknownPath(t, service, http.MethodPost, "/push")
	assertUnknownPath(t, service, http.MethodGet, "/pull?repo=example/files&tag=v1")
	assertNothingAsked(t, registry)
	if got := get(t, service, "/health"); got.status != http.StatusOK {
		t.Errorf("/health = %d", got.status)
	}
	assertTags(t, get(t, service, "/v1/tags?repo="+testRepo), `{"tags":["v1"]}`)
}

// jsonOf is for messages of failed comparisons.
func jsonOf(v any) string {
	text, _ := json.Marshal(v)
	return string(text)
}

func sortedRecord(registry *memoryRegistry) []string {
	var lines []string
	for _, request := range registry.recorded() {
		lines = append(lines, fmt.Sprintf("%+v", request))
	}
	slices.Sort(lines)
	return lines
}
