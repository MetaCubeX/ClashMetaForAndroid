package tunnel

import (
	"sort"
	"strings"

	"github.com/dlclark/regexp2"

	"github.com/metacubex/mihomo/adapter/outboundgroup"
	C "github.com/metacubex/mihomo/constant"
	"github.com/metacubex/mihomo/log"
	"github.com/metacubex/mihomo/tunnel"
)

type Proxy struct {
	Name     string `json:"name"`
	Title    string `json:"title"`
	Subtitle string `json:"subtitle"`
	Type     string `json:"type"`
	Delay    int    `json:"delay"`
	IsGroup  bool   `json:"isGroup"`
}

type ProxyGroup struct {
	Type    string   `json:"type"`
	Now     string   `json:"now"`
	Proxies []*Proxy `json:"proxies"`
}

func QueryProxyGroupNames(excludeNotSelectable bool) []string {
	mode := tunnel.Mode()

	if mode == tunnel.Direct {
		return []string{}
	}

	global := tunnel.Proxies()["GLOBAL"].Adapter().(outboundgroup.ProxyGroup)
	proxies := global.Providers()[0].Proxies()
	result := make([]string, 0, len(proxies)+1)

	if mode == tunnel.Global {
		result = append(result, "GLOBAL")
	}

	for _, p := range proxies {
		g, ok := p.Adapter().(outboundgroup.ProxyGroup)
		if ok && (!excludeNotSelectable || p.Type() == C.Selector) && !g.Hidden() {
			result = append(result, p.Name())
		}
	}

	return result
}

func lookupGroup(name, action string) outboundgroup.ProxyGroup {
	p := tunnel.Proxies()[name]
	if p == nil {
		log.Warnln("%s `%s`: not found", action, name)
		return nil
	}

	g, ok := p.Adapter().(outboundgroup.ProxyGroup)
	if !ok {
		log.Warnln("%s `%s`: invalid type %s", action, name, p.Type().String())
	}
	return g
}

func QueryProxyGroup(name, sortMode string, uiSubtitlePattern *regexp2.Regexp) *ProxyGroup {
	g := lookupGroup(name, "Query group")
	if g == nil {
		return nil
	}

	proxies := convertProxies(g.Proxies(), uiSubtitlePattern)

	switch sortMode {
	case "Title":
		sort.Slice(proxies, func(i, j int) bool { return proxies[i].Title < proxies[j].Title })
	case "Delay":
		sort.Slice(proxies, func(i, j int) bool { return proxies[i].Delay < proxies[j].Delay })
	}

	return &ProxyGroup{
		Type:    g.Type().String(),
		Now:     g.Now(),
		Proxies: proxies,
	}
}

func PatchSelector(selector, name string) bool {
	g := lookupGroup(selector, "Patch selector")
	if g == nil {
		return false
	}

	s, ok := g.(outboundgroup.SelectAble)
	if !ok {
		log.Warnln("Patch selector `%s`: invalid type %s", selector, g.Type().String())

		return false
	}

	if err := s.Set(name); err != nil {
		log.Warnln("Patch selector `%s`: %s", selector, err.Error())
	}

	log.Infoln("Patch selector %s -> %s", selector, name)

	closeConnByGroup(selector)

	return true
}

func convertProxies(proxies []C.Proxy, uiSubtitlePattern *regexp2.Regexp) []*Proxy {
	result := make([]*Proxy, 0, len(proxies))

	for _, p := range proxies {
		name := p.Name()
		title := name
		subtitle := p.Type().String()

		_, isGroup := p.Adapter().(outboundgroup.ProxyGroup)
		if uiSubtitlePattern != nil && !isGroup {
			runes := []rune(name)
			match, err := uiSubtitlePattern.FindRunesMatch(runes)
			if err == nil && match != nil {
				title = string(runes[:match.Index]) + string(runes[match.Index+match.Length:])
				subtitle = string(runes[match.Index : match.Index+match.Length])
			}
		}
		testURL := "https://www.gstatic.com/generate_204"
		for k := range p.ExtraDelayHistories() {
			if len(k) > 0 {
				testURL = k
				break
			}
		}
		result = append(result, &Proxy{
			Name:     name,
			Title:    strings.TrimSpace(title),
			Subtitle: strings.TrimSpace(subtitle),
			Type:     p.Type().String(),
			Delay:    int(p.LastDelayForTestUrl(testURL)),
			IsGroup:  isGroup,
		})
	}
	return result
}
