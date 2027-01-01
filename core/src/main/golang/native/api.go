package main

//#include "bridge.h"
import "C"

import (
	"context"
	"sync"
	"time"

	"github.com/metacubex/mihomo/hub/route"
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
func callLocalApi(method, path, body C.c_string, statusCode *C.int, respBody **C.char, errMsg **C.char) {
	if statusCode != nil {
		*statusCode = 0
	}
	if respBody != nil {
		*respBody = nil
	}
	if errMsg != nil {
		*errMsg = nil
	}
	if method == nil || path == nil {
		if errMsg != nil {
			*errMsg = C.CString("invalid local API arguments: method and path are required")
		}
		return
	}

	m := C.GoString(method)
	p := C.GoString(path)
	var bodyBytes []byte
	if body != nil {
		bodyBytes = []byte(C.GoString(body))
	}

	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()

	code, data, err := getLocalClient().Call(ctx, m, p, bodyBytes)
	if statusCode != nil {
		*statusCode = C.int(code)
	}
	if respBody != nil && len(data) > 0 {
		*respBody = C.CString(string(data))
	}
	if errMsg != nil && err != nil {
		*errMsg = C.CString(err.Error())
	}
}
