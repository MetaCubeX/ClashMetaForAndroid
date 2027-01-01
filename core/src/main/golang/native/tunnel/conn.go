package tunnel

import (
	"sync"

	C "github.com/metacubex/mihomo/constant"
	"github.com/metacubex/mihomo/tunnel"
	"github.com/metacubex/mihomo/tunnel/statistic"
)

type RuleInfo struct {
	Index   int    `json:"index"`
	Type    string `json:"type"`
	Payload string `json:"payload"`
	Proxy   string `json:"proxy"`
}

func QueryConnections() *statistic.Snapshot {
	statistic.DefaultManager.Memory()
	return statistic.DefaultManager.Snapshot()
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
	rawRules := tunnel.Rules()
	result := make([]*RuleInfo, 0, len(rawRules))
	for index, rule := range rawRules {
		if rule == nil {
			continue
		}
		result = append(result, &RuleInfo{
			Index:   index,
			Type:    rule.RuleType().String(),
			Payload: rule.Payload(),
			Proxy:   rule.Adapter(),
		})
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
