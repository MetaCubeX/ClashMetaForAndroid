package config

import (
	"context"
	"os"
	P "path"
	"runtime"
	"runtime/debug"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"cfa/native/app"

	"github.com/metacubex/mihomo/common/yaml"
	"github.com/metacubex/mihomo/component/updater"
	"github.com/metacubex/mihomo/config"
	C "github.com/metacubex/mihomo/constant"
	"github.com/metacubex/mihomo/hub"
	"github.com/metacubex/mihomo/log"
)

const (
	steadyGCPercent       = 50
	steadyInitMemoryLimit = 96 << 20
	steadyMinMemoryLimit  = 64 << 20
	steadyMaxMemoryLimit  = 256 << 20
	// During config & large rule-provider parsing, temporarily allow up to 128 MiB
	// with GOGC=100 to prevent mid-parse GC thrashing while keeping peak VmHWM well
	// below OEM PSI/LMK kill thresholds, then immediately apply an adaptive steady limit.
	loadGCPercent   = 100
	loadMemoryLimit = 128 << 20
)

var (
	loadGcMux      sync.Mutex
	applyMux       sync.Mutex
	activeLoads    int
	loadGen        atomic.Uint64
	defaultLoaded  atomic.Bool
	geoUpdaterStop func()
)

func ApplySteadyMemoryPolicy() {
	debug.SetGCPercent(steadyGCPercent)
	debug.SetMemoryLimit(steadyInitMemoryLimit)
}

func applyAdaptiveMemoryLimit() {
	var m runtime.MemStats
	runtime.ReadMemStats(&m)
	live := int64(m.HeapAlloc)
	headroom := live / 2
	if headroom < 24<<20 {
		headroom = 24 << 20
	}
	limit := live + headroom
	if limit < steadyMinMemoryLimit {
		limit = steadyMinMemoryLimit
	} else if limit > steadyMaxMemoryLimit {
		limit = steadyMaxMemoryLimit
	}
	debug.SetMemoryLimit(limit)
}

func latestGeoModTime() (time.Time, bool) {
	files := []string{
		C.Path.GeoIP(),
		C.Path.MMDB(),
		C.Path.ASN(),
		C.Path.GeoSite(),
	}
	var latest time.Time
	found := false
	for _, f := range files {
		if info, err := os.Stat(f); err == nil {
			if !found || info.ModTime().After(latest) {
				latest = info.ModTime()
				found = true
			}
		}
	}
	return latest, found
}

func stopGeoAutoUpdaterLocked() {
	if geoUpdaterStop != nil {
		geoUpdaterStop()
		geoUpdaterStop = nil
	}
}

func startGeoAutoUpdaterLocked(intervalHours int) {
	stopGeoAutoUpdaterLocked()
	if intervalHours <= 0 {
		return
	}
	const maxGeoUpdateIntervalHours = 24 * 365
	if intervalHours > maxGeoUpdateIntervalHours {
		intervalHours = maxGeoUpdateIntervalHours
	}

	ctx, cancel := context.WithCancel(context.Background())
	geoUpdaterStop = cancel
	interval := time.Duration(intervalHours) * time.Hour

	go func() {
		// Delay initial staleness check briefly so startup/listeners settle first.
		initTimer := time.NewTimer(30 * time.Second)
		select {
		case <-ctx.Done():
			initTimer.Stop()
			return
		case <-initTimer.C:
			if last, ok := latestGeoModTime(); ok && time.Since(last) >= interval {
				log.Infoln("[GEO] database older than %v, updating now", interval)
				if err := updater.UpdateGeoDatabases(); err != nil && err != updater.ErrGetDatabaseUpdateSkip {
					log.Warnln("[GEO] auto-update failed: %s", err.Error())
				}
			}
		}

		ticker := time.NewTicker(interval)
		defer ticker.Stop()

		for {
			select {
			case <-ctx.Done():
				return
			case <-ticker.C:
				log.Infoln("[GEO] auto-updating databases every %d hours", intervalHours)
				if err := updater.UpdateGeoDatabases(); err != nil && err != updater.ErrGetDatabaseUpdateSkip {
					log.Warnln("[GEO] auto-update failed: %s", err.Error())
				}
			}
		}
	}()
}

func logDns(cfg *config.RawConfig) {
	bytes, err := yaml.Marshal(&cfg.DNS)
	if err != nil {
		log.Warnln("Marshal dns: %s", err.Error())

		return
	}

	log.Infoln("dns:")

	for _, line := range strings.Split(string(bytes), "\n") {
		log.Infoln("  %s", line)
	}
}

