package app

import (
	"net"
	"sync/atomic"
	"syscall"

	"cfa/native/platform"
)

type tunContext struct {
	markSocket     func(fd int)
	querySocketUid func(protocol int, source, target string) int
}

var currentTunContext atomic.Pointer[tunContext]

func MarkSocket(fd int) {
	if ctx := currentTunContext.Load(); ctx != nil && ctx.markSocket != nil {
		ctx.markSocket(fd)
	}
}

func QuerySocketUid(source, target net.Addr) int {
	var protocol int

	switch source.Network() {
	case "udp", "udp4", "udp6":
		protocol = syscall.IPPROTO_UDP
	case "tcp", "tcp4", "tcp6":
		protocol = syscall.IPPROTO_TCP
	default:
		return -1
	}

	if PlatformVersion() < 29 {
		return platform.QuerySocketUidFromProcFs(source, target)
	}

	ctx := currentTunContext.Load()
	if ctx == nil || ctx.querySocketUid == nil {
		return -1
	}

	return ctx.querySocketUid(protocol, source.String(), target.String())
}

func ApplyTunContext(markSocket func(fd int), querySocketUid func(int, string, string) int) {
	if markSocket == nil && querySocketUid == nil {
		currentTunContext.Store(nil)
		return
	}

	currentTunContext.Store(&tunContext{
		markSocket:     markSocket,
		querySocketUid: querySocketUid,
	})
}
