package config

import (
	"io"
	"os"
	"path/filepath"
	"sync"

	"github.com/metacubex/mihomo/constant"
)

type OverrideSlot int

const (
	OverrideSlotPersist OverrideSlot = iota
	OverrideSlotSession
)

const defaultPersistOverride = `{}`
const defaultSessionOverride = `{}`

var (
	overrideMux     sync.RWMutex
	sessionOverride = defaultSessionOverride
)

func overridePersistPath() string {
	return constant.Path.Resolve("override.json")
}

func ReadOverride(slot OverrideSlot) string {
	overrideMux.RLock()
	defer overrideMux.RUnlock()

	switch slot {
	case OverrideSlotPersist:
		file, err := os.OpenFile(overridePersistPath(), os.O_RDONLY, 0600)
		if err != nil {
			return defaultPersistOverride
		}
		defer file.Close()

		buf, err := io.ReadAll(file)
		if err != nil {
			return defaultPersistOverride
		}

		return string(buf)
	case OverrideSlotSession:
		return sessionOverride
	}

	return ""
}

func WriteOverride(slot OverrideSlot, content string) {
	overrideMux.Lock()
	defer overrideMux.Unlock()

	switch slot {
	case OverrideSlotPersist:
		path := overridePersistPath()
		dir := filepath.Dir(path)
		_ = os.MkdirAll(dir, 0700)

		tmp, err := os.CreateTemp(dir, "override-*.json.tmp")
		if err != nil {
			return
		}
		tmpPath := tmp.Name()
		_, writeErr := tmp.Write([]byte(content))
		closeErr := tmp.Close()
		if writeErr != nil || closeErr != nil {
			_ = os.Remove(tmpPath)
			return
		}
		_ = os.Chmod(tmpPath, 0600)
		if err := os.Rename(tmpPath, path); err != nil {
			_ = os.Remove(tmpPath)
		}
	case OverrideSlotSession:
		sessionOverride = content
	}
}

func ClearOverride(slot OverrideSlot) {
	overrideMux.Lock()
	defer overrideMux.Unlock()

	switch slot {
	case OverrideSlotPersist:
		_ = os.Remove(overridePersistPath())
	case OverrideSlotSession:
		sessionOverride = defaultSessionOverride
	}
}
