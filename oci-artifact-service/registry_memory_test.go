package main

import (
	"bytes"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"net/url"
	"slices"
	"sort"
	"strconv"
	"strings"
	"sync"
	"testing"
	"testing/iotest"

	"oras.land/oras-go/v2/registry/remote/auth"
	"oras.land/oras-go/v2/registry/remote/errcode"
)

// memoryRegistry is a registry that keeps what it is given and answers from
// it, unlike fakeRegistry, which only records pushes. Tests fill it through a
// route or through its methods, and change its behaviour with its switches.
type memoryRegistry struct {
	host string

	mu        sync.Mutex
	files     map[string]map[string][]byte         // repository, digest
	manifests map[string]map[string]memoryManifest // repository, digest
	tags      map[string]map[string]string         // repository, tag, digest
	requests  []registryRequest
	rules     []*registryRule

	// Switches. Set them before the first request.
	login          *registryLogin // ask for this basic login
	refuseWrites   bool           // answer 403 to every write
	ignorePageSize bool           // return all tags whatever n says
	ignoreLast     bool           // start with the first tag whatever last says
	tagOrder       []string       // return these tags, in this order
	skipDigest     bool           // store an upload under the digest it names, right or wrong
	location       string         // where to send an upload, in place of the usual path
}

type memoryManifest struct {
	mediaType string
	body      []byte
}

type registryLogin struct {
	username, password string
}

// registryRequest is the record of one request.
type registryRequest struct {
	method     string
	path       string
	query      string
	bodyRead   bool // the body was read to its end
	authorized bool // an Authorization header was present
}

// registryRule takes over the next request that matches. handle returns true
// when it wrote the answer, false to go on as usual, for example after a wait.
type registryRule struct {
	method   string
	pathPart string
	digest   string // of the query, empty for any
	handle   http.HandlerFunc
	goOn     bool
}

// newMemoryRegistry starts a registry and points the service at it.
func newMemoryRegistry(t *testing.T) *memoryRegistry {
	t.Helper()
	r := &memoryRegistry{
		files:     map[string]map[string][]byte{},
		manifests: map[string]map[string]memoryManifest{},
		tags:      map[string]map[string]string{},
	}
	server := httptest.NewServer(r)
	t.Cleanup(server.Close)
	r.host = strings.TrimPrefix(server.URL, "http://")
	// The client library remembers for each address whether a registry asked for a
	// login. An earlier registry may have had the port of this one.
	auth.DefaultCache = auth.NewCache()
	pushPullTokens = auth.NewCache()
	t.Setenv("REGISTRY_HOST", r.host)
	t.Setenv("USE_PLAIN_HTTP", "true")
	t.Setenv("REGISTRY_USERNAME", "example-user")
	t.Setenv("REGISTRY_TOKEN", "example-word")
	return r
}

// answerNext makes the next matching request get the given answer.
func (r *memoryRegistry) answerNext(method, pathPart string, status int, body string) {
	r.addRule(&registryRule{method: method, pathPart: pathPart, handle: func(w http.ResponseWriter, _ *http.Request) {
		w.WriteHeader(status)
		io.WriteString(w, body)
	}})
}

// holdNext makes the next matching request wait until release is called or the
// service gives the request up. arrived is closed when the request is there.
func (r *memoryRegistry) holdNext(t *testing.T, method, pathPart string) (arrived <-chan struct{}, release func()) {
	t.Helper()
	there, done := make(chan struct{}), make(chan struct{})
	release = sync.OnceFunc(func() { close(done) })
	t.Cleanup(release)
	r.addRule(&registryRule{method: method, pathPart: pathPart, goOn: true, handle: func(_ http.ResponseWriter, req *http.Request) {
		close(there)
		select {
		case <-done:
		case <-req.Context().Done():
		}
	}})
	return there, release
}

func (r *memoryRegistry) addRule(rule *registryRule) {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.rules = append(r.rules, rule)
}

func (r *memoryRegistry) takeRule(req *http.Request) *registryRule {
	r.mu.Lock()
	defer r.mu.Unlock()
	for i, rule := range r.rules {
		if rule.method == req.Method && strings.Contains(req.URL.Path, rule.pathPart) &&
			(rule.digest == "" || rule.digest == req.URL.Query().Get("digest")) {
			r.rules = slices.Delete(r.rules, i, i+1)
			return rule
		}
	}
	return nil
}

