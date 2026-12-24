package main

import (
	"fmt"
	"net"
)

// envListenHost names the variable with the address the service listens on.
const envListenHost = "LISTEN_HOST"

const listenPort = "8083"

// listenAddr returns the address to listen on for a value of LISTEN_HOST: every
// address when it is empty, else that one IP address. 0.0.0.0 and :: are refused,
// since both would open every address of both families.
func listenAddr(host string) (string, error) {
	if host == "" {
		return ":" + listenPort, nil
	}
	if ip := net.ParseIP(host); ip == nil || ip.IsUnspecified() {
		return "", fmt.Errorf("%s must be an IP address (not 0.0.0.0 or ::); got: %s", envListenHost, host)
	}
	return net.JoinHostPort(host, listenPort), nil
}

// listeningOn is the start line for the address a listener is bound to.
func listeningOn(addr net.Addr) string {
	if tcp, ok := addr.(*net.TCPAddr); ok && tcp.IP.IsUnspecified() {
		return fmt.Sprintf("listening on every address, port %d", tcp.Port)
	}
	return "listening on " + addr.String()
}
