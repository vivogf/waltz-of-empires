//go:build !linux && !darwin

package main

import "os"

const playLockSupported = false

func lockPlayStore(string) (*os.File, error) { return nil, playUnsupported }

func (*server) cleanPracticeTemps() error { return playUnsupported }
