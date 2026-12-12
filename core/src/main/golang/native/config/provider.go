package config

import (
	"io"

	"github.com/metacubex/mihomo/config"
)

const (
	PROXIES = "proxies"
	RULES   = "rules"
)

func forEachProvider(rawCfg *config.RawConfig, fun func(key string, provider map[string]any, prefix string)) {
	for k, v := range rawCfg.ProxyProvider {
		fun(k, v, PROXIES)
	}

	for k, v := range rawCfg.RuleProvider {
		fun(k, v, RULES)
	}
}

func destroyProviders(cfg *config.Config) {
	for _, p := range cfg.Providers {
		if p, ok := p.(io.Closer); ok {
			_ = p.Close()
		}
	}

	for _, p := range cfg.RuleProviders {
		if p, ok := p.(io.Closer); ok {
			_ = p.Close()
		}
	}
}
