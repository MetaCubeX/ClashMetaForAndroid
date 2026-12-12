package config

import (
	"encoding/json"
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

const emptyOverride = `{}`

var sessionOverride = emptyOverride

func overridePersistPath() string {
	return constant.Path.Resolve("override.json")
}

func ReadOverride(slot OverrideSlot) string {
	switch slot {
	case OverrideSlotPersist:
		buf, err := os.ReadFile(overridePersistPath())
		if err != nil {
			return emptyOverride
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
		_ = os.WriteFile(overridePersistPath(), []byte(content), 0600)
	case OverrideSlotSession:
		sessionOverride = content
	}
}

func ClearOverride(slot OverrideSlot) {
	switch slot {
	case OverrideSlotPersist:
		_ = os.Remove(overridePersistPath())
	case OverrideSlotSession:
		sessionOverride = emptyOverride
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
