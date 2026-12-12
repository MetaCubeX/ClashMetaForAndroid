package config

import (
	"context"
	"io"
	"net"
	"net/http"
	"net/netip"
	"strings"
	"sync/atomic"
	"time"

	"github.com/metacubex/mihomo/component/mmdb"
	"github.com/metacubex/mihomo/constant"
	"github.com/metacubex/mihomo/listener/inner"
	"github.com/metacubex/mihomo/tunnel"
)

// Never probe using the startup or preview configuration.
var exitReady atomic.Bool

func ExitIP() string {
	if !exitReady.Load() {
		return ""
	}
	// A rule for the probe host could bypass the configured landing proxy.
	// Global and direct mode must still respect the user's explicit selection.
	proxy := ""
	if tunnel.Mode() == tunnel.Rule && currentLanding() != nil {
		proxy = LandingProxyName
	}
	client := http.Client{
		Timeout: 8 * time.Second,
		Transport: &http.Transport{
			DisableKeepAlives: true,
			DialContext: func(_ context.Context, _, address string) (net.Conn, error) {
				return inner.HandleTcp(tunnel.Tunnel, address, proxy)
			},
		},
		CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse },
	}
	resp, err := client.Get("https://api64.ipify.org")
	if err != nil {
		return ""
	}
	defer resp.Body.Close()
	ip := readExitIP(resp)
	// IPInstance treats a missing database as fatal. Location is optional here.
	if ip == "" || !mmdb.Verify(constant.Path.MMDB()) {
		return ip
	}
	return formatExitIP(ip, mmdb.IPInstance().LookupCode(net.ParseIP(ip)))
}

func formatExitIP(ip string, codes []string) string {
	for _, code := range codes {
		// Meta databases can also return routing tags such as "private".
		if len(code) != 2 {
			continue
		}
		code = strings.ToUpper(code)
		if code[0] >= 'A' && code[0] <= 'Z' && code[1] >= 'A' && code[1] <= 'Z' && code != "ZZ" {
			return ip + " (" + code + ")"
		}
	}
	return ip
}

func readExitIP(resp *http.Response) string {
	if resp.StatusCode != http.StatusOK {
		return ""
	}
	body, err := io.ReadAll(io.LimitReader(resp.Body, 65))
	if err != nil || len(body) > 64 {
		return ""
	}
	addr, err := netip.ParseAddr(strings.TrimSpace(string(body)))
	if err != nil || addr.Zone() != "" || !addr.IsGlobalUnicast() || addr.IsPrivate() {
		return ""
	}
	return addr.Unmap().String()
}
