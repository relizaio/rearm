package main

import (
	"encoding/json"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestJSONLogWritesUppercaseLevels(t *testing.T) {
	out := filepath.Join(t.TempDir(), "log")
	config := jsonLogConfig()
	config.OutputPaths = []string{out}
	logger, err := config.Build()
	if err != nil {
		t.Fatal(err)
	}
	logger.Info("a line")
	logger.Warn("a line")
	logger.Error("a line")
	raw, err := os.ReadFile(out)
	if err != nil {
		t.Fatal(err)
	}
	var levels []string
	for _, text := range strings.Split(strings.TrimSpace(string(raw)), "\n") {
		var line struct {
			Level string `json:"level"`
		}
		if err := json.Unmarshal([]byte(text), &line); err != nil {
			t.Fatal(err)
		}
		levels = append(levels, line.Level)
	}
	if got := strings.Join(levels, " "); got != "INFO WARN ERROR" {
		t.Errorf("levels = %q, want INFO WARN ERROR", got)
	}
}
