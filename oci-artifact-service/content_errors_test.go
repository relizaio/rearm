package main

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"strings"
	"testing"
	"time"

	"github.com/gin-gonic/gin"
	"go.uber.org/zap"
	"go.uber.org/zap/zapcore"
	"go.uber.org/zap/zaptest/observer"
	"oras.land/oras-go/v2/errdef"
	"oras.land/oras-go/v2/registry/remote/errcode"
)

// observeLog collects the log lines of the service until the test ends. Call
// it before the service is started, so that the service stops first.
func observeLog(t *testing.T) *observer.ObservedLogs {
	t.Helper()
	core, logs := observer.New(zapcore.DebugLevel)
	old := sugar
	sugar = zap.New(core).Sugar()
	t.Cleanup(func() { sugar = old })
	return logs
}

// failureLines returns the lines the content routes wrote for failed calls.
func failureLines(logs *observer.ObservedLogs) []map[string]any {
	var lines []map[string]any
	for _, entry := range logs.FilterMessage("Content route failed").All() {
		lines = append(lines, entry.ContextMap())
	}
	return lines
}

func registryAnswer(status int, codes ...string) error {
	answer := &errcode.ErrorResponse{
		Method: http.MethodGet, URL: &url.URL{Scheme: "http", Host: "registry"}, StatusCode: status,
	}
	for _, code := range codes {
		answer.Errors = append(answer.Errors, errcode.Error{Code: code, Message: "words"})
	}
	return fmt.Errorf("call failed: %w", answer)
}

func TestErrorCodeTable(t *testing.T) {
	want := map[apiErrorCode]struct {
		status     int
		retryAfter int
	}{
		"invalid_repo": {400, 0}, "invalid_tag": {400, 0}, "invalid_digest": {400, 0},
		"invalid_reference": {400, 0}, "invalid_parameter": {400, 0}, "invalid_manifest": {400, 0},
		"digest_mismatch": {400, 0}, "size_mismatch": {400, 0}, "empty_file": {400, 0}, "blob_unknown": {400, 0},
		"manifest_unknown": {400, 0}, "not_found": {404, 0}, "tag_exists": {409, 0}, "tag_changed": {409, 0},
		"length_required": {411, 0}, "too_large": {413, 0}, "unsupported_media_type": {415, 0},
		"client_timeout": {408, 0}, "client_closed": {400, 0}, "busy": {503, 1},
		"registry_denied": {403, 0}, "registry_refused": {502, 0}, "registry_unsupported": {501, 0},
		"registry_busy": {503, 5}, "registry_unavailable": {502, 0}, "registry_timeout": {504, 0},
		"registry_response_invalid": {502, 0}, "internal": {500, 0},
	}
	for code, row := range apiErrors {
		if row.message == "" {
			t.Errorf("%s has no message", code)
		}
		if got := want[code]; got.status != row.status || got.retryAfter != row.retryAfter {
			t.Errorf("%s = %d, retry after %d; want %d, %d", code, row.status, row.retryAfter, got.status, got.retryAfter)
		}
	}
	if len(apiErrors) != len(want) {
		t.Errorf("%d codes, want %d", len(apiErrors), len(want))
	}
}

// The README lists every code with its status and its message.
func TestReadmeListsEveryErrorCode(t *testing.T) {
	readme, err := os.ReadFile("README.md")
	if err != nil {
		t.Fatal(err)
	}
	rows := 0
	for _, line := range strings.Split(string(readme), "\n") {
		cells := strings.Split(line, "|")
		if len(cells) != 5 || !strings.HasPrefix(cells[1], " `") || !strings.HasSuffix(cells[1], "` ") {
			continue
		}
		row, ok := apiErrors[apiErrorCode(strings.Trim(cells[1], " `"))]
		if !ok {
			continue
		}
		rows++
		if want := fmt.Sprintf(" %d ", row.status); cells[2] != want || cells[3] != " "+row.message+" " {
			t.Errorf("the README has %q, want status %d and message %q", line, row.status, row.message)
		}
	}
	if rows != len(apiErrors) {
		t.Errorf("the README lists %d codes, want %d", rows, len(apiErrors))
	}
}

