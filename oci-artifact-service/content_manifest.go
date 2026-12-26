package main

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"os"
	"slices"
	"strings"
	"sync"
	"time"

	"github.com/gin-gonic/gin"
	"github.com/opencontainers/go-digest"
	ocispec "github.com/opencontainers/image-spec/specs-go/v1"
	"oras.land/oras-go/v2/errdef"
)

const (
	maxDescriptors = 10000 // in one manifest, the config included
	maxFileLookups = 8     // of one call at one time
)

// unpackAnnotation on a descriptor asks a client to unpack the file it names.
const unpackAnnotation = "io.deis.oras.content.unpack"

// followedTypes are the media types that clients take for a manifest wherever
// a descriptor has them.
var followedTypes = []string{
	ocispec.MediaTypeImageManifest,
	ocispec.MediaTypeImageIndex,
	"application/vnd.docker.distribution.manifest.v2+json",
	"application/vnd.docker.distribution.manifest.list.v2+json",
	"application/vnd.oci.artifact.manifest.v1+json",
}

// expectAbsent is the value of the parameter expect for a tag that must not
// exist yet. Its other values are digests.
const expectAbsent = "absent"

type manifestStoredAnswer struct {
	Digest    string `json:"digest"`
	Size      int64  `json:"size"`
	MediaType string `json:"mediaType"`
	Tag       string `json:"tag"`
}

// manifestUpload is what a request that writes a manifest states about it.
type manifestUpload struct {
	repo      string
	tag       string
	digest    string // empty when not given
	expect    string // empty when not given
	mediaType string
	size      int64
}

// parseManifestUpload checks everything about a manifest write that can be
// checked without its body.
func parseManifestUpload(r *http.Request, maxBytes int64) (manifestUpload, *apiFailure) {
	none := manifestUpload{}
	query, failure := parseQuery(r, "repo", "tag", "digest", "expect")
	if failure != nil {
		return none, failure
	}
	repo, err := validateRepo(query.Get("repo"))
	if err != nil {
		return none, &apiFailure{code: codeInvalidRepo, detail: "repo", err: err}
	}
	tag := query.Get("tag")
	if err := validateTag(tag); err != nil {
		return none, &apiFailure{code: codeInvalidTag, detail: "tag", err: err}
	}
	stated, expect := query.Get("digest"), query.Get("expect")
	if query.Has("digest") {
		if err := validateDigest(stated); err != nil {
			return none, &apiFailure{code: codeInvalidDigest, detail: "digest", err: err}
		}
	}
	if query.Has("expect") && expect != expectAbsent {
		if err := validateDigest(expect); err != nil {
			return none, &apiFailure{code: codeInvalidParameter, detail: "expect",
				err: errors.New("neither absent nor a valid sha256 digest")}
		}
	}

	types := r.Header.Values("Content-Type")
	if len(types) != 1 || (types[0] != ocispec.MediaTypeImageManifest && types[0] != ocispec.MediaTypeImageIndex) {
		return none, &apiFailure{code: codeUnsupportedMediaType,
			err: errors.New("the Content-Type is not that of an OCI image manifest or index")}
	}
	size, failure := statedLength(r, maxBytes)
	if failure != nil {
		return none, failure
	}
	return manifestUpload{repo: repo, tag: tag, digest: stated, expect: expect, mediaType: types[0], size: size}, nil
}

