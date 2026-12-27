//go:build !windows

package main

import "errors"

func protectSecret([]byte) ([]byte, error) {
	return nil, errors.New("Windows credential storage unavailable")
}

func unprotectSecret([]byte) ([]byte, error) {
	return nil, errors.New("Windows credential storage unavailable")
}
