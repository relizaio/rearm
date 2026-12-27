package main

import (
	"bytes"
	"net/http"
	"net/http/httptest"
	"testing"
)

// The old routes answer the same as ever when no token is given: the status
// and the whole body, but for the address of the token place, of which the
// body holds the scheme, host and port. The body is compared by its digest,
// with the address of the registry, which is another one in each run, written
// as "registry", and with the whole address of the token place put back.
func TestOldRoutesWithoutAToken(t *testing.T) {
	routes := []struct {
		name   string
		method string // of the request that is answered with the request for a token
		rounds int    // "pull" tries five times itself, and asks for a token each time
		status int
		lines  int // log lines with an error
		send   func(*testing.T, *httptest.Server) serviceAnswer
		// bodies has the digest of the body for each kind of failure that is tried.
		bodies map[string]string
	}{
		{name: "push", method: http.MethodHead, rounds: 1, status: 400, lines: 2,
			send: func(t *testing.T, service *httptest.Server) serviceAnswer {
				contentType, body := pushForm(t, testRepo, "v1", []byte("a file"))
				return send(t, service, http.MethodPost, "/push", contentType, body)
			},
			bodies: map[string]string{
				"404":                                 "sha256:6d7e426d519169a76683ff58a3f81248fe4136c5f4580c71eb656ba3e5204a33",
				"404 with a registry code":            "sha256:6092630fb82576755111c00ebf7d8c499ac91f8f259c28ce11b549f3a8d17ab2",
				"404 with a page":                     "sha256:6d7e426d519169a76683ff58a3f81248fe4136c5f4580c71eb656ba3e5204a33",
				"307 to a path that answers 404":      "sha256:b04ae5ca046c9300df4a8fe083ff1b88d3412c0cc796ca361d143c8d69f676a8",
				"400":                                 "sha256:f345c75ec3c3671c2ca2f3986310af98c9ad4257bb80e42b7b376ffe4f296865",
				"400 with the code of a missing file": "sha256:10d47a9fd63773b43b96bcb5851d7737e1a7e3f044ce23396d64aee2b7e4c65e",
				"400 with the code of a missing file of a manifest": "sha256:8cf1dd0ef1807925c143a19d46797d7d089846d8ef6f129bf895c8053268e26e",
				"400 with the code of a wrong digest":               "sha256:a75173e5a7f2c443b78d1344787cc62f3e52111c5a4bc0e6aa71b4042fe762cd",
				"400 with the code of a call that is not supported": "sha256:90e6cc2cb85ea1a06d79f0f5f63de2c96001e2a946f4b0882b53b07d19b1e14d",
				"401":                 "sha256:8d33bfdb3101bc6b674d614b8012be5935565b639fc5cbd84dc430f256e056a9",
				"403":                 "sha256:f496b67892be62ba3097a18fa2177fff864f4eaed09c48711889c01b58719540",
				"405":                 "sha256:47fa2586563225b1ab91ab8abc9a59f204f19091ce115c4117aca7920093302a",
				"413":                 "sha256:0bd8b8c8282fd43dcc85219fda6ecc86854d96712652b7b234a3b9f17ce671f5",
				"422":                 "sha256:febcbd4fbf5d874344a6c50f79973e4ea93368e0abf3aa61630fa9dd4aca628a",
				"204":                 "sha256:a5c144afe4cc587c419f52b38619c124f0d0be4ae506ecf6cd6d8bdb5e53efca",
				"200 without a token": "sha256:8319c6f4aafc6156b13418649dc38b2a2e45bf16999dd7aa218bd56eab3eab6e",
				"200 with text":       "sha256:f1479dcf036b34e0afb5c770cbb7d7dab3eade3e860519f2c15d74f3ace1824e",
				"200 with no body":    "sha256:14545c48da2c4622a6e4348f41e42d69a0e4e062bd75c563cc27b21b57366af4",
				"200 with a cut body": "sha256:a742a51bcce03280fa485a3b38286ce7a7a929dd7e67e75e66c1eb9e9acc5f1d",
				"connection closed":   "sha256:c130c377f9093ada84348dfcf7077c70bb35791da498102e37a6ace8e0924233",
				"408":                 "sha256:2882d967da9ef25a08c61532467bfa954039166f80259036c7e18c77558a45f7",
				"429":                 "sha256:970aae06b05043b839f3ac717ab924666afbe952c0da1b9c7d4f103265120a5c",
				"500":                 "sha256:3d0a57a8811f10f7aacf3845def15f3c20d0770142414dd7bc4fa19bd9b2a566",
			}},
		{name: "pull", method: http.MethodGet, rounds: 5, status: 500, lines: 6,
			send: func(t *testing.T, service *httptest.Server) serviceAnswer {
				return get(t, service, pullTarget(testRepo, "v1"))
			},
			bodies: map[string]string{
				"404": "sha256:aecaeea0a3500fbaeb9fc3ba87b6ec74269482ead41973d18e0503c7ae97c732",
				"400": "sha256:c20d1beb1bbafb2d64a22b750f961dbb31e2d4ba45f86c3dd0671ee6a1e702aa",
				"401": "sha256:ee4b8c5bc04a1810ba621302b062e8a08beae19202331d63bc9cd2e23ab42b16",
			}},
	}
	for _, route := range routes {
		tried := 0
		for _, kind := range tokenAnswers(true) {
			want, ok := route.bodies[kind.name]
			if !ok {
				continue
			}
			tried++
			t.Run(route.name+", "+kind.name, func(t *testing.T) {
				logs := observeLog(t)
				registry := newMemoryRegistry(t)
				service := startService(t)
				for range route.rounds {
					challenge(registry, route.method, "/manifests/")
					failToken(registry, kind)
				}
				rules := registry.rulesLeft()

				answer := route.send(t, service)
				assertTokenRequests(t, registry, kind, route.rounds, rules)
				if answer.status != route.status {
					t.Errorf("status = %d, want %d", answer.status, route.status)
				}
				body := bytes.ReplaceAll(answer.body, []byte(registry.host), []byte("registry"))
				place := "http://registry" + tokenPath + "?scope=repository%3Aexample%2Ffiles%3Apull&service=example"
				if kind.moved {
					place = "http://registry" + movedPath
				}
				if count := bytes.Count(body, []byte(`"http://registry/..."`)); count != 1 || bytes.Contains(body, []byte(place)) {
					t.Errorf("the body names the host of the token place %d times, want once and without a path: %s", count, body)
				}
				body = bytes.Replace(body, []byte(`"http://registry/..."`), []byte(`"`+place+`"`), 1)
				if got := digestOf(body); got != want {
					t.Errorf("the body of %d bytes has the digest %s, want %s", len(body), got, want)
				}
				if lines := assertHostsOnly(t, logs, registry); lines != route.lines {
					t.Errorf("%d log lines with an error, want %d", lines, route.lines)
				}
			})
		}
		if tried != len(route.bodies) {
			t.Errorf("%s: %d kinds of failure tried, want %d", route.name, tried, len(route.bodies))
		}
	}
}
