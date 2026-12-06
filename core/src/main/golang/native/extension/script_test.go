package extension

import (
	"encoding/json"
	"strings"
	"testing"
)

func TestApply(t *testing.T) {
	const original = "rules: &rules [MATCH,DIRECT]\ncopy: *rules\nunknown-field: keep\n"
	const script = `function main(config, profileName) {
        config.rules.unshift(profileName);
        config.groups = [...new Set(config.rules)];
        return config;
    }`
	for _, name := range []string{"日本 📱", "second"} {
		output, err := Apply(script, []byte(original), name)
		if err != nil {
			t.Fatal(err)
		}
		var got struct {
			Rules   []string
			Groups  []string
			Copy    []string
			Unknown string `json:"unknown-field"`
		}
		if err := json.Unmarshal(output, &got); err != nil {
			t.Fatal(err)
		}
		if got.Rules[0] != name || len(got.Groups) != 3 || len(got.Copy) != 2 || got.Unknown != "keep" {
			t.Fatalf("unexpected config: %s", output)
		}
	}
}

func TestScriptErrors(t *testing.T) {
	for _, src := range []string{"function main(", "const x = 1", "Object.defineProperty(this, 'main', {get() { throw Error('bad entry') }})", "function main() { throw Error('bad') }",
		"function main() {}", "function main() { return [] }", "async function main() { return {} }"} {
		if _, err := Apply(src, nil, "test"); err == nil {
			t.Fatalf("accepted %s", src)
		}
	}
}

func TestScriptTimeout(t *testing.T) {
	_, err := Apply("function main() { while(true){} }", nil, "")
	if err == nil || !strings.Contains(err.Error(), "timed out") {
		t.Fatalf("unexpected error: %v", err)
	}
}

func TestIdentityPreservesPolicyOrder(t *testing.T) {
	data := []byte("dns:\n  nameserver-policy:\n    rule-set:z: 1.1.1.1\n    rule-set:a: 8.8.8.8\n")
	out, err := Apply("function main(config) { return config }", data, "")
	if err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(string(out), `"rule-set:z":"1.1.1.1","rule-set:a":"8.8.8.8"`) {
		t.Fatalf("DNS policy priority changed: %s", out)
	}
}
