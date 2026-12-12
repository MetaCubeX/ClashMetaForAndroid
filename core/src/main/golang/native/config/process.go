package config

import (
	"errors"
	"fmt"

	"github.com/dlclark/regexp2"

	"cfa/native/common"

	"github.com/metacubex/mihomo/common/utils"
	"github.com/metacubex/mihomo/config"
	C "github.com/metacubex/mihomo/constant"
)

func process(cfg *config.RawConfig, profileDir string) error {
	// Only overrides may enable the external controller.
	cfg.ExternalController = ""
	cfg.ExternalControllerTLS = ""
	applyOverrides(cfg, ReadOverride(OverrideSlotPersist), ReadOverride(OverrideSlotSession))

	cfg.Interface = ""
	cfg.RoutingMark = 0
	if cfg.ExternalController != "" || cfg.ExternalControllerTLS != "" {
		cfg.ExternalUI = profileDir + "/ui"
	}

	cfg.Profile.StoreSelected = false
	cfg.Profile.StoreFakeIP = true
	patchDns(cfg)
	cfg.Tun.Enable = false
	cfg.Tun.AutoRoute = false
	cfg.Tun.AutoDetectInterface = false
	patchListeners(cfg)
	patchProviders(cfg, profileDir)

	if len(cfg.Proxy) == 0 && len(cfg.ProxyProvider) == 0 {
		return errors.New("profile does not contain `proxies` or `proxy-providers`")
	}

	if _, err := regexp2.Compile(cfg.ClashForAndroid.UiSubtitlePattern, 0); err != nil {
		return fmt.Errorf("compile ui-subtitle-pattern: %s", err.Error())
	}
	return nil
}

func patchDns(cfg *config.RawConfig) {
	if !cfg.DNS.Enable {
		cfg.DNS = config.DefaultRawConfig().DNS
		cfg.DNS.Enable = true
		cfg.DNS.NameServer = defaultNameServers
		cfg.DNS.EnhancedMode = C.DNSFakeIP
		cfg.DNS.FakeIPRange = defaultFakeIPRange
		cfg.DNS.FakeIPFilter = defaultFakeIPFilter

		cfg.ClashForAndroid.AppendSystemDNS = true
	}

	if cfg.ClashForAndroid.AppendSystemDNS {
		cfg.DNS.NameServer = append(cfg.DNS.NameServer, "system://")
	}
}

func patchListeners(cfg *config.RawConfig) {
	newListeners := make([]map[string]any, 0, len(cfg.Listeners))
	for _, mapping := range cfg.Listeners {
		switch mapping["type"] {
		case "tproxy", "redir", "tun":
			continue
		}
		newListeners = append(newListeners, mapping)
	}
	cfg.Listeners = newListeners
}

func patchProviders(cfg *config.RawConfig, profileDir string) {
	forEachProvider(cfg, func(_ string, provider map[string]any, prefix string) {
		path, _ := provider["path"].(string)
		if len(path) > 0 {
			path = common.ResolveAsRoot(path)
		} else if url, ok := provider["url"].(string); ok {
			path = prefix + "/" + utils.MakeHash([]byte(url)).String() // same as C.GetPathByHash
		} else {
			return // both path and url are empty, maybe inline provider
		}
		provider["path"] = profileDir + "/providers/" + path
	})
}
