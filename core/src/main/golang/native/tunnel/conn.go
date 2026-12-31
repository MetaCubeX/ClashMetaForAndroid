package tunnel

import (
	"sort"
	"sync"

	C "github.com/metacubex/mihomo/constant"
	"github.com/metacubex/mihomo/tunnel"
	"github.com/metacubex/mihomo/tunnel/statistic"
)

type ConnectionInfo struct {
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
	Memory        int64             `json:"memory"`
	Connections   []*ConnectionInfo `json:"connections"`
}

type RuleInfo struct {
	Type    string `json:"type"`
	Payload string `json:"payload"`
	Proxy   string `json:"proxy"`
}

func QueryConnections() *ConnectionSnapshot {
	snap := statistic.DefaultManager.Snapshot()
	conns := make([]*ConnectionInfo, 0, len(snap.Connections))
	for _, info := range snap.Connections {
		if info == nil {
			continue
		}
		chains := make([]string, len(info.Chain))
		copy(chains, info.Chain)
		item := &ConnectionInfo{
			ID:          info.UUID.String(),
			Chains:      chains,
			Rule:        info.Rule,
			RulePayload: info.RulePayload,
			Upload:      info.UploadTotal.Load(),
			Download:    info.DownloadTotal.Load(),
			Start:       info.Start.UnixMilli(),
		}
		if m := info.Metadata; m != nil {
			item.Network = m.NetWork.String()
			item.Type = m.Type.String()
			item.Host = m.Host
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
		conns = append(conns, item)
	}
	sort.Slice(conns, func(i, j int) bool {
		if conns[i].Start != conns[j].Start {
			return conns[i].Start > conns[j].Start
		}
		return conns[i].ID < conns[j].ID
	})
	return &ConnectionSnapshot{
		DownloadTotal: snap.DownloadTotal,
		UploadTotal:   snap.UploadTotal,
		Memory:        int64(snap.Memory),
		Connections:   conns,
	}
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
	var trackers []statistic.Tracker
	statistic.DefaultManager.Range(func(c statistic.Tracker) bool {
		trackers = append(trackers, c)
		return true
	})
	if len(trackers) == 0 {
		return
	}
	const maxWorkers = 16
	sem := make(chan struct{}, maxWorkers)
	var wg sync.WaitGroup
	for _, t := range trackers {
		wg.Add(1)
		sem <- struct{}{}
		go func(tr statistic.Tracker) {
			defer func() {
				<-sem
				wg.Done()
			}()
			_ = tr.Close()
		}(t)
	}
	wg.Wait()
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