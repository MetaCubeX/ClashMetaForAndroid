package tunnel

import (
	"context"
	"runtime"
	"sort"
	"strings"

	"github.com/metacubex/mihomo/adapter/outboundgroup"
	"github.com/metacubex/mihomo/component/resolver"
	"github.com/metacubex/mihomo/component/updater"
	C "github.com/metacubex/mihomo/constant"
	"github.com/metacubex/mihomo/log"
	"github.com/metacubex/mihomo/tunnel"
	"github.com/metacubex/mihomo/tunnel/statistic"
	"github.com/miekg/dns"
)

type ConnectionItem struct {
	ID              string   `json:"id"`
	Network         string   `json:"network"`
	Type            string   `json:"type"`
	Host            string   `json:"host"`
	DestinationIP   string   `json:"destinationIP"`
	DestinationPort int      `json:"destinationPort"`
	SourceIP        string   `json:"sourceIP"`
	SourcePort      int      `json:"sourcePort"`
	Process         string   `json:"process"`
	Rule            string   `json:"rule"`
	RulePayload     string   `json:"rulePayload"`
	Chains          []string `json:"chains"`
	Upload          int64    `json:"upload"`
	Download        int64    `json:"download"`
	Start           int64    `json:"start"`
}

type ConnectionSnapshot struct {
	DownloadTotal int64             `json:"downloadTotal"`
	UploadTotal   int64             `json:"uploadTotal"`
	Memory        uint64            `json:"memory"`
	Connections   []*ConnectionItem `json:"connections"`
}

type CoreMemory struct {
	Inuse      uint64 `json:"inuse"`
	HeapAlloc  uint64 `json:"heapAlloc"`
	HeapInuse  uint64 `json:"heapInuse"`
	Sys        uint64 `json:"sys"`
	Goroutines int    `json:"goroutines"`
}

type RuleItem struct {
	Index     int    `json:"index"`
	Type      string `json:"type"`
	Payload   string `json:"payload"`
	Proxy     string `json:"proxy"`
	Size      int    `json:"size"`
	Disabled  bool   `json:"disabled"`
	HitCount  uint64 `json:"hitCount"`
	MissCount uint64 `json:"missCount"`
}

type DnsAnswer struct {
	Name string `json:"name"`
	Type string `json:"type"`
	TTL  uint32 `json:"ttl"`
	Data string `json:"data"`
}

type DnsQueryResult struct {
	Status  int          `json:"status"`
	Rcode   string       `json:"rcode"`
	Answers []*DnsAnswer `json:"answers"`
	Error   string       `json:"error"`
}

func QueryConnections() *ConnectionSnapshot {
	mem := statistic.DefaultManager.Memory()
	snap := statistic.DefaultManager.Snapshot()

	items := make([]*ConnectionItem, 0, len(snap.Connections))
	for _, c := range snap.Connections {
		if c == nil {
			continue
		}
		item := &ConnectionItem{
			ID:          c.UUID.String(),
			Rule:        c.Rule,
			RulePayload: c.RulePayload,
			Chains:      append([]string(nil), c.Chain...),
			Upload:      c.UploadTotal.Load(),
			Download:    c.DownloadTotal.Load(),
			Start:       c.Start.UnixMilli(),
		}
		if c.Metadata != nil {
			m := c.Metadata
			item.Network = m.NetWork.String()
			item.Type = m.Type.String()
			item.Host = m.RuleHost()
			if m.DstIP.IsValid() {
				item.DestinationIP = m.DstIP.String()
			}
			item.DestinationPort = int(m.DstPort)
			if m.SrcIP.IsValid() {
				item.SourceIP = m.SrcIP.String()
			}
			item.SourcePort = int(m.SrcPort)
			item.Process = m.Process
		}
		if item.Chains == nil {
			item.Chains = []string{}
		}
		items = append(items, item)
	}

	sort.Slice(items, func(i, j int) bool {
		return items[i].Start > items[j].Start
	})

	return &ConnectionSnapshot{
		DownloadTotal: snap.DownloadTotal,
		UploadTotal:   snap.UploadTotal,
		Memory:        mem,
		Connections:   items,
	}
}

func CloseConnection(id string) bool {
	if id == "" {
		return false
	}
	if c := statistic.DefaultManager.Get(id); c != nil {
		_ = c.Close()
		return true
	}
	return false
}

func QueryMemory() *CoreMemory {
	inuse := statistic.DefaultManager.Memory()
	var ms runtime.MemStats
	runtime.ReadMemStats(&ms)
	return &CoreMemory{
		Inuse:      inuse,
		HeapAlloc:  ms.HeapAlloc,
		HeapInuse:  ms.HeapInuse,
		Sys:        ms.Sys,
		Goroutines: runtime.NumGoroutine(),
	}
}