func (r *memoryRegistry) rulesLeft() int {
	r.mu.Lock()
	defer r.mu.Unlock()
	return len(r.rules)
}

func (r *memoryRegistry) recorded() []registryRequest {
	r.mu.Lock()
	defer r.mu.Unlock()
	return slices.Clone(r.requests)
}

// putTags puts the tags on a small manifest of the repository. With no tag it
// makes an empty repository.
func (r *memoryRegistry) putTags(repo string, tags ...string) {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.addRepository(repo)
	for _, tag := range tags {
		r.storeManifest(repo, tag, "application/vnd.oci.image.manifest.v1+json", []byte(`{"schemaVersion":2}`))
	}
}

// putFile and putManifest store content under its digest and return that.
func (r *memoryRegistry) putFile(repo string, content []byte) string {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.addRepository(repo)
	digest := digestOf(content)
	r.files[repo][digest] = content
	return digest
}

func (r *memoryRegistry) putManifest(repo, tag, mediaType string, body []byte) string {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.addRepository(repo)
	return r.storeManifest(repo, tag, mediaType, body)
}

// serveNext makes the next matching GET get content under the given digest.
// The registry writes it without its lock, so the caller may take its time.
func (r *memoryRegistry) serveNext(pathPart, mediaType, digest string, content []byte) {
	r.addRule(&registryRule{method: http.MethodGet, pathPart: pathPart, handle: func(w http.ResponseWriter, req *http.Request) {
		serveContent(w, req, mediaType, digest, content)
	}})
}

// pauseNext makes the next read of the file get its first bytes and then wait
// until release is called or the service gives the request up. After release
// the registry sends the rest. arrived is closed when the first bytes are sent.
func (r *memoryRegistry) pauseNext(t *testing.T, content []byte, first int) (arrived <-chan struct{}, release func()) {
	t.Helper()
	there, done := make(chan struct{}), make(chan struct{})
	release = sync.OnceFunc(func() { close(done) })
	t.Cleanup(release)
	r.addRule(&registryRule{method: http.MethodGet, pathPart: "/blobs/", handle: func(w http.ResponseWriter, req *http.Request) {
		w.Header().Set("Content-Length", strconv.Itoa(len(content)))
		w.Header().Set("Docker-Content-Digest", digestOf(content))
		w.Write(content[:first])
		w.(http.Flusher).Flush()
		close(there)
		select {
		case <-done:
			w.Write(content[first:])
		case <-req.Context().Done():
		}
	}})
	return there, release
}

// takeNext makes the next upload be read for the given number of bytes, or to
// its end when that is negative, and then handed to then. arrived is closed
// before that. then writes the answer. The registry takes what else the service
// sends: a connection closed with bytes unread can lose the answer on its way.
func (r *memoryRegistry) takeNext(count int64, then http.HandlerFunc) (arrived <-chan struct{}) {
	there := make(chan struct{})
	r.addRule(&registryRule{method: http.MethodPut, pathPart: "/blobs/uploads/", handle: func(w http.ResponseWriter, req *http.Request) {
		if count < 0 {
			count = req.ContentLength
		}
		if _, err := io.CopyN(io.Discard, req.Body, count); err != nil {
			return
		}
		close(there)
		connection := http.NewResponseController(w)
		_ = connection.EnableFullDuplex()
		then(w, req)
		if count < req.ContentLength {
			_ = connection.Flush()
			io.Copy(io.Discard, req.Body)
		}
	}})
	return there
}

// waitAtEnd makes the next upload of the content wait when the registry has its last byte,
// until release is called or the service gives the request up. The registry
// then stores the file and answers.
func (r *memoryRegistry) waitAtEnd(t *testing.T, content []byte) (arrived <-chan struct{}, release func()) {
	t.Helper()
	there, done := make(chan struct{}), make(chan struct{})
	release = sync.OnceFunc(func() { close(done) })
	t.Cleanup(release)
	r.addRule(&registryRule{method: http.MethodPut, pathPart: "/blobs/uploads/", digest: digestOf(content), goOn: true, handle: func(_ http.ResponseWriter, req *http.Request) {
		body, err := io.ReadAll(req.Body)
		if err != nil {
			req.Body = io.NopCloser(iotest.ErrReader(err))
			return
		}
		req.Body = io.NopCloser(bytes.NewReader(body))
		close(there)
		select {
		case <-done:
		case <-req.Context().Done():
			req.Body = io.NopCloser(iotest.ErrReader(req.Context().Err()))
		}
	}})
	return there, release
}

