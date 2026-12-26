package main

import (
	"bufio"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"net/url"
	"slices"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/gin-gonic/gin"
	ocispec "github.com/opencontainers/image-spec/specs-go/v1"
	"oras.land/oras-go/v2/registry/remote/errcode"
)

const (
	configType = "application/vnd.example.config.v1+json"
	dataType   = "application/vnd.example.data.layer.v1.tar+gzip"
	notesType  = "application/vnd.example.notes.v1+json"
)

// member is one more member of a manifest or a descriptor, as JSON text.
func member(name, value string) string { return fmt.Sprintf(`,"%s":%s`, name, value) }

func title(name string) string {
	return member("annotations", fmt.Sprintf(`{"org.opencontainers.image.title":"%s"}`, name))
}

func descriptor(mediaType, digest string, size int, more ...string) string {
	return fmt.Sprintf(`{"mediaType":"%s","digest":"%s","size":%d%s}`, mediaType, digest, size, strings.Join(more, ""))
}

func descriptorOf(mediaType string, content []byte, more ...string) string {
	return descriptor(mediaType, digestOf(content), len(content), more...)
}

func imageManifest(config, layers string, more ...string) string {
	return fmt.Sprintf(`{"schemaVersion":2,"mediaType":"%s","config":%s,"layers":[%s]%s}`,
		manifestType, config, layers, strings.Join(more, ""))
}

func indexManifest(entries string, more ...string) string {
	return fmt.Sprintf(`{"schemaVersion":2,"mediaType":"%s","manifests":[%s]%s}`, indexType, entries, strings.Join(more, ""))
}

// putPlainManifest stores two small files in the repository and returns a manifest
// that names them. Another note gives another manifest.
func putPlainManifest(registry *memoryRegistry, repo, note string) string {
	config, layer := []byte(`{"a":1}`), []byte("some data")
	registry.putFile(repo, config)
	registry.putFile(repo, layer)
	return imageManifest(descriptorOf(configType, config), descriptorOf(dataType, layer), title(note))
}

// writeTarget is the address of a manifest write. more is added to the query.
func writeTarget(tag string, more ...string) string {
	return "/v1/manifest?repo=" + testRepo + "&tag=" + tag + strings.Join(more, "")
}

func write(t *testing.T, service *httptest.Server, target, manifest string) serviceAnswer {
	t.Helper()
	return send(t, service, http.MethodPut, target, manifestType, strings.NewReader(manifest))
}

