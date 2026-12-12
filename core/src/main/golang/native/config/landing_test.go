package config

import (
	"reflect"
	"strings"
	"testing"

	"github.com/metacubex/mihomo/config"
)

func TestRetargetRule(t *testing.T) {
	tests := map[string]string{
		"DOMAIN-SUFFIX,google.com,front":           "DOMAIN-SUFFIX,google.com," + LandingProxyName,
		"IP-CIDR,1.0.0.0/8,front,no-resolve":       "IP-CIDR,1.0.0.0/8," + LandingProxyName + ",no-resolve",
		"MATCH,front":                              "MATCH," + LandingProxyName,
		"AND,((DOMAIN,a.com),(NETWORK,UDP)),front": "AND,((DOMAIN,a.com),(NETWORK,UDP))," + LandingProxyName,
		"DOMAIN,a.com,other":                       "DOMAIN,a.com,other",
		"SUB-RULE,(NETWORK,tcp),front":             "SUB-RULE,(NETWORK,tcp),front",
	}

	for line, want := range tests {
		if got := retargetRule(line, "front"); got != want {
			t.Errorf("%s: got %s, want %s", line, got, want)
		}
	}
}

func landingConfig() *config.RawConfig {
	cfg := config.DefaultRawConfig()
	cfg.Proxy = []map[string]any{{"name": "b"}, {"name": "a"}}
	cfg.ProxyGroup = []map[string]any{
		{"name": "auto", "type": "url-test", "proxies": []any{"a", "b"}},
		{"name": "front", "type": "select", "proxies": []any{"auto", "a"}},
		{"name": "apps", "type": "select", "proxies": []any{"front", "DIRECT"}},
		{"name": "all", "type": "select", "include-all-proxies": true},
	}
	cfg.Rule = []string{"DOMAIN,a.com,front", "MATCH,apps"}
	cfg.SubRules = map[string][]string{"s": {"DOMAIN,b.com,front"}}

	return cfg
}

func TestPatchLanding(t *testing.T) {
	cfg := landingConfig()
	l := &LandingProxy{Type: "https", Server: "192.0.2.1", Port: 443, Username: "u", Password: "p", Sni: "x.test"}

	if err := patchLanding(cfg, l); err != nil {
		t.Fatal(err)
	}

	if want := []string{"DOMAIN,a.com," + LandingProxyName, "MATCH,apps"}; !reflect.DeepEqual(cfg.Rule, want) {
		t.Errorf("rules: %v", cfg.Rule)
	}

	if got := cfg.SubRules["s"][0]; got != "DOMAIN,b.com,"+LandingProxyName {
		t.Errorf("sub-rule: %s", got)
	}

	if got := toStringList(cfg.ProxyGroup[2]["proxies"]); !reflect.DeepEqual(got, []string{LandingProxyName, "DIRECT"}) {
		t.Errorf("group members: %v", got)
	}

	// the front group itself keeps its members
	if got := toStringList(cfg.ProxyGroup[1]["proxies"]); !reflect.DeepEqual(got, []string{"auto", "a"}) {
		t.Errorf("front group: %v", got)
	}

	// include-all-proxies is expanded so the landing proxy is not pulled in
	if got := toStringList(cfg.ProxyGroup[3]["proxies"]); !reflect.DeepEqual(got, []string{"a", "b"}) {
		t.Errorf("include-all-proxies: %v", got)
	}

	landing := cfg.Proxy[len(cfg.Proxy)-1]
	want := map[string]any{
		"name": LandingProxyName, "server": "192.0.2.1", "port": 443, "dialer-proxy": "front",
		"username": "u", "password": "p", "type": "http", "tls": true, "skip-cert-verify": false, "sni": "x.test",
	}
	if !reflect.DeepEqual(landing, want) {
		t.Errorf("landing proxy: %v", landing)
	}
}

func TestPatchLandingErrors(t *testing.T) {
	tests := []struct {
		name    string
		landing LandingProxy
		mutate  func(*config.RawConfig)
		message string
	}{
		{"unknown front", LandingProxy{Type: "http", Server: "s", Port: 1, FrontGroup: "nope"}, nil, "not found"},
		{"no select group", LandingProxy{Type: "http", Server: "s", Port: 1}, func(c *config.RawConfig) {
			c.ProxyGroup = c.ProxyGroup[:1]
		}, "no `select` group"},
		{"bad port", LandingProxy{Type: "http", Server: "s", Port: 70000}, nil, "invalid port"},
		{"bad type", LandingProxy{Type: "ftp", Server: "s", Port: 1}, nil, "unsupported type"},
		{"duplicate", LandingProxy{Type: "http", Server: "s", Port: 1}, func(c *config.RawConfig) {
			c.Proxy = append(c.Proxy, map[string]any{"name": LandingProxyName})
		}, "already contains"},
	}

	for _, test := range tests {
		t.Run(test.name, func(t *testing.T) {
			cfg := landingConfig()
			if test.mutate != nil {
				test.mutate(cfg)
			}

			l := test.landing
			err := patchLanding(cfg, &l)
			if err == nil || !strings.Contains(err.Error(), test.message) {
				t.Errorf("got %v, want %q", err, test.message)
			}
		})
	}
}

func TestPatchLandingNil(t *testing.T) {
	cfg := landingConfig()

	if err := patchLanding(cfg, nil); err != nil {
		t.Fatal(err)
	}

	if !reflect.DeepEqual(cfg, landingConfig()) {
		t.Error("config changed without a landing proxy")
	}
}

func TestPatchBypassChina(t *testing.T) {
	cfg := landingConfig()

	patchBypassChina(cfg, false)
	if len(cfg.Rule) != 2 {
		t.Fatalf("disabled: %v", cfg.Rule)
	}

	patchBypassChina(cfg, true)
	if want := []string{"GEOSITE,google-play@cn,DIRECT", "GEOSITE,cn,DIRECT", "GEOIP,CN,DIRECT,no-resolve", "DOMAIN,a.com,front", "MATCH,apps"}; !reflect.DeepEqual(cfg.Rule, want) {
		t.Errorf("enabled: %v", cfg.Rule)
	}
}
