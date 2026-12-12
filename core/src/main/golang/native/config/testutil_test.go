package config

import (
	"os"
	"path/filepath"
	"testing"
)

// writeProfile creates a profile directory holding config and files, with
// paths relative to its providers directory, like imported profiles.
func writeProfile(t *testing.T, config string, files map[string]string) string {
	t.Helper()

	dir := filepath.ToSlash(t.TempDir())

	if err := os.WriteFile(filepath.Join(dir, "config.yaml"), []byte(config), 0600); err != nil {
		t.Fatal(err)
	}

	for name, content := range files {
		path := filepath.Join(dir, "providers", name)

		if err := os.MkdirAll(filepath.Dir(path), 0700); err != nil {
			t.Fatal(err)
		}

		if err := os.WriteFile(path, []byte(content), 0600); err != nil {
			t.Fatal(err)
		}
	}

	return dir
}