func assertWritten(t *testing.T, answer serviceAnswer, manifest, mediaType, tag string) {
	t.Helper()
	digest := digestOf([]byte(manifest))
	want := fmt.Sprintf(`{"digest":"%s","size":%d,"mediaType":"%s","tag":"%s"}`, digest, len(manifest), mediaType, tag)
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

func assertRefusedWith(t *testing.T, answer serviceAnswer, code apiErrorCode, detail string) {
	t.Helper()
	if got := assertRefused(t, answer, code); got != detail {
		t.Errorf("detail = %q, want %q", got, detail)
	}
}

// tagNames gives the digest that a tag names at the registry, empty for none.
func (r *memoryRegistry) tagNames(repo, tag string) string {
	r.mu.Lock()
	defer r.mu.Unlock()
	return r.tags[repo][tag]
}

// manifestRequests gives the method and path of each request for a manifest.
func (r *memoryRegistry) manifestRequests() []string {
	var all []string
	for _, request := range r.recorded() {
		if strings.Contains(request.path, "/manifests/") {
			all = append(all, request.method+" "+strings.TrimPrefix(request.path, "/v2/"))
		}
	}
	return all
}

// putManifests stores image manifests in the repository, each under a tag of
// its own, and returns them.
func putManifests(registry *memoryRegistry, repo string, count int) [][]byte {
	var stored [][]byte
	for i := range count {
		body := []byte(imageManifest(descriptorOf(configType, []byte(`{"a":1}`)), "", title(fmt.Sprintf("entry %d", i))))
		registry.putManifest(repo, fmt.Sprintf("entry-%d", i), manifestType, body)
		stored = append(stored, body)
	}
	return stored
}

// entriesOf gives the entries of an index that names the image manifests.
func entriesOf(manifests ...[]byte) string {
	var entries []string
	for _, body := range manifests {
		entries = append(entries, descriptorOf(manifestType, body))
	}
	return strings.Join(entries, ",")
}

func writeIndex(t *testing.T, service *httptest.Server, target, index string) serviceAnswer {
	t.Helper()
	return send(t, service, http.MethodPut, target, indexType, strings.NewReader(index))
}

// lookupOf is the request for an entry of an index, as manifestRequests gives it.
func lookupOf(digest string) string { return "HEAD " + testRepo + "/manifests/" + digest }

// assertNothingWritten fails when the registry got a request that is not a
// lookup, or when the tag names something.
func assertNothingWritten(t *testing.T, registry *memoryRegistry, tag string) {
	t.Helper()
	for _, request := range registry.recorded() {
		if request.method != http.MethodHead {
			t.Errorf("a request that is not a lookup: %s %s", request.method, request.path)
		}
	}
	if got := registry.tagNames(testRepo, tag); got != "" {
		t.Errorf("the tag names %s", got)
	}
}

func assertNoManifestRequest(t *testing.T, registry *memoryRegistry) {
	t.Helper()
	if got := registry.manifestRequests(); len(got) != 0 {
		t.Errorf("manifest requests at the registry: %v", got)
	}
}

// startWrites starts a registry and the service like startUploads, and gives
// the value behind the routes, which holds the locks.
func startWrites(t *testing.T, settings ...string) (*memoryRegistry, *httptest.Server, *contentAPI) {
	t.Helper()
	registry, service := startUploads(t, settings...)
	loaded, err := loadServiceSettings()
	if err != nil {
		t.Fatal(err)
	}
	api := newContentAPI(loaded.limits)
	r := gin.New()
	r.Use(gin.Recovery())
	r.PUT("/v1/manifest", api.writeManifest)
	service.Config.Handler = r
	return registry, service, api
}

func (l *tagLocks) usersOf(repo, tag string) int {
	l.mu.Lock()
	defer l.mu.Unlock()
	if entry := l.entries[repositoryTag{repo, tag}]; entry != nil {
		return entry.users
	}
	return 0
}

func waitForUsers(t *testing.T, locks *tagLocks, repo, tag string, want int) {
	t.Helper()
	for end := time.Now().Add(longWait); locks.usersOf(repo, tag) != want; time.Sleep(time.Millisecond) {
		if time.Now().After(end) {
			t.Fatalf("%d requests hold or wait for the lock, want %d", locks.usersOf(repo, tag), want)
		}
	}
}

func assertNoLocks(t *testing.T, locks *tagLocks) {
	t.Helper()
	waitForHandlers(t)
	locks.mu.Lock()
	defer locks.mu.Unlock()
	if len(locks.entries) != 0 {
		t.Errorf("the table of locks still has %d entries", len(locks.entries))
	}
}

func TestManifestIsStoredAsSent(t *testing.T) {
	registry, service := startUploads(t)
	config, layer := []byte(`{"some":"config"}`), randomBytes(5000)
	for _, content := range [][]byte{config, layer} {
		assertStored(t, upload(t, service, content), digestOf(content), len(content))
	}
	plain := imageManifest(descriptorOf(configType, config), descriptorOf(dataType, layer),
		member("artifactType", `"`+configType+`"`), member("annotations", `{"org.example.note":"a word"}`))
	// This one would not survive being read and written again as JSON.
	odd := "{ \"SchemaVersion\" :\t2,\r\n \"mediaType\": \"" + manifestType + "\", \"unknown\":1.0, \"unknown\":[ ],\n" +
		"\"Config\":" + descriptorOf(configType, config) + ",   \"layers\" : [\n" + descriptorOf(dataType, layer) + " ] }\n \n"
	for _, c := range []struct{ name, tag, manifest string }{
		{"plain", "v1", plain},
		{"odd form", "v2", odd},
	} {
		t.Run(c.name, func(t *testing.T) {
			// The same bytes under the same tag again give the same answer.
			for range 2 {
				assertWritten(t, write(t, service, writeTarget(c.tag), c.manifest), c.manifest, manifestType, c.tag)
			}
			digest := digestOf([]byte(c.manifest))
			assertContent(t, get(t, service, manifestTarget(c.tag)), manifestType, []byte(c.manifest))
			assertContent(t, get(t, service, manifestTarget(digest)), manifestType, []byte(c.manifest))
			assertHeaders(t, head(t, service, manifestTarget(c.tag)), manifestType, digest, len(c.manifest))
			if got := registry.tagNames(testRepo, c.tag); got != digest {
				t.Errorf("the tag names %s", got)
			}
		})
	}
}

func TestArtifactWithTwoFiles(t *testing.T) {
	_, service := startUploads(t)
	config := []byte("{}")
	files := map[string][]byte{"data.tar.gz": randomBytes(3000), "notes.json": []byte(`{"note":"some words"}`)}
	for _, content := range [][]byte{config, files["data.tar.gz"], files["notes.json"]} {
		assertStored(t, upload(t, service, content), digestOf(content), len(content))
	}
	manifest := imageManifest(descriptorOf(configType, config),
		descriptorOf(dataType, files["data.tar.gz"], title("data.tar.gz"))+","+
			descriptorOf(notesType, files["notes.json"], title("notes.json")))
	assertWritten(t, write(t, service, writeTarget("v1"), manifest), manifest, manifestType, "v1")

	var stored ocispec.Manifest
	if err := json.Unmarshal(get(t, service, manifestTarget("v1")).body, &stored); err != nil {
		t.Fatal(err)
	}
	if len(stored.Layers) != 2 || stored.Layers[0].MediaType != dataType || stored.Layers[1].MediaType != notesType {
		t.Fatalf("layers = %v", stored.Layers)
	}
	for _, layer := range stored.Layers {
		content := files[layer.Annotations[ocispec.AnnotationTitle]]
		assertContent(t, get(t, service, fileTarget(layer.Digest.String())), fileMediaType, content)
	}
}

func TestMovedTagNamesTheNewManifest(t *testing.T) {
	registry, service := startUploads(t)
	first, second := putPlainManifest(registry, testRepo, "one"), putPlainManifest(registry, testRepo, "two")
	assertWritten(t, write(t, service, writeTarget("v1"), first), first, manifestType, "v1")
	assertWritten(t, write(t, service, writeTarget("stable"), first), first, manifestType, "stable")
	assertWritten(t, write(t, service, writeTarget("stable"), second), second, manifestType, "stable")
	assertHeaders(t, head(t, service, manifestTarget("stable")), manifestType, digestOf([]byte(second)), len(second))
	for _, ref := range []string{"v1", digestOf([]byte(first))} {
		assertContent(t, get(t, service, manifestTarget(ref)), manifestType, []byte(first))
	}
}

func TestArtifactWithAnEmptyConfig(t *testing.T) {
	_, service := startUploads(t)
	const emptyDigest = "sha256:44136fa355b3678a1146ad16f7e8649e94fb4fc21fe77e8310c060f61caaff8a"
	file := compressed(t, gzipWriter, []byte("some text"))
	assertStored(t, upload(t, service, []byte("{}")), emptyDigest, 2)
	assertStored(t, upload(t, service, file), digestOf(file), len(file))
	manifest := imageManifest(descriptor("application/vnd.oci.empty.v1+json", emptyDigest, 2),
		descriptorOf(dataType, file, title("data.tar.gz")), member("artifactType", `"`+configType+`"`))
	assertWritten(t, write(t, service, writeTarget("2"), manifest), manifest, manifestType, "2")

	answer := get(t, service, manifestTarget("2"))
	assertContent(t, answer, manifestType, []byte(manifest))
	var members map[string]json.RawMessage
	if err := json.Unmarshal(answer.body, &members); err != nil {
		t.Fatal(err)
	}
	if len(members) != 5 {
		t.Errorf("the manifest has the members %s", jsonOf(members))
	}
	assertContent(t, get(t, service, fileTarget(digestOf(file))), fileMediaType, file)
}

func TestSecondTagNeedsNoUpload(t *testing.T) {
	registry, service := startUploads(t)
	manifest := putPlainManifest(registry, testRepo, "one")
	digest := digestOf([]byte(manifest))
	assertWritten(t, write(t, service, writeTarget("v1"), manifest), manifest, manifestType, "v1")
	stored := get(t, service, manifestTarget(digest))
	assertWritten(t, write(t, service, writeTarget("stable"), string(stored.body)), manifest, manifestType, "stable")
	for _, tag := range []string{"v1", "stable"} {
		assertHeaders(t, head(t, service, manifestTarget(tag)), manifestType, digest, len(manifest))
	}
	for _, request := range registry.recorded() {
		if strings.Contains(request.path, uploads) || request.method == http.MethodPost {
			t.Errorf("an upload at the registry: %v", request)
		}
	}
}

func TestExpectedTag(t *testing.T) {
	for _, c := range []struct {
		name  string
		now   string // the note of the manifest the tag names, empty for no tag
		value func(first string) string
		code  apiErrorCode // empty for a write that goes through
	}{
		{"absent, no tag", "", func(string) string { return "absent" }, ""},
		{"absent, tag there", "one", func(string) string { return "absent" }, codeTagExists},
		{"digest, tag names it", "one", func(first string) string { return first }, ""},
		{"digest, tag names another", "other", func(first string) string { return first }, codeTagChanged},
		{"digest, no tag", "", func(first string) string { return first }, codeTagChanged},
	} {
		t.Run(c.name, func(t *testing.T) {
			logs := observeLog(t)
			registry, service := startUploads(t)
			first, second := putPlainManifest(registry, testRepo, "one"), putPlainManifest(registry, testRepo, "two")
			named := ""
			if c.now != "" {
				named = registry.putManifest(testRepo, "stable", manifestType, []byte(putPlainManifest(registry, testRepo, c.now)))
			}
			target := writeTarget("stable", "&expect=", url.QueryEscape(c.value(digestOf([]byte(first)))))
			answer := write(t, service, target, second)
			want := []string{"HEAD example/files/manifests/stable"}
			if c.code == "" {
				assertWritten(t, answer, second, manifestType, "stable")
				named = digestOf([]byte(second))
				want = append(want, "PUT example/files/manifests/stable")
			} else {
				assertRefusedWith(t, answer, c.code, "")
				assertOnlyFailure(t, logs, c.code)
			}
			if got := registry.tagNames(testRepo, "stable"); got != named {
				t.Errorf("the tag names %q, want %q", got, named)
			}
			if got := registry.manifestRequests(); !slices.Equal(got, want) {
				t.Errorf("manifest requests = %v, want %v", got, want)
			}
		})
	}
}

// A tag counts as there also when its manifest is one the service would not
// return.
func TestExpectedTagOfAManifestThatIsTooLarge(t *testing.T) {
	registry, service := startUploads(t, envContentMaxManifestBytes, "1000")
	manifest := putPlainManifest(registry, testRepo, "one")
	large := registry.putManifest(testRepo, "stable", manifestType, randomBytes(1001))
	assertRefused(t, get(t, service, manifestTarget("stable")), codeRegistryResponseInvalid)
	assertRefused(t, write(t, service, writeTarget("stable", "&expect=absent"), manifest), codeTagExists)
	answer := write(t, service, writeTarget("stable", "&expect=", large), manifest)
	assertWritten(t, answer, manifest, manifestType, "stable")
}

// Of several requests that expect the same, one gets its way. The registry
// keeps the first of them waiting until all others wait for the lock.
func TestOneOfManyWritesWithTheSameExpectation(t *testing.T) {
	const callers = 8
	for _, tagIsThere := range []bool{false, true} {
		t.Run(fmt.Sprint(tagIsThere), func(t *testing.T) {
			registry, service, api := startWrites(t)
			expect, code := "absent", codeTagExists
			if tagIsThere {
				first := putPlainManifest(registry, testRepo, "first")
				expect, code = registry.putManifest(testRepo, "stable", manifestType, []byte(first)), codeTagChanged
			}
			_, release := registry.holdNext(t, http.MethodPut, "/manifests/")
			var all sync.WaitGroup
			answers := make([]serviceAnswer, callers)
			manifests := make([]string, callers)
			for i := range callers {
				manifests[i] = putPlainManifest(registry, testRepo, fmt.Sprint(i))
				all.Go(func() { answers[i] = write(t, service, writeTarget("stable", "&expect=", expect), manifests[i]) })
			}
			waitForUsers(t, &api.tagLocks, testRepo, "stable", callers)
			release()
			all.Wait()
			written := 0
			for i, answer := range answers {
				if answer.status != http.StatusCreated {
					assertRefused(t, answer, code)
					continue
				}
				written++
				if got := registry.tagNames(testRepo, "stable"); got != digestOf([]byte(manifests[i])) {
					t.Errorf("the tag names %s, which is not the manifest of the caller that got 201", got)
				}
			}
			if written != 1 {
				t.Errorf("%d callers got 201", written)
			}
			assertNoLocks(t, &api.tagLocks)
		})
	}
}

// A write without expect waits for one with expect under the same tag, so it
// is not lost. Writes under other tags do not wait.
func TestWritesUnderOneTagAreInOrder(t *testing.T) {
	registry, service, api := startWrites(t)
	first := putPlainManifest(registry, testRepo, "first")
	conditional, plain := putPlainManifest(registry, testRepo, "conditional"), putPlainManifest(registry, testRepo, "plain")
	before := registry.putManifest(testRepo, "stable", manifestType, []byte(first))
	arrived, release := registry.holdNext(t, http.MethodPut, "/manifests/stable")

	answers := make(chan serviceAnswer, 1)
	go func() { answers <- write(t, service, writeTarget("stable", "&expect=", before), conditional) }()
	waitFor(t, arrived)
	plainAnswers := make(chan serviceAnswer, 1)
	go func() { plainAnswers <- write(t, service, writeTarget("stable"), plain) }()
	waitForUsers(t, &api.tagLocks, testRepo, "stable", 2)

	other := putPlainManifest(registry, "example/other", "other")
	assertWritten(t, write(t, service, writeTarget("v2"), plain), plain, manifestType, "v2")
	otherTarget := strings.Replace(writeTarget("stable"), testRepo, "example/other", 1)
	assertWritten(t, write(t, service, otherTarget, other), other, manifestType, "stable")

	want := []string{
		"HEAD example/files/manifests/stable", "PUT example/files/manifests/stable",
		"PUT example/files/manifests/v2", "PUT example/other/manifests/stable",
	}
	if got := registry.manifestRequests(); !slices.Equal(got, want) {
		t.Errorf("manifest requests while the first write is held = %v, want %v", got, want)
	}
	release()
	assertWritten(t, <-answers, conditional, manifestType, "stable")
	assertWritten(t, <-plainAnswers, plain, manifestType, "stable")
	if got := registry.tagNames(testRepo, "stable"); got != digestOf([]byte(plain)) {
		t.Errorf("the tag names %s, not the manifest of the later write", got)
	}
	assertNoLocks(t, &api.tagLocks)
}

func TestWaitForATagHasAnEnd(t *testing.T) {
	for _, expect := range []string{"", "&expect=absent"} {
		t.Run(expect, func(t *testing.T) {
			logs := observeLog(t)
			registry, service, api := startWrites(t, envContentStreamTimeout, "2")
			manifest := putPlainManifest(registry, testRepo, "one")
			unlock, err := api.tagLocks.lock(context.Background(), testRepo, "stable")
			if err != nil {
				t.Fatal(err)
			}
			start := time.Now()
			answer := write(t, service, writeTarget("stable", expect), manifest)
			if took := time.Since(start); took < 2*time.Second || took > longWait {
				t.Errorf("the answer took %v", took)
			}
			assertRefused(t, answer, codeRegistryTimeout)
			assertOnlyFailure(t, logs, codeRegistryTimeout)
			assertNoManifestRequest(t, registry)
			if got := len(registry.recorded()); got != 2 {
				t.Errorf("%d requests at the registry, want the lookups of two files", got)
			}
			if got := api.tagLocks.usersOf(testRepo, "stable"); got != 1 {
				t.Errorf("%d users of the lock", got)
			}
			unlock()
			assertNoLocks(t, &api.tagLocks)
		})
	}
}

func TestWriteGoesOnWhenTheTagIsFree(t *testing.T) {
	registry, service, api := startWrites(t)
	manifest := putPlainManifest(registry, testRepo, "one")
	unlock, err := api.tagLocks.lock(context.Background(), testRepo, "stable")
	if err != nil {
		t.Fatal(err)
	}
	answers := make(chan serviceAnswer, 1)
	go func() { answers <- write(t, service, writeTarget("stable"), manifest) }()
	waitForUsers(t, &api.tagLocks, testRepo, "stable", 2)
	unlock()
	assertWritten(t, <-answers, manifest, manifestType, "stable")
	assertNoLocks(t, &api.tagLocks)
}

func TestTagLock(t *testing.T) {
	t.Run("one holder at a time", func(t *testing.T) {
		var locks tagLocks
		var all sync.WaitGroup
		count := map[string]*int{"v1": new(int), "v2": new(int)}
		for i := range 40 {
			tag := []string{"v1", "v2"}[i%2]
			all.Go(func() {
				for range 100 {
					unlock, err := locks.lock(context.Background(), testRepo, tag)
					if err != nil {
						t.Error(err)
						return
					}
					*count[tag]++ // the race detector sees two holders
					unlock()
				}
			})
		}
		all.Wait()
		if *count["v1"] != 2000 || *count["v2"] != 2000 {
			t.Errorf("counts = %d and %d", *count["v1"], *count["v2"])
		}
		assertNoLocks(t, &locks)
	})
	t.Run("let go by a panic", func(t *testing.T) {
		var locks tagLocks
		func() {
			defer func() { recover() }()
			unlock, _ := locks.lock(context.Background(), testRepo, "v1")
			defer unlock()
			panic("a test")
		}()
		assertNoLocks(t, &locks)
		unlock, err := locks.lock(context.Background(), testRepo, "v1")
		if err != nil {
			t.Fatal(err)
		}
		unlock()
	})
	t.Run("a wait that is given up", func(t *testing.T) {
		var locks tagLocks
		unlock, _ := locks.lock(context.Background(), testRepo, "v1")
		ctx, cancel := context.WithCancel(context.Background())
		cancel()
		if _, err := locks.lock(ctx, testRepo, "v1"); !errors.Is(err, context.Canceled) {
			t.Errorf("error = %v", err)
		}
		if got := locks.usersOf(testRepo, "v1"); got != 1 {
			t.Errorf("%d users", got)
		}
		unlock()
		assertNoLocks(t, &locks)
	})
}

func TestManifestOfFilesThatAreNotStored(t *testing.T) {
	config, layer, missing := []byte(`{"a":1}`), []byte("some data"), []byte("other data")
	for _, c := range []struct {
		name, config, layers, detail string
		code                         apiErrorCode
	}{
		{"a layer that is not stored", descriptorOf(configType, config), descriptorOf(dataType, layer) + "," + descriptorOf(dataType, missing),
			digestOf(missing), codeBlobUnknown},
		{"a config that is not stored", descriptorOf(configType, missing), descriptorOf(dataType, layer), digestOf(missing), codeBlobUnknown},
		{"a layer of another size", descriptorOf(configType, config), descriptor(dataType, digestOf(layer), len(layer)+1),
			"layers[0].size", codeInvalidManifest},
		{"a config of size zero", descriptor(configType, digestOf(config), 0), descriptorOf(dataType, layer),
			"config.size", codeInvalidManifest},
		{"one layer with two sizes", descriptorOf(configType, config),
			descriptorOf(dataType, layer) + "," + descriptor(dataType, digestOf(layer), len(layer)-1), "layers[1].size", codeInvalidManifest},
	} {
		t.Run(c.name, func(t *testing.T) {
			logs := observeLog(t)
			registry, service := startUploads(t)
			registry.putFile(testRepo, config)
			registry.putFile(testRepo, layer)
			registry.putFile("example/other", missing)
			assertRefusedWith(t, write(t, service, writeTarget("v1"), imageManifest(c.config, c.layers)), c.code, c.detail)
			assertOnlyFailure(t, logs, c.code)
			assertNoManifestRequest(t, registry)
		})
	}
}

func TestEachFileIsLookedUpOnce(t *testing.T) {
	registry, service := startUploads(t)
	content := []byte("some data")
	registry.putFile(testRepo, content)
	manifest := imageManifest(descriptorOf(configType, content), strings.Repeat(descriptorOf(dataType, content)+",", 4)+descriptorOf(notesType, content))
	assertWritten(t, write(t, service, writeTarget("v1"), manifest), manifest, manifestType, "v1")
	want := []string{"HEAD /v2/example/files/blobs/" + digestOf(content), "PUT /v2/example/files/manifests/v1"}
	var got []string
	for _, request := range registry.recorded() {
		got = append(got, request.method+" "+request.path)
	}
	if !slices.Equal(got, want) {
		t.Errorf("requests = %v, want %v", got, want)
	}
}

// putManyFiles stores files and returns a manifest that names them.
func putManyFiles(registry *memoryRegistry, count int) string {
	var layers []string
	for i := range count {
		content := fmt.Appendf(nil, "file %d", i)
		registry.putFile(testRepo, content)
		layers = append(layers, descriptorOf(dataType, content))
	}
	return imageManifest(layers[0], strings.Join(layers[1:], ","))
}

func TestLookupsAtOneTimeAreLimited(t *testing.T) {
	registry, service := startUploads(t)
	manifest := putManyFiles(registry, 3*maxFileLookups)
	var mu sync.Mutex
	now, most := 0, 0
	full := make(chan struct{})
	for range 3 * maxFileLookups {
		registry.addRule(&registryRule{method: http.MethodHead, pathPart: "/blobs/", goOn: true, handle: func(_ http.ResponseWriter, req *http.Request) {
			mu.Lock()
			now++
			most = max(most, now)
			if now == maxFileLookups {
				select {
				case <-full:
				default:
					close(full)
				}
			}
			mu.Unlock()
			select {
			case <-full:
			case <-req.Context().Done():
			}
			time.Sleep(10 * time.Millisecond) // for one too many to arrive
			mu.Lock()
			now--
			mu.Unlock()
		}})
	}
	assertWritten(t, write(t, service, writeTarget("v1"), manifest), manifest, manifestType, "v1")
	if left := registry.rulesLeft(); left != 0 {
		t.Errorf("%d files were not looked up", left)
	}
	if most != maxFileLookups {
		t.Errorf("%d lookups at one time, want %d", most, maxFileLookups)
	}
}

func TestManifestsThatAreRefusedWithoutTheRegistry(t *testing.T) {
	registry, service := startUploads(t, envContentMaxBlobBytes, "1000")
	config, layer := []byte(`{"a":1}`), []byte("some data")
	good, goodLayer := descriptorOf(configType, config), descriptorOf(dataType, layer)
	digest := digestOf(layer)
	annotated := func(value string) string {
		return member("annotations", `{"org.example.note":"a word","io.deis.oras.content.unpack":`+value+`}`)
	}
	harmless := member("annotations", `{"org.example.note":"a word"}`)
	type refusal struct{ name, mediaType, manifest, detail string }
	image := func(name, manifest, detail string) refusal { return refusal{name, manifestType, manifest, detail} }
	index := func(name, manifest, detail string) refusal { return refusal{name, indexType, manifest, detail} }
	withLayer := func(more ...string) string { return imageManifest(good, descriptorOf(dataType, layer, more...)) }

	cases := []refusal{
		image("no body", "", "body"),
		image("not JSON", "some text", "body"),
		image("cut", withLayer()[:100], "body"),
		image("an array", "["+withLayer()+"]", "body"),
		image("two objects", withLayer()+withLayer(), "body"),
		image("null", "null", "schemaVersion"),
		image("version 1", strings.Replace(withLayer(), `"schemaVersion":2`, `"schemaVersion":1`, 1), "schemaVersion"),
		image("version as text", strings.Replace(withLayer(), `"schemaVersion":2`, `"schemaVersion":"2"`, 1), "schemaVersion"),
		image("no version", strings.Replace(withLayer(), `"schemaVersion":2,`, "", 1), "schemaVersion"),
		image("no media type", strings.Replace(withLayer(), `"mediaType":"`+manifestType+`",`, "", 1), "mediaType"),
		image("the media type of an index", strings.Replace(withLayer(), manifestType, indexType, 1), "mediaType"),
		index("the media type of an image", strings.Replace(indexManifest(goodLayer), indexType, manifestType, 1), "mediaType"),
		image("artifact type", imageManifest(good, goodLayer, member("artifactType", `"no type"`)), "artifactType"),
		index("artifact type of an index", indexManifest(goodLayer, member("artifactType", `"no type"`)), "artifactType"),
		image("no config", strings.Replace(withLayer(), `"config":`+good+`,`, "", 1), "config"),
		image("config is null", imageManifest("null", goodLayer), "config"),
		image("config is an array", imageManifest("[]", goodLayer), "config"),
		image("no layers", strings.Replace(withLayer(), `,"layers":[`+goodLayer+`]`, "", 1), "layers"),
		image("layers is an object", strings.Replace(withLayer(), "["+goodLayer+"]", goodLayer, 1), "layers"),
		image("layers is null", strings.Replace(withLayer(), "["+goodLayer+"]", "null", 1), "layers"),
		index("no manifests", fmt.Sprintf(`{"schemaVersion":2,"mediaType":"%s"}`, indexType), "manifests"),
		image("subject", imageManifest(good, goodLayer, member("subject", goodLayer)), "subject"),
		image("Subject", imageManifest(good, goodLayer, member("Subject", goodLayer)), "subject"),
		index("subject of an index", indexManifest(goodLayer, member("subject", goodLayer)), "subject"),
		image("urls", withLayer(member("urls", `["http://`+closedAddress+`/file"]`)), "layers[0].urls"),
		image("URLS", withLayer(member("URLS", `["http://`+closedAddress+`/file"]`)), "layers[0].urls"),
		image("no url in urls", withLayer(member("urls", `[]`)), "layers[0].urls"),
		index("urls in an index", indexManifest(goodLayer+","+descriptorOf(dataType, layer, member("urls", `["http://`+closedAddress+`"]`))), "manifests[1].urls"),
		image("no digest", imageManifest(good, `{"mediaType":"`+dataType+`","size":9}`), "layers[0].digest"),
		image("digest in upper case", imageManifest(good, descriptor(dataType, "sha256:"+strings.ToUpper(digest[7:]), 9)), "layers[0].digest"),
		image("another algorithm", imageManifest(good, descriptor(dataType, "sha512:"+strings.Repeat("0", 128), 9)), "layers[0].digest"),
		image("digest of the config", imageManifest(descriptor(configType, "sha256:0", 9), goodLayer), "config.digest"),
		index("digest in an index", indexManifest(descriptor(manifestType, "sha256:0", 9)), "manifests[0].digest"),
		image("no media type of a layer", imageManifest(good, fmt.Sprintf(`{"digest":"%s","size":9}`, digest)), "layers[0].mediaType"),
		image("media type with a space", imageManifest(good, descriptor("text/plain x", digest, 9)), "layers[0].mediaType"),
		image("media type with a line break", imageManifest(good, descriptor(`text/plain\n`, digest, 9)), "layers[0].mediaType"),
		image("negative size", imageManifest(good, descriptor(dataType, digest, -1)), "layers[0].size"),
		image("size above the limit", imageManifest(good, descriptor(dataType, digest, 1001)), "layers[0].size"),
		index("size in an index", indexManifest(descriptor(manifestType, digest, 1001)), "manifests[0].size"),
		image("size as text", imageManifest(good, strings.Replace(goodLayer, `"size":9`, `"size":"9"`, 1)), "layers.size"),
		image("annotation is a number", withLayer(member("annotations", `{"a":1}`)), "layers.annotations"),
		image("annotation of the manifest is a number", imageManifest(good, goodLayer, member("annotations", `{"a":1}`)), "annotations"),
		image("too many layers", imageManifest(good, strings.Repeat(goodLayer+",", maxDescriptors-1)+goodLayer), "layers"),
		index("too many entries", indexManifest(strings.Repeat(goodLayer+",", maxDescriptors)+goodLayer), "manifests"),

		image("unpack in the second annotations", withLayer(harmless, annotated(`"true"`)), "layers[0].annotations"),
		image("unpack in the first annotations", withLayer(annotated(`"true"`), harmless), "layers[0].annotations"),
		image("unpack in ANNOTATIONS", withLayer(strings.Replace(annotated(`"true"`), "annotations", "ANNOTATIONS", 1)), "layers[0].annotations"),
		image("unpack in Layers", strings.Replace(withLayer(annotated(`"true"`)), `"layers"`, `"Layers"`, 1), "layers[0].annotations"),
	}
	for _, value := range []string{`"true"`, `"false"`, `""`, `null`} {
		cases = append(cases,
			image("unpack in a layer: "+value, imageManifest(good, goodLayer+","+descriptorOf(dataType, layer, annotated(value))), "layers[1].annotations"),
			image("unpack in the config: "+value, imageManifest(descriptorOf(configType, config, annotated(value)), goodLayer), "config.annotations"),
			index("unpack in an entry: "+value, indexManifest(descriptorOf(dataType, layer, annotated(value))), "manifests[0].annotations"))
	}
	for _, mediaType := range followedManifestTypes {
		cases = append(cases,
			image("layer is "+mediaType, imageManifest(good, descriptorOf(mediaType, layer)), "layers[0].mediaType"),
			image("config is "+mediaType, imageManifest(descriptorOf(mediaType, config), goodLayer), "config.mediaType"))
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			answer := send(t, service, http.MethodPut, writeTarget("v1"), c.mediaType, strings.NewReader(c.manifest))
			assertRefusedWith(t, answer, codeInvalidManifest, c.detail)
			assertNothingAsked(t, registry)
		})
	}
}

