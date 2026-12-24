package main

import (
	"reflect"
	"strings"
	"testing"
	"time"

	"github.com/gin-gonic/gin"
)

// contentSettingNames are the settings that count only while the content
// routes are on.
var contentSettingNames = []string{
	envContentMaxBlobBytes, envContentMaxManifestBytes, envContentMaxPageSize, envContentMaxStreams,
	envContentRegistryTimeout, envContentIdleTimeout, envContentStreamTimeout,
}

var readingRoutes = []string{
	"GET /v1/tags", "GET /v1/manifest", "HEAD /v1/manifest", "GET /v1/blob", "HEAD /v1/blob",
}

func assertRoutes(t *testing.T, want ...string) {
	t.Helper()
	r, _ := buildRouter(t)
	wanted := map[string]bool{}
	for _, route := range want {
		wanted[route] = true
	}
	got := routesOf(r)
	for _, route := range got {
		if !wanted[route] {
			t.Errorf("unexpected route %q", route)
		}
		delete(wanted, route)
	}
	for route := range wanted {
		t.Errorf("route %q is missing from %v", route, got)
	}
}

func TestRoutesAreTheOldOnesWhileContentRoutesAreOff(t *testing.T) {
	for _, mode := range []string{"", "off"} {
		t.Run("mode="+mode, func(t *testing.T) {
			t.Setenv(envContentAPIMode, mode)
			assertRoutes(t, wantRoutes...)
		})
	}
}

func TestReadModeAddsTheReadingRoutes(t *testing.T) {
	t.Setenv(envContentAPIMode, "read")
	assertRoutes(t, append(append([]string{}, wantRoutes...), readingRoutes...)...)
}

func TestReadWriteModeHasTheReadingAndTheWritingRoutes(t *testing.T) {
	t.Setenv(envContentAPIMode, "read-write")
	assertRoutes(t, append(append([]string{"PUT /v1/blob", "PUT /v1/manifest"}, wantRoutes...), readingRoutes...)...)
}

func TestBadModeIsASettingsErrorAndAddsNoRoute(t *testing.T) {
	for _, mode := range []string{"on", "READ", "write", "read,write", " read", "read\n"} {
		t.Run(mode, func(t *testing.T) {
			t.Setenv(envContentAPIMode, mode)
			_, err := loadServiceSettings()
			if err == nil {
				t.Fatal("the mode was accepted")
			}
			for _, part := range []string{envContentAPIMode, "off", "read", "read-write"} {
				if !strings.Contains(err.Error(), part) {
					t.Errorf("error %q does not name %q", err, part)
				}
			}
			assertRoutes(t, wantRoutes...)
		})
	}
}

func TestDefaultSettings(t *testing.T) {
	t.Setenv(envContentAPIMode, "read")
	got, err := loadServiceSettings()
	if err != nil {
		t.Fatal(err)
	}
	want := serviceSettings{
		mode:     contentAPIRead,
		pushPull: pushPullOn,
		limits: contentLimits{
			maxBlobBytes:     8589934592,
			maxManifestBytes: 4194304,
			maxPageSize:      1000,
			maxStreams:       16,
			registryTimeout:  30 * time.Second,
			idleTimeout:      60 * time.Second,
			streamTimeout:    3600 * time.Second,
		},
	}
	if got != want {
		t.Errorf("settings = %+v, want %+v", got, want)
	}
}

