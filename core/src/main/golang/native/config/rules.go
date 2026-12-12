package config

import (
	"bytes"
	"errors"
	"fmt"
	"io"
	"os"
	"path"
	"strings"

	"github.com/metacubex/mihomo/common/structure"
	"github.com/metacubex/mihomo/common/yaml"
	"github.com/metacubex/mihomo/component/age"
	"github.com/metacubex/mihomo/config"
	P "github.com/metacubex/mihomo/constant/provider"
	RB "github.com/metacubex/mihomo/rules/bundle"
	RC "github.com/metacubex/mihomo/rules/common"
	RP "github.com/metacubex/mihomo/rules/provider"
)

// RuleScope selects the rules QueryRules lists.
type RuleScope int

const (
	// RuleScopeRules is the rules section.
	RuleScopeRules RuleScope = iota
	// RuleScopeSubRules is one list of the sub-rules section.
	RuleScopeSubRules
	// RuleScopeRuleProvider is the content of one rule provider.
	RuleScopeRuleProvider
)

// ErrRuleProviderMissing reports a rule provider whose content has not been
// downloaded yet.
var ErrRuleProviderMissing = errors.New("rule provider not downloaded")

type Rule struct {
	Type    string   `json:"type"`
	Payload string   `json:"payload"`
	Target  string   `json:"target,omitempty"`
	Params  []string `json:"params,omitempty"`
}

// RuleSettings are the app settings loading applies on top of a profile's
// rules. Without them, rules are listed as the profile defines them.
type RuleSettings struct {
	Landing     *LandingProxy `json:"landing"`
	BypassChina bool          `json:"bypassChina"`
}

// same as the schema of rules/provider
type ruleProviderSchema struct {
	Type         string              `provider:"type"`
	Behavior     string              `provider:"behavior"`
	Path         string              `provider:"path,omitempty"`
	URL          string              `provider:"url,omitempty"`
	Proxy        string              `provider:"proxy,omitempty"`
	Format       string              `provider:"format,omitempty"`
	Interval     int                 `provider:"interval,omitempty"`
	SizeLimit    int64               `provider:"size-limit,omitempty"`
	Payload      []string            `provider:"payload,omitempty"`
	Header       map[string][]string `provider:"header,omitempty"`
	PathInBundle string              `provider:"path-in-bundle,omitempty"`
}

// QueryRules lists rules of the profile at profileDir. Nothing is applied to
// the core, so any profile can be inspected, also while another one is
// running. settings only apply to rules and sub-rules.
func QueryRules(profileDir, secretKey string, settings *RuleSettings, scope RuleScope, name string) ([]Rule, error) {
	if scope == RuleScopeRuleProvider {
		settings = nil
	}

	rawCfg, err := loadRuleConfig(profileDir, secretKey, settings)
	if err != nil {
		return nil, err
	}

	if scope == RuleScopeRuleProvider {
		mapping, ok := rawCfg.RuleProvider[name]
		if !ok {
			return nil, fmt.Errorf("rule provider %s not found", name)
		}

		behavior, payload, err := ruleProviderPayload(mapping)
		if err != nil {
			return nil, err
		}

		return parseRuleSet(payload, behavior), nil
	}

	lines, err := ruleLines(rawCfg, scope, name)
	if err != nil {
		return nil, err
	}

	return parseRules(lines, true), nil
}

// loadRuleConfig reads the profile at profileDir, with provider paths
// resolved into it like loading does.
func loadRuleConfig(profileDir, secretKey string, settings *RuleSettings) (*config.RawConfig, error) {
	data, err := os.ReadFile(path.Join(profileDir, "config.yaml"))
	if err != nil {
		return nil, err
	}

	data, err = age.DecryptBytes(data, secretKey)
	if err != nil {
		return nil, fmt.Errorf("decrypt config error: %w", err)
	}

	rawCfg, err := config.UnmarshalRawConfig(data)
	if err != nil {
		return nil, err
	}

	if settings != nil {
		if err := patchLanding(rawCfg, settings.Landing); err != nil {
			return nil, err
		}

		patchBypassChina(rawCfg, settings.BypassChina)
	}

	if err := patchProviders(rawCfg, profileDir); err != nil {
		return nil, err
	}

	return rawCfg, nil
}

