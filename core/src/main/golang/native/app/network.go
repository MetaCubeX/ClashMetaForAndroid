package app

import (
	"net/netip"
	"strings"
	"sync/atomic"
	"time"

	"github.com/metacubex/mihomo/component/iface"
	"github.com/metacubex/mihomo/component/resolver"
	C "github.com/metacubex/mihomo/constant"
	"github.com/metacubex/mihomo/log"
	"github.com/metacubex/mihomo/tunnel/statistic"
)

const (
	networkResetMinInterval = time.Second
	maxNetworkMinAgeMs      = int64(time.Hour / time.Millisecond)
	maxCloseWorkers         = 32
)

var (
	// networkResetBoot anchors Go's monotonic clock so cooldown checks are
	// immune to NTP / NITZ / manual wall-clock jumps.
	networkResetBoot = time.Now()
	// Monotonic nanoseconds since networkResetBoot + 1 (0 means never reset).
	lastNetworkResetMono atomic.Int64
)

func flushDnsCacheAndReset() {
	// Clear resolver caches synchronously before returning or closing stale
	// connections so reconnecting clients never read stale DNS entries from
	// the old network (resolver.ClearCache() spawns async goroutines).
	if r := resolver.DefaultResolver; r != nil {
		r.ClearCache()
	}
	if r := resolver.SystemResolver; r != nil {
		r.ClearCache()
	}
	// Reset DoH/DoT/DoQ/system DNS connections asynchronously because DoH
	// ResetConnection() acquires clientMu which may wait on an in-flight dial.
	resolver.ResetConnection()
}

func isLocalhostName(host string) bool {
	host = strings.TrimSuffix(host, ".")
	if host == "" {
		return false
	}
	if strings.EqualFold(host, "localhost") {
		return true
	}
	const suffix = ".localhost"
	if len(host) > len(suffix) && strings.EqualFold(host[len(host)-len(suffix):], suffix) {
		return true
	}
	if ip, err := netip.ParseAddr(host); err == nil && ip.Unmap().IsLoopback() {
		return true
	}
	return false
}

func isLoopbackDestination(m *C.Metadata) bool {
	if m == nil {
		return false
	}
	// Check destination only (never SrcIP): local SOCKS5 clients such as
	// AdGuard originate from 127.0.0.1 toward remote destinations and must
	// still be recovered on network handoff.
	if m.DstIP.IsValid() && m.DstIP.Unmap().IsLoopback() {
		return true
	}
	return isLocalhostName(m.Host)
}

func closeTrackersAsync(stale []statistic.Tracker) {
	if len(stale) == 0 {
		return
	}
	workers := len(stale)
	if workers > maxCloseWorkers {
		workers = maxCloseWorkers
	}
	var nextIdx atomic.Int64
	for i := 0; i < workers; i++ {
		go func() {
			for {
				idx := int(nextIdx.Add(1) - 1)
				if idx >= len(stale) {
					return
				}
				_ = stale[idx].Close()
			}
		}()
	}
}

func NotifyNetworkChanged(resetConnections bool, minAgeMs int64) {
	iface.FlushCache()
	flushDnsCacheAndReset()

	if !resetConnections {
		return
	}

	now := time.Now()
	elapsed := now.Sub(networkResetBoot)
	if elapsed < 0 {
		elapsed = 0
	}
	nowMono := int64(elapsed) + 1
	for {
		last := lastNetworkResetMono.Load()
		if last != 0 && nowMono >= last && nowMono-last < int64(networkResetMinInterval) {
			return
		}
		if lastNetworkResetMono.CompareAndSwap(last, nowMono) {
			break
		}
	}

	if minAgeMs < 0 {
		minAgeMs = 0
	} else if minAgeMs > maxNetworkMinAgeMs {
		minAgeMs = maxNetworkMinAgeMs
	}

	cutoff := now
	if minAgeMs > 0 {
		cutoff = now.Add(-time.Duration(minAgeMs) * time.Millisecond)
	}

	var stale []statistic.Tracker
	statistic.DefaultManager.Range(func(c statistic.Tracker) bool {
		if c == nil {
			return true
		}
		info := c.Info()
		if info != nil {
			if isLoopbackDestination(info.Metadata) {
				return true
			}
			if minAgeMs > 0 && !info.Start.IsZero() && !info.Start.Before(cutoff) {
				return true
			}
		}
		stale = append(stale, c)
		return true
	})

	if len(stale) > 0 {
		// Close stale trackers concurrently without blocking JNI because transports
		// like AnyTLS (5s control-frame write deadline) or VLESS/xhttp packet-up
		// (1s flush wait) can block inside Close() on a dead interface.
		closeTrackersAsync(stale)
		log.Infoln("[APP] network handoff: closing %d stale connection(s) (minAge=%dms)", len(stale), minAgeMs)
	}
}
