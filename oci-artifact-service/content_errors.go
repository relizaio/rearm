package main

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"net"
	"net/http"
	"os"
	"regexp"
	"strconv"
	"time"

	"github.com/gin-gonic/gin"
	"oras.land/oras-go/v2/errdef"
	"oras.land/oras-go/v2/registry/remote/errcode"
)

// apiErrorCode names the cause of a failed call of the content routes. The
// list is closed: apiErrors has one row for each code.
type apiErrorCode string

const (
	codeInvalidRepo             apiErrorCode = "invalid_repo"
	codeInvalidTag              apiErrorCode = "invalid_tag"
	codeInvalidDigest           apiErrorCode = "invalid_digest"
	codeInvalidReference        apiErrorCode = "invalid_reference"
	codeInvalidParameter        apiErrorCode = "invalid_parameter"
	codeInvalidManifest         apiErrorCode = "invalid_manifest"
	codeDigestMismatch          apiErrorCode = "digest_mismatch"
	codeSizeMismatch            apiErrorCode = "size_mismatch"
	codeEmptyFile               apiErrorCode = "empty_file"
	codeBlobUnknown             apiErrorCode = "blob_unknown"
	codeManifestUnknown         apiErrorCode = "manifest_unknown"
	codeNotFound                apiErrorCode = "not_found"
	codeTagExists               apiErrorCode = "tag_exists"
	codeTagChanged              apiErrorCode = "tag_changed"
	codeLengthRequired          apiErrorCode = "length_required"
	codeTooLarge                apiErrorCode = "too_large"
	codeUnsupportedMediaType    apiErrorCode = "unsupported_media_type"
	codeClientTimeout           apiErrorCode = "client_timeout"
	codeClientClosed            apiErrorCode = "client_closed"
	codeBusy                    apiErrorCode = "busy"
	codeRegistryDenied          apiErrorCode = "registry_denied"
	codeRegistryRefused         apiErrorCode = "registry_refused"
	codeRegistryUnsupported     apiErrorCode = "registry_unsupported"
	codeRegistryBusy            apiErrorCode = "registry_busy"
	codeRegistryUnavailable     apiErrorCode = "registry_unavailable"
	codeRegistryTimeout         apiErrorCode = "registry_timeout"
	codeRegistryResponseInvalid apiErrorCode = "registry_response_invalid"
	codeInternal                apiErrorCode = "internal"
)

// apiError is what a code looks like to the caller. The message is fixed: it
// never holds text of the request, of the registry or of a Go error.
type apiError struct {
	status     int
	message    string
	retryAfter int // seconds; 0 sends no Retry-After header
}

var apiErrors = map[apiErrorCode]apiError{
	codeInvalidRepo:             {status: http.StatusBadRequest, message: "The repository name is missing or not allowed."},
	codeInvalidTag:              {status: http.StatusBadRequest, message: "The tag is missing or not valid."},
	codeInvalidDigest:           {status: http.StatusBadRequest, message: "The digest is missing or not a valid sha256 digest."},
	codeInvalidReference:        {status: http.StatusBadRequest, message: "The reference is neither a valid tag nor a valid digest."},
	codeInvalidParameter:        {status: http.StatusBadRequest, message: "A part of the request is missing or not valid."},
	codeInvalidManifest:         {status: http.StatusBadRequest, message: "The manifest is not valid."},
	codeDigestMismatch:          {status: http.StatusBadRequest, message: "The content does not have the given digest."},
	codeSizeMismatch:            {status: http.StatusBadRequest, message: "The request body ended before its stated length."},
	codeEmptyFile:               {status: http.StatusBadRequest, message: "A file of length zero is not stored."},
	codeBlobUnknown:             {status: http.StatusBadRequest, message: "The manifest names a file that is not stored in the repository."},
	codeManifestUnknown:         {status: http.StatusBadRequest, message: "The index names a manifest that is not stored in the repository."},
	codeNotFound:                {status: http.StatusNotFound, message: "The repository, tag, manifest or file was not found."},
	codeTagExists:               {status: http.StatusConflict, message: "The tag exists already."},
	codeTagChanged:              {status: http.StatusConflict, message: "The tag does not name the expected manifest."},
	codeLengthRequired:          {status: http.StatusLengthRequired, message: "The request must state the length of its body."},
	codeTooLarge:                {status: http.StatusRequestEntityTooLarge, message: "The content is larger than allowed."},
	codeUnsupportedMediaType:    {status: http.StatusUnsupportedMediaType, message: "The media type is not supported."},
	codeClientTimeout:           {status: http.StatusRequestTimeout, message: "The client made no progress for too long."},
	codeClientClosed:            {status: http.StatusBadRequest, message: "The client closed the connection before the answer."},
	codeBusy:                    {status: http.StatusServiceUnavailable, message: "The service is busy. Try again.", retryAfter: 1},
	codeRegistryDenied:          {status: http.StatusForbidden, message: "The registry did not allow the operation."},
	codeRegistryRefused:         {status: http.StatusBadGateway, message: "The registry refused the request."},
	codeRegistryUnsupported:     {status: http.StatusNotImplemented, message: "The registry does not support the operation."},
	codeRegistryBusy:            {status: http.StatusServiceUnavailable, message: "The registry is busy. Try again.", retryAfter: 5},
	codeRegistryUnavailable:     {status: http.StatusBadGateway, message: "The registry is not available."},
	codeRegistryTimeout:         {status: http.StatusGatewayTimeout, message: "The registry call took too long."},
	codeRegistryResponseInvalid: {status: http.StatusBadGateway, message: "The answer of the registry is not valid."},
	codeInternal:                {status: http.StatusInternalServerError, message: "The service failed."},
}