func UnmarshalAndPatch(profilePath string) (*config.RawConfig, error) {
	configPath := P.Join(profilePath, "config.yaml")

	configData, err := os.ReadFile(configPath)
	if err != nil {
		return nil, err
	}

	rawConfig, err := config.UnmarshalRawConfig(configData)
	if err != nil {
		return nil, err
	}

	if err := process(rawConfig, profilePath); err != nil {
		return nil, err
	}

	return rawConfig, nil
}

func Parse(rawConfig *config.RawConfig) (*config.Config, error) {
	cfg, err := config.ParseRawConfig(rawConfig)
	if err != nil {
		return nil, err
	}

	return cfg, nil
}

func Load(path string) error {
	// Advance generation before relaxing GC so any pending timers from prior loads
	// immediately become stale and cannot clobber loadMemoryLimit mid-parse.
	gen := loadGen.Add(1)

	loadGcMux.Lock()
	activeLoads++
	// Temporarily relax GC pacing during config & large rule-provider parsing so
	// listeners become ready quickly without spiking VmHWM past OEM PSI limits,
	// then restore compact steady-state limits.
	debug.SetGCPercent(loadGCPercent)
	debug.SetMemoryLimit(loadMemoryLimit)
	loadGcMux.Unlock()

	loadedOk := false
	defer func() {
		loadGcMux.Lock()
		activeLoads--
		if activeLoads == 0 {
			if loadedOk || defaultLoaded.Load() {
				ApplySteadyMemoryPolicy()
			} else {
				// Reload failed while an active profile remains loaded: preserve
				// adaptive headroom instead of clamping a large profile to 96 MiB.
				debug.SetGCPercent(steadyGCPercent)
				applyAdaptiveMemoryLimit()
			}
		}
		loadGcMux.Unlock()
	}()

	rawCfg, err := UnmarshalAndPatch(path)
	if err != nil {
		log.Errorln("Load %s: %s", path, err.Error())

		return err
	}

	logDns(rawCfg)

	cfg, err := Parse(rawCfg)
	if err != nil {
		log.Errorln("Load %s: %s", path, err.Error())

		return err
	}

	applyMux.Lock()
	if loadGen.Load() != gen {
		applyMux.Unlock()
		destroyProviders(cfg)
		return context.Canceled
	}

	// like hub.Parse()
	hub.ApplyConfig(cfg)
	defaultLoaded.Store(false)

	app.ApplySubtitlePattern(rawCfg.ClashForAndroid.UiSubtitlePattern)

	if cfg.General != nil && cfg.General.GeoAutoUpdate && cfg.General.GeoUpdateInterval > 0 {
		startGeoAutoUpdaterLocked(cfg.General.GeoUpdateInterval)
	} else {
		stopGeoAutoUpdaterLocked()
	}
	applyMux.Unlock()

	loadedOk = true
	rawCfg = nil
	cfg = nil

	// Release transient startup/rule-parse allocations asynchronously so callers
	// are not blocked by STW GC, then size GOMEMLIMIT adaptively to the live
	// profile footprint (64..256 MiB).
	scheduleAdaptiveCleanup := func(delay time.Duration) {
		time.AfterFunc(delay, func() {
			if loadGen.Load() != gen {
				return
			}
			runtime.GC()
			loadGcMux.Lock()
			stillCurrent := loadGen.Load() == gen && activeLoads == 0 && !defaultLoaded.Load()
			if stillCurrent {
				applyAdaptiveMemoryLimit()
			}
			loadGcMux.Unlock()
			if stillCurrent {
				debug.FreeOSMemory()
			}
		})
	}
	scheduleAdaptiveCleanup(400 * time.Millisecond)
	scheduleAdaptiveCleanup(4 * time.Second)

	return nil
}

func LoadDefault() {
	applyMux.Lock()
	defer applyMux.Unlock()

	// Always advance generation so any in-flight Load() aborts before ApplyConfig.
	loadGen.Add(1)
	stopGeoAutoUpdaterLocked()

	if defaultLoaded.Load() {
		return
	}

	cfg, err := config.Parse([]byte{})
	if err != nil {
		panic(err.Error())
	}

	hub.ApplyConfig(cfg)
	defaultLoaded.Store(true)
}

func IsDefaultLoaded() bool {
	return defaultLoaded.Load()
}
