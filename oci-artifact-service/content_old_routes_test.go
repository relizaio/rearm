package main

import (
	"bytes"
	"math/rand"
	"mime/multipart"
	"net/http"
	"net/http/httptest"
	"reflect"
	"strconv"
	"testing"
)

// pushForm is the form the callers of /push send.
func pushForm(t *testing.T, repo, tag string, content []byte) (contentType string, body *bytes.Buffer) {
	t.Helper()
	body = &bytes.Buffer{}
	form := multipart.NewWriter(body)
	form.WriteField("repo", repo)
	form.WriteField("tag", tag)
	part, err := form.CreateFormFile("file", "data.bin")
	if err != nil {
		t.Fatal(err)
	}
	part.Write(content)
	form.Close()
	return form.FormDataContentType(), body
}

// withoutRunValues takes out of an answer what differs between two runs that are
// otherwise the same: the time a pulled file was written, and the address of
// the registry, which one old error text names. Date is left out by send.
func withoutRunValues(t *testing.T, step string, answer *serviceAnswer, registryHost string) {
	t.Helper()
	modified := answer.header.Get("Last-Modified")
	if file := answer.header.Get("Content-Disposition") != ""; file != (modified != "") {
		t.Errorf("%s: an answer with a file: %t, Last-Modified = %q", step, file, modified)
	}
	if modified != "" {
		if _, err := http.ParseTime(modified); err != nil {
			t.Errorf("%s: Last-Modified: %v", step, err)
		}
		answer.header.Del("Last-Modified")
	}
	if got, want := answer.header.Get("Content-Length"), strconv.Itoa(len(answer.body)); got != want {
		t.Errorf("%s: Content-Length = %q, want %s", step, got, want)
	}
	answer.body = bytes.ReplaceAll(answer.body, []byte(registryHost), []byte("registry"))
	answer.header.Set("Content-Length", strconv.Itoa(len(answer.body)))
}

// The answers of the old routes, and what they ask of the registry, do not
// depend on the settings of the content routes.
func TestOldRoutesAnswerTheSameInEveryMode(t *testing.T) {
	content := make([]byte, 3000)
	rand.New(rand.NewSource(1)).Read(content)

	type exchange struct {
		answer  serviceAnswer
		request []string
	}
	push := func(repo string, content []byte) func(*testing.T, *httptest.Server) serviceAnswer {
		return func(t *testing.T, service *httptest.Server) serviceAnswer {
			contentType, body := pushForm(t, repo, "v1", content)
			return send(t, service, http.MethodPost, "/push", contentType, body)
		}
	}
	fetch := func(target string) func(*testing.T, *httptest.Server) serviceAnswer {
		return func(t *testing.T, service *httptest.Server) serviceAnswer { return get(t, service, target) }
	}
	steps := []struct {
		name   string
		status int
		call   func(*testing.T, *httptest.Server) serviceAnswer
	}{
		{"push", http.StatusOK, push(testRepo, content)},
		{"push of text", http.StatusOK, push("example/other", bytes.Repeat([]byte("some text "), 500))},
		{"pull", http.StatusOK, fetch("/pull?repo=example/files&tag=v1")},
		{"pull of text", http.StatusOK, fetch("/pull?repo=example/other&tag=v1")},
		{"pull of a tag that is not there", http.StatusNotFound, fetch("/pull?repo=example/files&tag=v2")},
		{"pull with a bad repository", http.StatusBadRequest, fetch("/pull?repo=example/../files&tag=v1")},
		{"push with a bad repository", http.StatusBadRequest, push("example/../files", content)},
		{"push of a file of no bytes", http.StatusOK, push("example/other", nil)},
		{"health", http.StatusOK, fetch("/health")},
	}

	run := func(t *testing.T) []exchange {
		registry := newMemoryRegistry(t)
		service := startService(t)
		var got []exchange
		for _, step := range steps {
			answer := step.call(t, service)
			if answer.status != step.status {
				t.Errorf("%s: status %d, want %d: %s", step.name, answer.status, step.status, answer.body)
			}
			withoutRunValues(t, step.name, &answer, registry.host)
			got = append(got, exchange{answer, sortedRecord(registry)})
		}
		if !bytes.Equal(got[2].answer.body, content) {
			t.Error("the file pulled is not the file pushed")
		}
		if requests := len(registry.recorded()); requests == 0 {
			t.Error("the registry recorded nothing")
		}
		return got
	}

	var want []exchange
	t.Run("no setting", func(t *testing.T) { want = run(t) })
	for name, settings := range map[string]map[string]string{
		"read":       {envContentAPIMode: "read"},
		"read-write": {envContentAPIMode: "read-write"},
		"bad content settings while off": {
			envContentMaxBlobBytes: "x", envContentMaxManifestBytes: "x", envContentMaxPageSize: "x",
			envContentMaxStreams: "x", envContentRegistryTimeout: "x", envContentIdleTimeout: "x",
			envContentStreamTimeout: "x",
		},
	} {
		t.Run(name, func(t *testing.T) {
			for key, value := range settings {
				t.Setenv(key, value)
			}
			got := run(t)
			for i, step := range steps {
				if !reflect.DeepEqual(got[i], want[i]) {
					t.Errorf("%s differs:\n got %d %s %s\nwith %s\nwant %d %s %s\nwith %s", step.name,
						got[i].answer.status, jsonOf(got[i].answer.header), got[i].answer.body, jsonOf(got[i].request),
						want[i].answer.status, jsonOf(want[i].answer.header), want[i].answer.body, jsonOf(want[i].request))
				}
			}
		})
	}
}
