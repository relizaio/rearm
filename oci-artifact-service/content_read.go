package main

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"errors"
	"fmt"
	"hash"
	"io"
	"net/http"
	"net/url"
	"slices"
	"strconv"
	"strings"
	"time"

	"github.com/gin-gonic/gin"
	ocispec "github.com/opencontainers/image-spec/specs-go/v1"
	"oras.land/oras-go/v2/content"
)

const (
	maxManifestCalls = 32       // manifest calls in work at one time
	filePieceBytes   = 1 << 20  // read from the registry before it is passed on
	fileWriteBytes   = 64 << 10 // written to the caller under one deadline
)

const (
	digestHeader  = "Docker-Content-Digest"
	fileMediaType = "application/octet-stream"
)

// slots counts calls in work: each call in work has put one value into it.
type slots chan struct{}

// take takes a slot when one is free. It never waits.
func (s slots) take() bool {
	select {
	case s <- struct{}{}:
		return true
	default:
		return false
	}
}

func (s slots) release() { <-s }

// manifestQuery checks the parameters repo and ref of the manifest routes.
func manifestQuery(r *http.Request) (repo, ref string, failure *apiFailure) {
	query, failure := parseContentQuery(r, "repo", "ref")
	if failure != nil {
		return "", "", failure
	}
	repo, err := validateRepo(query.Get("repo"))
	if err != nil {
		return "", "", &apiFailure{code: codeInvalidRepo, detail: "repo", err: err}
	}
	// A digest holds a colon, a tag cannot.
	ref = query.Get("ref")
	check := validateTag
	if strings.Contains(ref, ":") {
		check = validateDigest
	}
	if err := check(ref); err != nil {
		return "", "", &apiFailure{code: codeInvalidReference, detail: "ref", err: err}
	}
	return repo, ref, nil
}

// fileQuery checks a request that reads a file.
func fileQuery(r *http.Request) (repo, digest string, failure *apiFailure) {
	query, failure := parseContentQuery(r, "repo", "digest")
	if failure != nil {
		return "", "", failure
	}
	return fileParameters(query)
}

// fileParameters checks the parameters repo and digest of the file routes.
func fileParameters(query url.Values) (repo, digest string, failure *apiFailure) {
	repo, err := validateRepo(query.Get("repo"))
	if err != nil {
		return "", "", &apiFailure{code: codeInvalidRepo, detail: "repo", err: err}
	}
	digest = query.Get("digest")
	if err := validateDigest(digest); err != nil {
		return "", "", &apiFailure{code: codeInvalidDigest, detail: "digest", err: err}
	}
	return repo, digest, nil
}

// readManifest answers GET /v1/manifest with the manifest as it is stored.
func (a *contentAPI) readManifest(c *gin.Context) {
	repo, ref, failure := manifestQuery(c.Request)
	if failure != nil {
		a.writeError(c, *failure)
		return
	}
	if !a.manifestCalls.take() {
		a.writeError(c, apiFailure{code: codeBusy, err: errors.New("too many manifest calls are in work")})
		return
	}
	defer a.manifestCalls.release()

	desc, body, code, err := a.fetchManifest(c.Request.Context(), repo, ref)
	if err != nil {
		a.writeRegistryError(c, repo, code, err)
		return
	}
	c.Header(digestHeader, desc.Digest.String())
	logCallerFailure(c, a.writeWhole(c, http.StatusOK, desc.MediaType, desc.Size, body))
}

// lookUpManifest answers HEAD /v1/manifest: the headers of the read, no body.
func (a *contentAPI) lookUpManifest(c *gin.Context) {
	repo, ref, failure := manifestQuery(c.Request)
	if failure != nil {
		a.writeError(c, *failure)
		return
	}
	desc, code, err := a.resolveManifest(c.Request.Context(), repo, ref)
	if err != nil {
		a.writeRegistryError(c, repo, code, err)
		return
	}
	c.Header(digestHeader, desc.Digest.String())
	logCallerFailure(c, a.writeWhole(c, http.StatusOK, desc.MediaType, desc.Size, nil))
}

// fetchManifest reads a manifest into memory and checks it against its size
// and digest. The code is set when the error is.
func (a *contentAPI) fetchManifest(parent context.Context, repo, ref string) (ocispec.Descriptor, []byte, apiErrorCode, error) {
	client, err := contentClient(repo)
	if err != nil {
		return ocispec.Descriptor{}, nil, codeInternal, err
	}
	ctx, cancel := context.WithTimeoutCause(parent, a.limits.registryTimeout, errRegistryLimit)
	defer cancel()
	desc, stream, err := client.Repository.Manifests().FetchReference(ctx, ref)
	state := stateOf(ctx)
	if err != nil {
		return ocispec.Descriptor{}, nil, mapRegistryError(registryRead, nil, state, err), err
	}
	defer stream.Close()
	if err := a.checkManifestDescriptor(desc); err != nil {
		return ocispec.Descriptor{}, nil, codeRegistryResponseInvalid, err
	}
	body, err := content.ReadAll(stream, desc)
	state = stateOf(ctx)
	if err != nil {
		err = endedEarly(err)
		return ocispec.Descriptor{}, nil, mapRegistryError(registryRead, nil, state, err), err
	}
	return desc, body, "", nil
}

