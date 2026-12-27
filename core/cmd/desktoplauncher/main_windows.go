// Desktop launcher for an unpacked Windows distribution. Build with -H=windowsgui.
package main

import (
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"syscall"
	"unsafe"
)

const title = "Waltz of Empires"

func main() {
	executable, err := os.Executable()
	if err != nil {
		failed("Cannot locate the game folder.", "Не удалось найти папку игры.")
	}
	folder := filepath.Dir(executable)
	javaw := filepath.Join(folder, "runtime", "bin", "javaw.exe")
	core := filepath.Join(folder, "waltz-core.exe")
	for _, file := range []string{javaw, core} {
		if info, err := os.Stat(file); err != nil || !info.Mode().IsRegular() {
			failed("Game files are missing. Extract the full ZIP before launching.",
				"Не найдены файлы игры. Распакуйте ZIP целиком перед запуском.")
		}
	}

	cmd := exec.Command(
		javaw,
		"-Dfile.encoding=UTF-8",
		"-Dwaltz.core="+core,
		"-cp", filepath.Join(folder, "app", "*"),
		"io.github.ray.greatpowers.desktop.MainKt",
	)
	cmd.Dir = folder
	if err := cmd.Run(); err != nil {
		if exit, ok := err.(*exec.ExitError); ok {
			failed(fmt.Sprintf("The game exited with code %d.", exit.ExitCode()),
				fmt.Sprintf("Игра завершилась с кодом %d.", exit.ExitCode()))
		}
		failed("Cannot start the bundled Java runtime.", "Не удалось запустить встроенную Java.")
	}
}

func failed(english, russian string) {
	language, _, _ := syscall.NewLazyDLL("kernel32.dll").NewProc("GetUserDefaultUILanguage").Call()
	message := failureMessage(language, english, russian)
	body, _ := syscall.UTF16PtrFromString(message)
	caption, _ := syscall.UTF16PtrFromString(title)
	syscall.NewLazyDLL("user32.dll").NewProc("MessageBoxW").Call(
		0, uintptr(unsafe.Pointer(body)), uintptr(unsafe.Pointer(caption)), 0x10,
	)
	os.Exit(1)
}

func failureMessage(language uintptr, english, russian string) string {
	// The low ten bits are the primary language ID. LANG_RUSSIAN is 0x19.
	if language&0x03ff == 0x19 {
		return russian
	}
	return english
}
