package main

import (
	"errors"
	"io"
)

const maxSecretBytes = 1 << 20

// The command line selects the operation. The value travels only over the child's pipes.
func processSecret(mode string, in io.Reader, out io.Writer) error {
	payload, err := io.ReadAll(io.LimitReader(in, maxSecretBytes+1))
	defer clear(payload)
	if err != nil || len(payload) == 0 || len(payload) > maxSecretBytes {
		return errors.New("invalid credential storage payload")
	}
	var result []byte
	switch mode {
	case "--protect":
		result, err = protectSecret(payload)
	case "--unprotect":
		result, err = unprotectSecret(payload)
	default:
		return errors.New("invalid credential storage operation")
	}
	if err != nil {
		return err
	}
	defer clear(result)
	_, err = out.Write(result)
	return err
}