// tellNext closes arrived when the given number of bytes of the next upload is
// at the registry, and changes nothing else.
func (r *memoryRegistry) tellNext(count int64) (arrived <-chan struct{}) {
	there := make(chan struct{})
	r.addRule(&registryRule{method: http.MethodPut, pathPart: "/blobs/uploads/", goOn: true, handle: func(_ http.ResponseWriter, req *http.Request) {
		req.Body = &tellingBody{ReadCloser: req.Body, left: count, there: there}
	}})
	return there
}

type tellingBody struct {
	io.ReadCloser
	left  int64
	there chan struct{}
}

func (b *tellingBody) Read(p []byte) (int, error) {
	n, err := b.ReadCloser.Read(p)
	if b.left > 0 && b.left <= int64(n) {
		close(b.there)
	}
	b.left -= int64(n)
	return n, err
}

// storedFiles counts the files of all repositories.
func (r *memoryRegistry) storedFiles() int {
	r.mu.Lock()
	defer r.mu.Unlock()
	count := 0
	for _, files := range r.files {
		count += len(files)
	}
	return count
}

// addRepository and storeManifest are called with the lock held.
func (r *memoryRegistry) addRepository(repo string) {
	if r.files[repo] == nil {
		r.files[repo] = map[string][]byte{}
		r.manifests[repo] = map[string]memoryManifest{}
		r.tags[repo] = map[string]string{}
	}
}

func (r *memoryRegistry) storeManifest(repo, ref, mediaType string, body []byte) string {
	digest := digestOf(body)
	r.manifests[repo][digest] = memoryManifest{mediaType: mediaType, body: body}
	if ref == digest {
		return digest
	}
	old, moved := r.tags[repo][ref]
	r.tags[repo][ref] = digest
	if moved && old != digest {
		// Some registries drop a manifest that no tag holds any more.
		for _, held := range r.tags[repo] {
			if held == old {
				return digest
			}
		}
		delete(r.manifests[repo], old)
	}
	return digest
}

func digestOf(body []byte) string {
	sum := sha256.Sum256(body)
	return "sha256:" + hex.EncodeToString(sum[:])
}

func registryFailure(w http.ResponseWriter, status int, code string) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	json.NewEncoder(w).Encode(map[string]any{"errors": []errcode.Error{{Code: code, Message: "refused by the registry"}}})
}

func (r *memoryRegistry) ServeHTTP(w http.ResponseWriter, req *http.Request) {
	r.mu.Lock()
	index := len(r.requests)
	r.requests = append(r.requests, registryRequest{
		method:     req.Method,
		path:       req.URL.Path,
		query:      req.URL.RawQuery,
		authorized: req.Header.Get("Authorization") != "",
	})
	r.mu.Unlock()

	if rule := r.takeRule(req); rule != nil {
		rule.handle(w, req)
		if !rule.goOn {
			return
		}
	}
	if r.login != nil {
		username, password, ok := req.BasicAuth()
		if !ok || username != r.login.username || password != r.login.password {
			w.Header().Set("Www-Authenticate", `Basic realm="example"`)
			registryFailure(w, http.StatusUnauthorized, errcode.ErrorCodeUnauthorized)
			return
		}
	}
	reading := req.Method == http.MethodGet || req.Method == http.MethodHead
	if r.refuseWrites && !reading {
		registryFailure(w, http.StatusForbidden, errcode.ErrorCodeDenied)
		return
	}
	body, err := io.ReadAll(req.Body)
	if err != nil {
		return
	}

	r.mu.Lock()
	defer r.mu.Unlock()
	r.requests[index].bodyRead = true

	path := strings.TrimPrefix(req.URL.Path, "/v2/")
	if repo, ok := strings.CutSuffix(path, "/tags/list"); ok && req.Method == http.MethodGet {
		r.serveTags(w, req, repo)
		return
	}
	for _, part := range []struct {
		name  string
		serve func(http.ResponseWriter, *http.Request, string, string, []byte)
	}{
		{"/blobs/uploads/", r.serveUpload},
		{"/blobs/", r.serveFile},
		{"/manifests/", r.serveManifest},
	} {
		if i := strings.LastIndex(path, part.name); i >= 0 {
			part.serve(w, req, path[:i], path[i+len(part.name):], body)
			return
		}
	}
	registryFailure(w, http.StatusNotFound, errcode.ErrorCodeNameUnknown)
}

