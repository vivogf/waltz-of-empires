package main

import (
	"bytes"
	"errors"
	"path/filepath"
	"runtime"
	"syscall"
	"unsafe"
)

// The Win32 DATA_BLOB count is a DWORD even on 64-bit Windows.
type dataBlob struct {
	size uint32
	data *byte
}

var (
	kernel32           = syscall.NewLazyDLL("kernel32.dll")
	getSystemDirectory = kernel32.NewProc("GetSystemDirectoryW")
	localFree          = kernel32.NewProc("LocalFree")
)

func protectSecret(plain []byte) ([]byte, error) {
	return dpapi("CryptProtectData", plain, false)
}

func unprotectSecret(sealed []byte) ([]byte, error) {
	return dpapi("CryptUnprotectData", sealed, true)
}

func dpapi(name string, value []byte, clearOutput bool) ([]byte, error) {
	if len(value) == 0 || len(value) > maxSecretBytes {
		return nil, errors.New("invalid Windows credential data")
	}
	var folder [32768]uint16
	length, _, _ := getSystemDirectory.Call(uintptr(unsafe.Pointer(&folder[0])), uintptr(len(folder)))
	if length == 0 || length >= uintptr(len(folder)) {
		return nil, errors.New("Windows credential storage unavailable")
	}
	path := filepath.Join(syscall.UTF16ToString(folder[:length]), "crypt32.dll")
	operation := syscall.NewLazyDLL(path).NewProc(name)
	const uiForbidden = 1 // CRYPTPROTECT_UI_FORBIDDEN
	input := dataBlob{size: uint32(len(value)), data: &value[0]}
	var output dataBlob
	// Both calls have seven parameters. The second is an optional description.
	ok, _, _ := operation.Call(
		uintptr(unsafe.Pointer(&input)), 0, 0, 0, 0, uiForbidden, uintptr(unsafe.Pointer(&output)),
	)
	runtime.KeepAlive(value)
	if output.data != nil {
		defer localFree.Call(uintptr(unsafe.Pointer(output.data)))
	}
	if ok == 0 || output.data == nil || output.size == 0 || output.size > maxSecretBytes {
		return nil, errors.New("Windows credential storage failed")
	}
	native := unsafe.Slice(output.data, int(output.size))
	result := bytes.Clone(native)
	if clearOutput {
		clear(native)
	}
	return result, nil
}