// followedManifestTypes are spelled out here, so that a change of the list in
// the service is seen.
var followedManifestTypes = []string{
	"application/vnd.oci.image.manifest.v1+json",
	"application/vnd.oci.image.index.v1+json",
	"application/vnd.docker.distribution.manifest.v2+json",
	"application/vnd.docker.distribution.manifest.list.v2+json",
	"application/vnd.oci.artifact.manifest.v1+json",
}

func TestManifestsThatAreAccepted(t *testing.T) {
	registry, service := startUploads(t, envContentMaxBlobBytes, "9")
	config, layer := []byte(`{"a":1}`), []byte("some data") // 9 bytes, the most
	registry.putFile(testRepo, config)
	registry.putFile(testRepo, layer)
	registry.putFile(testRepo, nil)
	good, goodLayer := descriptorOf(configType, config), descriptorOf(dataType, layer)
	for _, c := range []struct{ name, manifest string }{
		{"a title", imageManifest(good, descriptorOf(dataType, layer, title("data.tar.gz")))},
		{"subject is null", imageManifest(good, goodLayer, member("subject", "null"))},
		{"annotations are null", imageManifest(good, goodLayer, member("annotations", "null"))},
		{"no layer", imageManifest(good, "")},
		{"an empty file", imageManifest(good, descriptorOf(dataType, nil))},
		{"an empty file without its size", imageManifest(good, fmt.Sprintf(`{"mediaType":"%s","digest":"%s"}`, dataType, digestOf(nil)))},
		{"as many descriptors as allowed", imageManifest(good, strings.Repeat(goodLayer+",", maxDescriptors-2)+goodLayer)},
	} {
		t.Run(c.name, func(t *testing.T) {
			assertWritten(t, write(t, service, writeTarget("v1"), c.manifest), c.manifest, manifestType, "v1")
		})
	}
}