func TestMapRegistryError(t *testing.T) {
	refused := func() error {
		_, err := http.Get("http://" + closedAddress)
		if err == nil {
			t.Fatal("the closed port answered")
		}
		return err
	}()
	running := contextState{}
	ended := func(cause error) contextState {
		ctx, cancel := context.WithCancelCause(context.Background())
		cancel(cause)
		return stateOf(ctx)
	}
	// A context under a wider one that has ended carries its cause.
	inner := func(cause error) contextState {
		wide, cancel := context.WithCancelCause(context.Background())
		ctx, stop := context.WithTimeoutCause(wide, time.Hour, errRegistryLimit)
		defer stop()
		cancel(cause)
		return stateOf(ctx)
	}
	other := errors.New("plain")

	cases := []struct {
		name  string
		op    registryOperation
		body  error
		state contextState
		err   error
		want  apiErrorCode
	}{
		{"client idle, context ended", registryWrite, errClientIdle, ended(nil), context.Canceled, codeClientTimeout},
		{"short body, context ended", registryWrite, errBodyTooShort, ended(nil), context.Canceled, codeSizeMismatch},
		{"wrong digest, context ended", registryWrite, errBodyDigest, ended(nil), context.Canceled, codeDigestMismatch},
		{"client idle before a time limit", registryWrite, errClientIdle, ended(errStreamLimit), context.Canceled, codeClientTimeout},
		{"other body failure, client gone", registryWrite, other, ended(nil), context.Canceled, codeClientClosed},
		{"client idle in the error", registryWrite, nil, running, fmt.Errorf("x: %w", errClientIdle), codeClientTimeout},
		{"short body in the error", registryWrite, nil, running, fmt.Errorf("x: %w", errBodyTooShort), codeSizeMismatch},
		{"wrong digest in the error", registryWrite, nil, running, fmt.Errorf("x: %w", errBodyDigest), codeDigestMismatch},
		{"registry idle", registryRead, nil, ended(errRegistryIdle), context.Canceled, codeRegistryTimeout},
		{"registry limit", registryRead, nil, ended(errRegistryLimit), context.DeadlineExceeded, codeRegistryTimeout},
		{"stream limit", registryRead, nil, ended(errStreamLimit), context.DeadlineExceeded, codeRegistryTimeout},
		{"stream limit of the wider context", registryRead, nil, inner(errStreamLimit), context.Canceled, codeRegistryTimeout},
		{"client gone", registryRead, nil, ended(nil), context.Canceled, codeClientClosed},
		{"client gone, wider context", registryRead, nil, inner(nil), context.Canceled, codeClientClosed},
		{"client gone, another error", registryRead, nil, ended(nil), refused, codeClientClosed},
		{"own error", registryRead, nil, running, fmt.Errorf("x: %w", &serviceError{other}), codeInternal},
		{"own error that holds another", registryRead, nil, running, &serviceError{errdef.ErrNotFound}, codeInternal},
		{"not found", registryRead, nil, running, fmt.Errorf("x: %w", errdef.ErrNotFound), codeNotFound},
		{"over the size, write", registryWrite, nil, running, fmt.Errorf("x: %w", errdef.ErrSizeExceedsLimit), codeTooLarge},
		{"over the size, read", registryRead, nil, running, fmt.Errorf("x: %w", errdef.ErrSizeExceedsLimit), codeRegistryResponseInvalid},
		{"401", registryRead, nil, running, registryAnswer(401, "UNAUTHORIZED"), codeRegistryDenied},
		{"403", registryRead, nil, running, registryAnswer(403, "DENIED"), codeRegistryDenied},
		{"404", registryRead, nil, running, registryAnswer(404, "NAME_UNKNOWN"), codeNotFound},
		{"400 digest", registryWrite, nil, running, registryAnswer(400, "DIGEST_INVALID"), codeDigestMismatch},
		{"400 blob", registryWrite, nil, running, registryAnswer(400, "BLOB_UNKNOWN"), codeBlobUnknown},
		{"400 manifest blob", registryWrite, nil, running, registryAnswer(400, "MANIFEST_BLOB_UNKNOWN"), codeBlobUnknown},
		{"400 unsupported", registryWrite, nil, running, registryAnswer(400, "UNSUPPORTED"), codeRegistryUnsupported},
		{"400 other", registryWrite, nil, running, registryAnswer(400, "NAME_INVALID"), codeRegistryRefused},
		{"400 without a code", registryWrite, nil, running, registryAnswer(400), codeRegistryRefused},
		{"400 first code counts", registryWrite, nil, running, registryAnswer(400, "NAME_INVALID", "UNSUPPORTED"), codeRegistryRefused},
		{"405", registryWrite, nil, running, registryAnswer(405), codeRegistryUnsupported},
		{"413", registryWrite, nil, running, registryAnswer(413), codeTooLarge},
		{"429", registryRead, nil, running, registryAnswer(429), codeRegistryBusy},
		{"418", registryRead, nil, running, registryAnswer(418), codeRegistryRefused},
		{"499", registryRead, nil, running, registryAnswer(499), codeRegistryRefused},
		{"500", registryRead, nil, running, registryAnswer(500), codeRegistryUnavailable},
		{"503", registryRead, nil, running, registryAnswer(503), codeRegistryUnavailable},
		{"202 in place of 200", registryRead, nil, running, registryAnswer(202), codeRegistryResponseInvalid},
		{"connection refused", registryRead, nil, running, refused, codeRegistryUnavailable},
		{"plain error", registryRead, nil, running, other, codeRegistryResponseInvalid},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			if got := mapRegistryError(c.op, c.body, c.state, c.err); got != c.want {
				t.Errorf("code = %s, want %s", got, c.want)
			}
		})
	}
}