func TestLimitsAreCheckedAtTheirBounds(t *testing.T) {
	limits := func(s serviceSettings) contentLimits { return s.limits }
	cases := []struct {
		name          string
		low, high     string
		below, above  string
		read          func(serviceSettings) int64
		lowInt, hiInt int64
	}{
		{envContentMaxBlobBytes, "1", "9007199254740992", "0", "9007199254740993",
			func(s serviceSettings) int64 { return limits(s).maxBlobBytes }, 1, 1 << 53},
		{envContentMaxManifestBytes, "1", "4194304", "0", "4194305",
			func(s serviceSettings) int64 { return limits(s).maxManifestBytes }, 1, 4194304},
		{envContentMaxPageSize, "1", "10000", "0", "10001",
			func(s serviceSettings) int64 { return int64(limits(s).maxPageSize) }, 1, 10000},
		{envContentMaxStreams, "1", "1024", "0", "1025",
			func(s serviceSettings) int64 { return int64(limits(s).maxStreams) }, 1, 1024},
		{envContentRegistryTimeout, "1", "3600", "0", "3601",
			func(s serviceSettings) int64 { return int64(limits(s).registryTimeout / time.Second) }, 1, 3600},
		{envContentIdleTimeout, "1", "3600", "0", "3601",
			func(s serviceSettings) int64 { return int64(limits(s).idleTimeout / time.Second) }, 1, 3600},
		{envContentStreamTimeout, "1", "86400", "0", "86401",
			func(s serviceSettings) int64 { return int64(limits(s).streamTimeout / time.Second) }, 1, 86400},
		{envServerReadHeaderTimeout, "0", "3600", "-1", "3601",
			func(s serviceSettings) int64 { return int64(s.readHeaderTimeout / time.Second) }, 0, 3600},
		{envServerIdleTimeoutSeconds, "0", "3600", "-1", "3601",
			func(s serviceSettings) int64 { return int64(s.idleTimeout / time.Second) }, 0, 3600},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			t.Setenv(envContentAPIMode, "read")
			for value, want := range map[string]int64{c.low: c.lowInt, c.high: c.hiInt} {
				t.Setenv(c.name, value)
				s, err := loadServiceSettings()
				if err != nil {
					t.Errorf("%q was refused: %v", value, err)
				} else if got := c.read(s); got != want {
					t.Errorf("%q gives %d, want %d", value, got, want)
				}
			}
			for _, value := range []string{c.below, c.above, "abc", "1.5", "+5", " 5", "5\n", "0x5", "99999999999999999999"} {
				t.Setenv(c.name, value)
				if _, err := loadServiceSettings(); err == nil {
					t.Errorf("%q was accepted", value)
				} else if !strings.Contains(err.Error(), c.name) {
					t.Errorf("error %q does not name the setting", err)
				}
				assertRoutes(t, wantRoutes...)
			}
		})
	}
}

func TestContentSettingsAreNotReadWhileTheRoutesAreOff(t *testing.T) {
	for _, name := range contentSettingNames {
		t.Setenv(name, "abc")
	}
	s, err := loadServiceSettings()
	if err != nil {
		t.Fatalf("a content setting was read: %v", err)
	}
	if s.limits != (contentLimits{}) {
		t.Errorf("limits = %+v, want none", s.limits)
	}
	assertRoutes(t, wantRoutes...)
}

func TestPushPullRoutesSetting(t *testing.T) {
	for _, value := range []string{"", "on"} {
		t.Setenv(envPushPullRoutes, value)
		assertRoutes(t, wantRoutes...)
	}
	t.Setenv(envPushPullRoutes, "off")
	assertRoutes(t, "GET /health")
	t.Setenv(envContentAPIMode, "read")
	assertRoutes(t, append([]string{"GET /health"}, readingRoutes...)...)

	for _, value := range []string{"false", "OFF", "0"} {
		t.Setenv(envPushPullRoutes, value)
		if _, err := loadServiceSettings(); err == nil {
			t.Errorf("%q was accepted", value)
		} else if !strings.Contains(err.Error(), envPushPullRoutes) {
			t.Errorf("error %q does not name the setting", err)
		}
	}
}

func TestServerTimeLimitsComeFromTheSettings(t *testing.T) {
	cases := []struct {
		name, readHeader, idle string
		want                   map[string]time.Duration
	}{
		{"unset", "", "", nil},
		{"set", "10", "120", map[string]time.Duration{
			"ReadHeaderTimeout": 10 * time.Second, "IdleTimeout": 120 * time.Second}},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			t.Setenv(envServerReadHeaderTimeout, c.readHeader)
			t.Setenv(envServerIdleTimeoutSeconds, c.idle)
			s, err := loadServiceSettings()
			if err != nil {
				t.Fatal(err)
			}
			server := newServer(s, gin.New())
			if server.Addr != ":8083" || server.Handler == nil {
				t.Errorf("address %q, handler %v", server.Addr, server.Handler)
			}
			if server.MaxHeaderBytes != 0 {
				t.Errorf("MaxHeaderBytes = %d, want the default", server.MaxHeaderBytes)
			}
			fields := reflect.ValueOf(server).Elem()
			for i := 0; i < fields.NumField(); i++ {
				if fields.Type().Field(i).Type != reflect.TypeOf(time.Duration(0)) {
					continue
				}
				name := fields.Type().Field(i).Name
				if got := time.Duration(fields.Field(i).Int()); got != c.want[name] {
					t.Errorf("%s = %v, want %v", name, got, c.want[name])
				}
			}
		})
	}
}
