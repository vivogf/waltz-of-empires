package main

import (
	"bytes"
	"encoding/json"
	"strings"
	"testing"

	core "greatpowers/core"
)

type wireResponse struct {
	Result *string
	Error  *string
}

func parseResponses(t *testing.T, output string) []wireResponse {
	t.Helper()

	if output == "" {
		return nil
	}
	if !strings.HasSuffix(output, "\n") {
		t.Fatalf("stdout does not end with a newline: %q", output)
	}

	lines := strings.Split(strings.TrimSuffix(output, "\n"), "\n")
	responses := make([]wireResponse, 0, len(lines))
	for i, line := range lines {
		if line == "" {
			t.Fatalf("response %d is empty", i)
		}

		var fields map[string]json.RawMessage
		if err := json.Unmarshal([]byte(line), &fields); err != nil {
			t.Fatalf("response %d is not valid JSON: %v", i, err)
		}
		if len(fields) != 1 {
			t.Fatalf("response %d has %d fields, want 1: %q", i, len(fields), line)
		}

		var response wireResponse
		if err := json.Unmarshal([]byte(line), &response); err != nil {
			t.Fatalf("response %d has an invalid shape: %v", i, err)
		}
		if (response.Result == nil) == (response.Error == nil) {
			t.Fatalf("response %d must contain exactly one of result or error: %q", i, line)
		}
		if response.Error != nil && *response.Error == "" {
			t.Fatalf("response %d has an empty error", i)
		}
		responses = append(responses, response)
	}
	return responses
}

func TestServeVersionResponse(t *testing.T) {
	want, err := core.Version()
	if err != nil {
		t.Fatalf("core.Version() error = %v", err)
	}

	var stdout, stderr bytes.Buffer
	input := `{"method":"version","args":[]}`
	if err := serve(strings.NewReader(input), &stdout, &stderr); err != nil {
		t.Fatalf("serve() error = %v", err)
	}

	responses := parseResponses(t, stdout.String())
	if len(responses) != 1 {
		t.Fatalf("got %d responses, want 1", len(responses))
	}
	if responses[0].Error != nil {
		t.Fatalf("got error response %q, want result", *responses[0].Error)
	}
	if responses[0].Result == nil || *responses[0].Result != want {
		t.Fatalf("got result %v, want %q", responses[0].Result, want)
	}
	if stderr.Len() != 0 {
		t.Fatalf("stderr = %q, want empty", stderr.String())
	}
}

func TestServeFramingAndRecoveryAfterErrors(t *testing.T) {
	wantVersion, err := core.Version()
	if err != nil {
		t.Fatalf("core.Version() error = %v", err)
	}

	frames := []string{
		`{"method":"version","args":[]}`,
		`{not json}`,
		``,
		`null`,
		`[]`,
		`{"method":"version","args":[]}`,
		`{"method":"version"}`,
		`{"method":"version","args":null}`,
		`{"method":"version","args":["extra"]}`,
		`{"method":"version","args":[null]}`,
		`{"method":"version","args":"not-an-array"}`,
		`{"method":"version","args":[],"extra":true}`,
		`{"method":"notARealMethod","args":[]}`,
		`{"method":"replay","args":["g","not-a-decimal"]}`,
		`{"method":"version","args":[]} trailing`,
		`{"method":"version","args":[]}`,
	}

	var stdout, stderr bytes.Buffer
	input := strings.Join(frames, "\n") + "\n"
	if err := serve(strings.NewReader(input), &stdout, &stderr); err != nil {
		t.Fatalf("serve() error = %v", err)
	}

	responses := parseResponses(t, stdout.String())
	if len(responses) != len(frames) {
		t.Fatalf("got %d responses, want %d", len(responses), len(frames))
	}

	resultIndexes := map[int]bool{0: true, 5: true, 15: true}
	for i, response := range responses {
		if resultIndexes[i] {
			if response.Error != nil {
				t.Fatalf("response %d got error %q, want result", i, *response.Error)
			}
			if response.Result == nil || *response.Result != wantVersion {
				t.Fatalf("response %d result = %v, want %q", i, response.Result, wantVersion)
			}
			continue
		}
		if response.Error == nil {
			t.Fatalf("response %d got result %v, want error", i, response.Result)
		}
	}

	if stderr.Len() != 0 {
		t.Fatalf("stderr = %q, want empty", stderr.String())
	}
}

func TestServeCleanEOF(t *testing.T) {
	var stdout, stderr bytes.Buffer
	if err := serve(strings.NewReader(""), &stdout, &stderr); err != nil {
		t.Fatalf("serve() error = %v", err)
	}
	if stdout.Len() != 0 {
		t.Fatalf("stdout = %q, want empty", stdout.String())
	}
	if stderr.Len() != 0 {
		t.Fatalf("stderr = %q, want empty", stderr.String())
	}
}