func QueryRules() []*RuleItem {
	rawRules := tunnel.Rules()
	result := make([]*RuleItem, 0, len(rawRules))
	for index, rule := range rawRules {
		item := &RuleItem{
			Index:   index,
			Type:    rule.RuleType().String(),
			Payload: rule.Payload(),
			Proxy:   rule.Adapter(),
			Size:    -1,
		}
		if ruleWrapper, ok := rule.(C.RuleWrapper); ok {
			item.Disabled = ruleWrapper.IsDisabled()
			item.HitCount = ruleWrapper.HitCount()
			item.MissCount = ruleWrapper.MissCount()
			rule = ruleWrapper.Unwrap()
		}
		if rule.RuleType() == C.GEOIP || rule.RuleType() == C.GEOSITE {
			if rg, ok := rule.(C.RuleGroup); ok {
				item.Size = rg.GetRecodeSize()
			}
		}
		result = append(result, item)
	}
	return result
}

func SetRuleDisabled(index int, disabled bool) bool {
	rules := tunnel.Rules()
	if index < 0 || index >= len(rules) {
		return false
	}
	if ruleWrapper, ok := rules[index].(C.RuleWrapper); ok {
		ruleWrapper.SetDisabled(disabled)
		return true
	}
	return false
}

func FlushDnsCache() {
	resolver.ClearCache()
	log.Infoln("[APP] DNS cache flushed")
}

func FlushFakeIpCache() error {
	err := resolver.FlushFakeIP()
	if err == nil {
		log.Infoln("[APP] FakeIP pool flushed")
	}
	return err
}

func UpdateGeoDatabases() error {
	log.Infoln("[APP] Updating GeoX databases")
	return updater.UpdateGeoDatabases()
}

func QueryDns(name, qTypeStr string) *DnsQueryResult {
	name = strings.TrimSpace(name)
	if name == "" {
		return &DnsQueryResult{Status: -1, Answers: []*DnsAnswer{}, Error: "empty domain"}
	}
	r := resolver.DefaultResolver
	if r == nil {
		return &DnsQueryResult{Status: -1, Answers: []*DnsAnswer{}, Error: "DNS resolver is disabled"}
	}

	qTypeStr = strings.ToUpper(strings.TrimSpace(qTypeStr))
	if qTypeStr == "" {
		qTypeStr = "A"
	}
	qType, exist := dns.StringToType[qTypeStr]
	if !exist {
		return &DnsQueryResult{Status: -1, Answers: []*DnsAnswer{}, Error: "invalid query type: " + qTypeStr}
	}

	ctx, cancel := context.WithTimeout(context.Background(), resolver.DefaultDNSTimeout)
	defer cancel()

	msg := dns.Msg{}
	msg.SetQuestion(dns.Fqdn(name), qType)
	resp, err := r.ExchangeContext(ctx, &msg)
	if err != nil {
		return &DnsQueryResult{Status: -1, Answers: []*DnsAnswer{}, Error: err.Error()}
	}
	if resp == nil {
		return &DnsQueryResult{Status: -1, Answers: []*DnsAnswer{}, Error: "empty DNS response"}
	}

	answers := make([]*DnsAnswer, 0, len(resp.Answer))
	for _, rr := range resp.Answer {
		if rr == nil {
			continue
		}
		h := rr.Header()
		full := rr.String()
		prefixLen := len(h.String())
		data := full
		if prefixLen < len(full) {
			data = strings.TrimSpace(full[prefixLen:])
		}
		typeName := dns.TypeToString[h.Rrtype]
		if typeName == "" {
			typeName = qTypeStr
		}
		answers = append(answers, &DnsAnswer{
			Name: h.Name,
			Type: typeName,
			TTL:  h.Ttl,
			Data: data,
		})
	}

	rcodeStr := dns.RcodeToString[resp.Rcode]
	if rcodeStr == "" {
		rcodeStr = "UNKNOWN"
	}

	return &DnsQueryResult{
		Status:  resp.Rcode,
		Rcode:   rcodeStr,
		Answers: answers,
	}
}

func UnfixProxy(group string) bool {
	p := tunnel.Proxies()[group]
	if p == nil {
		return false
	}
	g, ok := p.Adapter().(outboundgroup.ProxyGroup)
	if !ok {
		return false
	}
	if selectAble, ok := g.(outboundgroup.SelectAble); ok && p.Type() != C.Selector {
		prev := g.Now()
		selectAble.ForceSet("")
		log.Infoln("Unfixed proxy group %s", group)
		if prev != g.Now() {
			closeConnByGroup(group)
		}
		return true
	}
	return false
}