// writeManifest answers PUT /v1/manifest: it checks the manifest in the
// request body and stores it under a tag, byte for byte as it was sent. It
// answers 201 only after the registry has said that the manifest is stored.
func (a *contentAPI) writeManifest(c *gin.Context) {
	upload, failure := parseManifestUpload(c.Request, a.limits.maxManifestBytes)
	if failure != nil {
		a.writeError(c, *failure)
		return
	}
	if !a.manifestCalls.take() {
		a.writeError(c, apiFailure{code: codeBusy, err: errors.New("too many manifest calls are in work")})
		return
	}
	defer a.manifestCalls.release()
	ctx, cancel := context.WithTimeoutCause(c.Request.Context(), a.limits.streamTimeout, errStreamLimit)
	defer cancel()

	body, err := a.readWholeBody(ctx, c, upload.size)
	if err != nil {
		code, _ := bodyFailureCode(err)
		a.writeError(c, apiFailure{code: code, err: err})
		return
	}
	desc := ocispec.Descriptor{MediaType: upload.mediaType, Digest: digest.FromBytes(body), Size: upload.size}
	if failure := a.storeManifest(ctx, upload, desc, body); failure != nil {
		failure.bodyRead = true
		a.writeRegistryFailure(c, upload.repo, *failure)
		return
	}
	c.Header(digestHeader, desc.Digest.String())
	a.writeAnswer(c, http.StatusCreated, manifestStoredAnswer{
		Digest: desc.Digest.String(), Size: desc.Size, MediaType: desc.MediaType, Tag: upload.tag,
	})
}

// readWholeBody reads a request body of the given size into memory. A read
// does not look at a context, so each one ends at the latest when ctx does: a
// caller that sends a little now and then cannot stay for longer.
func (a *contentAPI) readWholeBody(ctx context.Context, c *gin.Context, size int64) ([]byte, error) {
	controller := http.NewResponseController(c.Writer)
	body := make([]byte, size)
	for filled := 0; filled < len(body); {
		deadline := time.Now().Add(a.limits.idleTimeout)
		if end, ok := ctx.Deadline(); ok && end.Before(deadline) {
			deadline = end
		}
		_ = controller.SetReadDeadline(deadline)
		n, err := c.Request.Body.Read(body[filled:])
		filled += n
		if err != nil && filled < len(body) {
			if errors.Is(err, os.ErrDeadlineExceeded) {
				return nil, errClientIdle
			}
			return nil, errBodyTooShort
		}
	}
	// The server watches the connection from here on, and would take a deadline
	// that runs out for a caller that left.
	_ = controller.SetReadDeadline(time.Time{})
	return body, nil
}

// storeManifest checks a manifest and writes it under the tag. It returns nil
// when the registry has said that it is stored.
func (a *contentAPI) storeManifest(ctx context.Context, upload manifestUpload, desc ocispec.Descriptor, body []byte) *apiFailure {
	if upload.digest != "" && upload.digest != desc.Digest.String() {
		return &apiFailure{code: codeDigestMismatch, err: errBodyDigest}
	}
	named, failure := a.checkManifest(upload.mediaType, body)
	if failure != nil {
		return failure
	}
	// An image manifest names files, and an index names manifests.
	lookup := a.checkFileIsStored
	if upload.mediaType == ocispec.MediaTypeImageIndex {
		lookup = a.checkManifestIsStored
	}
	if failure := a.checkAllAreStored(ctx, upload.repo, named, lookup); failure != nil {
		return failure
	}

	// Every write takes the lock, also one without expect: else it could land
	// between the lookup and the write of another one that has expect.
	unlock, err := a.tagLocks.lock(ctx, upload.repo, upload.tag)
	if err != nil {
		state := stateOf(ctx)
		return &apiFailure{code: mapRegistryError(registryWrite, nil, state, err), err: err}
	}
	defer unlock()
	if failure := a.checkExpectedTag(ctx, upload); failure != nil {
		return failure
	}
	return a.pushManifest(ctx, upload, desc, body)
}

func (a *contentAPI) pushManifest(parent context.Context, upload manifestUpload, desc ocispec.Descriptor, body []byte) *apiFailure {
	client, err := contentClient(upload.repo)
	if err != nil {
		return &apiFailure{code: codeInternal, err: err}
	}
	ctx, cancel := context.WithTimeoutCause(parent, a.limits.registryTimeout, errRegistryLimit)
	defer cancel()
	err = client.Repository.Manifests().PushReference(ctx, desc, bytes.NewReader(body), upload.tag)
	state := stateOf(ctx)
	if err != nil {
		return &apiFailure{code: mapRegistryError(registryWrite, nil, state, err), err: err}
	}
	return nil
}