func (r *memoryRegistry) serveUpload(w http.ResponseWriter, req *http.Request, repo, _ string, body []byte) {
	switch req.Method {
	case http.MethodPost:
		r.addRepository(repo)
		location := "/v2/" + repo + "/blobs/uploads/session"
		if r.location != "" {
			location = r.location
		}
		w.Header().Set("Location", location)
		w.WriteHeader(http.StatusAccepted)
	case http.MethodPut:
		digest := req.URL.Query().Get("digest")
		if digest != digestOf(body) && !r.skipDigest {
			registryFailure(w, http.StatusBadRequest, errcode.ErrorCodeDigestInvalid)
			return
		}
		r.addRepository(repo)
		r.files[repo][digest] = body
		w.Header().Set("Docker-Content-Digest", digest)
		w.WriteHeader(http.StatusCreated)
	default:
		registryFailure(w, http.StatusMethodNotAllowed, errcode.ErrorCodeUnsupported)
	}
}

func (r *memoryRegistry) serveFile(w http.ResponseWriter, req *http.Request, repo, digest string, _ []byte) {
	if req.Method != http.MethodGet && req.Method != http.MethodHead {
		registryFailure(w, http.StatusMethodNotAllowed, errcode.ErrorCodeUnsupported)
		return
	}
	content, ok := r.files[repo][digest]
	if !ok {
		registryFailure(w, http.StatusNotFound, errcode.ErrorCodeBlobUnknown)
		return
	}
	serveContent(w, req, "application/octet-stream", digest, content)
}

func (r *memoryRegistry) serveManifest(w http.ResponseWriter, req *http.Request, repo, ref string, body []byte) {
	switch req.Method {
	case http.MethodPut:
		r.addRepository(repo)
		digest := r.storeManifest(repo, ref, req.Header.Get("Content-Type"), body)
		w.Header().Set("Docker-Content-Digest", digest)
		w.WriteHeader(http.StatusCreated)
	case http.MethodGet, http.MethodHead:
		digest := ref
		if tagged, ok := r.tags[repo][ref]; ok {
			digest = tagged
		}
		manifest, ok := r.manifests[repo][digest]
		if !ok {
			registryFailure(w, http.StatusNotFound, errcode.ErrorCodeManifestUnknown)
			return
		}
		serveContent(w, req, manifest.mediaType, digest, manifest.body)
	default:
		registryFailure(w, http.StatusMethodNotAllowed, errcode.ErrorCodeUnsupported)
	}
}

func serveContent(w http.ResponseWriter, req *http.Request, mediaType, digest string, content []byte) {
	w.Header().Set("Content-Type", mediaType)
	w.Header().Set("Content-Length", strconv.Itoa(len(content)))
	w.Header().Set("Docker-Content-Digest", digest)
	if req.Method == http.MethodGet {
		w.Write(content)
	}
}

func (r *memoryRegistry) serveTags(w http.ResponseWriter, req *http.Request, repo string) {
	stored, ok := r.tags[repo]
	if !ok {
		registryFailure(w, http.StatusNotFound, errcode.ErrorCodeNameUnknown)
		return
	}
	var tags []string // null in the answer when empty, as some registries send
	if r.tagOrder != nil {
		tags = r.tagOrder
	} else {
		for tag := range stored {
			tags = append(tags, tag)
		}
		sort.Strings(tags)
	}
	if last := req.URL.Query().Get("last"); last != "" && !r.ignoreLast {
		tags = slices.DeleteFunc(slices.Clone(tags), func(tag string) bool { return tag <= last })
	}
	n, _ := strconv.Atoi(req.URL.Query().Get("n"))
	if n > 0 && n < len(tags) && !r.ignorePageSize {
		tags = tags[:n]
		w.Header().Set("Link", fmt.Sprintf(`</v2/%s/tags/list?n=%d&last=%s>; rel="next"`,
			repo, n, url.QueryEscape(tags[n-1])))
	}
	w.Header().Set("Content-Type", "application/json")
	json.NewEncoder(w).Encode(map[string]any{"name": repo, "tags": tags})
}
