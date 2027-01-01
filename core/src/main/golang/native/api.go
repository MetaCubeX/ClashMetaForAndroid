package main

//#include "bridge.h"
import "C"

import (
	"context"
	"sync"
	"time"

	"github.com/metacubex/mihomo/hub/route"
	"github.com/metacubex/mihomo/log"
)

var (
	localClientOnce sync.Once
	localClient     *route.LocalClient
)

func getLocalClient() *route.LocalClient {
	localClientOnce.Do(func() {
		localClient = route.NewLocalClient()
	})
	return localClient
}

//export callLocalApi
func callLocalApi(method, path, body C.c_string) *C.char {
	m := C.GoString(method)
	p := C.GoString(path)
	var bodyBytes []byte
	if body != nil {
		bodyBytes = []byte(C.GoString(body))
	}

	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()

	code, data, err := getLocalClient().Call(ctx, m, p, bodyBytes)
	if err != nil {
		log.Warnln("Local API %s %s failed: %s", m, p, err.Error())
		return nil
	}
	if code < 200 || code >= 300 {
		log.Warnln("Local API %s %s returned HTTP %d", m, p, code)
		return nil
	}

	return C.CString(string(data))
}
