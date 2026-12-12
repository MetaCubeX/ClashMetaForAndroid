package config

import (
	"context"
	"errors"
	"fmt"
	"net"
	"net/netip"
	U "net/url"
	"os"
	"strconv"
	"strings"
	"time"

	"github.com/metacubex/mihomo/component/geodata"
	"github.com/metacubex/mihomo/component/resolver"
	"github.com/metacubex/mihomo/config"
	C "github.com/metacubex/mihomo/constant"
	P "github.com/metacubex/mihomo/constant/provider"
	"github.com/metacubex/mihomo/rules"
	RC "github.com/metacubex/mihomo/rules/common"
	"github.com/metacubex/mihomo/rules/logic"
	RP "github.com/metacubex/mihomo/rules/provider"
)

// ErrInvalidMatchTarget reports an input that is neither a domain nor an IP.
var ErrInvalidMatchTarget = errors.New("invalid match target")

var errGeodataMissing = errors.New("geodata missing")

const (
	matchResolveTimeout = 5 * time.Second
	maxSubRuleDepth     = 16
)

// RuleMatch is the first rule of a list matching a connection.
type RuleMatch struct {
	// Index of the rule in the list QueryRules returns, -1 when none matches.
	Index int `json:"index"`
	// Target is the policy the connection would use.
	Target string `json:"target"`
	// Incomplete is set when some rules on the way could not be evaluated,
	// e.g. a rule provider that has not been downloaded.
	Incomplete bool `json:"incomplete,omitempty"`
}

// MatchRules finds the rule of the profile at profileDir that a connection to
// target (a domain or IP, optionally with a port or as an URL) would use.
//
// Like QueryRules, nothing is applied to the core: rule providers are read
// from the profile's own files and are never downloaded.
func MatchRules(profileDir, secretKey string, settings *RuleSettings, scope RuleScope, name, target string) (*RuleMatch, error) {
	metadata, err := matchMetadata(target)
	if err != nil {
		return nil, err
	}

	rawCfg, err := loadRuleConfig(profileDir, secretKey, settings)
	if err != nil {
		return nil, err
	}

	lines, err := ruleLines(rawCfg, scope, name)
	if err != nil {
		return nil, err
	}

	m := &ruleMatcher{rawCfg: rawCfg, providers: map[string]P.RuleProvider{}}

	index, adapter, ok := m.matchList(lines, metadata, m.helper(metadata))
	if !ok {
		return &RuleMatch{Index: -1, Target: "DIRECT", Incomplete: m.incomplete}, nil
	}

	return &RuleMatch{Index: index, Target: adapter, Incomplete: m.incomplete}, nil
}

func matchMetadata(target string) (*C.Metadata, error) {
	target = strings.TrimSpace(target)
	port := uint16(443)

	if u, err := U.Parse(target); err == nil && u.Host != "" {
		if u.Scheme == "http" {
			port = 80
		}

		target = u.Host
	}

	host := target

	if _, err := netip.ParseAddr(target); err != nil {
		if h, p, err := net.SplitHostPort(target); err == nil {
			parsed, err := strconv.ParseUint(p, 10, 16)
			if err != nil || parsed == 0 {
				return nil, ErrInvalidMatchTarget
			}

			host, port = h, uint16(parsed)
		}
	}

	metadata := &C.Metadata{NetWork: C.TCP, DstPort: port}

	if ip, err := netip.ParseAddr(strings.Trim(host, "[]")); err == nil {
		metadata.DstIP = ip.Unmap()

		return metadata, nil
	}

	host = strings.ToLower(strings.TrimSuffix(host, "."))
	if host == "" || strings.ContainsAny(host, " /\\,") {
		return nil, ErrInvalidMatchTarget
	}

	metadata.Host = host

	return metadata, nil
}

type ruleMatcher struct {
	rawCfg     *config.RawConfig
	providers  map[string]P.RuleProvider
	incomplete bool
	depth      int
}

// matchList returns the first rule of lines matching metadata, parsing each
// rule only once it is reached, like the core skips PASS targets.
func (m *ruleMatcher) matchList(lines []string, metadata *C.Metadata, helper C.RuleMatchHelper) (int, string, bool) {
	for index, line := range lines {
		tp, payload, target, params := RC.ParseRulePayload(line, true)

		rule, err := m.parse(tp, payload, target, params, nil)
		if err != nil {
			m.incomplete = true

			continue
		}

		if matched, adapter := rule.Match(metadata, helper); matched {
			if isPassTarget(adapter) {
				continue
			}

			return index, adapter, true
		}
	}

	return -1, "", false
}

func isPassTarget(adapter string) bool {
	return adapter == "PASS" || adapter == "PASS-RULE"
}