func TestErrorAnswerCarriesDetailAndRetryAfter(t *testing.T) {
	logs := observeLog(t)
	api := &contentAPI{limits: contentLimits{idleTimeout: time.Second}}
	router := gin.New()
	router.GET("/busy", func(c *gin.Context) { api.writeError(c, apiFailure{code: codeBusy}) })
	router.GET("/registry-busy", func(c *gin.Context) {
		api.writeError(c, apiFailure{code: codeRegistryBusy, err: registryAnswer(429, "TOOMANYREQUESTS")})
	})
	router.GET("/detail", func(c *gin.Context) {
		api.writeError(c, apiFailure{code: codeInvalidManifest, detail: "layers[3].size"})
	})
	router.GET("/unknown", func(c *gin.Context) { api.writeError(c, apiFailure{code: "no_such_code", detail: "x"}) })
	for _, c := range []struct {
		path       string
		code       apiErrorCode
		retryAfter string
		detail     string
	}{
		{"/busy", codeBusy, "1", ""},
		{"/registry-busy", codeRegistryBusy, "5", ""},
		{"/detail", codeInvalidManifest, "", "layers[3].size"},
		{"/unknown", codeInternal, "", ""},
	} {
		recorder := httptest.NewRecorder()
		router.ServeHTTP(recorder, httptest.NewRequest(http.MethodGet, c.path, nil))
		detail := assertErrorAnswer(t, recorder.Result().StatusCode, recorder.Header(), recorder.Body.Bytes(), c.code)
		if detail != c.detail {
			t.Errorf("%s: detail = %q, want %q", c.path, detail, c.detail)
		}
		if got := recorder.Header().Get("Retry-After"); got != c.retryAfter {
			t.Errorf("%s: Retry-After = %q, want %q", c.path, got, c.retryAfter)
		}
	}
	if line := failureLines(logs)[1]; line["registry_code"] != "TOOMANYREQUESTS" || line["registry_status"] != int64(429) {
		t.Errorf("log line = %v", line)
	}
}

// assertErrorAnswer checks the form of an error answer and returns its detail.
func assertErrorAnswer(t *testing.T, status int, header http.Header, body []byte, code apiErrorCode) string {
	t.Helper()
	row := apiErrors[code]
	if status != row.status {
		t.Errorf("status = %d, want %d for %s", status, row.status, code)
	}
	for name, want := range map[string]string{
		"Content-Type": "application/json", "X-Content-Type-Options": "nosniff", "X-Error-Code": string(code),
	} {
		if got := header.Get(name); got != want {
			t.Errorf("%s = %q, want %q", name, got, want)
		}
	}
	var outer map[string]map[string]string
	if err := json.Unmarshal(body, &outer); err != nil {
		t.Fatalf("body %q: %v", body, err)
	}
	inner, ok := outer["error"]
	if !ok || len(outer) != 1 {
		t.Fatalf("body %s does not hold the member error only", body)
	}
	if inner["code"] != string(code) || inner["message"] != row.message {
		t.Errorf("error = %v, want code %s and message %q", inner, code, row.message)
	}
	for name := range inner {
		if name != "code" && name != "message" && name != "detail" {
			t.Errorf("unexpected member %q", name)
		}
	}
	return inner["detail"]
}

