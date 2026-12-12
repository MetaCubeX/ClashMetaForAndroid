package config

import (
	"errors"
	"testing"
)

const matchProfile = `
proxies:
  - {name: a, type: socks5, server: 127.0.0.1, port: 1080}
proxy-groups:
  - {name: sel, type: select, proxies: [a]}
rule-providers:
  ads: {type: file, behavior: domain, path: ./ads.yaml}
  cls: {type: file, behavior: classical, format: text, path: ./cls.list}
  missing: {type: http, behavior: domain, url: "https://example.com/m.yaml"}
sub-rules:
  web:
    - DOMAIN,skip.example.com,PASS-RULE
    - DOMAIN-SUFFIX,example.com,a
  loop:
    - SUB-RULE,(NETWORK,tcp),loop
rules:
  - DOMAIN-SUFFIX,pass.test,PASS
  - RULE-SET,ads,REJECT
  - RULE-SET,cls,sel
  - AND,((DOMAIN-KEYWORD,both),(DST-PORT,8443)),a
  - SUB-RULE,(NETWORK,tcp),web
  - IP-CIDR,10.0.0.0/8,DIRECT,no-resolve
  - DOMAIN,land.test,sel
  - SUB-RULE,(DOMAIN,loop.test),loop
  - RULE-SET,missing,REJECT
  - MATCH,sel
`

func TestMatchRules(t *testing.T) {
	dir := writeProfile(t, matchProfile, map[string]string{
		"ads.yaml": "payload:\n  - '+.ads.test'\n",
		"cls.list": "DOMAIN-SUFFIX,cls.test\n",
	})

	tests := []struct {
		target     string
		index      int
		policy     string
		incomplete bool
	}{
		{"x.ads.test", 1, "REJECT", false},
		{"foo.cls.test", 2, "sel", false},
		{"both.test:8443", 3, "a", false},
		{"https://www.example.com/path", 4, "a", false},
		{"10.1.2.3", 5, "DIRECT", false},
		{"[::ffff:10.0.0.1]:80", 5, "DIRECT", false},
		// PASS continues with the following rules
		{"pass.test", 9, "sel", true},
		// PASS-RULE continues with the next rule of the sub-rule
		{"skip.example.com", 4, "a", false},
		{"both.test", 9, "sel", true},
		// a circular sub-rule stops instead of recursing forever
		{"loop.test", 9, "sel", true},
	}

	for _, test := range tests {
		t.Run(test.target, func(t *testing.T) {
			match, err := MatchRules(dir, "", nil, RuleScopeRules, "", test.target)
			if err != nil {
				t.Fatal(err)
			}

			if match.Index != test.index || match.Target != test.policy || match.Incomplete != test.incomplete {
				t.Errorf("got %+v, want index %d target %s incomplete %v", match, test.index, test.policy, test.incomplete)
			}
		})
	}
}

func TestMatchRulesScopesAndSettings(t *testing.T) {
	dir := writeProfile(t, matchProfile, map[string]string{"ads.yaml": "payload:\n  - '+.ads.test'\n"})

	match, err := MatchRules(dir, "", nil, RuleScopeSubRules, "web", "www.example.com")
	if err != nil {
		t.Fatal(err)
	}
	if match.Index != 1 || match.Target != "a" {
		t.Errorf("sub-rule scope: %+v", match)
	}

	settings := &RuleSettings{Landing: &LandingProxy{Type: "http", Server: "192.0.2.1", Port: 8080, FrontGroup: "sel"}}

	match, err = MatchRules(dir, "", settings, RuleScopeRules, "", "land.test")
	if err != nil {
		t.Fatal(err)
	}
	if match.Index != 6 || match.Target != LandingProxyName {
		t.Errorf("landing: %+v", match)
	}
}

func TestMatchRulesInvalidTarget(t *testing.T) {
	dir := writeProfile(t, matchProfile, nil)

	for _, target := range []string{"", "  ", "a b", "x.test:0", "x.test:99999"} {
		if _, err := MatchRules(dir, "", nil, RuleScopeRules, "", target); !errors.Is(err, ErrInvalidMatchTarget) {
			t.Errorf("%q: got %v", target, err)
		}
	}
}
