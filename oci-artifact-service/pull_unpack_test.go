package main

import (
	"archive/tar"
	"archive/zip"
	"bytes"
	"compress/gzip"
	"encoding/json"
	"io"
	"mime/multipart"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/google/uuid"
	"github.com/opencontainers/image-spec/specs-go"
	v1 "github.com/opencontainers/image-spec/specs-go/v1"
	"oras.land/oras-go/v2/content"
	"oras.land/oras-go/v2/content/file"
)

const roundTripRepo = "example/round-trip"

// roundTripRegistry is a registry in memory that gives back what it was sent.
// fakeRegistry keeps no files, so nothing can be pulled from it.
type roundTripRegistry struct {
	mu        sync.Mutex
	files     map[string][]byte // by digest
	manifests map[string][]byte // by tag and by digest
}

func newRoundTripRegistry(t *testing.T) *roundTripRegistry {
	t.Helper()
	registry := &roundTripRegistry{files: map[string][]byte{}, manifests: map[string][]byte{}}
	server := httptest.NewServer(registry)
	t.Cleanup(server.Close)
	t.Setenv("REGISTRY_HOST", strings.TrimPrefix(server.URL, "http://"))
	t.Setenv("USE_PLAIN_HTTP", "true")
	t.Setenv("REGISTRY_USERNAME", "")
	t.Setenv("REGISTRY_TOKEN", "")
	// The service keeps one client per repository, and the client keeps the
	// address of its registry.
	invalidateOrasClient(roundTripRepo)
	t.Cleanup(func() { invalidateOrasClient(roundTripRepo) })
	return registry
}

func roundTripDigest(stored []byte) string {
	return content.NewDescriptorFromBytes("", stored).Digest.String()
}

func (r *roundTripRegistry) ServeHTTP(w http.ResponseWriter, req *http.Request) {
	body, err := io.ReadAll(req.Body)
	if err != nil {
		w.WriteHeader(http.StatusBadRequest)
		return
	}
	r.mu.Lock()
	defer r.mu.Unlock()
	path := req.URL.Path
	reference := path[strings.LastIndex(path, "/")+1:]
	isManifest := strings.Contains(path, "/manifests/")

	switch {
	case path == "/v2/":
		w.WriteHeader(http.StatusOK)
	case req.Method == http.MethodPost:
		w.Header().Set("Location", "/v2/"+roundTripRepo+"/blobs/uploads/session")
		w.WriteHeader(http.StatusAccepted)
	case req.Method == http.MethodPut && isManifest:
		r.manifests[reference] = body
		r.manifests[roundTripDigest(body)] = body
		w.Header().Set("Docker-Content-Digest", roundTripDigest(body))
		w.WriteHeader(http.StatusCreated)
	case req.Method == http.MethodPut:
		r.files[req.URL.Query().Get("digest")] = body
		w.WriteHeader(http.StatusCreated)
	default:
		stored, found := r.files[reference]
		mediaType := "application/octet-stream"
		if isManifest {
			stored, found = r.manifests[reference]
			mediaType = v1.MediaTypeImageManifest
		}
		if !found {
			w.WriteHeader(http.StatusNotFound)
			return
		}
		w.Header().Set("Content-Type", mediaType)
		w.Header().Set("Docker-Content-Digest", roundTripDigest(stored))
		http.ServeContent(w, req, "", time.Time{}, bytes.NewReader(stored))
	}
}