func TestLoggedErrorTextIsOneCutLine(t *testing.T) {
	if got := loggableText("a\r\nb\x00c\x1f\x7f d"); got != "a  b c   d" {
		t.Errorf("text = %q", got)
	}
	if got := loggableText(strings.Repeat("x", 512)); len(got) != 512 {
		t.Errorf("a text of 512 bytes has %d", len(got))
	}
	if got := loggableText(strings.Repeat("x", 513)); len(got) != 512 {
		t.Errorf("a text of 513 bytes has %d", len(got))
	}
}

func TestLoggedErrorTextHoldsNoPathOfAnAddress(t *testing.T) {
	for text, want := range map[string]string{
		`Put "http://registry:5000/v2/a/blobs/uploads/id?_state=s": EOF`:        `Put "http://registry:5000/...": EOF`,
		`PUT "https://registry/v2/a": response status code 500: words`:          `PUT "https://registry/...": response status code 500: words`,
		`Get "https://user:word@store.example?sig=s": dial tcp: refused`:        `Get "https://store.example/...": dial tcp: refused`,
		`Get "http://[::1]:5000/v2/": EOF; Get "http://b/c?d": EOF`:             `Get "http://[::1]:5000/...": EOF; Get "http://b/...": EOF`,
		`failed to parse Location header "/a%zz?sig=\"s": parse "/a%zz?sig=s"`:  `failed to parse Location header "...": parse "..."`,
		`failed to parse Location header "http://h/a%zz?sig=\"s": parse failed`: `failed to parse Location header "http://h/...": parse failed`,
		`repository "example/files" is not allowed`:                             `repository "..." is not allowed`,
		`the registry time limit ran out`:                                       `the registry time limit ran out`,
		`failed to perform "Exists" on destination: refused`:                    `failed to perform "Exists" on destination: refused`,
		`unsupported scheme "": header "Content-Type"`:                          `unsupported scheme "": header "Content-Type"`,
		// No // after the scheme, or no scheme.
		`Get "http:/one/two?three": no Host`:           `Get "...": no Host`,
		`Get "http:user:word@store.example/two": EOF`:  `Get "...": EOF`,
		`parse "//user:word@store.example/two%zz": no`: `parse "...": no`,
		`realm "one/two?three=four" is refused`:        `realm "..." is refused`,
		// A login that holds a sign at which an address is taken to end.
		`parse "http://user:wo/rd@store.example/two": no`:    `parse "...": no`,
		`parse "http://user:12/34@store.example/two": no`:    `parse "...": no`,
		`parse "http://user:wo\"rd@store.example/two": no`:   `parse "...": no`,
		`parse "http://user:wo\\rd@store.example/two": no`:   `parse "...": no`,
		`parse "http://user:wo?rd@store.example/two": no`:    `parse "...": no`,
		`parse "http://user:wo#rd@store.example/two": no`:    `parse "...": no`,
		`parse "http://user:12 34@store.example/two": no`:    `parse "...": no`,
		`parse "http://user:wo%2Frd@store.example/two": yes`: `parse "http://store.example/...": yes`,
		`parse "http://user:word@one@store.example/two": no`: `parse "...": no`,
		`parse "http://store.example/two@three": yes`:        `parse "...": yes`,
		// What stands at the place of the port.
		`parse "http://store.example:word/two": no`:  `parse "...": no`,
		`parse "http://store.example:5000#two": yes`: `parse "http://store.example:5000/...": yes`,
		// Pieces of an address that is left out, quoted after it.
		`realm "user:word@store.example/two" uses unsupported scheme "user"`: `realm "..." uses unsupported scheme "..."`,
		`realm "one:two" uses unsupported scheme ""`:                         `realm "..." uses unsupported scheme ""`,
		`parse "http://[::1]word/rd@store.example/two": port "word" after`:   `parse "...": port "..." after`,
		`a "word", then "one/two", "http://store.example/two" and "word"`:    `a "word", then "...", "..." and "..."`,
		`see user:word@store.example and the "word"`:                         `see ... and the "..."`,
		// Quotes that do not come in pairs.
		`one " Get "http://store.example/two?three": EOF`:            `one " Get "http://store.example/... EOF`,
		`one " Get "http://user:word@store.example/two?three" four`:  `one " Get "http://store.example/... four`,
		`one " Get "http://user:wo/rd@store.example/two?three" four`: `one " Get "... four`,
		`Get "http://store.example/two?three`:                        `Get "..."`,
		`denied: "\q http://store.example/two"`:                      `denied: "..."`,
		`denied: \"http://user:word@store.example/two\"`:             `denied: ...`,
		// Words outside quotes.
		`see https://user:word@store.example/two?three for more`:             `see https://store.example/... for more`,
		`see http:/one/two, //store.example/two and user:word@store.example`: `see ... ... and ...`,
		`see /one/two?three and /one/two#three`:                              `see ... and ...`,
		`open /tmp/file: no space left on device. why? unknown`:              `open /tmp/file: no space left on device. why? unknown`,
		"one\nhttp://store.example/two\nthree":                               "one\nhttp://store.example/...\nthree",

		// net/http quotes the address, and net/url the same without its fragment.
		`failed to parse Location header "http://name:12345/%zz#rest@host.example/a": parse "http://name:12345/%zz": invalid URL escape "%zz"`: `failed to parse Location header "...": parse "...": invalid URL escape "..."`,

		// The query of a realm as the client library writes it.
		`Get "http://name:12345?rest%40host.example%2Fa=&scope=one&service=example": EOF`: `Get "http://name:12345/...": EOF`,
	} {
		if got := withoutPaths(text); got != want {
			t.Errorf("withoutPaths(%s)\n = %s\nwant %s", text, got, want)
		}
	}
}

