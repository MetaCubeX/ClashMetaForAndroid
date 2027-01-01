package app

import (
	"strings"

	"github.com/metacubex/mihomo/component/iface"
	"github.com/metacubex/mihomo/dns"
)

func NotifyDnsChanged(dnsList string) {
	iface.FlushCache()

	var addr []string
	if len(dnsList) > 0 {
		addr = strings.Split(dnsList, ",")
	}
	dns.UpdateSystemDNS(addr)
	dns.FlushCacheWithDefaultResolver()
}