// The causes the service gives to a context it ends itself. A context that
// ended with none of them was ended by the server because the caller left.
var (
	errRegistryIdle  = errors.New("no progress at the registry for the idle time")
	errRegistryLimit = errors.New("the registry time limit ran out")
	errStreamLimit   = errors.New("the stream time limit ran out")
)

// What can go wrong while the body of a request is read.
var (
	errClientIdle   = errors.New("the client sent nothing for the idle time")
	errBodyTooShort = errors.New("the request body ended before its stated length")
	errBodyDigest   = errors.New("the request body does not have the given digest")
)

// serviceError marks a failure of the service's own code, as opposed to one
// that a registry call returned.
type serviceError struct{ err error }

func (e *serviceError) Error() string { return e.err.Error() }
func (e *serviceError) Unwrap() error { return e.err }

// contextState is the state of a context at one moment.
type contextState struct {
	err   error
	cause error
}

// stateOf takes the state of ctx. Take it in the statement after the registry
// call that was given ctx, and of exactly that context: any clean-up may end
// the context too, and would then hide what happened.
func stateOf(ctx context.Context) contextState {
	return contextState{err: ctx.Err(), cause: context.Cause(ctx)}
}

// registryOperation says which way content goes in a registry call.
type registryOperation int

const (
	registryRead registryOperation = iota
	registryWrite
)

// mapRegistryError gives the code for a failed registry call. bodyFailure is
// the first failure of the reader of the request body, nil when there is none
// or the call sends no body. state is that of the context given to the call.
//
// The order matters. A failed read of the request body and a caller that
// leaves both end the context, and the library may then return the error of
// the context in place of what happened, so the error is looked at last.
func mapRegistryError(op registryOperation, bodyFailure error, state contextState, err error) apiErrorCode {
	if code, ok := bodyFailureCode(bodyFailure); ok {
		return code
	}
	if code, ok := bodyFailureCode(err); ok {
		return code
	}
	if state.err != nil {
		for _, own := range []error{errRegistryIdle, errRegistryLimit, errStreamLimit} {
			if errors.Is(state.cause, own) {
				return codeRegistryTimeout
			}
		}
		return codeClientClosed
	}

	var own *serviceError
	if errors.As(err, &own) {
		return codeInternal
	}
	var none *unanswered
	if errors.As(err, &none) {
		return unansweredCode(op, none)
	}
	code := answerCode(op, err)
	// A call that sends no content gives "not found" or a code that speaks
	// about the registry or the call.
	if op == registryRead && code != codeNotFound {
		return failedLookupCode(code)
	}
	return code
}

// unansweredCode is the code for a call that ended without an answer to it.
// Such a call knows nothing about the content, and nothing about what the
// registry supports, whatever the error holds: a status in it is that of
// another request.
func unansweredCode(op registryOperation, none *unanswered) apiErrorCode {
	if step := none.refusedStep(); step != nil && step.StatusCode == http.StatusRequestTimeout {
		// The step ran out of time. That can pass, so the code is one that a
		// caller tries again.
		return codeRegistryUnavailable
	}
	code := failedLookupCode(answerCode(op, none.err))
	if code == codeRegistryUnsupported {
		return codeRegistryRefused
	}
	return code
}

