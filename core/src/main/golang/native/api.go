package main

//#include "bridge.h"
import "C"

import (
	"unsafe"

	"cfa/native/tunnel"
)

//export queryConnections
func queryConnections() *C.char {
	return marshalJson(tunnel.QueryConnections())
}

//export closeConnection
func closeConnection(id C.c_string) C.int {
	if tunnel.CloseConnection(C.GoString(id)) {
		return 1
	}
	return 0
}

//export closeAllConnections
func closeAllConnections() {
	tunnel.CloseAllConnections()
}

//export queryMemory
func queryMemory() *C.char {
	return marshalJson(tunnel.QueryMemory())
}

//export queryRules
func queryRules() *C.char {
	return marshalJson(tunnel.QueryRules())
}

//export setRuleDisabled
func setRuleDisabled(index C.int, disabled C.int) C.int {
	if tunnel.SetRuleDisabled(int(index), disabled != 0) {
		return 1
	}
	return 0
}

//export flushDnsCache
func flushDnsCache() {
	tunnel.FlushDnsCache()
}

//export flushFakeIpCache
func flushFakeIpCache() *C.char {
	return marshalString(tunnel.FlushFakeIpCache())
}

//export updateGeoDatabases
func updateGeoDatabases(completable unsafe.Pointer) {
	go func() {
		C.complete(completable, marshalString(tunnel.UpdateGeoDatabases()))
		C.release_object(completable)
	}()
}

//export queryDns
func queryDns(name, qType C.c_string) *C.char {
	return marshalJson(tunnel.QueryDns(C.GoString(name), C.GoString(qType)))
}

//export unfixProxy
func unfixProxy(group C.c_string) C.int {
	if tunnel.UnfixProxy(C.GoString(group)) {
		return 1
	}
	return 0
}