// storeFolder stores a folder the way the registry library does it for a
// client: as an archive with the mark that asks for unpacking. The service
// itself never stores a folder. The answer is the archive.
func (r *roundTripRegistry) storeFolder(t *testing.T, tag string) []byte {
	t.Helper()
	folder := t.TempDir()
	if err := os.WriteFile(filepath.Join(folder, "notes.json"), []byte(`{"note":"one"}`), 0o600); err != nil {
		t.Fatal(err)
	}
	store, err := file.New(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	defer store.Close()
	layer, err := store.Add(t.Context(), "data", "", folder)
	if err != nil {
		t.Fatal(err)
	}
	if layer.Annotations[file.AnnotationUnpack] != "true" {
		t.Fatalf("the library no longer marks a folder with %s; this test shows nothing", file.AnnotationUnpack)
	}
	archive, err := content.FetchAll(t.Context(), store, layer)
	if err != nil {
		t.Fatal(err)
	}
	manifest, err := json.Marshal(v1.Manifest{
		Versioned:    specs.Versioned{SchemaVersion: 2},
		MediaType:    v1.MediaTypeImageManifest,
		ArtifactType: "application/vnd.example.config.v1+json",
		Config:       v1.DescriptorEmptyJSON,
		Layers:       []v1.Descriptor{layer},
	})
	if err != nil {
		t.Fatal(err)
	}
	r.mu.Lock()
	defer r.mu.Unlock()
	r.files[v1.DescriptorEmptyJSON.Digest.String()] = v1.DescriptorEmptyJSON.Data
	r.files[layer.Digest.String()] = archive
	r.manifests[tag] = manifest
	r.manifests[roundTripDigest(manifest)] = manifest
	return archive
}

func roundTripPull(service http.Handler, reference string) *httptest.ResponseRecorder {
	answer := httptest.NewRecorder()
	query := url.Values{"repo": {roundTripRepo}, "tag": {reference}}
	service.ServeHTTP(answer, httptest.NewRequest(http.MethodGet, "/pull?"+query.Encode(), nil))
	return answer
}

func assertRoundTrip(t *testing.T, answer *httptest.ResponseRecorder, want []byte) {
	t.Helper()
	if answer.Code != http.StatusOK {
		t.Errorf("status %d, want 200: %.300q", answer.Code, answer.Body)
	} else if got := answer.Body.Bytes(); !bytes.Equal(got, want) {
		t.Errorf("%d bytes %.60q, want %d bytes %.60q", len(got), got, len(want), want)
	}
}

func TestPullGivesAMarkedArchiveAsItIsStored(t *testing.T) {
	registry := newRoundTripRegistry(t)
	archive := registry.storeFolder(t, "v1")
	service, _ := buildRouter(t)
	assertRoundTrip(t, roundTripPull(service, "v1"), archive)
}

func TestPullMakesOneFileOfAMarkedArchive(t *testing.T) {
	registry := newRoundTripRegistry(t)
	archive := registry.storeFolder(t, "v1")
	client, err := NewOrasClient(roundTripRepo)
	if err != nil {
		t.Fatal(err)
	}
	folder := uuid.NewString()
	path := filepath.Join("/tmp", folder)
	t.Cleanup(func() { os.RemoveAll(path) })
	if _, err := client.PullArtifact(t.Context(), "v1", folder); err != nil {
		t.Fatal(err)
	}
	entries, err := os.ReadDir(path)
	if err != nil {
		t.Fatal(err)
	}
	if len(entries) != 1 || entries[0].Name() != "data" || !entries[0].Type().IsRegular() {
		t.Fatalf("the folder holds %v, want one regular file with the name data", entries)
	}
	stored, err := os.ReadFile(filepath.Join(path, "data"))
	if err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(stored, archive) {
		t.Errorf("data holds %d bytes, not the %d bytes of the archive", len(stored), len(archive))
	}
}

// What /push stores comes back from /pull with the same bytes, by the tag and
// by the digest: files the service compresses itself, and archives, which it
// stores as they are.
func TestPushedFilesComeBackUnchanged(t *testing.T) {
	newRoundTripRegistry(t)
	service, _ := buildRouter(t)

	text := bytes.Repeat([]byte("some text "), 800)
	bom := []byte(`{"bomFormat":"CycloneDX","specVersion":"1.6","version":1,"components":[` +
		strings.Repeat(`{"type":"library","name":"example"},`, 60) + `{"type":"library","name":"last"}]}`)

	var tarFile, tarGz, zipFile bytes.Buffer
	tarWriter := tar.NewWriter(&tarFile)
	roundTripMust(t, tarWriter.WriteHeader(&tar.Header{Name: "notes.txt", Mode: 0o600, Size: int64(len(text))}))
	_, err := tarWriter.Write(text)
	roundTripMust(t, err)
	roundTripMust(t, tarWriter.Close())
	gzWriter := gzip.NewWriter(&tarGz)
	_, err = gzWriter.Write(tarFile.Bytes())
	roundTripMust(t, err)
	roundTripMust(t, gzWriter.Close())
	zipWriter := zip.NewWriter(&zipFile)
	entry, err := zipWriter.Create("notes.txt")
	roundTripMust(t, err)
	_, err = entry.Write(text)
	roundTripMust(t, err)
	roundTripMust(t, zipWriter.Close())

	for _, c := range []struct {
		tag        string
		content    []byte
		compressed bool
	}{
		{"text", text, true},
		{"cyclonedx", bom, true},
		{"small-text", []byte("too small to compress"), false},
		{"tar", tarFile.Bytes(), false},
		{"tar-gz", tarGz.Bytes(), false},
		{"zip", zipFile.Bytes(), false},
	} {
		t.Run(c.tag, func(t *testing.T) {
			var form bytes.Buffer
			fields := multipart.NewWriter(&form)
			roundTripMust(t, fields.WriteField("repo", roundTripRepo))
			roundTripMust(t, fields.WriteField("tag", c.tag))
			part, err := fields.CreateFormFile("file", "upload")
			roundTripMust(t, err)
			_, err = part.Write(c.content)
			roundTripMust(t, err)
			roundTripMust(t, fields.Close())
			request := httptest.NewRequest(http.MethodPost, "/push", &form)
			request.Header.Set("Content-Type", fields.FormDataContentType())
			answer := httptest.NewRecorder()
			service.ServeHTTP(answer, request)

			var pushed OASResponse
			if err := json.Unmarshal(answer.Body.Bytes(), &pushed); err != nil || answer.Code != http.StatusOK {
				t.Fatalf("push = %d %s", answer.Code, answer.Body)
			}
			if pushed.Compressed != c.compressed {
				t.Errorf("compressed = %t, want %t", pushed.Compressed, c.compressed)
			}
			for _, reference := range []string{c.tag, pushed.OciResponse.Digest.String()} {
				assertRoundTrip(t, roundTripPull(service, reference), c.content)
			}
		})
	}
}

func roundTripMust(t *testing.T, err error) {
	t.Helper()
	if err != nil {
		t.Fatal(err)
	}
}