// answerCode reads an error as the answer of the registry to the call.
func answerCode(op registryOperation, err error) apiErrorCode {
	if errors.Is(err, errdef.ErrNotFound) {
		return codeNotFound
	}
	if errors.Is(err, errdef.ErrSizeExceedsLimit) {
		if op == registryWrite {
			return codeTooLarge
		}
		return codeRegistryResponseInvalid
	}
	var answer *errcode.ErrorResponse
	if errors.As(err, &answer) {
		return registryAnswerCode(answer)
	}
	var netErr net.Error
	if errors.As(err, &netErr) || errors.Is(err, io.ErrUnexpectedEOF) {
		return codeRegistryUnavailable
	}
	return codeRegistryResponseInvalid
}

func bodyFailureCode(err error) (apiErrorCode, bool) {
	switch {
	case errors.Is(err, errClientIdle):
		return codeClientTimeout, true
	case errors.Is(err, errBodyTooShort):
		return codeSizeMismatch, true
	case errors.Is(err, errBodyDigest):
		return codeDigestMismatch, true
	}
	return "", false
}

func registryAnswerCode(answer *errcode.ErrorResponse) apiErrorCode {
	switch status := answer.StatusCode; {
	case status == http.StatusUnauthorized, status == http.StatusForbidden:
		return codeRegistryDenied
	case status == http.StatusNotFound:
		return codeNotFound
	case status == http.StatusMethodNotAllowed:
		return codeRegistryUnsupported
	case status == http.StatusRequestEntityTooLarge:
		return codeTooLarge
	case status == http.StatusTooManyRequests:
		return codeRegistryBusy
	case status == http.StatusBadRequest:
		switch firstRegistryCode(answer) {
		case errcode.ErrorCodeDigestInvalid:
			return codeDigestMismatch
		case errcode.ErrorCodeManifestBlobUnknown, errcode.ErrorCodeBlobUnknown:
			return codeBlobUnknown
		case errcode.ErrorCodeUnsupported:
			return codeRegistryUnsupported
		}
		return codeRegistryRefused
	case status >= 400 && status < 500:
		return codeRegistryRefused
	case status >= 500:
		return codeRegistryUnavailable
	}
	return codeRegistryResponseInvalid
}

func firstRegistryCode(answer *errcode.ErrorResponse) string {
	if len(answer.Errors) == 0 {
		return ""
	}
	return answer.Errors[0].Code
}

// apiFailure is a failed call. detail names the part of the request that
// failed, in words of the service or as a value that passed its check, and
// goes into the answer. err goes into the log only. bodyRead says that the
// request body was read to its end before the call failed.
type apiFailure struct {
	code     apiErrorCode
	detail   string
	err      error
	bodyRead bool
}

type errorAnswer struct {
	Error errorAnswerBody `json:"error"`
}

type errorAnswerBody struct {
	Code    apiErrorCode `json:"code"`
	Message string       `json:"message"`
	Detail  string       `json:"detail,omitempty"`
}

// writeError logs a failed call and answers it. It is the one way a handler of
// the content routes ends a failed call: a handler that returns without
// writing would send an empty 200.
func (a *contentAPI) writeError(c *gin.Context, failure apiFailure) {
	logFailure(c, failure)
	row, ok := apiErrors[failure.code]
	if !ok {
		failure = apiFailure{code: codeInternal, bodyRead: failure.bodyRead}
		row = apiErrors[codeInternal]
	}
	if statesBody(c.Request) && !failure.bodyRead {
		beforeAnswer(c)
	}
	c.Header("X-Error-Code", string(failure.code))
	if row.retryAfter > 0 {
		c.Header("Retry-After", strconv.Itoa(row.retryAfter))
	}
	// The call is logged as failed already; a caller that is gone or takes
	// nothing does not see the answer, and there is nothing more to do for it.
	_ = a.writeJSON(c, row.status, errorAnswer{errorAnswerBody{
		Code: failure.code, Message: row.message, Detail: failure.detail,
	}})
}