// ruleLines returns the non-empty lines of the rules or a sub-rule, the same
// ones QueryRules lists, so indexes match.
func ruleLines(rawCfg *config.RawConfig, scope RuleScope, name string) ([]string, error) {
	var lines []string

	switch scope {
	case RuleScopeRules:
		lines = rawCfg.Rule
	case RuleScopeSubRules:
		rules, ok := rawCfg.SubRules[name]
		if !ok {
			return nil, fmt.Errorf("sub-rule %s not found", name)
		}

		lines = rules
	default:
		return nil, fmt.Errorf("unsupported rule scope %d", scope)
	}

	result := make([]string, 0, len(lines))

	for _, line := range lines {
		if strings.TrimSpace(line) != "" {
			result = append(result, line)
		}
	}

	return result, nil
}

func parseRules(lines []string, needTarget bool) []Rule {
	rules := make([]Rule, 0, len(lines))

	for _, line := range lines {
		if strings.TrimSpace(line) == "" {
			continue
		}

		tp, payload, target, params := RC.ParseRulePayload(line, needTarget)

		rules = append(rules, Rule{Type: tp, Payload: payload, Target: target, Params: params})
	}

	return rules
}

// ruleProviderPayload returns the entries of a rule provider as written in
// its downloaded content, or its inline payload.
func ruleProviderPayload(mapping map[string]any) (P.RuleBehavior, []string, error) {
	schema := &ruleProviderSchema{}
	decoder := structure.NewDecoder(structure.Option{TagName: "provider", WeaklyTypedInput: true})
	if err := decoder.Decode(mapping, schema); err != nil {
		return 0, nil, err
	}

	behavior, err := P.ParseBehavior(schema.Behavior)
	if err != nil {
		return 0, nil, err
	}

	format, err := P.ParseRuleFormat(schema.Format)
	if err != nil {
		return 0, nil, err
	}

	if schema.Type == "inline" {
		return behavior, schema.Payload, nil
	}

	content, err := readRuleProvider(schema)
	if errors.Is(err, ErrRuleProviderMissing) && len(schema.Payload) > 0 {
		// the core uses the payload until the content is downloaded
		return behavior, schema.Payload, nil
	}
	if err != nil {
		return 0, nil, err
	}

	payload, err := ruleSetPayload(content, behavior, format)
	if err != nil {
		return 0, nil, err
	}

	return behavior, payload, nil
}

func readRuleProvider(schema *ruleProviderSchema) ([]byte, error) {
	if schema.Path != "" {
		content, err := os.ReadFile(schema.Path)
		if err == nil {
			return content, nil
		}

		if !os.IsNotExist(err) {
			return nil, err
		}
	}

	if schema.PathInBundle != "" {
		if file, err := RB.Open(schema.PathInBundle); err == nil {
			defer file.Close()

			return io.ReadAll(file)
		}
	}

	return nil, ErrRuleProviderMissing
}

// ruleSetPayload extracts the entries of downloaded rule provider content.
func ruleSetPayload(content []byte, behavior P.RuleBehavior, format P.RuleFormat) ([]string, error) {
	switch format {
	case P.MrsRule:
		var text bytes.Buffer

		// "converting" from mrs writes the entries as text
		if err := RP.ConvertToMrs(content, behavior, format, &text); err != nil {
			return nil, err
		}

		return textPayload(text.Bytes()), nil
	case P.TextRule:
		return textPayload(content), nil
	default:
		schema := &RP.RulePayload{}
		if err := yaml.Unmarshal(content, schema); err != nil {
			return nil, err
		}

		return append(schema.Payload, schema.Rules...), nil
	}
}

func textPayload(content []byte) []string {
	var payload []string

	for _, line := range strings.Split(string(content), "\n") {
		line = strings.TrimSpace(line)

		if line == "" || strings.HasPrefix(line, "#") || strings.HasPrefix(line, "//") {
			continue
		}

		payload = append(payload, line)
	}

	return payload
}

func parseRuleSet(payload []string, behavior P.RuleBehavior) []Rule {
	if behavior == P.Classical {
		return parseRules(payload, false)
	}

	rules := make([]Rule, 0, len(payload))

	for _, entry := range payload {
		entry = strings.TrimSpace(entry)
		if entry == "" {
			continue
		}

		rules = append(rules, Rule{Payload: entry})
	}

	return rules
}
