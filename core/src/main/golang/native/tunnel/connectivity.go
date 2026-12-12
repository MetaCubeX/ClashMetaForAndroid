package tunnel

import (
	"sync"

	"github.com/metacubex/mihomo/constant/provider"
)

func HealthCheck(name string) {
	g := lookupGroup(name, "Request health check for")
	if g == nil {
		return
	}

	var wg sync.WaitGroup

	for _, pr := range g.Providers() {
		wg.Add(1)

		go func(provider provider.ProxyProvider) {
			provider.HealthCheck()

			wg.Done()
		}(pr)
	}

	wg.Wait()
}
