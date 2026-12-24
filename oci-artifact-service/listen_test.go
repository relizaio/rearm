package main

import (
	"fmt"
	"net"
	"testing"
)

func TestListenAddr(t *testing.T) {
	for host, want := range map[string]string{
		"":         ":8083",
		"10.1.2.3": "10.1.2.3:8083",
		"fd00::5":  "[fd00::5]:8083",
	} {
		t.Run("accepts "+host, func(t *testing.T) {
			got, err := listenAddr(host)
			if err != nil || got != want {
				t.Errorf("listenAddr(%q) = %q, %v, want %q", host, got, err, want)
			}
		})
	}
	for _, host := range []string{
		"localhost", "[::1]", "fe80::1%eth0", "0.0.0.0", "::", "0:0::0", "::ffff:0.0.0.0",
		"10.1.2.3:80", " ", " 10.1.2.3", "10.1.2",
	} {
		t.Run("refuses "+host, func(t *testing.T) {
			got, err := listenAddr(host)
			want := "LISTEN_HOST must be an IP address (not 0.0.0.0 or ::); got: " + host
			if err == nil || err.Error() != want || got != "" {
				t.Errorf("listenAddr(%q) = %q, %v, want the error %q", host, got, err, want)
			}
		})
	}
}

// The start line names the bound socket, so these tests bind one.
func TestListeningOn(t *testing.T) {
	line := func(t *testing.T, addr string) (string, int) {
		t.Helper()
		listener, err := net.Listen("tcp", addr)
		if err != nil {
			t.Fatal(err)
		}
		defer listener.Close()
		return listeningOn(listener.Addr()), listener.Addr().(*net.TCPAddr).Port
	}
	t.Run("one address", func(t *testing.T) {
		got, port := line(t, "127.0.0.1:0")
		if want := fmt.Sprintf("listening on 127.0.0.1:%d", port); got != want {
			t.Errorf("got %q, want %q", got, want)
		}
	})
	t.Run("every address", func(t *testing.T) {
		got, port := line(t, ":0")
		if want := fmt.Sprintf("listening on every address, port %d", port); got != want {
			t.Errorf("got %q, want %q", got, want)
		}
	})
	t.Run("an IPv6 address has brackets", func(t *testing.T) {
		got := listeningOn(&net.TCPAddr{IP: net.ParseIP("fd00::5"), Port: 8083})
		if want := "listening on [fd00::5]:8083"; got != want {
			t.Errorf("got %q, want %q", got, want)
		}
	})
}
