package main

import (
	"context"
	"crypto/sha256"
	"errors"
	"fmt"
	"hash"
	"io"
	"net/http"
	"os"
	"sync"
	"time"

	"github.com/gin-gonic/gin"
	"github.com/opencontainers/go-digest"
	ocispec "github.com/opencontainers/image-spec/specs-go/v1"
	"oras.land/oras-go/v2/registry/remote"
	"oras.land/oras-go/v2/registry/remote/auth"
	"oras.land/oras-go/v2/registry/remote/retry"
)

type fileStoredAnswer struct {
	Digest string `json:"digest"`
	Size   int64  `json:"size"`
}

// fileUpload is what an upload request states about its file.
type fileUpload struct {
	repo   string
	digest string
	size   int64
}

// parseFileUpload checks everything about an upload that can be checked
// without its body.
func parseFileUpload(r *http.Request, maxBytes int64) (fileUpload, *apiFailure) {
	query, failure := parseQuery(r, "repo", "digest")
	if failure != nil {
		return fileUpload{}, failure
	}
	repo, digest, failure := fileParameters(query)
	if failure != nil {
		return fileUpload{}, failure
	}
	size, failure := statedLength(r, maxBytes)
	if failure != nil {
		return fileUpload{}, failure
	}
	if size == 0 && digest != digestText(sha256.New()) {
		return fileUpload{}, &apiFailure{code: codeDigestMismatch, err: errBodyDigest}
	}
	return fileUpload{repo: repo, digest: digest, size: size}, nil
}

// statedLength gives the length a request states for its body. It must state
// one, of at most maxBytes.
func statedLength(r *http.Request, maxBytes int64) (int64, *apiFailure) {
	// The server takes a request without a length for one of length zero, and
	// gives -1 for a body in chunks.
	size := r.ContentLength
	if size < 0 || r.Header.Get("Content-Length") == "" {
		return 0, &apiFailure{code: codeLengthRequired, err: errors.New("the request states no length")}
	}
	if size > maxBytes {
		return 0, &apiFailure{code: codeTooLarge, err: fmt.Errorf("a body of %d bytes is more than allowed", size)}
	}
	return size, nil
}

// storeFile answers PUT /v1/blob: it passes the request body on to the
// registry as it comes, with no copy on disk, and stores it under the digest
// the caller states. It answers 201 only after the registry has the whole
// file and has said that it is stored.
func (a *contentAPI) storeFile(c *gin.Context) {
	upload, failure := parseFileUpload(c.Request, a.limits.maxBlobBytes)
	if failure != nil {
		a.writeError(c, *failure)
		return
	}
	if !a.streams.take() {
		a.writeError(c, apiFailure{code: codeBusy, err: errors.New("too many file transfers are in work")})
		return
	}
	defer a.streams.release()
	repository, err := newUploadRepository(upload)
	if err != nil {
		a.writeError(c, apiFailure{code: codeInternal, err: err})
		return
	}

	limited, stop := context.WithTimeoutCause(c.Request.Context(), a.limits.streamTimeout, errStreamLimit)
	defer stop()
	ctx, cancel := context.WithCancelCause(limited)
	defer cancel(nil)

	controller := http.NewResponseController(c.Writer)
	body := newVerifyingReader(c.Request.Body, upload.size, upload.digest)
	body.idle, body.registryLimit, body.cancel = a.limits.idleTimeout, a.limits.registryTimeout, cancel
	body.setReadDeadline = func(deadline time.Time) { _ = controller.SetReadDeadline(deadline) }
	var content io.Reader = body
	if upload.size == 0 {
		content = http.NoBody
	}

	body.waitForRegistry()
	err = repository.Blobs().Push(ctx, ocispec.Descriptor{
		MediaType: fileMediaType, Digest: digest.Digest(upload.digest), Size: upload.size,
	}, content)
	state := stateOf(ctx) // before shut, which may end the context
	body.shut()

	code, err := uploadResult(body, state, err)
	if err != nil {
		a.writeError(c, apiFailure{code: code, err: err, bodyRead: body.atEnd()})
		return
	}
	c.Header(digestHeader, upload.digest)
	a.writeAnswer(c, http.StatusCreated, fileStoredAnswer{Digest: upload.digest, Size: upload.size})
}

// uploadResult decides how an upload ended from what the reader of the body
// saw, the state of the context and the error of the registry call. The code
// is set when the error is.
func uploadResult(body *verifyingReader, state contextState, err error) (apiErrorCode, error) {
	bodyFailure := body.firstFailure()
	if err != nil {
		return mapRegistryError(registryWrite, bodyFailure, state, err), err
	}
	// A registry may answer success without having read the whole file.
	if bodyFailure != nil {
		return mapRegistryError(registryWrite, bodyFailure, state, bodyFailure), bodyFailure
	}
	if !body.atEnd() {
		return codeRegistryResponseInvalid, errors.New("the registry answered success before it had the whole file")
	}
	return "", nil
}

// uploadHTTPClient makes a connection of its own for each request of an upload.
// A transport puts a connection back for others to use just before it hands
// over the answer that came on it. When the next request on it is an upload
// that breaks off in that moment, the first request fails too, although its
// answer was there. Broken uploads are common enough to keep them apart.
var uploadHTTPClient = func() *http.Client {
	transport := http.DefaultTransport.(*http.Transport).Clone()
	transport.DisableKeepAlives = true
	return &http.Client{Transport: retry.NewTransport(transport)}
}()