// resolveManifest looks a manifest up and checks what the registry says about
// it. The code is set when the error is.
func (a *contentAPI) resolveManifest(parent context.Context, repo, ref string) (ocispec.Descriptor, apiErrorCode, error) {
	desc, code, err := a.resolveReference(parent, repo, ref)
	if err != nil {
		return ocispec.Descriptor{}, code, err
	}
	if err := a.checkManifestDescriptor(desc); err != nil {
		return ocispec.Descriptor{}, codeRegistryResponseInvalid, err
	}
	return desc, "", nil
}

// resolveReference looks a manifest up. The code is set when the error is.
func (a *contentAPI) resolveReference(parent context.Context, repo, ref string) (ocispec.Descriptor, apiErrorCode, error) {
	client, err := contentClient(repo)
	if err != nil {
		return ocispec.Descriptor{}, codeInternal, err
	}
	ctx, cancel := context.WithTimeoutCause(parent, a.limits.registryTimeout, errRegistryLimit)
	defer cancel()
	desc, err := client.Repository.Manifests().Resolve(ctx, ref)
	state := stateOf(ctx)
	if err != nil {
		return ocispec.Descriptor{}, mapRegistryError(registryRead, nil, state, err), err
	}
	return desc, "", nil
}

// checkManifestDescriptor checks what the registry says about a manifest. All
// three values go into the headers of the answer.
func (a *contentAPI) checkManifestDescriptor(desc ocispec.Descriptor) error {
	if desc.Size > a.limits.maxManifestBytes {
		return fmt.Errorf("the registry states a manifest of %d bytes, more than allowed", desc.Size)
	}
	if err := validateDigest(desc.Digest.String()); err != nil {
		return fmt.Errorf("digest of the manifest at the registry: %w", err)
	}
	if err := validateMediaType(desc.MediaType); err != nil {
		return fmt.Errorf("media type of the manifest at the registry: %w", err)
	}
	return nil
}

func contentClient(repo string) (*contentRepository, error) {
	client, err := GetOrasClient(repo)
	if err != nil {
		return nil, &serviceError{err}
	}
	return client.content, nil
}

// endedEarly gives a stream that ended before its stated size one error,
// whether or not the connection noticed it.
func endedEarly(err error) error {
	if errors.Is(err, io.EOF) {
		return io.ErrUnexpectedEOF
	}
	return err
}

// lookUpFile answers HEAD /v1/blob: the headers of the read, no body.
func (a *contentAPI) lookUpFile(c *gin.Context) {
	repo, digest, failure := fileQuery(c.Request)
	if failure != nil {
		a.writeError(c, *failure)
		return
	}
	size, code, err := a.resolveFile(c.Request.Context(), repo, digest)
	if err != nil {
		a.writeRegistryError(c, repo, code, err)
		return
	}
	c.Header(digestHeader, digest)
	logCallerFailure(c, a.writeWhole(c, http.StatusOK, fileMediaType, size, nil))
}

// resolveFile asks for the size of a file. The code is set when the error is.
func (a *contentAPI) resolveFile(parent context.Context, repo, digest string) (int64, apiErrorCode, error) {
	client, err := contentClient(repo)
	if err != nil {
		return 0, codeInternal, err
	}
	ctx, cancel := context.WithTimeoutCause(parent, a.limits.registryTimeout, errRegistryLimit)
	defer cancel()
	desc, err := client.Repository.Blobs().Resolve(ctx, digest)
	state := stateOf(ctx)
	if err != nil {
		return 0, mapRegistryError(registryRead, nil, state, err), err
	}
	if err := checkFileSize(desc.Size, digest); err != nil {
		return 0, codeRegistryResponseInvalid, err
	}
	return desc.Size, "", nil
}

// checkFileSize refuses length zero for a digest that is not that of no bytes.
// A read tells the caller that a file is wrong by ending the answer early, and
// an answer of length zero cannot end early.
func checkFileSize(size int64, digest string) error {
	if size == 0 && digest != digestText(sha256.New()) {
		return errors.New("the registry states length zero for a digest that is not that of an empty file")
	}
	return nil
}