// checkExpectedTag compares what the tag names now with the parameter expect.
// Call it with the lock of the tag held.
func (a *contentAPI) checkExpectedTag(ctx context.Context, upload manifestUpload) *apiFailure {
	if upload.expect == "" {
		return nil
	}
	// What the registry says about the manifest is compared and goes nowhere
	// else, so a manifest that could not be read back is one that exists too.
	desc, code, err := a.resolveReference(ctx, upload.repo, upload.tag)
	switch {
	case err != nil && code != codeNotFound:
		return &apiFailure{code: code, err: err}
	case upload.expect == expectAbsent:
		if err == nil {
			return &apiFailure{code: codeTagExists, err: errors.New("the tag names a manifest")}
		}
	case err != nil || desc.Digest.String() != upload.expect:
		return &apiFailure{code: codeTagChanged, err: errors.New("the tag does not name the expected manifest")}
	}
	return nil
}

// namedDescriptor is a descriptor and its place in the manifest.
type namedDescriptor struct {
	name string
	desc ocispec.Descriptor
}

func invalidManifest(field, reason string) *apiFailure {
	return &apiFailure{code: codeInvalidManifest, detail: field, err: fmt.Errorf("%s: %s", field, reason)}
}

// checkManifest checks a manifest without asking the registry, and returns what
// must be stored before it: the files of an image manifest, or the manifests
// of an index.
//
// It decodes the manifest as clients do and checks the outcome, not the
// text: the decoder takes member names in any case, and it has its own way
// with a member that is given twice.
func (a *contentAPI) checkManifest(mediaType string, body []byte) ([]namedDescriptor, *apiFailure) {
	if mediaType == ocispec.MediaTypeImageIndex {
		var index ocispec.Index
		if failure := decodeManifest(body, &index); failure != nil {
			return nil, failure
		}
		if failure := checkManifestHead(mediaType, index.SchemaVersion, index.MediaType, index.ArtifactType, index.Subject); failure != nil {
			return nil, failure
		}
		if index.Manifests == nil {
			return nil, invalidManifest("manifests", "not given")
		}
		return a.checkDescriptors("manifests", index.Manifests, nil)
	}

	var manifest ocispec.Manifest
	if failure := decodeManifest(body, &manifest); failure != nil {
		return nil, failure
	}
	if failure := checkManifestHead(mediaType, manifest.SchemaVersion, manifest.MediaType, manifest.ArtifactType, manifest.Subject); failure != nil {
		return nil, failure
	}
	if manifest.Config.MediaType == "" && manifest.Config.Digest == "" {
		return nil, invalidManifest("config", "not given")
	}
	if manifest.Layers == nil {
		return nil, invalidManifest("layers", "not given")
	}
	files, failure := a.checkDescriptors("layers", manifest.Layers, &manifest.Config)
	if failure != nil {
		return nil, failure
	}
	for _, file := range files {
		if slices.Contains(followedTypes, file.desc.MediaType) {
			return nil, invalidManifest(file.name+".mediaType", "a manifest is not a file of another manifest")
		}
	}
	return files, nil
}

// decodeManifest names the member that has a wrong type, by the name it has in
// the specification.
func decodeManifest(body []byte, manifest any) *apiFailure {
	err := json.Unmarshal(body, manifest)
	if err == nil {
		return nil
	}
	var wrongType *json.UnmarshalTypeError
	if errors.As(err, &wrongType) && wrongType.Field != "" {
		// The version is in a structure of its own in Go, but not in a manifest.
		return invalidManifest(strings.TrimPrefix(wrongType.Field, "Versioned."), "the value has a wrong type")
	}
	return invalidManifest("body", "not one JSON object")
}

