//go:build !darwin && !linux

package main

import (
	"errors"
	"net"
)

var errProxySocket = errors.New("invalid or unavailable -proxy-socket")

func validateProxySocketPath(string) error {
	return errors.New("-proxy-socket requires Linux or macOS")
}

func listenProxySocket(string) (net.Listener, error) {
	return nil, errProxySocket
}
