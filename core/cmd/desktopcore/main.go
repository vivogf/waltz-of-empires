// desktopcore runs the same local Go engine as the Android binding over UTF-8 pipes.
package main

import (
	"bufio"
	"bytes"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"os"
	"strconv"
	"unicode/utf8"

	core "greatpowers/core"
)

const maxFrameBytes = 64 << 20

var errOversizeFrame = errors.New("request frame exceeds 64 MiB limit")

type request struct {
	Method string    `json:"method"`
	Args   []*string `json:"args"`
}

type response struct {
	Result *string `json:"result,omitempty"`
	Error  string  `json:"error,omitempty"`
}

type method struct {
	arity int
	call  func([]string) (string, error)
}

var methods = map[string]method{
	"version":     {0, func([]string) (string, error) { return core.Version() }},
	"variants":    {0, func([]string) (string, error) { return core.Variants() }},
	"newGame":     {1, func(a []string) (string, error) { return core.NewGame(a[0]) }},
	"state":       {1, func(a []string) (string, error) { return core.State(a[0]) }},
	"legalOrders": {2, func(a []string) (string, error) { return core.LegalOrders(a[0], a[1]) }},
	"submit":      {3, func(a []string) (string, error) { return core.Submit(a[0], a[1], a[2]) }},
	"advance":     {1, func(a []string) (string, error) { return core.Advance(a[0]) }},
	"replay":      {2, replay},
	"save":        {1, func(a []string) (string, error) { return core.Save(a[0]) }},
	"load":        {1, func(a []string) (string, error) { return core.Load(a[0]) }},
	"deleteGame":  {1, func(a []string) (string, error) { return core.DeleteGame(a[0]) }},
	"graphJson":   {1, func(a []string) (string, error) { return core.GraphJSON(a[0]) }},
}

func main() {
	if len(os.Args) != 1 {
		if len(os.Args) != 2 || processSecret(os.Args[1], os.Stdin, os.Stdout) != nil {
			os.Exit(1)
		}
		return
	}
	if err := serve(os.Stdin, os.Stdout, os.Stderr); err != nil {
		os.Exit(1)
	}
}

// EOF closes the process. Oversize frames terminate it because the scanner cannot resync.
func serve(in io.Reader, out io.Writer, diag io.Writer) error {
	scanner := bufio.NewScanner(in)
	scanner.Buffer(make([]byte, 64*1024), maxFrameBytes+2) // Allow a CRLF delimiter.
	encoder := json.NewEncoder(out)
	encoder.SetEscapeHTML(false)
	for scanner.Scan() {
		frame := scanner.Bytes()
		if len(frame) > maxFrameBytes {
			_ = encoder.Encode(response{Error: errOversizeFrame.Error()})
			fmt.Fprintln(diag, "desktopcore:", errOversizeFrame)
			return errOversizeFrame
		}
		if err := encoder.Encode(handleFrame(frame)); err != nil {
			fmt.Fprintln(diag, "desktopcore: output write failed")
			return err
		}
	}
	if errors.Is(scanner.Err(), bufio.ErrTooLong) {
		_ = encoder.Encode(response{Error: errOversizeFrame.Error()})
		fmt.Fprintln(diag, "desktopcore:", errOversizeFrame)
		return errOversizeFrame
	}
	if scanner.Err() != nil {
		fmt.Fprintln(diag, "desktopcore: input read failed")
	}
	return scanner.Err()
}

func handleFrame(frame []byte) response {
	if !utf8.Valid(frame) {
		return response{Error: "request is not valid UTF-8"}
	}
	var req request
	decoder := json.NewDecoder(bytes.NewReader(frame))
	decoder.DisallowUnknownFields()
	if err := decoder.Decode(&req); err != nil || decoder.Decode(new(any)) != io.EOF || req.Args == nil {
		return response{Error: "invalid engine request"}
	}
	entry, ok := methods[req.Method]
	if !ok {
		return response{Error: "unsupported method"}
	}
	if len(req.Args) != entry.arity {
		return response{Error: fmt.Sprintf("method expects %d arguments", entry.arity)}
	}
	args := make([]string, len(req.Args))
	for i, value := range req.Args {
		if value == nil {
			return response{Error: "args must be strings"}
		}
		args[i] = *value
	}
	result, err := entry.call(args)
	if err != nil {
		return response{Error: err.Error()}
	}
	return response{Result: &result}
}

func replay(args []string) (string, error) {
	turn, err := strconv.Atoi(args[1])
	if err != nil {
		return "", errors.New("replay turn must be a decimal integer")
	}
	return core.Replay(args[0], turn)
}