func checkManifestHead(contentType string, schemaVersion int, mediaType, artifactType string, subject *ocispec.Descriptor) *apiFailure {
	if schemaVersion != 2 {
		return invalidManifest("schemaVersion", "not 2")
	}
	if mediaType != contentType {
		return invalidManifest("mediaType", "not the Content-Type of the request")
	}
	if artifactType != "" {
		if err := validateMediaType(artifactType); err != nil {
			return invalidManifest("artifactType", err.Error())
		}
	}
	if subject != nil {
		// The registry client would keep a list of such manifests under a tag of
		// its own, which the caller did not ask for.
		return invalidManifest("subject", "not supported")
	}
	return nil
}

// checkDescriptors checks the form of the descriptors in list, and of config
// when there is one, and returns them with their names.
func (a *contentAPI) checkDescriptors(name string, list []ocispec.Descriptor, config *ocispec.Descriptor) ([]namedDescriptor, *apiFailure) {
	var all []namedDescriptor
	if config != nil {
		all = append(all, namedDescriptor{"config", *config})
	}
	if len(all)+len(list) > maxDescriptors {
		return nil, invalidManifest(name, "too many descriptors")
	}
	for i, desc := range list {
		all = append(all, namedDescriptor{fmt.Sprintf("%s[%d]", name, i), desc})
	}
	for _, d := range all {
		if err := validateMediaType(d.desc.MediaType); err != nil {
			return nil, invalidManifest(d.name+".mediaType", err.Error())
		}
		if err := validateDigest(d.desc.Digest.String()); err != nil {
			return nil, invalidManifest(d.name+".digest", err.Error())
		}
		if d.desc.Size < 0 || d.desc.Size > a.limits.maxBlobBytes {
			return nil, invalidManifest(d.name+".size", "negative or larger than allowed")
		}
		if d.desc.URLs != nil {
			return nil, invalidManifest(d.name+".urls", "a file must not come from another place")
		}
		if _, ok := d.desc.Annotations[unpackAnnotation]; ok {
			return nil, invalidManifest(d.name+".annotations", "a client must not be asked to unpack a file")
		}
	}
	return all, nil
}

// storedLookup asks the registry whether the repository has what a digest
// names, as the descriptors in named describe it.
type storedLookup func(ctx context.Context, repo string, content digest.Digest, named []namedDescriptor) *apiFailure

// checkAllAreStored asks the registry once for each digest whether it has
// the content, as the manifest describes it. The first failure ends the check.
func (a *contentAPI) checkAllAreStored(parent context.Context, repo string, all []namedDescriptor, lookup storedLookup) *apiFailure {
	var digests []digest.Digest
	named := map[digest.Digest][]namedDescriptor{}
	for _, d := range all {
		if named[d.desc.Digest] == nil {
			digests = append(digests, d.desc.Digest)
		}
		named[d.desc.Digest] = append(named[d.desc.Digest], d)
	}

	ctx, cancel := context.WithCancel(parent)
	defer cancel()
	var mu sync.Mutex
	var first *apiFailure
	next := func() (digest.Digest, bool) {
		mu.Lock()
		defer mu.Unlock()
		if first != nil || len(digests) == 0 {
			return "", false
		}
		file := digests[0]
		digests = digests[1:]
		return file, true
	}
	// A lookup that fails later may do so only because of this cancel, so what
	// it says does not count.
	fail := func(failure *apiFailure) {
		mu.Lock()
		defer mu.Unlock()
		if first == nil {
			first = failure
			cancel()
		}
	}
	var lookups sync.WaitGroup
	for range min(maxFileLookups, len(digests)) {
		lookups.Go(func() {
			for content, ok := next(); ok; content, ok = next() {
				if failure := lookup(ctx, repo, content, named[content]); failure != nil {
					fail(failure)
				}
			}
		})
	}
	lookups.Wait()
	return first
}