// An index is stored when the registry has each manifest it names, and each
// of them is asked for once.
func TestIndexOfStoredManifestsIsStored(t *testing.T) {
	type built struct {
		index   string
		digests []string // of the manifests it names, each once
	}
	for _, c := range []struct {
		name  string
		build func(*memoryRegistry) built
	}{
		{"an image manifest and an index", func(registry *memoryRegistry) built {
			stored := putManifests(registry, testRepo, 1)
			inner := []byte(indexManifest(entriesOf(stored...)))
			registry.putManifest(testRepo, "inner", indexType, inner)
			return built{indexManifest(entriesOf(stored...)+","+descriptorOf(indexType, inner), member("artifactType", `"`+configType+`"`)),
				[]string{digestOf(stored[0]), digestOf(inner)}}
		}},
		{"entries of all manifest types", func(registry *memoryRegistry) built {
			var entries, digests []string
			for i, mediaType := range followedManifestTypes {
				body := []byte(mediaType)
				registry.putManifest(testRepo, fmt.Sprintf("type-%d", i), mediaType, body)
				entries = append(entries, descriptorOf(mediaType, body))
				digests = append(digests, digestOf(body))
			}
			return built{indexManifest(strings.Join(entries, ",")), digests}
		}},
		{"no entry", func(*memoryRegistry) built { return built{indexManifest(""), nil} }},
		{"as many entries as allowed", func(registry *memoryRegistry) built {
			stored := putManifests(registry, testRepo, 1)
			entry := entriesOf(stored...)
			return built{indexManifest(strings.Repeat(entry+",", maxDescriptors-1) + entry), []string{digestOf(stored[0])}}
		}},
		{"one manifest twice", func(registry *memoryRegistry) built {
			stored := putManifests(registry, testRepo, 1)
			return built{indexManifest(entriesOf(stored...) + "," + descriptorOf(manifestType, stored[0], title("again"))), []string{digestOf(stored[0])}}
		}},
	} {
		t.Run(c.name, func(t *testing.T) {
			registry, service := startUploads(t)
			made := c.build(registry)
			assertWritten(t, writeIndex(t, service, writeTarget("v1"), made.index), made.index, indexType, "v1")
			var want []string
			for _, digest := range made.digests {
				want = append(want, lookupOf(digest))
			}
			slices.Sort(want)
			got := registry.manifestRequests()
			if len(got) != len(registry.recorded()) || len(got) == 0 || got[len(got)-1] != "PUT "+testRepo+"/manifests/v1" {
				t.Fatalf("requests = %v, want lookups of manifests and then the write", registry.recorded())
			}
			lookups := slices.Sorted(slices.Values(got[:len(got)-1]))
			if !slices.Equal(lookups, want) {
				t.Errorf("lookups = %v, want %v", lookups, want)
			}
			assertContent(t, get(t, service, manifestTarget("v1")), indexType, []byte(made.index))
		})
	}
}