// beforeAnswer prepares an error answer to a request whose body was not read.
// When an answer starts, the server first tries to read what is left of a
// small request body, and a caller that stated a body and sends none would
// hold the handler there. A read deadline in the past ends that read at once;
// it is not set back, since the connection is closed after the answer.
func beforeAnswer(c *gin.Context) {
	_ = http.NewResponseController(c.Writer).SetReadDeadline(time.Unix(1, 0))
	c.Header("Connection", "close")
}

// statesBody reports whether the request says that it has a body: a length
// other than zero, or a body in chunks, for which the length is -1.
func statesBody(r *http.Request) bool {
	return r.ContentLength != 0
}

// writeJSON writes a whole answer in JSON.
func (a *contentAPI) writeJSON(c *gin.Context, status int, answer any) error {
	body, err := json.Marshal(answer)
	if err != nil {
		return err
	}
	return a.writeWhole(c, status, "application/json", int64(len(body)), body)
}

// writeWhole writes a whole answer under one write deadline, so a caller that
// takes nothing cannot hold the handler. The flush makes the last bytes leave
// while the deadline stands; the deadline is then cleared, so a connection
// that is kept open does not carry it into its next request. The length is
// given apart from the body, since the answer to a HEAD has a length only.
func (a *contentAPI) writeWhole(c *gin.Context, status int, mediaType string, length int64, body []byte) error {
	caller := newCallerConnection(c, a.limits.idleTimeout)
	caller.extendDeadline()
	defer caller.clearDeadline()

	c.Header("Content-Type", mediaType)
	c.Header("Content-Length", strconv.FormatInt(length, 10))
	c.Header("X-Content-Type-Options", "nosniff")
	c.Status(status)
	if _, err := c.Writer.Write(body); err != nil {
		return err
	}
	return caller.flush()
}

// callerConnection sets the write deadline of the connection to the caller.
type callerConnection struct {
	controller *http.ResponseController
	idle       time.Duration
}

// newCallerConnection works on the writer below that of gin, whose own Flush
// drops the error. A writer without deadlines (a recorder in a test) returns
// http.ErrNotSupported, which changes nothing here.
func newCallerConnection(c *gin.Context, idle time.Duration) callerConnection {
	var below http.ResponseWriter = c.Writer
	if wrapper, ok := below.(interface{ Unwrap() http.ResponseWriter }); ok {
		below = wrapper.Unwrap()
	}
	return callerConnection{http.NewResponseController(below), idle}
}

// extendDeadline gives the caller the idle time from now for the next write.
func (w callerConnection) extendDeadline() {
	_ = w.controller.SetWriteDeadline(time.Now().Add(w.idle))
}

func (w callerConnection) clearDeadline() {
	_ = w.controller.SetWriteDeadline(time.Time{})
}

func (w callerConnection) flush() error {
	if err := w.controller.Flush(); err != nil && !errors.Is(err, http.ErrNotSupported) {
		return err
	}
	return nil
}

// writeAnswer writes a successful answer and logs when the caller did not
// take it.
func (a *contentAPI) writeAnswer(c *gin.Context, status int, answer any) {
	logCallerFailure(c, a.writeJSON(c, status, answer))
}

// logCallerFailure logs a failed write of an answer; nil logs nothing.
func logCallerFailure(c *gin.Context, err error) {
	if err != nil {
		logFailure(c, apiFailure{code: callerFailureCode(err), err: err})
	}
}

// callerFailureCode gives the code for a failed write to the caller.
func callerFailureCode(err error) apiErrorCode {
	if errors.Is(err, os.ErrDeadlineExceeded) {
		return codeClientTimeout
	}
	return codeClientClosed
}

// maxLoggedErrorBytes cuts the text of an error in the log.
const maxLoggedErrorBytes = 512

// registryCodes are the error codes of the distribution specification. Any
// other code a registry sends is logged as otherRegistryCode.
var registryCodes = map[string]bool{
	errcode.ErrorCodeBlobUnknown:         true,
	errcode.ErrorCodeBlobUploadInvalid:   true,
	errcode.ErrorCodeBlobUploadUnknown:   true,
	errcode.ErrorCodeDigestInvalid:       true,
	errcode.ErrorCodeManifestBlobUnknown: true,
	errcode.ErrorCodeManifestInvalid:     true,
	errcode.ErrorCodeManifestUnknown:     true,
	errcode.ErrorCodeNameInvalid:         true,
	errcode.ErrorCodeNameUnknown:         true,
	errcode.ErrorCodeSizeInvalid:         true,
	errcode.ErrorCodeUnauthorized:        true,
	errcode.ErrorCodeDenied:              true,
	errcode.ErrorCodeUnsupported:         true,
	"TOOMANYREQUESTS":                    true,
}

