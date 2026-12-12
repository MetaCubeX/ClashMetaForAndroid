package config

import (
	"bytes"
	"errors"
	"reflect"
	"testing"

	"github.com/metacubex/mihomo/common/utils"
	P "github.com/metacubex/mihomo/constant/provider"
	RP "github.com/metacubex/mihomo/rules/provider"
)

const rulesProfile = `
proxies:
  - {name: a, type: socks5, server: 127.0.0.1, port: 1080}
proxy-groups:
  - {name: sel, type: select, proxies: [a]}
rule-providers:
  yamlset: {type: http, behavior: domain, url: "https://example.com/a.yaml", path: ./ruleset/a.yaml}
  textset: {type: file, behavior: classical, format: text, path: ./ruleset/b.list}
  mrsset: {type: http, behavior: domain, format: mrs, url: "https://example.com/c.mrs"}
  inlineset: {type: inline, behavior: ipcidr, payload: ["1.1.1.0/24", "8.8.8.8/32"]}
  missing: {type: http, behavior: domain, url: "https://example.com/missing.yaml"}
  fallback: {type: http, behavior: domain, url: "https://example.com/fallback.yaml", payload: ["fallback.example"]}
sub-rules:
  sub1:
    - DOMAIN,x.com,sel
    - MATCH,DIRECT
rules:
  - DOMAIN-SUFFIX,google.com,sel
  - ""
  - IP-CIDR,10.0.0.0/8,DIRECT,no-resolve
  - AND,((DOMAIN,baidu.com),(NETWORK,UDP)),REJECT
  - SUB-RULE,(NETWORK,tcp),sub1
  - RULE-SET,yamlset,sel
  - MATCH,sel
`

func rulesProfileDir(t *testing.T) string {
	var mrs bytes.Buffer
	if err := RP.ConvertToMrs([]byte("+.netflix.com\nfoo.bar\n"), P.Domain, P.TextRule, &mrs); err != nil {
		t.Fatal(err)
	}

	return writeProfile(t, rulesProfile, map[string]string{
		"ruleset/a.yaml": "payload:\n  - '+.google.com'\n  - 'example.org'\n",
		"ruleset/b.list": "# comment\nDOMAIN-SUFFIX,qq.com\nIP-CIDR,1.0.0.0/8,no-resolve\n\n",
		"rules/" + utils.MakeHash([]byte("https://example.com/c.mrs")).String(): mrs.String(),
	})
}

func TestQueryRules(t *testing.T) {
	dir := rulesProfileDir(t)

	tests := []struct {
		name   string
		scope  RuleScope
		target string
		want   []Rule
	}{
		{"rules", RuleScopeRules, "", []Rule{
			{Type: "DOMAIN-SUFFIX", Payload: "google.com", Target: "sel"},
			{Type: "IP-CIDR", Payload: "10.0.0.0/8", Target: "DIRECT", Params: []string{"no-resolve"}},
			{Type: "AND", Payload: "((DOMAIN,baidu.com),(NETWORK,UDP))", Target: "REJECT"},
			{Type: "SUB-RULE", Payload: "(NETWORK,tcp)", Target: "sub1"},
			{Type: "RULE-SET", Payload: "yamlset", Target: "sel"},
			{Type: "MATCH", Target: "sel"},
		}},
		{"sub-rules", RuleScopeSubRules, "sub1", []Rule{
			{Type: "DOMAIN", Payload: "x.com", Target: "sel"},
			{Type: "MATCH", Target: "DIRECT"},
		}},
		{"yaml", RuleScopeRuleProvider, "yamlset", []Rule{{Payload: "+.google.com"}, {Payload: "example.org"}}},
		{"text", RuleScopeRuleProvider, "textset", []Rule{
			{Type: "DOMAIN-SUFFIX", Payload: "qq.com"},
			{Type: "IP-CIDR", Payload: "1.0.0.0/8", Params: []string{"no-resolve"}},
		}},
		{"mrs", RuleScopeRuleProvider, "mrsset", []Rule{{Payload: "+.netflix.com"}, {Payload: "foo.bar"}}},
		{"inline", RuleScopeRuleProvider, "inlineset", []Rule{{Payload: "1.1.1.0/24"}, {Payload: "8.8.8.8/32"}}},
		{"fallback payload", RuleScopeRuleProvider, "fallback", []Rule{{Payload: "fallback.example"}}},
	}

	for _, test := range tests {
		t.Run(test.name, func(t *testing.T) {
			rules, err := QueryRules(dir, "", nil, test.scope, test.target)
			if err != nil {
				t.Fatal(err)
			}

			if !reflect.DeepEqual(rules, test.want) {
				t.Errorf("got %+v, want %+v", rules, test.want)
			}
		})
	}
}

func TestQueryRulesErrors(t *testing.T) {
	dir := rulesProfileDir(t)

	if _, err := QueryRules(dir, "", nil, RuleScopeRuleProvider, "missing"); !errors.Is(err, ErrRuleProviderMissing) {
		t.Errorf("missing provider: got %v", err)
	}

	if _, err := QueryRules(dir, "", nil, RuleScopeSubRules, "nope"); err == nil {
		t.Error("unknown sub-rule: no error")
	}

	if _, err := QueryRules(dir, "", nil, RuleScopeRuleProvider, "nope"); err == nil {
		t.Error("unknown provider: no error")
	}
}

func TestQueryRulesWithSettings(t *testing.T) {
	dir := rulesProfileDir(t)

	settings := &RuleSettings{
		Landing:     &LandingProxy{Type: "socks5", Server: "192.0.2.1", Port: 1080},
		BypassChina: true,
	}

	rules, err := QueryRules(dir, "", settings, RuleScopeRules, "")
	if err != nil {
		t.Fatal(err)
	}

	want := []Rule{
		{Type: "GEOSITE", Payload: "google-play@cn", Target: "DIRECT"},
		{Type: "GEOSITE", Payload: "cn", Target: "DIRECT"},
		{Type: "GEOIP", Payload: "CN", Target: "DIRECT", Params: []string{"no-resolve"}},
		{Type: "DOMAIN-SUFFIX", Payload: "google.com", Target: LandingProxyName},
	}
	if !reflect.DeepEqual(rules[:len(want)], want) {
		t.Errorf("got %+v, want prefix %+v", rules[:len(want)], want)
	}

	if last := rules[len(rules)-1]; last.Target != LandingProxyName {
		t.Errorf("MATCH not redirected: %+v", last)
	}

	sub, err := QueryRules(dir, "", settings, RuleScopeSubRules, "sub1")
	if err != nil {
		t.Fatal(err)
	}

	if sub[0].Target != LandingProxyName {
		t.Errorf("sub-rule not redirected: %+v", sub[0])
	}

	// settings do not apply to provider content
	if _, err := QueryRules(dir, "", settings, RuleScopeRuleProvider, "yamlset"); err != nil {
		t.Error(err)
	}
}