func (m *ruleMatcher) helper(metadata *C.Metadata) C.RuleMatchHelper {
	resolved := false

	return C.RuleMatchHelper{
		ResolveIP: func() {
			if resolved || metadata.Host == "" || metadata.DstIP.IsValid() {
				return
			}

			resolved = true

			ctx, cancel := context.WithTimeout(context.Background(), matchResolveTimeout)
			defer cancel()

			if ip, err := resolver.ResolveIP(ctx, metadata.Host); err == nil {
				metadata.DstIP = ip
			}
		},
		FindProcess:   func() {},
		CheckPassRule: isPassTarget,
	}
}

// parse builds rules like rules.ParseRule, but resolves rule providers and
// sub-rules from this profile instead of the one loaded into the core, and
// never downloads geodata.
func (m *ruleMatcher) parse(tp, payload, target string, params []string, subRules map[string][]C.Rule) (C.Rule, error) {
	switch tp {
	case "RULE-SET":
		isSrc, noResolve := RC.ParseParams(params)

		return &localRuleSet{matcher: m, name: payload, adapter: target, isSrc: isSrc, noResolve: noResolve}, nil
	case "SUB-RULE":
		// the condition, parsed like logic.NewSubRule does
		condition, err := logic.NewAND(fmt.Sprintf("(%s)", payload), target, m.parse)
		if err != nil {
			return nil, err
		}

		return &localSubRule{matcher: m, condition: condition, name: target, payload: payload}, nil
	case "AND":
		return logic.NewAND(payload, target, m.parse)
	case "OR":
		return logic.NewOR(payload, target, m.parse)
	case "NOT":
		return logic.NewNOT(payload, target, m.parse)
	case "GEOSITE":
		if !fileExists(C.Path.GeoSite()) {
			return nil, errGeodataMissing
		}
	case "GEOIP", "SRC-GEOIP":
		if !strings.EqualFold(payload, "lan") && !geoIPAvailable() {
			return nil, errGeodataMissing
		}
	case "IP-ASN", "SRC-IP-ASN":
		if !fileExists(C.Path.ASN()) {
			return nil, errGeodataMissing
		}
	}

	return rules.ParseRule(tp, payload, target, params, subRules)
}

func (m *ruleMatcher) provider(name string) P.RuleProvider {
	if p, ok := m.providers[name]; ok {
		return p
	}

	var p P.RuleProvider

	if mapping, ok := m.rawCfg.RuleProvider[name]; ok {
		if behavior, payload, err := ruleProviderPayload(mapping); err == nil {
			p = RP.NewInlineProvider(name, behavior, payload, m.parse)
		}
	}

	m.providers[name] = p

	return p
}

func fileExists(path string) bool {
	_, err := os.Stat(path)

	return err == nil
}

func geoIPAvailable() bool {
	if geodata.GeodataMode() {
		return fileExists(C.Path.GeoIP())
	}

	return fileExists(C.Path.MMDB())
}

type localRuleSet struct {
	RC.Base
	matcher   *ruleMatcher
	name      string
	adapter   string
	isSrc     bool
	noResolve bool
}

func (r *localRuleSet) RuleType() C.RuleType {
	return C.RuleSet
}

func (r *localRuleSet) Match(metadata *C.Metadata, helper C.RuleMatchHelper) (bool, string) {
	provider := r.matcher.provider(r.name)
	if provider == nil {
		r.matcher.incomplete = true

		return false, ""
	}

	if r.isSrc {
		metadata.SwapSrcDst()
		defer metadata.SwapSrcDst()

		helper.ResolveIP = nil
	} else if r.noResolve {
		helper.ResolveIP = nil
	}

	return provider.Match(metadata, helper), r.adapter
}

func (r *localRuleSet) Adapter() string {
	return r.adapter
}

func (r *localRuleSet) Payload() string {
	return r.name
}

type localSubRule struct {
	RC.Base
	matcher   *ruleMatcher
	condition C.Rule
	name      string
	payload   string
}

func (r *localSubRule) RuleType() C.RuleType {
	return C.SubRules
}

func (r *localSubRule) Match(metadata *C.Metadata, helper C.RuleMatchHelper) (bool, string) {
	if matched, _ := r.condition.Match(metadata, helper); !matched {
		return false, ""
	}

	m := r.matcher

	lines, ok := m.rawCfg.SubRules[r.name]
	if !ok || m.depth >= maxSubRuleDepth {
		m.incomplete = true

		return false, ""
	}

	m.depth++
	defer func() { m.depth-- }()

	_, adapter, matched := m.matchList(lines, metadata, helper)

	return matched, adapter
}

func (r *localSubRule) Adapter() string {
	return r.name
}

func (r *localSubRule) Payload() string {
	return r.payload
}
