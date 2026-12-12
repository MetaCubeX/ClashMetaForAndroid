package config

import (
	"errors"
	"io"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

type failingReader struct{}

func (failingReader) Read([]byte) (int, error) {
	return 0, errors.New("connection reset")
}

func TestWriteFileKeepsPreviousContent(t *testing.T) {
	file := filepath.Join(t.TempDir(), "sub", "rules.yaml")

	read := func() string {
		content, _ := os.ReadFile(file)
		return string(content)
	}

	if err := writeFile(file, strings.NewReader("v1"), true); err != nil {
		t.Fatal(err)
	}

	if err := writeFile(file, io.MultiReader(strings.NewReader("partial"), failingReader{}), true); err == nil {
		t.Error("failed download: no error")
	}
	if got := read(); got != "v1" {
		t.Errorf("after failed download: %q", got)
	}

	if err := writeFile(file, strings.NewReader(""), true); !errors.Is(err, errEmptyContent) {
		t.Errorf("empty download: %v", err)
	}
	if got := read(); got != "v1" {
		t.Errorf("after empty download: %q", got)
	}

	if err := writeFile(file, strings.NewReader(""), false); err != nil || read() != "" {
		t.Errorf("empty allowed: %v %q", err, read())
	}

	if err := writeFile(file, strings.NewReader("v2"), true); err != nil || read() != "v2" {
		t.Errorf("replace: %v %q", err, read())
	}

	if _, err := os.Stat(file + ".tmp"); !os.IsNotExist(err) {
		t.Error("temporary file left behind")
	}
}
