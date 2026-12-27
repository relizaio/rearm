package main

import (
	"errors"
	"fmt"
	"os"
	"strconv"
	"time"
)

// contentAPIMode says which of the optional content routes exist.
type contentAPIMode string

const (
	contentAPIOff       contentAPIMode = "off"
	contentAPIRead      contentAPIMode = "read"
	contentAPIReadWrite contentAPIMode = "read-write"
)

// pushPullRoutes says whether /push and /pull exist.
type pushPullRoutes string

const (
	pushPullOn  pushPullRoutes = "on"
	pushPullOff pushPullRoutes = "off"
)

// The settings of the content routes and of the server.
const (
	envContentAPIMode           = "CONTENT_API_MODE"
	envPushPullRoutes           = "PUSH_PULL_ROUTES"
	envPushPullTokenTimeout     = "PUSH_PULL_TOKEN_TIMEOUT_SECONDS"
	envContentMaxBlobBytes      = "CONTENT_API_MAX_BLOB_BYTES"
	envContentMaxManifestBytes  = "CONTENT_API_MAX_MANIFEST_BYTES"
	envContentMaxPageSize       = "CONTENT_API_MAX_PAGE_SIZE"
	envContentMaxStreams        = "CONTENT_API_MAX_STREAMS"
	envContentRegistryTimeout   = "CONTENT_API_REGISTRY_TIMEOUT_SECONDS"
	envContentIdleTimeout       = "CONTENT_API_IDLE_TIMEOUT_SECONDS"
	envContentStreamTimeout     = "CONTENT_API_STREAM_TIMEOUT_SECONDS"
	envServerReadHeaderTimeout  = "SERVER_READ_HEADER_TIMEOUT_SECONDS"
	envServerIdleTimeoutSeconds = "SERVER_IDLE_TIMEOUT_SECONDS"
)

// contentLimits bounds the work of the content routes.
type contentLimits struct {
	maxBlobBytes     int64
	maxManifestBytes int64
	maxPageSize      int
	maxStreams       int
	registryTimeout  time.Duration
	idleTimeout      time.Duration
	streamTimeout    time.Duration
}

// serviceSettings holds the settings that decide which routes exist and how
// long the server waits. limits is filled in only when mode is not off.
type serviceSettings struct {
	mode              contentAPIMode
	pushPull          pushPullRoutes
	limits            contentLimits
	readHeaderTimeout time.Duration
	idleTimeout       time.Duration
}

// loadServiceSettings reads the settings from the environment. An empty value
// is the same as an unset one. The CONTENT_API_* limits are not looked at when
// the mode is off, so they cannot affect a deployment that has the routes off.
func loadServiceSettings() (serviceSettings, error) {
	var s serviceSettings
	var err error
	if s.mode, err = parseContentAPIMode(os.Getenv(envContentAPIMode)); err != nil {
		return serviceSettings{}, err
	}
	if s.pushPull, err = parsePushPullRoutes(os.Getenv(envPushPullRoutes)); err != nil {
		return serviceSettings{}, err
	}

	if _, err = pushPullTokenTimeout(); err != nil {
		return serviceSettings{}, err
	}

	var r settingsReader
	s.readHeaderTimeout = r.seconds(envServerReadHeaderTimeout, 0, 0, 3600)
	s.idleTimeout = r.seconds(envServerIdleTimeoutSeconds, 0, 0, 3600)
	if s.mode != contentAPIOff {
		s.limits = contentLimits{
			maxBlobBytes:     r.number(envContentMaxBlobBytes, 8<<30, 1, 1<<53),
			maxManifestBytes: r.number(envContentMaxManifestBytes, 4<<20, 1, 4<<20),
			maxPageSize:      int(r.number(envContentMaxPageSize, 1000, 1, 10000)),
			maxStreams:       int(r.number(envContentMaxStreams, 16, 1, 1024)),
			registryTimeout:  r.seconds(envContentRegistryTimeout, 30, 1, 3600),
			idleTimeout:      r.seconds(envContentIdleTimeout, 60, 1, 3600),
			streamTimeout:    r.seconds(envContentStreamTimeout, 3600, 1, 86400),
		}
	}
	if r.err != nil {
		return serviceSettings{}, r.err
	}
	return s, nil
}

func parseContentAPIMode(value string) (contentAPIMode, error) {
	switch mode := contentAPIMode(value); mode {
	case "":
		return contentAPIOff, nil
	case contentAPIOff, contentAPIRead, contentAPIReadWrite:
		return mode, nil
	}
	return "", fmt.Errorf("%s must be %s, %s or %s, got %q",
		envContentAPIMode, contentAPIOff, contentAPIRead, contentAPIReadWrite, value)
}

func parsePushPullRoutes(value string) (pushPullRoutes, error) {
	switch routes := pushPullRoutes(value); routes {
	case "":
		return pushPullOn, nil
	case pushPullOn, pushPullOff:
		return routes, nil
	}
	return "", fmt.Errorf("%s must be %s or %s, got %q",
		envPushPullRoutes, pushPullOn, pushPullOff, value)
}

// pushPullTokenTimeout reads the time /push and /pull wait for a token.
func pushPullTokenTimeout() (time.Duration, error) {
	var r settingsReader
	limit := r.seconds(envPushPullTokenTimeout, 30, 1, 3600)
	return limit, r.err
}

// settingsReader reads whole-number settings and keeps the first failure.
type settingsReader struct {
	err error
}

func (r *settingsReader) number(name string, def, min, max int64) int64 {
	value := os.Getenv(name)
	if value == "" {
		return def
	}
	n, err := parseWholeNumber(value, min, max)
	if err != nil && r.err == nil {
		r.err = fmt.Errorf("%s must be a whole number from %d to %d, got %q", name, min, max, value)
	}
	return n
}

func (r *settingsReader) seconds(name string, def, min, max int64) time.Duration {
	return time.Duration(r.number(name, def, min, max)) * time.Second
}

// parseWholeNumber accepts decimal digits only: no sign, space or fraction.
func parseWholeNumber(value string, min, max int64) (int64, error) {
	for i := 0; i < len(value); i++ {
		if value[i] < '0' || value[i] > '9' {
			return 0, errors.New("not a whole number")
		}
	}
	n, err := strconv.ParseInt(value, 10, 64)
	if err != nil {
		return 0, errors.New("not a whole number")
	}
	if n < min || n > max {
		return 0, fmt.Errorf("not in the range %d to %d", min, max)
	}
	return n, nil
}
