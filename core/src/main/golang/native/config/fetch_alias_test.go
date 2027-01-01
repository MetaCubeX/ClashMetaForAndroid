package config

import (
	"bytes"
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"sync/atomic"
	"testing"

	C "github.com/metacubex/mihomo/constant"
)

// A closed HTTP request models a broken connection without a live provider.
func TestAliasImports(t *testing.T) {
	for _, test := range []struct {
		label                   string
		failures, aliases, want int32
		distinctPaths           bool
	}{
		{"healthy", 0, 24, 1, false},
		{"persistent", 24, 24, 2, false},
		{"recovers", 1, 24, 2, false},
		{"restored-during-rules", 0, 24, 2, false},
		{"independent-paths", 24, 4, 4, true},
		{"no-extra-retry", 1, 1, 1, false},
	} {
		t.Run(test.label, func(t *testing.T) {
			var ordinary, video, rules int32
			late := test.label == "restored-during-rules"
			srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				if strings.HasPrefix(r.URL.Path, "/rules/") {
					atomic.AddInt32(&rules, 1)
					fmt.Fprint(w, "payload: []\n")
					return
				}
				switch r.URL.Path {
				case "/ordinary":
					if atomic.AddInt32(&ordinary, 1) <= test.failures || (late && atomic.LoadInt32(&rules) == 0) {
						c, _, err := w.(http.Hijacker).Hijack()
						if err != nil {
							t.Error(err)
							return
						}
						c.Close()
						return
					}
				case "/video":
					atomic.AddInt32(&video, 1)
				default:
					t.Error("unexpected URL")
				}
				fmt.Fprint(w, "proxies: []\n")
			}))
			defer srv.Close()
			root := t.TempDir()
			old := C.Path.HomeDir()
			C.SetHomeDir(root)
			defer C.SetHomeDir(old)
			providers := map[string]any{}
			for i := int32(0); i < test.aliases; i++ {
				p := map[string]any{"type": "http", "url": srv.URL + "/ordinary", "interval": 3600}
				if test.distinctPaths {
					p["path"] = fmt.Sprintf("cache/%d", i)
				}
				providers[fmt.Sprintf("ordinary-%d", i)] = p
			}
			for i := 0; i < 2; i++ {
				providers[fmt.Sprintf("video-%d", i)] = map[string]any{"type": "http", "url": srv.URL + "/video", "interval": 3600}
			}
			rp := map[string]any{}
			if late {
				for n := 0; n < 37; n++ {
					rp[fmt.Sprintf("rule-%d", n)] = map[string]any{"type": "http", "behavior": "classical", "url": fmt.Sprintf("%s/rules/%d", srv.URL, n), "interval": 3600}
				}
			}
			raw, err := json.Marshal(map[string]any{"rule-providers": rp, "proxy-providers": providers, "rules": []string{"MATCH,REJECT"}})
			if err != nil {
				t.Fatal(err)
			}
			if err := os.WriteFile(filepath.Join(root, "config.yaml"), raw, 0600); err != nil {
				t.Fatal(err)
			}
			progress := 0
			if err := FetchAndValid(root, "", false, func(s string) {
				if bytes.Contains([]byte(s), []byte("FetchProviders")) {
					progress++
				}
			}); err != nil {
				t.Fatal(err)
			}
			if progress != len(providers)+len(rp) || int(atomic.LoadInt32(&rules)) != len(rp) {
				t.Fatalf("progress = %d, want %d", progress, len(providers)+len(rp))
			}
			got := atomic.LoadInt32(&ordinary)
			gotVideo := atomic.LoadInt32(&video)
			t.Logf("HTTP ordinary=%d video=%d progress=%d", got, gotVideo, progress)
			if late {
				// All 37 independent rule files and both shared proxy lists must now be cached.
				if err := FetchAndValid(root, "", false, func(string) {}); err != nil {
					t.Fatal(err)
				}
				if atomic.LoadInt32(&ordinary) != got || atomic.LoadInt32(&video) != gotVideo || atomic.LoadInt32(&rules) != 37 {
					t.Fatal("warm import needed more requests")
				}
			}
			if got != test.want || gotVideo != 1 {
				t.Fatalf("expected ordinary=%d video=1", test.want)
			}
		})
	}
}