func TestIndexOfManifestsThatAreNotStored(t *testing.T) {
	missing := []byte(imageManifest(descriptorOf(configType, []byte(`{"a":1}`)), "", title("not stored")))
	elsewhere := []byte(imageManifest(descriptorOf(configType, []byte(`{"a":1}`)), "", title("in another repository")))
	file := []byte("some data")
	for _, c := range []struct {
		name    string
		entries func(stored [][]byte) string
		detail  func(stored [][]byte) string
		code    apiErrorCode
	}{
		{"the only entry", func([][]byte) string { return entriesOf(missing) },
			func([][]byte) string { return digestOf(missing) }, codeManifestUnknown},
		{"the third of five", func(s [][]byte) string { return entriesOf(s[0], s[1], missing, s[2], s[3]) },
			func([][]byte) string { return digestOf(missing) }, codeManifestUnknown},
		{"an index", func([][]byte) string { return descriptorOf(indexType, missing) },
			func([][]byte) string { return digestOf(missing) }, codeManifestUnknown},
		{"a manifest of another repository", func([][]byte) string { return entriesOf(elsewhere) },
			func([][]byte) string { return digestOf(elsewhere) }, codeManifestUnknown},
		{"a file", func([][]byte) string { return entriesOf(file) },
			func([][]byte) string { return digestOf(file) }, codeManifestUnknown},
		{"another size", func(s [][]byte) string {
			return entriesOf(s[0]) + "," + descriptor(manifestType, digestOf(s[1]), len(s[1])+1)
		},
			func([][]byte) string { return "manifests[1].size" }, codeInvalidManifest},
		{"another media type", func(s [][]byte) string { return descriptorOf(indexType, s[0]) },
			func([][]byte) string { return "manifests[0].mediaType" }, codeInvalidManifest},
		{"another media type and another size", func(s [][]byte) string {
			return descriptor(indexType, digestOf(s[0]), len(s[0])+1)
		},
			func([][]byte) string { return "manifests[0].mediaType" }, codeInvalidManifest},
		{"one manifest with two sizes", func(s [][]byte) string {
			return entriesOf(s[0]) + "," + descriptor(manifestType, digestOf(s[0]), len(s[0])-1)
		},
			func([][]byte) string { return "manifests[1].size" }, codeInvalidManifest},
		{"one manifest with two media types", func(s [][]byte) string { return entriesOf(s[0]) + "," + descriptorOf(dataType, s[0]) },
			func([][]byte) string { return "manifests[1].mediaType" }, codeInvalidManifest},
	} {
		t.Run(c.name, func(t *testing.T) {
			logs := observeLog(t)
			registry, service := startUploads(t)
			stored := putManifests(registry, testRepo, 4)
			registry.putManifest("example/other", "v1", manifestType, elsewhere)
			registry.putFile(testRepo, file)
			answer := writeIndex(t, service, writeTarget("v1"), indexManifest(c.entries(stored)))
			assertRefusedWith(t, answer, c.code, c.detail(stored))
			assertOnlyFailure(t, logs, c.code)
			assertNothingWritten(t, registry, "v1")
		})
	}
}

// The limit on lookups at one time holds for an index as it does for the files
// of an image manifest.
func TestIndexLookupsAtOneTimeAreLimited(t *testing.T) {
	registry, service := startUploads(t)
	const count = 3 * maxFileLookups
	index := indexManifest(entriesOf(putManifests(registry, testRepo, count)...))
	var now, most atomic.Int64
	full := make(chan struct{})
	for range count {
		registry.addRule(&registryRule{method: http.MethodHead, pathPart: "/manifests/", goOn: true, handle: func(_ http.ResponseWriter, req *http.Request) {
			mine := now.Add(1)
			for seen := most.Load(); mine > seen && !most.CompareAndSwap(seen, mine); seen = most.Load() {
			}
			if mine == maxFileLookups {
				select {
				case <-full:
				default:
					close(full)
				}
			}
			select {
			case <-full:
			case <-req.Context().Done():
			}
			time.Sleep(10 * time.Millisecond) // for one too many to arrive
			now.Add(-1)
		}})
	}
	assertWritten(t, writeIndex(t, service, writeTarget("v1"), index), index, indexType, "v1")
	if left := registry.rulesLeft(); left != 0 {
		t.Errorf("%d manifests were not looked up", left)
	}
	if got := most.Load(); got != maxFileLookups {
		t.Errorf("%d lookups at one time, want %d", got, maxFileLookups)
	}
}

// When several manifests are not stored, the answer names one of them.
func TestIndexOfSeveralManifestsThatAreNotStored(t *testing.T) {
	logs := observeLog(t)
	registry, service := startUploads(t)
	stored := putManifests(registry, testRepo, 2)
	missing := [][]byte{[]byte("not stored 1"), []byte("not stored 2"), []byte("not stored 3")}
	index := indexManifest(entriesOf(stored[0], missing[0], missing[1], stored[1], missing[2]))
	answer := writeIndex(t, service, writeTarget("v1"), index)
	named := slices.IndexFunc(missing, func(body []byte) bool { return strings.Contains(string(answer.body), digestOf(body)) })
	if named < 0 {
		t.Fatalf("the answer names none of the missing manifests: %s", answer.body)
	}
	assertRefusedWith(t, answer, codeManifestUnknown, digestOf(missing[named]))
	assertOnlyFailure(t, logs, codeManifestUnknown)
	assertNothingWritten(t, registry, "v1")
}

// The manifests are looked up before the tag is, whatever the caller expects
// of the tag, and a refusal leaves the tag as it was.
func TestRefusedIndexLeavesTheTagAsItWas(t *testing.T) {
	for _, c := range []struct {
		name   string
		expect func(before string) string
	}{
		{"nothing expected", func(string) string { return "" }},
		{"no tag expected", func(string) string { return "&expect=absent" }},
		{"the tag expected as it is", func(before string) string { return "&expect=" + before }},
	} {
		t.Run(c.name, func(t *testing.T) {
			registry, service := startUploads(t)
			before := registry.putManifest(testRepo, "v1", manifestType, putManifests(registry, testRepo, 1)[0])
			missing := []byte("not stored")
			answer := writeIndex(t, service, writeTarget("v1")+c.expect(before), indexManifest(entriesOf(missing)))
			assertRefusedWith(t, answer, codeManifestUnknown, digestOf(missing))
			if got, want := registry.manifestRequests(), []string{lookupOf(digestOf(missing))}; !slices.Equal(got, want) {
				t.Errorf("requests = %v, want %v", got, want)
			}
			if got := registry.tagNames(testRepo, "v1"); got != before {
				t.Errorf("the tag names %s, want %s", got, before)
			}
		})
	}
}

// An entry may be as large as the largest manifest the service reads, and not
// one byte larger.
func TestLargestEntryOfAnIndex(t *testing.T) {
	const limit = 1000
	for _, c := range []struct {
		name string
		size int
		code apiErrorCode // empty when the index is stored
	}{
		{"at the limit", limit, ""},
		{"one byte above the limit", limit + 1, codeRegistryResponseInvalid},
	} {
		t.Run(c.name, func(t *testing.T) {
			registry, service := startUploads(t, envContentMaxManifestBytes, strconv.Itoa(limit))
			entry := []byte(strings.Repeat("x", c.size))
			registry.putManifest(testRepo, "entry", manifestType, entry)
			index := indexManifest(entriesOf(entry))
			answer := writeIndex(t, service, writeTarget("v1"), index)
			if c.code == "" {
				assertWritten(t, answer, index, indexType, "v1")
				return
			}
			assertRefusedWith(t, answer, c.code, "")
			assertNothingWritten(t, registry, "v1")
		})
	}
}

// What an entry names is not read: an index inside an index is looked up, and
// its own entries are not.
func TestEntryOfAnIndexIsNotFollowed(t *testing.T) {
	registry, service := startUploads(t)
	inner := []byte(indexManifest(entriesOf([]byte("not stored"))))
	registry.putManifest(testRepo, "inner", indexType, inner)
	index := indexManifest(descriptorOf(indexType, inner))
	assertWritten(t, writeIndex(t, service, writeTarget("v1"), index), index, indexType, "v1")
	want := []string{lookupOf(digestOf(inner)), "PUT " + testRepo + "/manifests/v1"}
	if got := registry.manifestRequests(); !slices.Equal(got, want) || len(got) != len(registry.recorded()) {
		t.Errorf("requests = %v, want %v", registry.recorded(), want)
	}
}

// A lookup that the registry does not answer with yes or no is not a manifest
// that is not stored.
func TestIndexLookupThatTheRegistryRefuses(t *testing.T) {
	noMediaType := func(w http.ResponseWriter, _ *http.Request) {
		w.Header().Set("Content-Length", "10")
		w.WriteHeader(http.StatusOK)
	}
	// A manifest that is stored and is larger than the largest manifest the
	// service reads: the answer of a read of that manifest.
	aboveTheLimit := func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", manifestType)
		w.Header().Set("Docker-Content-Digest", r.URL.Path[strings.LastIndex(r.URL.Path, "/")+1:])
		w.Header().Set("Content-Length", "4194305")
		w.WriteHeader(http.StatusOK)
	}
	for _, c := range []struct {
		name   string
		tries  int // the library tries some requests again
		handle http.HandlerFunc
		code   apiErrorCode
	}{
		{"400", 1, answerThen(400), codeRegistryRefused},
		{"401", 1, answerThen(401), codeRegistryDenied},
		{"403", 1, answerThen(403), codeRegistryDenied},
		{"405", 1, answerThen(405), codeRegistryUnsupported},
		{"413", 1, answerThen(413), codeRegistryRefused},
		{"429", 6, answerThen(429), codeRegistryBusy},
		{"500", 6, answerThen(500), codeRegistryUnavailable},
		{"hangs up", 6, hangUp, codeRegistryUnavailable},
		{"no media type", 1, noMediaType, codeRegistryResponseInvalid},
		{"stored and above the limit for a manifest", 1, aboveTheLimit, codeRegistryResponseInvalid},
	} {
		t.Run(c.name, func(t *testing.T) {
			logs := observeLog(t)
			registry, service := startUploads(t)
			stored := putManifests(registry, testRepo, 3)
			for range c.tries {
				registry.addRule(&registryRule{method: http.MethodHead, pathPart: digestOf(stored[1]), handle: c.handle})
			}
			answer := writeIndex(t, service, writeTarget("v1"), indexManifest(entriesOf(stored...)))
			assertRefusedWith(t, answer, c.code, "")
			assertOnlyFailure(t, logs, c.code)
			assertNothingWritten(t, registry, "v1")
		})
	}
}

