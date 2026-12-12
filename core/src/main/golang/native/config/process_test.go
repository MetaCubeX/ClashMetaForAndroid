package config

import (
	"reflect"
	"testing"

	"github.com/metacubex/mihomo/config"
)

func TestGlobalRules(t *testing.T) {
	const persist = `{"port":8080,"global-rules":["DOMAIN,example.org,DIRECT","DOMAIN-SUFFIX,org,REJECT"]}`
	for _, fallback := range []string{"MATCH,REJECT", "MATCH,DIRECT"} {
		cfg := &config.RawConfig{Rule: []string{fallback}}
		applyOverrides(cfg, persist, `{"port":9090}`)
		want := []string{"DOMAIN,example.org,DIRECT", "DOMAIN-SUFFIX,org,REJECT", fallback}
		if !reflect.DeepEqual(cfg.Rule, want) || cfg.Port != 9090 {
			t.Fatalf("rules = %v, port = %d", cfg.Rule, cfg.Port)
		}
	}
	for _, empty := range []string{`{}`, `{"global-rules":null}`, `{"global-rules":[]}`} {
		cfg := &config.RawConfig{Rule: []string{"MATCH,DIRECT"}}
		applyOverrides(cfg, empty, "{}")
		if !reflect.DeepEqual(cfg.Rule, []string{"MATCH,DIRECT"}) {
			t.Fatalf("%s changed profile rules to %v", empty, cfg.Rule)
		}
	}
}
