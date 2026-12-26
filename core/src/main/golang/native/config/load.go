package config

import (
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
	"github.com/metacubex/mihomo/config"
	"github.com/metacubex/mihomo/hub"
	"github.com/metacubex/mihomo/log"
)

const (
	steadyGCPercent   = 50
	steadyMemoryLimit = 96 << 20
	// During config & large rule-provider parsing, temporarily allow up to 128 MiB
	// with GOGC=100 to prevent mid-parse GC thrashing while keeping peak VmHWM well
	// below OEM PSI/LMK kill thresholds, then immediately restore compact 96 MiB limits.
	loadGCPercent   = 100
	loadMemoryLimit = 128 << 20
)

var (
	loadGcMux      sync.Mutex
	loadGen        atomic.Uint64
	defaultLoaded  atomic.Bool
)

func ApplySteadyMemoryPolicy() {
	debug.SetGCPercent(steadyGCPercent)
	debug.SetMemoryLimit(steadyMemoryLimit)
}

func logDns(cfg *config.RawConfig) {
	if log.Level() > log.DEBUG {
		log.Infoln("dns: enable=%v listen=%s mode=%s ipv6=%v", cfg.DNS.Enable, cfg.DNS.Listen, cfg.DNS.EnhancedMode, cfg.DNS.IPv6)
		return
	}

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
	loadGcMux.Lock()
	// Temporarily relax GC pacing during config & large rule-provider parsing so
	// listeners become ready quickly without spiking VmHWM past OEM PSI limits,
	// then restore compact steady-state limits.
	debug.SetGCPercent(loadGCPercent)
	debug.SetMemoryLimit(loadMemoryLimit)
	defer func() {
		ApplySteadyMemoryPolicy()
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

	// like hub.Parse()
	hub.ApplyConfig(cfg)
	defaultLoaded.Store(false)

	app.ApplySubtitlePattern(rawCfg.ClashForAndroid.UiSubtitlePattern)

	rawCfg = nil
	cfg = nil

	// Release transient startup/rule-parse allocations asynchronously so callers
	// (selector restoration & first SOCKS connections) are not blocked by STW GC.
	gen := loadGen.Add(1)
	time.AfterFunc(400*time.Millisecond, func() {
		if loadGen.Load() == gen {
			runtime.GC()
			debug.FreeOSMemory()
		}
	})
	time.AfterFunc(4*time.Second, func() {
		if loadGen.Load() == gen {
			runtime.GC()
			debug.FreeOSMemory()
		}
	})

	return nil
}

func LoadDefault() {
	if defaultLoaded.Load() {
		return
	}

	loadGen.Add(1)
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