// Whatever an address is made of, its place in the text holds its scheme,
// host and port, or nothing of it.
func TestLoggedErrorTextOfMadeUpAddresses(t *testing.T) {
	const word = "mark"
	schemes := []string{"http://", "https://", "x+y.z-1://", "http:/", "http:", "x:", "//", "/", "\\\\", ""}
	logins := []string{"", "mark@", "u:mark@", "u:12345/mark@", "u:MA/RK@", "u:mark?@", "u#mark@", "u:MA@mark@", `u:MA"mark@`, `u:MA\mark@`, "u: mark@", "u:mark\n@", "u:mark%2F@", "mark:12/u@", "[::mark]/u@", "[::1]mark/u@"}
	hosts := []string{"store.example", "store.example:5000", "127.0.0.1:1", "[::1]:5000"}
	rests := []string{"", "/mark", "?mark", "#mark", "/a/mark%zz?b=mark#mark", "/a@mark", "/a?b=u:c@mark", `/a"mark`, `/a\"mark`, "/a mark", "/a\nmark", ":mark", `\mark`, "/", "?"}
	tried := 0
	for _, scheme := range schemes {
		for _, login := range logins {
			for _, host := range hosts {
				for _, rest := range rests {
					tried++
					address := scheme + login + host + rest
					allowed := map[string]bool{`"..."`: true}
					if strings.HasSuffix(scheme, "://") {
						allowed[`"`+scheme+host+`/..."`] = true
					}
					if address == host {
						allowed[`"`+host+`"`] = true
					}
					got := withoutPaths(fmt.Sprintf(`Get %q: parse %q: EOF`, address, address))
					first, rest, _ := strings.Cut(strings.TrimPrefix(got, "Get "), ": parse ")
					second := strings.TrimSuffix(rest, ": EOF")
					if !allowed[first] || second != first || strings.Contains(got, word) {
						t.Errorf("withoutPaths leaves %s of %q", got, address)
					}
					// What net/url says of it, or the client library of its scheme.
					said := ""
					if parsed, err := url.Parse(address); err != nil {
						said = fmt.Sprintf(`Get %q: %v`, address, err)
					} else {
						said = fmt.Sprintf(`realm %q uses unsupported scheme %q`, address, parsed.Scheme)
					}
					if got := withoutPaths(said); strings.Contains(got, word) {
						t.Errorf("withoutPaths leaves %s of %q", got, said)
					}
					// The same outside quotes, up to the first white space.
					bare := strings.Fields(address)[0]
					if strings.Contains(scheme, ":/") || scheme == "//" || scheme == `\\` {
						if got := withoutPaths("see " + bare); strings.Contains(got, word) {
							t.Errorf("withoutPaths leaves %s of the bare %q", got, bare)
						}
					}
				}
			}
		}
	}
	if want := len(schemes) * len(logins) * len(hosts) * len(rests); tried != want {
		t.Errorf("%d addresses tried, want %d", tried, want)
	}
}
