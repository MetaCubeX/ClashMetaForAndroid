package tunnel

import "github.com/metacubex/mihomo/tunnel/statistic"

func CloseAllConnections() {
	statistic.DefaultManager.Range(func(c statistic.Tracker) bool {
		_ = c.Close()
		return true
	})
}

func closeConnByGroup(name string) {
	statistic.DefaultManager.Range(func(conn statistic.Tracker) bool {
		for _, c := range conn.Chains() {
			if c == name {
				_ = conn.Close()
				break
			}
		}
		return true
	})
}