func digestText(sum hash.Hash) string {
	return "sha256:" + hex.EncodeToString(sum.Sum(nil))
}

// readFile answers GET /v1/blob with the file as it is stored. The bytes pass
// through as they come: nothing is written to disk, unpacked or kept.
func (a *contentAPI) readFile(c *gin.Context) {
	repo, digest, failure := fileQuery(c.Request)
	if failure != nil {
		a.writeError(c, *failure)
		return
	}
	if !a.streams.take() {
		a.writeError(c, apiFailure{code: codeBusy, err: errors.New("too many file transfers are in work")})
		return
	}
	defer a.streams.release()
	client, err := contentClient(repo)
	if err != nil {
		a.writeRegistryError(c, repo, codeInternal, err)
		return
	}

	limited, stop := context.WithTimeoutCause(c.Request.Context(), a.limits.streamTimeout, errStreamLimit)
	defer stop()
	ctx, cancel := context.WithCancelCause(limited)
	defer cancel(nil)

	// The registry has its time limit to begin the answer. From then on the
	// idle time counts, for each read.
	begin := time.AfterFunc(a.limits.registryTimeout, func() { cancel(errRegistryLimit) })
	desc, stream, err := client.Repository.Blobs().FetchReference(ctx, digest)
	state := stateOf(ctx)
	begin.Stop()
	if err != nil {
		a.writeRegistryError(c, repo, mapRegistryError(registryRead, nil, state, err), err)
		return
	}
	defer stream.Close()
	if err := checkFileSize(desc.Size, digest); err != nil {
		a.writeRegistryError(c, repo, codeRegistryResponseInvalid, err)
		return
	}

	source := &watchedStream{ctx: ctx, stream: stream, idle: a.limits.idleTimeout, cancel: cancel}
	if code, err := a.sendFile(c, source, desc.Size, digest); err != nil {
		logFailure(c, apiFailure{code: code, err: err})
	}
}

// sendFile writes the headers and then the file, piece by piece. The last
// piece is held back until all bytes are read and have the digest. On any
// failure it stops writing: the answer is then shorter than its stated length,
// the server closes the connection, and the caller sees that the file is not
// whole. The write deadline is left as it is in that case, so that the
// connection cannot hang on its way to being closed.
func (a *contentAPI) sendFile(c *gin.Context, source *watchedStream, size int64, digest string) (apiErrorCode, error) {
	caller := newCallerConnection(c, a.limits.idleTimeout)
	c.Header("Content-Type", fileMediaType)
	c.Header("Content-Length", strconv.FormatInt(size, 10))
	c.Header("X-Content-Type-Options", "nosniff")
	c.Header(digestHeader, digest)
	caller.extendDeadline()
	c.Status(http.StatusOK)
	c.Writer.WriteHeaderNow()
	if err := caller.flush(); err != nil {
		return callerFailureCode(err), err
	}

	sum := sha256.New()
	buffer := make([]byte, min(size, filePieceBytes))
	for left := size; left > 0; {
		piece := buffer[:min(left, filePieceBytes)]
		if code, err := source.fill(piece); err != nil {
			return code, err
		}
		sum.Write(piece)
		left -= int64(len(piece))
		if left == 0 && digestText(sum) != digest {
			return codeDigestMismatch, errors.New("the file at the registry does not have the digest it is stored under")
		}
		for part := range slices.Chunk(piece, fileWriteBytes) {
			// A slow caller must not outlast the time limit of the transfer.
			if state := stateOf(source.ctx); state.err != nil {
				return mapRegistryError(registryRead, nil, state, state.err), state.cause
			}
			caller.extendDeadline()
			if _, err := c.Writer.Write(part); err != nil {
				return callerFailureCode(err), err
			}
		}
		if err := caller.flush(); err != nil {
			return callerFailureCode(err), err
		}
	}
	caller.clearDeadline()
	return "", nil
}

// watchedStream reads a file from the registry and gives up when a read brings
// nothing for the idle time. The time between two reads does not count: then
// the service waits for the caller, not for the registry.
type watchedStream struct {
	ctx    context.Context // the one the stream was opened with
	cancel context.CancelCauseFunc
	stream io.Reader
	idle   time.Duration
}

// fill reads until piece is full. The code is set when the error is.
func (s *watchedStream) fill(piece []byte) (apiErrorCode, error) {
	for filled := 0; filled < len(piece); {
		watch := time.AfterFunc(s.idle, func() { s.cancel(errRegistryIdle) })
		n, err := s.stream.Read(piece[filled:])
		state := stateOf(s.ctx)
		watch.Stop()
		filled += n
		if err != nil && filled < len(piece) {
			err = endedEarly(err)
			return mapRegistryError(registryRead, nil, state, err), err
		}
	}
	return "", nil
}