const tokenPath = "/token"

// askForAToken makes the registry answer the next lookup of the manifest with
// a request for a token, and names a path of its own as the place that gives
// one. handle answers there, tries times.
func askForAToken(registry *memoryRegistry, digest string, tries int, handle http.HandlerFunc) {
	challenge := fmt.Sprintf(`Bearer realm="http://%s%s",service="example"`, registry.host, tokenPath)
	registry.addRule(&registryRule{method: http.MethodHead, pathPart: digest, handle: answerThen(401, "Www-Authenticate", challenge)})
	for range tries {
		registry.addRule(&registryRule{method: http.MethodGet, pathPart: tokenPath, handle: handle})
	}
}

func giveToken(w http.ResponseWriter, _ *http.Request) {
	w.Header().Set("Content-Type", "application/json")
	io.WriteString(w, `{"token":"example-token"}`)
}

// tokenRequests counts the requests for a token, and fails on a request that
// is neither that nor a lookup.
func tokenRequests(t *testing.T, registry *memoryRegistry) int {
	t.Helper()
	count := 0
	for _, request := range registry.recorded() {
		switch {
		case request.method == http.MethodGet && request.path == tokenPath:
			count++
		case request.method != http.MethodHead:
			t.Errorf("a request that is neither a lookup nor for a token: %s %s", request.method, request.path)
		}
	}
	return count
}

// When the registry wants a token and the place that gives tokens does not
// give one, the registry was not asked about the manifest. Whatever status
// that place answers with, the manifest is not reported as not stored, and
// the code never speaks about what the caller sent.
func TestIndexLookupWithoutAToken(t *testing.T) {
	withCode := func(status int, code string) http.HandlerFunc {
		return func(w http.ResponseWriter, _ *http.Request) { registryFailure(w, status, code) }
	}
	for _, c := range []struct {
		name   string
		tries  int    // the library tries some requests again
		limit  string // the registry limit in seconds, empty for the default
		handle http.HandlerFunc
		code   apiErrorCode
	}{
		{"404", 1, "", answerThen(404), codeRegistryUnavailable},
		{"404 with the code of a missing manifest", 1, "", withCode(404, errcode.ErrorCodeManifestUnknown), codeRegistryUnavailable},
		{"400", 1, "", answerThen(400), codeRegistryRefused},
		{"400 with the code of a missing file", 1, "", withCode(400, errcode.ErrorCodeBlobUnknown), codeRegistryRefused},
		{"400 with the code of a wrong digest", 1, "", withCode(400, errcode.ErrorCodeDigestInvalid), codeRegistryRefused},
		{"403", 1, "", answerThen(403), codeRegistryDenied},
		{"413", 1, "", answerThen(413), codeRegistryRefused},
		{"429", 6, "", answerThen(429), codeRegistryBusy},
		{"500", 6, "", answerThen(500), codeRegistryUnavailable},
		{"no answer", 1, "1", func(_ http.ResponseWriter, req *http.Request) { <-req.Context().Done() }, codeRegistryTimeout},
	} {
		t.Run(c.name, func(t *testing.T) {
			logs := observeLog(t)
			var settings []string
			if c.limit != "" {
				settings = []string{envContentRegistryTimeout, c.limit}
			}
			registry, service := startUploads(t, settings...)
			stored := putManifests(registry, testRepo, 3)
			askForAToken(registry, digestOf(stored[1]), c.tries, c.handle)
			answer := writeIndex(t, service, writeTarget("v1"), indexManifest(entriesOf(stored...)))
			assertRefusedWith(t, answer, c.code, "")
			assertOnlyFailure(t, logs, c.code)
			if got := tokenRequests(t, registry); got != c.tries {
				t.Errorf("%d requests for a token, want %d", got, c.tries)
			}
			if got := registry.tagNames(testRepo, "v1"); got != "" {
				t.Errorf("the tag names %s", got)
			}
		})
	}
}

// With a token the lookup is made again, and its answer counts: a stored
// manifest is found, and one that is not stored is reported with its digest.
func TestIndexLookupWithAToken(t *testing.T) {
	t.Run("stored", func(t *testing.T) {
		registry, service := startUploads(t)
		stored := putManifests(registry, testRepo, 3)
		askForAToken(registry, digestOf(stored[1]), 1, giveToken)
		index := indexManifest(entriesOf(stored...))
		assertWritten(t, writeIndex(t, service, writeTarget("v1"), index), index, indexType, "v1")
	})
	t.Run("not stored", func(t *testing.T) {
		logs := observeLog(t)
		registry, service := startUploads(t)
		stored := putManifests(registry, testRepo, 2)
		missing := []byte("not stored")
		askForAToken(registry, digestOf(missing), 1, giveToken)
		answer := writeIndex(t, service, writeTarget("v1"), indexManifest(entriesOf(stored[0], missing, stored[1])))
		assertRefusedWith(t, answer, codeManifestUnknown, digestOf(missing))
		assertOnlyFailure(t, logs, codeManifestUnknown)
		if got := tokenRequests(t, registry); got != 1 {
			t.Errorf("%d requests for a token, want 1", got)
		}
		if got := registry.tagNames(testRepo, "v1"); got != "" {
			t.Errorf("the tag names %s", got)
		}
	})
}

// A lookup that gave neither a yes nor a no is answered with a code that
// speaks about the registry or about the call, whatever the lookup made of it.
func TestFailedLookupCode(t *testing.T) {
	kept := []apiErrorCode{
		codeRegistryDenied, codeRegistryRefused, codeRegistryUnsupported, codeRegistryBusy, codeRegistryUnavailable,
		codeRegistryTimeout, codeRegistryResponseInvalid, codeClientClosed, codeInternal,
	}
	for code := range apiErrors {
		got := failedLookupCode(code)
		if !slices.Contains(kept, got) {
			t.Errorf("%s becomes %s, which speaks about the request", code, got)
		}
		if slices.Contains(kept, code) && got != code {
			t.Errorf("%s becomes %s, want it kept", code, got)
		}
	}
	if got := failedLookupCode(codeNotFound); got != codeRegistryUnavailable {
		t.Errorf("not_found becomes %s", got)
	}
}

func TestTimeLimitsOfAnIndexLookup(t *testing.T) {
	for _, c := range []struct {
		name, registry, stream string
		atLeast                time.Duration
	}{
		{"registry limit", "1", "60", time.Second},
		{"limit of the call", "30", "2", 2 * time.Second},
	} {
		t.Run(c.name, func(t *testing.T) {
			logs := observeLog(t)
			registry, service := startUploads(t, envContentRegistryTimeout, c.registry, envContentStreamTimeout, c.stream)
			stored := putManifests(registry, testRepo, 2)
			registry.holdNext(t, http.MethodHead, digestOf(stored[1]))
			start := time.Now()
			answer := writeIndex(t, service, writeTarget("v1"), indexManifest(entriesOf(stored...)))
			if took := time.Since(start); took < c.atLeast || took > longWait {
				t.Errorf("the answer took %v", took)
			}
			assertRefused(t, answer, codeRegistryTimeout)
			assertOnlyFailure(t, logs, codeRegistryTimeout)
			assertNothingWritten(t, registry, "v1")
		})
	}
}

// The first failure is the answer for an index too, and ends the lookups that
// have none yet.
func TestMissingManifestBesideALookupWithoutAnAnswer(t *testing.T) {
	logs := observeLog(t)
	registry, service := startUploads(t)
	stored := putManifests(registry, testRepo, 1)
	missing := []byte("not stored")
	arrived, _ := registry.holdNext(t, http.MethodHead, digestOf(stored[0]))
	registry.addRule(&registryRule{method: http.MethodHead, pathPart: digestOf(missing), goOn: true, handle: func(http.ResponseWriter, *http.Request) {
		<-arrived
	}})
	start := time.Now()
	answer := writeIndex(t, service, writeTarget("v1"), indexManifest(entriesOf(stored[0], missing)))
	if took := time.Since(start); took > longWait {
		t.Errorf("the answer took %v", took)
	}
	assertRefusedWith(t, answer, codeManifestUnknown, digestOf(missing))
	assertOnlyFailure(t, logs, codeManifestUnknown)
	assertNothingWritten(t, registry, "v1")
}

func TestCallerThatLeavesAnIndexLookup(t *testing.T) {
	logs := observeLog(t)
	registry, service, api := startWrites(t)
	stored := putManifests(registry, testRepo, 1)
	index := indexManifest(entriesOf(stored...))
	arrived, _ := registry.holdNext(t, http.MethodHead, digestOf(stored[0]))
	conn := openRequest(t, service, fmt.Sprintf("PUT %s HTTP/1.1\r\nHost: service\r\nContent-Type: %s\r\nContent-Length: %d",
		writeTarget("v1"), indexType, len(index)))
	reader := bufio.NewReader(conn)
	io.WriteString(conn, index)
	waitFor(t, arrived)
	conn.CloseWrite()
	assertRefused(t, readAnswer(t, reader), codeClientClosed)
	assertOnlyFailure(t, logs, codeClientClosed)
	assertNoLocks(t, &api.tagLocks)
	assertNothingWritten(t, registry, "v1")
	assertWritten(t, writeIndex(t, service, writeTarget("v1"), index), index, indexType, "v1")
}