func (a *contentAPI) checkFileIsStored(ctx context.Context, repo string, file digest.Digest, named []namedDescriptor) *apiFailure {
	size, code, err := a.resolveFile(ctx, repo, file.String())
	if code == codeNotFound {
		return &apiFailure{code: codeBlobUnknown, detail: file.String(), err: err}
	}
	if err != nil {
		return &apiFailure{code: code, err: err}
	}
	for _, d := range named {
		if d.desc.Size != size {
			return invalidManifest(d.name+".size", "not the size of the stored file")
		}
	}
	return nil
}

// checkManifestIsStored is checkFileIsStored for an entry of an index, and it
// compares the media type too, which the registry keeps for a manifest. The
// manifest is not read: when it is an index, what it names is not looked up.
//
// "Not stored" is taken from the answer to the lookup itself and from nothing
// else. The library marks that answer with errdef.ErrNotFound. A lookup can
// fail with the same status before the registry was asked about the manifest,
// for example when the place that gives the tokens of the registry answers
// 404: that says nothing about the manifest.
func (a *contentAPI) checkManifestIsStored(ctx context.Context, repo string, manifest digest.Digest, named []namedDescriptor) *apiFailure {
	stored, code, err := a.resolveManifest(ctx, repo, manifest.String())
	if err != nil {
		if code == codeNotFound && errors.Is(err, errdef.ErrNotFound) {
			return &apiFailure{code: codeManifestUnknown, detail: manifest.String(), err: err}
		}
		return &apiFailure{code: failedLookupCode(code), err: err}
	}
	for _, d := range named {
		if d.desc.MediaType != stored.MediaType {
			return invalidManifest(d.name+".mediaType", "not the media type of the stored manifest")
		}
		if d.desc.Size != stored.Size {
			return invalidManifest(d.name+".size", "not the size of the stored manifest")
		}
	}
	return nil
}

// failedLookupCode is the code for a lookup of a manifest that gave neither a
// yes nor a no. Such a lookup knows nothing about the request, so the answer
// speaks about the registry or about the call, never about what the caller
// sent. A "not found" that is not the answer to the lookup may be gone a
// moment later, so it gets a code that callers try again.
func failedLookupCode(code apiErrorCode) apiErrorCode {
	switch code {
	case codeRegistryDenied, codeRegistryRefused, codeRegistryUnsupported, codeRegistryBusy,
		codeRegistryUnavailable, codeRegistryTimeout, codeRegistryResponseInvalid,
		codeClientClosed, codeInternal:
		return code
	case codeNotFound:
		return codeRegistryUnavailable
	}
	return codeRegistryRefused
}

// tagLocks holds one lock for each tag that a manifest is being written under.
// It orders the writes of this process and nothing else. The zero value is
// ready for use.
type tagLocks struct {
	mu      sync.Mutex
	entries map[repositoryTag]*tagLock
}

type repositoryTag struct {
	repo, tag string
}

type tagLock struct {
	place chan struct{} // holds one value while the lock is taken
	users int           // requests that hold the lock or wait for it
}

// lock waits until the tag is free or ctx ends. unlock is to be called once.
// Among several that wait, any one may come next.
func (l *tagLocks) lock(ctx context.Context, repo, tag string) (unlock func(), err error) {
	key := repositoryTag{repo, tag}
	l.mu.Lock()
	entry := l.entries[key]
	if entry == nil {
		entry = &tagLock{place: make(chan struct{}, 1)}
		if l.entries == nil {
			l.entries = map[repositoryTag]*tagLock{}
		}
		l.entries[key] = entry
	}
	entry.users++
	l.mu.Unlock()

	select {
	case entry.place <- struct{}{}:
		return func() {
			<-entry.place
			l.leave(key, entry)
		}, nil
	case <-ctx.Done():
		l.leave(key, entry)
		return nil, fmt.Errorf("wait for another write under the tag: %w", ctx.Err())
	}
}

// leave removes the entry of a tag when nobody uses it any more, so the table
// is empty while no manifest is written.
func (l *tagLocks) leave(key repositoryTag, entry *tagLock) {
	l.mu.Lock()
	defer l.mu.Unlock()
	entry.users--
	if entry.users == 0 {
		delete(l.entries, key)
	}
}
