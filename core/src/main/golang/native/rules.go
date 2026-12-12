package main

//#include "bridge.h"
import "C"

import (
	"encoding/json"
	"errors"
	"runtime"
	"strings"

	"cfa/native/config"
)

type rulesResponse struct {
	Rules   []config.Rule `json:"rules,omitempty"`
	Missing bool          `json:"missing,omitempty"`
	Error   string        `json:"error,omitempty"`
}

type matchResponse struct {
	*config.RuleMatch
	Invalid bool   `json:"invalid,omitempty"`
	Error   string `json:"error,omitempty"`
}

func parseRuleSettings(content string) (*config.RuleSettings, error) {
	if strings.TrimSpace(content) == "" {
		return nil, nil
	}

	settings := &config.RuleSettings{}
	if err := json.Unmarshal([]byte(content), settings); err != nil {
		return nil, err
	}

	return settings, nil
}

//export queryRules
func queryRules(path, secretKey, settings C.c_string, scope C.int, name C.c_string) *C.char {
	defer runtime.GC()

	s, err := parseRuleSettings(C.GoString(settings))
	if err != nil {
		return marshalJson(&rulesResponse{Error: err.Error()})
	}

	rules, err := config.QueryRules(
		C.GoString(path),
		C.GoString(secretKey),
		s,
		config.RuleScope(scope),
		C.GoString(name),
	)

	if errors.Is(err, config.ErrRuleProviderMissing) {
		return marshalJson(&rulesResponse{Missing: true})
	}

	if err != nil {
		return marshalJson(&rulesResponse{Error: err.Error()})
	}

	return marshalJson(&rulesResponse{Rules: rules})
}

//export matchRules
func matchRules(path, secretKey, settings C.c_string, scope C.int, name, target C.c_string) *C.char {
	defer runtime.GC()

	s, err := parseRuleSettings(C.GoString(settings))
	if err != nil {
		return marshalJson(&matchResponse{Error: err.Error()})
	}

	match, err := config.MatchRules(
		C.GoString(path),
		C.GoString(secretKey),
		s,
		config.RuleScope(scope),
		C.GoString(name),
		C.GoString(target),
	)

	if errors.Is(err, config.ErrInvalidMatchTarget) {
		return marshalJson(&matchResponse{Invalid: true})
	}

	if err != nil {
		return marshalJson(&matchResponse{Error: err.Error()})
	}

	return marshalJson(&matchResponse{RuleMatch: match})
}
