package config

import (
	"sync/atomic"

	"github.com/metacubex/mihomo/config"
)

var bypassChina atomic.Bool

// SetBypassChina makes subsequent loads send China traffic directly.
func SetBypassChina(enabled bool) {
	bypassChina.Store(enabled)
}

// patchBypassChina puts the China direct rules before the profile's own
// rules. geosite:cn leaves out Google Play's China CDN, so google-play@cn is
// listed on its own. GEOIP skips resolving, so domains outside these lists
// are not looked up before the profile's rules see them.
func patchBypassChina(cfg *config.RawConfig, enabled bool) {
	if !enabled {
		return
	}

	cfg.Rule = append([]string{
		"GEOSITE,google-play@cn,DIRECT",
		"GEOSITE,cn,DIRECT",
		"GEOIP,CN,DIRECT,no-resolve",
	}, cfg.Rule...)
}
