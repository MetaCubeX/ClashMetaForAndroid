//go:build !linux

package platform

import "net"

// Stubs for hosts other than Android/Linux, so packages depending on platform
// build there, e.g. to run their tests on a development machine.

func QuerySocketUidFromProcFs(_, _ net.Addr) int {
	return -1
}

func ShouldBlockConnection() bool {
	return false
}