func TestManifestWritesThatAreRefusedByTheirHead(t *testing.T) {
	digest := digestOf(nil)
	const repo = "/v1/manifest?repo=example/files"
	good := writeTarget("v1")
	length := "\r\nContent-Length: 1000"
	oci := "\r\nContent-Type: " + manifestType
	for _, c := range []struct {
		name, target, headers string
		code                  apiErrorCode
		detail                string
	}{
		{"no repository", "/v1/manifest?tag=v1", oci + length, codeInvalidRepo, "repo"},
		{"a bad repository", "/v1/manifest?repo=Example&tag=v1", oci + length, codeInvalidRepo, "repo"},
		{"no tag", repo, oci + length, codeInvalidTag, "tag"},
		{"an empty tag", repo + "&tag=", oci + length, codeInvalidTag, "tag"},
		{"a tag that is too long", repo + "&tag=" + strings.Repeat("a", 129), oci + length, codeInvalidTag, "tag"},
		{"a digest for a tag", repo + "&tag=" + digest, oci + length, codeInvalidTag, "tag"},
		{"a slash in the tag", repo + "&tag=a/b", oci + length, codeInvalidTag, "tag"},
		{"two tags", good + "&tag=v2", oci + length, codeInvalidParameter, "tag"},
		{"a bad digest", good + "&digest=sha256:0", oci + length, codeInvalidDigest, "digest"},
		{"an empty digest", good + "&digest=", oci + length, codeInvalidDigest, "digest"},
		{"two digests", good + "&digest=" + digest + "&digest=" + digest, oci + length, codeInvalidParameter, "digest"},
		{"a bad expectation", good + "&expect=present", oci + length, codeInvalidParameter, "expect"},
		{"an expectation in upper case", good + "&expect=ABSENT", oci + length, codeInvalidParameter, "expect"},
		{"an empty expectation", good + "&expect=", oci + length, codeInvalidParameter, "expect"},
		{"two expectations", good + "&expect=absent&expect=absent", oci + length, codeInvalidParameter, "expect"},
		{"a long query", good + "&x=" + strings.Repeat("a", maxQueryBytes), oci + length, codeInvalidParameter, "query"},
		{"JSON", good, "\r\nContent-Type: application/json" + length, codeUnsupportedMediaType, ""},
		{"the older type", good, "\r\nContent-Type: application/vnd.docker.distribution.manifest.v2+json" + length, codeUnsupportedMediaType, ""},
		{"a type with a parameter", good, oci + "; charset=utf-8" + length, codeUnsupportedMediaType, ""},
		{"a type in upper case", good, "\r\nContent-Type: " + strings.ToUpper(manifestType) + length, codeUnsupportedMediaType, ""},
		{"no type", good, length, codeUnsupportedMediaType, ""},
		{"two types", good, oci + oci + length, codeUnsupportedMediaType, ""},
		{"one byte too many", good, oci + "\r\nContent-Length: 1025", codeTooLarge, ""},
		{"no length", good, oci, codeLengthRequired, ""},
		{"chunks", good, oci + "\r\nTransfer-Encoding: chunked", codeLengthRequired, ""},
	} {
		t.Run(c.name, func(t *testing.T) {
			logs := observeLog(t)
			registry, service := startUploads(t, envContentMaxManifestBytes, "1024")
			// The body is not sent, so an answer comes only if nobody waits for it.
			conn := openRequest(t, service, "PUT "+c.target+" HTTP/1.1\r\nHost: service"+c.headers)
			reader := bufio.NewReader(conn)
			answer := readAnswer(t, reader)
			assertRefusedWith(t, answer, c.code, c.detail)
			if c.name != "no length" { // for the server this is no body at all
				assertClosing(t, answer, reader)
			}
			assertOnlyFailure(t, logs, c.code)
			assertNothingAsked(t, registry)
		})
	}
}

func TestLargestManifest(t *testing.T) {
	registry, service := startUploads(t, envContentMaxManifestBytes, "1024")
	manifest := putPlainManifest(registry, testRepo, "one")
	manifest += strings.Repeat(" ", 1024-len(manifest))
	assertWritten(t, write(t, service, writeTarget("v1"), manifest), manifest, manifestType, "v1")
	assertRefused(t, write(t, service, writeTarget("v1"), manifest+" "), codeTooLarge)
}

func TestStatedDigestOfAManifest(t *testing.T) {
	registry, service := startUploads(t)
	manifest := putPlainManifest(registry, testRepo, "one")
	other := digestOf([]byte(manifest + " "))
	assertRefused(t, write(t, service, writeTarget("v1", "&digest=", other), manifest), codeDigestMismatch)
	assertNothingAsked(t, registry)
	answer := write(t, service, writeTarget("v1", "&digest=", digestOf([]byte(manifest))), manifest)
	assertWritten(t, answer, manifest, manifestType, "v1")
}

func TestManifestWriteThatTheRegistryRefuses(t *testing.T) {
	for _, c := range []struct {
		name, method, path string
		status             int
		registryCode       string
		code               apiErrorCode
	}{
		{"denied", http.MethodPut, "/manifests/", 403, "DENIED", codeRegistryDenied},
		{"not valid for the registry", http.MethodPut, "/manifests/", 400, "MANIFEST_INVALID", codeRegistryRefused},
		{"a file is gone", http.MethodPut, "/manifests/", 400, "MANIFEST_BLOB_UNKNOWN", codeBlobUnknown},
		{"too large for the registry", http.MethodPut, "/manifests/", 413, "SIZE_INVALID", codeTooLarge},
		{"no such method", http.MethodPut, "/manifests/", 405, "UNSUPPORTED", codeRegistryUnsupported},
		{"not supported", http.MethodPut, "/manifests/", 400, "UNSUPPORTED", codeRegistryUnsupported},
		{"no repository", http.MethodPut, "/manifests/", 404, "NAME_UNKNOWN", codeNotFound},
		{"the lookup of a file is denied", http.MethodHead, "/blobs/", 403, "DENIED", codeRegistryDenied},
		{"the lookup of the tag is denied", http.MethodHead, "/manifests/", 403, "DENIED", codeRegistryDenied},
		{"the lookup of the tag is refused", http.MethodHead, "/manifests/", 400, "NAME_INVALID", codeRegistryRefused},
	} {
		t.Run(c.name, func(t *testing.T) {
			logs := observeLog(t)
			registry, service := startUploads(t)
			manifest := putPlainManifest(registry, testRepo, "one")
			before, err := GetOrasClient(testRepo)
			if err != nil {
				t.Fatal(err)
			}
			registry.answerNext(c.method, c.path, c.status,
				fmt.Sprintf(`{"errors":[{"code":"%s","message":"hidden-words"}]}`, c.registryCode))
			answer := write(t, service, writeTarget("v1", "&expect=absent"), manifest)
			assertRefusedWith(t, answer, c.code, "")
			if strings.Contains(string(answer.body), "hidden") {
				t.Errorf("the answer holds text of the registry: %s", answer.body)
			}
			if answer.header.Get("Connection") != "" {
				t.Error("the connection is closed although the body was read")
			}
			assertOnlyFailure(t, logs, c.code)
			if got := registry.tagNames(testRepo, "v1"); got != "" {
				t.Errorf("the tag names %s", got)
			}
			after, _ := GetOrasClient(testRepo)
			if dropped := after != before; dropped != (c.code == codeRegistryDenied) {
				t.Errorf("the cached client was dropped: %v", dropped)
			}
		})
	}
}

// A registry that says it stored something else is not believed.
func TestManifestStoredUnderAnotherDigest(t *testing.T) {
	registry, service := startUploads(t)
	manifest := putPlainManifest(registry, testRepo, "one")
	registry.addRule(&registryRule{method: http.MethodPut, pathPart: "/manifests/", handle: func(w http.ResponseWriter, _ *http.Request) {
		w.Header().Set("Docker-Content-Digest", digestOf(nil))
		w.WriteHeader(http.StatusCreated)
	}})
	assertRefused(t, write(t, service, writeTarget("v1"), manifest), codeRegistryResponseInvalid)
}

// The limits that must not run out are longer than longWait.
func TestTimeLimitsOfAManifestWrite(t *testing.T) {
	for _, c := range []struct {
		name, method, path string
		registry, stream   string
		atLeast            time.Duration
	}{
		{"the lookup of a file, registry limit", http.MethodHead, "/blobs/", "1", "60", time.Second},
		{"the lookup of a file, limit of the call", http.MethodHead, "/blobs/", "30", "2", 2 * time.Second},
		{"the lookup of the tag", http.MethodHead, "/manifests/", "1", "60", time.Second},
		{"the write", http.MethodPut, "/manifests/", "1", "60", time.Second},
		{"the write, limit of the call", http.MethodPut, "/manifests/", "30", "2", 2 * time.Second},
	} {
		t.Run(c.name, func(t *testing.T) {
			logs := observeLog(t)
			registry, service := startUploads(t, envContentRegistryTimeout, c.registry, envContentStreamTimeout, c.stream)
			manifest := putPlainManifest(registry, testRepo, "one")
			registry.holdNext(t, c.method, c.path)
			start := time.Now()
			answer := write(t, service, writeTarget("v1", "&expect=absent"), manifest)
			if took := time.Since(start); took < c.atLeast || took > longWait {
				t.Errorf("the answer took %v", took)
			}
			assertRefused(t, answer, codeRegistryTimeout)
			assertOnlyFailure(t, logs, codeRegistryTimeout)
			if c.path == "/blobs/" {
				assertNoManifestRequest(t, registry)
			}
		})
	}
}