// newUploadRepository builds a repository value for one upload. It has the
// host and login of NewOrasClient, and the HTTP client of uploads; the cached
// clients, which other requests use, are not touched.
func newUploadRepository(upload fileUpload) (*remote.Repository, error) {
	client, err := NewOrasClient(upload.repo)
	if err != nil {
		return nil, err
	}
	if login, ok := client.Repository.Client.(*auth.Client); ok {
		login.Client = uploadHTTPClient
	}
	client.Repository.Client = &storedDigestClient{client: client.Repository.Client, digest: upload.digest}
	return client.Repository, nil
}

// storedDigestClient refuses the answer of a registry that says it stored the
// file under another digest. The library does not look at that header.
type storedDigestClient struct {
	client remote.Client
	digest string
}

func (s *storedDigestClient) Do(req *http.Request) (*http.Response, error) {
	resp, err := s.client.Do(req)
	if err != nil || resp.StatusCode != http.StatusCreated {
		return resp, err
	}
	if stored := resp.Header.Get(digestHeader); stored != "" && stored != s.digest {
		resp.Body.Close()
		return nil, fmt.Errorf("the registry stored the file under another digest: %q", stored)
	}
	return resp, nil
}

// errReaderShut is what a read gets after shut. It says nothing about the body.
var errReaderShut = errors.New("the request body is no longer read")

// verifyingReader reads the body of an upload for the registry call. It counts
// and hashes the bytes, and it hands on the last ones only when the whole body
// has the stated digest: with a wrong digest the registry never gets the whole
// file and cannot store it.
//
// It also knows whom the upload is waiting for. While a read is in work that
// is the caller, and the read deadline of the connection counts. At all other
// times it is the registry, and the one timer of the reader counts: with the
// registry limit before the first read and after the last byte, with the idle
// time in between.
//
// The HTTP client reads on a goroutine of its own and may still do so when the
// registry call has returned. After shut no read touches the body, the
// connection or the timer.
type verifyingReader struct {
	body            io.Reader
	digest          string
	idle            time.Duration
	registryLimit   time.Duration
	cancel          context.CancelCauseFunc // ends the registry call
	setReadDeadline func(time.Time)         // of the connection to the caller

	mu      sync.Mutex
	done    *sync.Cond // a read is no longer in work
	reading bool
	closed  bool
	left    int64 // bytes of the stated length still to come
	sum     hash.Hash
	failure error // the first one, which all later reads return
	timer   *time.Timer
}

func newVerifyingReader(body io.Reader, size int64, digest string) *verifyingReader {
	r := &verifyingReader{body: body, digest: digest, left: size, sum: sha256.New()}
	r.done = sync.NewCond(&r.mu)
	return r
}

// waitForRegistry gives the registry its time limit to begin the upload. Call
// it just before the registry call. The first read ends it; for a file of
// length zero, which is never read, shut does.
func (r *verifyingReader) waitForRegistry() {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.startTimer(r.registryLimit, errRegistryLimit)
}

// startTimer and stopTimer are called with the lock held.
func (r *verifyingReader) startTimer(limit time.Duration, cause error) {
	r.timer = time.AfterFunc(limit, func() { r.cancel(cause) })
}

func (r *verifyingReader) stopTimer() {
	if r.timer != nil {
		r.timer.Stop()
	}
}

func (r *verifyingReader) Read(p []byte) (int, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	switch {
	case r.failure != nil:
		return 0, r.failure
	case r.left == 0:
		return 0, io.EOF
	case r.closed:
		return 0, errReaderShut
	case len(p) == 0:
		return 0, nil
	}
	p = p[:min(int64(len(p)), r.left)]
	r.stopTimer()
	r.setReadDeadline(time.Now().Add(r.idle))
	r.reading = true
	r.mu.Unlock()
	n, err := r.body.Read(p)
	r.mu.Lock()
	r.reading = false
	r.done.Broadcast()
	if r.closed {
		return 0, errReaderShut
	}

	r.sum.Write(p[:n])
	r.left -= int64(n)
	if r.left == 0 {
		// The server watches the connection from here on, and would take a
		// deadline that runs out for a caller that left.
		r.setReadDeadline(time.Time{})
		r.startTimer(r.registryLimit, errRegistryLimit)
		if digestText(r.sum) != r.digest {
			r.failure = errBodyDigest
			return 0, r.failure
		}
		return n, nil
	}
	if err != nil {
		r.failure = errBodyTooShort
		if errors.Is(err, os.ErrDeadlineExceeded) {
			r.failure = errClientIdle
		}
		return 0, r.failure
	}
	r.startTimer(r.idle, errRegistryIdle)
	return n, nil
}

// shut ends the use of the body, the connection and the timer. A read that is
// in work is ended by a deadline in the past, and is not a failure of the
// caller. shut returns when that read has.
func (r *verifyingReader) shut() {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.closed = true
	r.stopTimer()
	if r.reading {
		r.setReadDeadline(time.Unix(1, 0))
	}
	for r.reading {
		r.done.Wait()
	}
}

// firstFailure gives what went wrong first with the body, nil when nothing
// did. The error of the registry call may name a consequence of it instead.
func (r *verifyingReader) firstFailure() error {
	r.mu.Lock()
	defer r.mu.Unlock()
	return r.failure
}

// atEnd reports whether the body was read to its stated length.
func (r *verifyingReader) atEnd() bool {
	r.mu.Lock()
	defer r.mu.Unlock()
	return r.left == 0
}
