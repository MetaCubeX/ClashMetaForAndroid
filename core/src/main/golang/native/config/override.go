package config

import (
	"encoding/json"
	"io"
	"os"
	"strings"

	"github.com/metacubex/mihomo/config"
	"github.com/metacubex/mihomo/constant"
	"github.com/metacubex/mihomo/log"
)

type OverrideSlot int

const (
	OverrideSlotPersist OverrideSlot = iota
	OverrideSlotSession
)

const defaultPersistOverride = `{}`
const defaultSessionOverride = `{}`

var sessionOverride = defaultSessionOverride

func overridePersistPath() string {
	return constant.Path.Resolve("override.json")
}

func ReadOverride(slot OverrideSlot) string {
	switch slot {
	case OverrideSlotPersist:
		file, err := os.OpenFile(overridePersistPath(), os.O_RDONLY, 0600)
		if err != nil {
			return defaultPersistOverride
		}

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
	switch slot {
	case OverrideSlotPersist:
		file, err := os.OpenFile(overridePersistPath(), os.O_WRONLY|os.O_TRUNC|os.O_CREATE, 0600)
		if err != nil {
			return
		}

		_, err = file.Write([]byte(content))
	case OverrideSlotSession:
		sessionOverride = content
	}
}

func ClearOverride(slot OverrideSlot) {
	switch slot {
	case OverrideSlotPersist:
		_ = os.Remove(overridePersistPath())
	case OverrideSlotSession:
		sessionOverride = defaultSessionOverride
	}
}

func applyOverrides(cfg *config.RawConfig, persist, session string) {
	override := struct {
		*config.RawConfig
		GlobalRules []string `json:"global-rules"`
	}{RawConfig: cfg}
	if err := json.NewDecoder(strings.NewReader(persist)).Decode(&override); err != nil {
		log.Warnln("Apply persist override: %s", err.Error())
		override.GlobalRules = nil
	}
	if err := json.NewDecoder(strings.NewReader(session)).Decode(cfg); err != nil {
		log.Warnln("Apply session override: %s", err.Error())
	}

	// Profile rules often end in MATCH, so global rules must run first.
	if len(override.GlobalRules) > 0 {
		cfg.Rule = append(override.GlobalRules, cfg.Rule...)
	}
}
