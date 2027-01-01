package config

import (
	"fmt"
	"net/http"
	"net/http/httptest"
	"net/netip"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"testing"

	C "github.com/metacubex/mihomo/constant"
)

// The persistent fake-IP cache is a process singleton. Run each case in a
// separate process so even an earlier test opening the cache cannot affect it.
func TestFetchKeepsActiveFakeIP(t *testing.T) {
	const key = "CMFA_TEST_VALIDATION_CACHE"
	which := os.Getenv(key)
	if which == "" {
		for _, kind := range []string{"cached", "download", "invalid", "cached-new-range", "download-new-range", "invalid-new-range"} {
			t.Run(kind, func(t *testing.T) {
				cmd := exec.Command(os.Args[0], "-test.run=^TestFetchKeepsActiveFakeIP$")
				cmd.Env = append(os.Environ(), key+"="+kind)
				if output, err := cmd.CombinedOutput(); err != nil {
					t.Fatalf("%v\n%s", err, output)
				}
			})
		}
		return
	}
	dir := t.TempDir()
	C.SetHomeDir(dir)
	const profile = `proxies: [{name: reject-test, type: reject}]
dns:
  enable: true
  enhanced-mode: fake-ip
  nameserver: [system]
rules: [ "MATCH,REJECT" ]
`
	if err := os.WriteFile(filepath.Join(dir, "config.yaml"), []byte(profile), 0600); err != nil {
		t.Fatal(err)
	}
	raw, err := UnmarshalAndPatch(dir)
	if err != nil {
		t.Fatal(err)
	}
	if !raw.Profile.StoreFakeIP {
		t.Fatal("expected runtime persistence")
	}
	live, err := Parse(raw)
	if err != nil {
		t.Fatal(err)
	}
	defer destroyProviders(live)
	const name = "service.invalid"
	pool := live.DNS.FakeIPPool
	ip := pool.Lookup(name)
	if got, ok := pool.LookBack(ip); !ok || got != name {
		t.Fatal("missing initial mapping")
	}
	target := t.TempDir()
	data := profile
	// A different range must not clear the live pool either, even after
	// a clean checkpoint or a core update that saves every allocation.
	which, different := strings.CutSuffix(which, "-new-range")
	if different {
		pool.StoreState()
		prefix := netip.PrefixFrom(netip.IPv4Unspecified(), 24)
		if prefix.Contains(ip) {
			t.Fatal("candidate range must not contain the active mapping")
		}
		data = strings.Replace(profile, "  enhanced-mode: fake-ip", "  enhanced-mode: fake-ip\n  fake-ip-range: "+prefix.String(), 1)
	}
	if which == "invalid" {
		// Parsing this fails after the DNS configuration has been constructed.
		data += "sniffer:\n  enable: true\n  sniff:\n    unknown: {ports: [443]}\n"
	}
	url := ""
	if which == "download" {
		s := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { fmt.Fprint(w, data) }))
		defer s.Close()
		url = s.URL
	} else if err := os.WriteFile(filepath.Join(target, "config.yaml"), []byte(data), 0600); err != nil {
		t.Fatal(err)
	}
	err = FetchAndValid(target, url, which == "download", func(string) {})
	if which == "invalid" {
		if err == nil || !strings.Contains(err.Error(), "sniffer") {
			t.Fatalf("expected sniffer validation error, got %v", err)
		}
	} else if err != nil {
		t.Fatal(err)
	}
	if got, ok := pool.LookBack(ip); !ok || got != name {
		t.Fatal("profile verification discarded an active fake-IP mapping")
	}
}
