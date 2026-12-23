package main

import (
	"archive/tar"
	"archive/zip"
	"bytes"
	"encoding/binary"
	"encoding/json"
	"io"
	"math/rand"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"testing"

	"github.com/google/uuid"
	"github.com/opencontainers/image-spec/specs-go"
	v1 "github.com/opencontainers/image-spec/specs-go/v1"
	"oras.land/oras-go/v2/content"
	"oras.land/oras-go/v2/content/file"
)

// foreignLayer is a layer of an artifact that another client stored.
type foreignLayer struct {
	descriptor v1.Descriptor
	content    []byte
}

func titledLayer(title, text string) foreignLayer {
	descriptor := content.NewDescriptorFromBytes("application/octet-stream", []byte(text))
	descriptor.Annotations = map[string]string{v1.AnnotationTitle: title}
	return foreignLayer{descriptor, []byte(text)}
}

// folderLayer is the layer the registry library makes from a folder with one
// small file: an archive, marked for unpacking.
func folderLayer(t *testing.T, title string) foreignLayer {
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
	descriptor, err := store.Add(t.Context(), title, "", folder)
	if err != nil {
		t.Fatal(err)
	}
	if got := descriptor.Annotations[file.AnnotationUnpack]; got != "true" {
		t.Fatalf("the library marks a folder with %s = %q, want true", file.AnnotationUnpack, got)
	}
	reader, err := store.Fetch(t.Context(), descriptor)
	if err != nil {
		t.Fatal(err)
	}
	defer reader.Close()
	content, err := io.ReadAll(reader)
	if err != nil {
		t.Fatal(err)
	}
	return foreignLayer{descriptor, content}
}

// storeForeignArtifact puts an artifact into the registry without the service
// and returns the descriptor of its manifest.
func storeForeignArtifact(t *testing.T, registry *memoryRegistry, repo, tag string, layers ...foreignLayer) v1.Descriptor {
	t.Helper()
	manifest := v1.Manifest{
		Versioned:    specs.Versioned{SchemaVersion: 2},
		MediaType:    v1.MediaTypeImageManifest,
		ArtifactType: "application/vnd.example.config.v1+json",
		Config:       v1.DescriptorEmptyJSON,
	}
	registry.putFile(repo, v1.DescriptorEmptyJSON.Data)
	for _, layer := range layers {
		registry.putFile(repo, layer.content)
		manifest.Layers = append(manifest.Layers, layer.descriptor)
	}
	return storeForeignManifest(t, registry, repo, tag, manifest.MediaType, manifest)
}

func storeForeignManifest(t *testing.T, registry *memoryRegistry, repo, tag, mediaType string, manifest any) v1.Descriptor {
	t.Helper()
	body, err := json.Marshal(manifest)
	if err != nil {
		t.Fatal(err)
	}
	registry.putManifest(repo, tag, mediaType, body)
	return content.NewDescriptorFromBytes(mediaType, body)
}

// storedManifest is the manifest the registry holds for the tag.
func storedManifest(t *testing.T, registry *memoryRegistry, repo, tag string) v1.Manifest {
	t.Helper()
	registry.mu.Lock()
	defer registry.mu.Unlock()
	var manifest v1.Manifest
	if err := json.Unmarshal(registry.manifests[repo][registry.tags[repo][tag]].body, &manifest); err != nil {
		t.Fatalf("the manifest of %s: %v", tag, err)
	}
	return manifest
}

func assertPulled(t *testing.T, answer serviceAnswer, want []byte) {
	t.Helper()
	if answer.status != http.StatusOK {
		t.Errorf("status %d, want 200: %.300q", answer.status, answer.body)
	} else if !bytes.Equal(answer.body, want) {
		t.Errorf("%d bytes %.60q, want %d bytes %.60q", len(answer.body), answer.body, len(want), want)
	}
}

