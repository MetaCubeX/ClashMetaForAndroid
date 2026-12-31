package tunnel

import (
	"sort"

	C "github.com/metacubex/mihomo/constant"
	"github.com/metacubex/mihomo/tunnel"
	"github.com/metacubex/mihomo/tunnel/statistic"
)

type ConnectionInfo struct {
	ID          string   `json:"id"`
	Network     string   `json:"network"`
	Type        string   `json:"type"`
	Host        string   `json:"host"`
	Source      string   `json:"source"`
	Chains      []string `json:"chains"`
	Rule        string   `json:"rule"`
	RulePayload string   `json:"rulePayload"`
	Upload      int64    `json:"upload"`
	Download    int64    `json:"download"`
	StartMs     int64    `json:"startMs"`
	Process     string   `json:"process"`
}

type ConnectionsSnapshot struct {
	UploadTotal   int64             `json:"uploadTotal"`
	DownloadTotal int64             `json:"downloadTotal"`
	Connections   []*ConnectionInfo `json:"connections"`
}

type RuleInfo struct {
	Type    string `json:"type"`
	Payload string `json:"payload"`
	Proxy   string `json:"proxy"`
}

func QueryConnections() *ConnectionsSnapshot {
	snap := statistic.DefaultManager.Snapshot()
	conns := make([]*ConnectionInfo, 0, len(snap.Connections))
	for _, info := range snap.Connections {
		if info == nil {
			continue
		}
		chains := make([]string, len(info.Chain))
		for i, c := range info.Chain {
			chains[len(info.Chain)-1-i] = c
		}
		item := &ConnectionInfo{
			ID: info.UUID.String(), Chains: chains, Rule: info.Rule, RulePayload: info.RulePayload,
			Upload: info.UploadTotal.Load(), Download: info.DownloadTotal.Load(), StartMs: info.Start.UnixMilli(),
		}
		if m := info.Metadata; m != nil {
			item.Network, item.Type, item.Host, item.Source, item.Process =
				m.NetWork.String(), m.Type.String(), m.RemoteAddress(), m.SourceAddress(), m.Process
		}
		conns = append(conns, item)
	}
	sort.Slice(conns, func(i, j int) bool {
		if conns[i].StartMs != conns[j].StartMs {
			return conns[i].StartMs > conns[j].StartMs
		}
		return conns[i].ID < conns[j].ID
	})
	return &ConnectionsSnapshot{UploadTotal: snap.UploadTotal, DownloadTotal: snap.DownloadTotal, Connections: conns}
}

func CloseConnection(id string) {
	if id == "" {
		CloseAllConnections()
		return
	}
	if c := statistic.DefaultManager.Get(id); c != nil {
		_ = c.Close()
	}
}

func QueryRules() []*RuleInfo {
	rules := tunnel.Rules()
	result := make([]*RuleInfo, 0, len(rules))
	for _, r := range rules {
		if r != nil {
			result = append(result, &RuleInfo{Type: r.RuleType().String(), Payload: r.Payload(), Proxy: r.Adapter()})
		}
	}
	return result
}

func CloseAllConnections() {
	statistic.DefaultManager.Range(func(c statistic.Tracker) bool {
		_ = c.Close()
		return true
	})
}

func closeMatch(filter func(conn C.Connection) bool) {
	statistic.DefaultManager.Range(func(c statistic.Tracker) bool {
		if filter(c) {
			_ = c.Close()
		}
		return true
	})
}

func closeConnByGroup(name string) {
	closeMatch(func(conn C.Connection) bool {
		for _, c := range conn.Chains() {
			if c == name {
				return true
			}
		}

		return false
	})
}