// The first failure is the answer, and ends the lookups that have none yet.
func TestMissingFileBesideALookupWithoutAnAnswer(t *testing.T) {
	logs := observeLog(t)
	registry, service := startUploads(t)
	config, missing := []byte(`{"a":1}`), []byte("not stored")
	registry.putFile(testRepo, config)
	arrived, _ := registry.holdNext(t, http.MethodHead, digestOf(config))
	registry.addRule(&registryRule{method: http.MethodHead, pathPart: digestOf(missing), goOn: true, handle: func(http.ResponseWriter, *http.Request) {
		<-arrived
	}})
	start := time.Now()
	answer := write(t, service, writeTarget("v1"), imageManifest(descriptorOf(configType, config), descriptorOf(dataType, missing)))
	if took := time.Since(start); took > longWait {
		t.Errorf("the answer took %v", took)
	}
	assertRefusedWith(t, answer, codeBlobUnknown, digestOf(missing))
	assertOnlyFailure(t, logs, codeBlobUnknown)
	assertNoManifestRequest(t, registry)
}

func openWrite(t *testing.T, service *httptest.Server, tag string, size int) (io.Writer, *bufio.Reader, func() error) {
	t.Helper()
	conn := openRequest(t, service, fmt.Sprintf("PUT %s HTTP/1.1\r\nHost: service\r\nContent-Type: %s\r\nContent-Length: %d",
		writeTarget(tag), manifestType, size))
	return conn, bufio.NewReader(conn), conn.CloseWrite
}

func TestManifestWhoseBodyDoesNotCome(t *testing.T) {
	t.Run("the caller stalls", func(t *testing.T) {
		logs := observeLog(t)
		registry, service := startUploads(t, envContentIdleTimeout, "3")
		start := time.Now()
		conn, reader, _ := openWrite(t, service, "v1", 1000)
		conn.Write(make([]byte, 500))
		answer := readAnswer(t, reader)
		if took := time.Since(start); took < 3*time.Second || took > longWait {
			t.Errorf("the answer took %v", took)
		}
		assertRefused(t, answer, codeClientTimeout)
		assertClosing(t, answer, reader)
		assertOnlyFailure(t, logs, codeClientTimeout)
		assertNothingAsked(t, registry)
	})
	t.Run("the caller stops", func(t *testing.T) {
		logs := observeLog(t)
		registry, service := startUploads(t)
		conn, reader, stop := openWrite(t, service, "v1", 1000)
		conn.Write(make([]byte, 500))
		stop()
		assertRefused(t, readAnswer(t, reader), codeSizeMismatch)
		assertOnlyFailure(t, logs, codeSizeMismatch)
		assertNothingAsked(t, registry)
	})
	// No single wait is long, but all of them together are.
	t.Run("the caller sends a little at a time", func(t *testing.T) {
		logs := observeLog(t)
		registry, service := startUploads(t, envContentStreamTimeout, "2")
		start := time.Now()
		conn, reader, _ := openWrite(t, service, "v1", 1000)
		go func() {
			for range 1000 {
				if _, err := conn.Write([]byte(" ")); err != nil {
					return
				}
				time.Sleep(200 * time.Millisecond)
			}
		}()
		// The answer can be lost: the caller goes on sending to a closed connection.
		if resp, err := http.ReadResponse(reader, nil); err == nil {
			resp.Body.Close()
			if resp.StatusCode != http.StatusRequestTimeout {
				t.Errorf("status = %d", resp.StatusCode)
			}
		}
		assertOnlyFailure(t, logs, codeClientTimeout)
		if took := time.Since(start); took < 2*time.Second || took > longWait {
			t.Errorf("the call took %v", took)
		}
		assertNothingAsked(t, registry)
	})
}

func TestCallerThatLeavesAManifestWrite(t *testing.T) {
	logs := observeLog(t)
	registry, service, api := startWrites(t)
	manifest := putPlainManifest(registry, testRepo, "one")
	arrived, _ := registry.holdNext(t, http.MethodPut, "/manifests/")
	conn, reader, stop := openWrite(t, service, "v1", len(manifest))
	io.WriteString(conn, manifest)
	waitFor(t, arrived)
	stop()
	assertRefused(t, readAnswer(t, reader), codeClientClosed)
	assertOnlyFailure(t, logs, codeClientClosed)
	assertNoLocks(t, &api.tagLocks)
	assertWritten(t, write(t, service, writeTarget("v1"), manifest), manifest, manifestType, "v1")
}

// The read deadline of a manifest does not reach the next request on the
// connection, nor the time the registry takes.
func TestManifestWriteLeavesNoDeadlineOnTheConnection(t *testing.T) {
	registry, service := startUploads(t, envContentIdleTimeout, "1")
	manifest := putPlainManifest(registry, testRepo, "one")
	registry.addRule(&registryRule{method: http.MethodPut, pathPart: "/manifests/", goOn: true, handle: func(http.ResponseWriter, *http.Request) {
		time.Sleep(1200 * time.Millisecond)
	}})
	conn, reader, _ := openWrite(t, service, "v1", len(manifest))
	io.WriteString(conn, manifest)
	assertWritten(t, readAnswer(t, reader), manifest, manifestType, "v1")
	time.Sleep(1200 * time.Millisecond)
	io.WriteString(conn, "GET /health HTTP/1.1\r\nHost: service\r\n\r\n")
	if answer := readAnswer(t, reader); answer.status != http.StatusOK {
		t.Errorf("/health = %d", answer.status)
	}
}

func TestReadsAndWritesShareTheManifestPlaces(t *testing.T) {
	registry, service := startUploads(t)
	manifest := putPlainManifest(registry, testRepo, "one")
	var releases []func()
	var arrivals []<-chan struct{}
	for range maxManifestCalls {
		arrived, release := registry.holdNext(t, http.MethodPut, "/manifests/")
		arrivals, releases = append(arrivals, arrived), append(releases, release)
	}
	var all sync.WaitGroup
	for i := range maxManifestCalls {
		tag := fmt.Sprint("v", i)
		all.Go(func() {
			assertWrittenLater(t, write(t, service, writeTarget(tag), manifest))
		})
	}
	for _, arrived := range arrivals {
		waitFor(t, arrived)
	}
	asked := len(registry.recorded())
	conn, reader, _ := openWrite(t, service, "stable", len(manifest))
	io.WriteString(conn, manifest)
	answer := readAnswer(t, reader)
	assertRefused(t, answer, codeBusy)
	assertClosing(t, answer, reader)
	assertRefused(t, get(t, service, manifestTarget("v1")), codeBusy)
	if got := len(registry.recorded()); got != asked {
		t.Errorf("%d requests at the registry for calls without a place", got-asked)
	}
	for _, release := range releases {
		release()
	}
	all.Wait()
	waitForHandlers(t)
	assertWritten(t, write(t, service, writeTarget("stable"), manifest), manifest, manifestType, "stable")
}

// assertWrittenLater is for goroutines of a test, which must not end it.
func assertWrittenLater(t *testing.T, answer serviceAnswer) {
	if answer.status != http.StatusCreated {
		t.Errorf("answer = %d %s", answer.status, answer.body)
	}
}

func TestManifestWriteWithTheLoginOfTheRegistry(t *testing.T) {
	registry, service := startUploads(t)
	registry.login = &registryLogin{"example-user", "example-word"}
	manifest := putPlainManifest(registry, testRepo, "one")
	answer := write(t, service, writeTarget("v1", "&expect=absent"), manifest)
	assertWritten(t, answer, manifest, manifestType, "v1")
}

// The log names what is wrong with a manifest and holds none of its content,
// nor the query, the login or an address with its path.
func TestContentOfAManifestStaysOutOfTheLog(t *testing.T) {
	config, layer := []byte(`{"a":1}`), []byte("some data")
	hidden := member("annotations", `{"hidden":"hidden-words"}`)
	for _, c := range []struct {
		name, layer, more string
		prepare           func(*memoryRegistry)
		code              apiErrorCode
	}{
		{"not JSON", "hidden-words", "", nil, codeInvalidManifest},
		{"a wrong type", strings.Replace(descriptorOf(dataType, layer, hidden), `"size":9`, `"size":123.456`, 1), "", nil, codeInvalidManifest},
		{"a bad media type", descriptor("hidden words", digestOf(layer), 9), "", nil, codeInvalidManifest},
		{"a bad artifact type", descriptorOf(dataType, layer), member("artifactType", `"hidden words"`), nil, codeInvalidManifest},
		{"a digest of another form", descriptor(dataType, "hidden-words", 9), "", nil, codeInvalidManifest},
		{"an address", descriptorOf(dataType, layer, member("urls", `["http://hidden-words"]`)), "", nil, codeInvalidManifest},
		{"no answer of the registry", descriptorOf(dataType, layer, hidden), hidden, func(r *memoryRegistry) {
			for range 20 {
				r.addRule(&registryRule{method: http.MethodPut, pathPart: "/manifests/", handle: hangUp})
			}
		}, codeRegistryUnavailable},
		{"denied", descriptorOf(dataType, layer, hidden), hidden, func(r *memoryRegistry) { r.refuseWrites = true }, codeRegistryDenied},
	} {
		t.Run(c.name, func(t *testing.T) {
			logs := observeLog(t)
			registry, service := startUploads(t)
			registry.login = &registryLogin{"example-user", "example-word"}
			registry.putFile(testRepo, config)
			registry.putFile(testRepo, layer)
			if c.prepare != nil {
				c.prepare(registry)
			}
			manifest := imageManifest(descriptorOf(configType, config), c.layer, c.more)
			answer := write(t, service, writeTarget("hidden-words", "&other=hidden-words"), manifest)
			assertRefused(t, answer, c.code)
			assertOnlyFailure(t, logs, c.code)
			// The access log has the query, as it has for every route.
			text := fmt.Sprint(failureLines(logs))
			for _, word := range []string{"hidden", "123.456", "example-word", "example-user"} {
				if strings.Contains(text, word) || strings.Contains(string(answer.body), word) {
					t.Errorf("%q is in the log or the answer: %s %s", word, text, answer.body)
				}
			}
			for _, entry := range logs.All() {
				if all := fmt.Sprint(entry.Message, entry.ContextMap()); strings.Contains(all, "example-word") {
					t.Errorf("the log holds the password: %s", all)
				}
			}
		})
	}
}