func pullTarget(repo, reference string) string {
	return "/pull?" + url.Values{"repo": {repo}, "tag": {reference}}.Encode()
}

func tarOf(t *testing.T, name string, content []byte) []byte {
	t.Helper()
	var archive bytes.Buffer
	writer := tar.NewWriter(&archive)
	if err := writer.WriteHeader(&tar.Header{Name: name, Mode: 0o600, Size: int64(len(content))}); err != nil {
		t.Fatal(err)
	}
	if _, err := writer.Write(content); err != nil {
		t.Fatal(err)
	}
	if err := writer.Close(); err != nil {
		t.Fatal(err)
	}
	return archive.Bytes()
}

func zipOf(t *testing.T, name string, content []byte) []byte {
	t.Helper()
	var archive bytes.Buffer
	writer := zip.NewWriter(&archive)
	entry, err := writer.Create(name)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := entry.Write(content); err != nil {
		t.Fatal(err)
	}
	if err := writer.Close(); err != nil {
		t.Fatal(err)
	}
	return archive.Bytes()
}

// utf16Text is a text that does not get smaller when it is compressed: a byte
// order mark and random characters.
func utf16Text() []byte {
	random := rand.New(rand.NewSource(1))
	text := []byte{0xFF, 0xFE}
	for range 2000 {
		text = binary.LittleEndian.AppendUint16(text, uint16(0x0100+random.Intn(0xD800-0x0100)))
	}
	return text
}

// Each way /push stores a file gives the same bytes back, by the tag and by
// the digest of the manifest, and /push never asks for the file to be unpacked.
func TestPullReturnsWhatPushStored(t *testing.T) {
	registry := newMemoryRegistry(t)
	service := startService(t)

	text := bytes.Repeat([]byte("some text "), 800)
	bom := []byte(`{"bomFormat":"CycloneDX","specVersion":"1.6","version":1,"components":[` +
		strings.Repeat(`{"type":"library","name":"example"},`, 60) + `{"type":"library","name":"last"}]}`)
	for i, c := range []struct {
		name       string
		content    []byte
		compressed bool
		mediaType  string // how the detected media type starts
	}{
		{"random bytes", randomBytes(3000), false, "application/octet-stream"},
		{"a text", text, true, "text/plain"},
		{"a small text", []byte("a text too small to compress"), false, "text/plain"},
		{"a text that does not get smaller", utf16Text(), false, "text/plain"},
		{"a CycloneDX file", bom, true, "application/vnd.cyclonedx+json"},
		{"a compressed tar archive", compressed(t, gzipWriter, tarOf(t, "notes.txt", text)), false, "application/gzip"},
		{"a tar archive", tarOf(t, "notes.txt", text), false, "application/x-tar"},
		{"a zip archive", zipOf(t, "notes.txt", text), false, "application/zip"},
	} {
		t.Run(c.name, func(t *testing.T) {
			tag := "v" + strconv.Itoa(i+1)
			contentType, form := pushForm(t, testRepo, tag, c.content)
			answer := send(t, service, http.MethodPost, "/push", contentType, form)
			var pushed OASResponse
			if err := json.Unmarshal(answer.body, &pushed); err != nil || answer.status != http.StatusOK {
				t.Fatalf("push = %d %s", answer.status, answer.body)
			}
			if pushed.Compressed != c.compressed {
				t.Errorf("compressed = %t, want %t", pushed.Compressed, c.compressed)
			}
			if !strings.HasPrefix(pushed.OriginalMediaType, c.mediaType) {
				t.Errorf("originalMediaType = %q, want %s", pushed.OriginalMediaType, c.mediaType)
			}

			layers := storedManifest(t, registry, testRepo, tag).Layers
			if len(layers) != 1 {
				t.Fatalf("%d layers, want 1", len(layers))
			}
			if value, marked := layers[0].Annotations[file.AnnotationUnpack]; marked {
				t.Errorf("the layer has %s = %q", file.AnnotationUnpack, value)
			}

			for _, reference := range []string{tag, pushed.OciResponse.Digest.String()} {
				assertPulled(t, get(t, service, pullTarget(testRepo, reference)), c.content)
			}
		})
	}
}

