package main

/*
#cgo LDFLAGS: -llog

#include "bridge.h"
*/
import "C"

import (
	"runtime"
	"runtime/debug"
	"sync/atomic"
	"time"

	"cfa/native/config"
	"cfa/native/delegate"
	"cfa/native/tunnel"

	"github.com/metacubex/mihomo/component/geodata"
	"github.com/metacubex/mihomo/component/resolver"
	"github.com/metacubex/mihomo/log"
)

const forceGcMinInterval = 10 * time.Second

var (
	forceGcRunning      atomic.Bool
	lastForceGcUnixNano atomic.Int64
)

func main() {
	panic("Stub!")
}

//export coreInit
func coreInit(home, versionName, gitVersion C.c_string, sdkVersion C.int) {
	// Keep Go heap compact on mobile devices to avoid OEM PSI/LMK kills during standby.
	config.ApplySteadyMemoryPolicy()

	h := C.GoString(home)
	v := C.GoString(versionName)
	g := C.GoString(gitVersion)
	s := int(sdkVersion)

	delegate.Init(h, v, g, s)

	reset()
}

//export reset
func reset() {
	wasDefault := config.IsDefaultLoaded()
	config.LoadDefault()
	tunnel.ResetStatistic()
	tunnel.CloseAllConnections()

	if !wasDefault {
		geodata.ClearGeoSiteCache()
		geodata.ClearGeoIPCache()
		resolver.ClearCache()
		runtime.GC()
		debug.FreeOSMemory()
	}
}

//export forceGc
func forceGc() {
	now := time.Now().UnixNano()
	last := lastForceGcUnixNano.Load()
	if last != 0 && now-last < int64(forceGcMinInterval) {
		return
	}
	if !forceGcRunning.CompareAndSwap(false, true) {
		return
	}

	go func() {
		defer forceGcRunning.Store(false)
		lastForceGcUnixNano.Store(time.Now().UnixNano())
		log.Infoln("[APP] request force GC")

		runtime.GC()
		debug.FreeOSMemory()
	}()
}