const otherRegistryCode = "other"

// logFailure writes one line for a failed call.
func logFailure(c *gin.Context, failure apiFailure) {
	fields := []any{
		"route", c.Request.Method + " " + c.FullPath(),
		"code", string(failure.code),
	}
	var none *unanswered
	if errors.As(failure.err, &none) {
		// No status and no text of the registry: it did not answer the call.
		logged := none.err
		if step := none.refusedStep(); step != nil {
			fields = append(fields, "token_status", step.StatusCode)
			logged = step
		}
		getLogger().Errorw("Content route failed", append(fields, "error", loggedError(logged))...)
		return
	}
	var answer *errcode.ErrorResponse
	if errors.As(failure.err, &answer) {
		fields = append(fields, "registry_status", answer.StatusCode)
		if code := firstRegistryCode(answer); registryCodes[code] {
			fields = append(fields, "registry_code", code)
		} else if code != "" {
			fields = append(fields, "registry_code", otherRegistryCode)
		}
	}
	if failure.err != nil {
		fields = append(fields, "error", loggedError(failure.err))
	}
	getLogger().Errorw("Content route failed", fields...)
}

// addressSign is what makes a word outside quotes an address.
const addressSign = `(?://|:/|[@\\]|[?#][^\s"])`

var (
	// textPart is a part of an error text that withoutPaths looks at: a quoted
	// text with its quotes, a word outside quotes that is an address, up to
	// the next white space, or another word.
	textPart    = regexp.MustCompile(`(?s)"(?:\\.|[^"\\])*"?|[^\s"]*?` + addressSign + `\S*|[^\s"]+`)
	addressWord = regexp.MustCompile(addressSign)
	// plainWords is a quoted text that holds no address, such as the name of
	// a header or of an operation.
	plainWords = regexp.MustCompile(`^[A-Za-z0-9 ._+-]*$`)
	// wholeAddress matches an address with its scheme, host and port. A login
	// before the host is left out. No @ may follow the host: what stands
	// before it could be a login then.
	wholeAddress = regexp.MustCompile(`(?s)^([A-Za-z][A-Za-z0-9+.-]*://)(?:[^/?#@\s"\\]*@)?` +
		`([A-Za-z0-9._-]+(?::[0-9]{1,5})?|\[[0-9A-Fa-f:.]+\](?::[0-9]{1,5})?)(?:[/?#\s][^@]*)?$`)
)

// withoutPaths shortens the addresses that it finds in the text of an error to
// at most scheme, host and port. A registry may send a client to an address
// that holds a signature or names an open upload, and such an address works for
// anyone who has it. A quoted text other than plain words is taken for an
// address, and what cannot be read as one with scheme and host is left out.
// Pieces of such an address may be quoted after it, for example what stands
// at the place of its port. So every quoted text after it is left out as well.
func withoutPaths(text string) string {
	leftOut := false
	short := func(address string) string {
		if m := wholeAddress.FindStringSubmatch(address); m != nil {
			return m[1] + m[2] + "/..."
		}
		leftOut = true
		return "..."
	}
	return textPart.ReplaceAllStringFunc(text, func(part string) string {
		if part[0] != '"' {
			if addressWord.MatchString(part) {
				return short(part)
			}
			return part
		}
		quoted, err := strconv.Unquote(part)
		if err == nil && quoted == "" {
			return part
		}
		if err != nil || leftOut {
			leftOut = true
			return `"..."`
		}
		if plainWords.MatchString(quoted) {
			return part
		}
		return `"` + short(quoted) + `"`
	})
}

// loggedError gives the text of an error as a log line holds it.
func loggedError(err error) string {
	return loggableText(withoutPaths(err.Error()))
}

// loggableText replaces control bytes by spaces, so that text from a registry
// cannot start a line of its own in the log, and cuts the text.
func loggableText(text string) string {
	b := []byte(text)
	if len(b) > maxLoggedErrorBytes {
		b = b[:maxLoggedErrorBytes]
	}
	for i, ch := range b {
		if ch < 0x20 || ch == 0x7f {
			b[i] = ' '
		}
	}
	return string(b)
}