func TestPullServesAnAnnotatedArchiveAsStored(t *testing.T) {
	registry := newMemoryRegistry(t)
	service := startService(t)

	noArchive := titledLayer("data", "a short text")
	noArchive.descriptor.Annotations[file.AnnotationUnpack] = "true"
	for tag, c := range map[string]struct {
		name  string
		layer foreignLayer
	}{
		"v1": {"an archive", folderLayer(t, "data")},
		"v2": {"bytes that are no archive", noArchive},
	} {
		t.Run(c.name, func(t *testing.T) {
			storeForeignArtifact(t, registry, "example/other", tag, c.layer)
			assertPulled(t, get(t, service, pullTarget("example/other", tag)), c.layer.content)
		})
	}
}

func TestPullArtifactStoresAnAnnotatedArchiveAsOneFile(t *testing.T) {
	registry := newMemoryRegistry(t)
	archive := folderLayer(t, "data")
	artifact := storeForeignArtifact(t, registry, "example/other", "v1", archive)
	storeForeignManifest(t, registry, "example/other", "v2", v1.MediaTypeImageIndex, v1.Index{
		Versioned: specs.Versioned{SchemaVersion: 2},
		MediaType: v1.MediaTypeImageIndex,
		Manifests: []v1.Descriptor{artifact},
	})
	client, err := NewOrasClient("example/other")
	if err != nil {
		t.Fatal(err)
	}

	for tag, name := range map[string]string{"v1": "the artifact", "v2": "an index that names the artifact"} {
		t.Run(name, func(t *testing.T) {
			folder := uuid.NewString()
			path := filepath.Join("/tmp", folder)
			t.Cleanup(func() { os.RemoveAll(path) })
			if _, err := client.PullArtifact(t.Context(), tag, folder); err != nil {
				t.Fatal(err)
			}

			entries, err := os.ReadDir(path)
			if err != nil {
				t.Fatal(err)
			}
			if len(entries) != 1 || entries[0].Name() != "data" {
				t.Fatalf("the folder holds %v, want one entry with the name data", entries)
			}
			info, err := entries[0].Info()
			if err != nil {
				t.Fatal(err)
			}
			if !info.Mode().IsRegular() {
				t.Fatalf("data has the mode %s, want a regular file", info.Mode())
			}
			stored, err := os.ReadFile(filepath.Join(path, "data"))
			if err != nil {
				t.Fatal(err)
			}
			if !bytes.Equal(stored, archive.content) {
				t.Errorf("data holds %d bytes, not the %d bytes of the archive", len(stored), len(archive.content))
			}
		})
	}
}

func TestPullServesTheEntryWhoseNameSortsFirst(t *testing.T) {
	registry := newMemoryRegistry(t)
	service := startService(t)

	firstArchive, lastArchive := folderLayer(t, "a-data"), folderLayer(t, "z-data")
	textA, textB := titledLayer("a.txt", "the text of a"), titledLayer("b.txt", "the text of b")
	for tag, c := range map[string]struct {
		name   string
		layers []foreignLayer
		want   foreignLayer
	}{
		"v1":     {"an annotated archive sorts first", []foreignLayer{textB, firstArchive}, firstArchive},
		"v2":     {"an annotated archive sorts last", []foreignLayer{lastArchive, textA}, textA},
		"stable": {"two texts", []foreignLayer{textB, textA}, textA},
	} {
		t.Run(c.name, func(t *testing.T) {
			storeForeignArtifact(t, registry, "example/other", tag, c.layers...)
			assertPulled(t, get(t, service, pullTarget("example/other", tag)), c.want.content)
		})
	}
}
