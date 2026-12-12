package main

//#include "bridge.h"
import "C"

import (
	"runtime"
	"unsafe"

	"cfa/native/config"

	"github.com/metacubex/mihomo/component/age"
)

type ageKeyPair struct {
	SecretKey string `json:"secretKey"`
	PublicKey string `json:"publicKey"`
}

//export fetchAndValid
func fetchAndValid(callback unsafe.Pointer, path, url, secretKey C.c_string, force C.int) {
	go func(path, url, secretKey string) {
		err := config.FetchAndValid(path, url, secretKey, force != 0, func(status string) {
			C.fetch_report(callback, C.CString(status))
		})
		C.fetch_complete(callback, marshalError(err))

		C.release_object(callback)

		runtime.GC()
	}(C.GoString(path), C.GoString(url), C.GoString(secretKey))
}

//export load
func load(completable unsafe.Pointer, path C.c_string, preview C.int) {
	go func(path string, preview bool) {
		C.complete(completable, marshalError(config.Load(path, preview)))

		C.release_object(completable)

		runtime.GC()
	}(C.GoString(path), preview != 0)
}

//export setLandingProxy
func setLandingProxy(content C.c_string) *C.char {
	if content == nil {
		return marshalError(config.SetLandingProxy(""))
	}

	return marshalError(config.SetLandingProxy(C.GoString(content)))
}

//export setBypassChina
func setBypassChina(enabled C.int) {
	config.SetBypassChina(enabled != 0)
}

//export readOverride
func readOverride(slot C.int) *C.char {
	return C.CString(config.ReadOverride(config.OverrideSlot(slot)))
}

//export writeOverride
func writeOverride(slot C.int, content C.c_string) {
	config.WriteOverride(config.OverrideSlot(slot), C.GoString(content))
}

//export clearOverride
func clearOverride(slot C.int) {
	config.ClearOverride(config.OverrideSlot(slot))
}

//export setAgeSecretKey
func setAgeSecretKey(key C.c_string) {
	if key == nil {
		age.SetGlobalSecretKeys()
		return
	}

	age.SetGlobalSecretKeys(C.GoString(key))
}

func marshalKeyPair(secretKey, publicKey string, err error) *C.char {
	if err != nil {
		return nil
	}

	return marshalJson(ageKeyPair{SecretKey: secretKey, PublicKey: publicKey})
}

//export genX25519KeyPair
func genX25519KeyPair() *C.char {
	return marshalKeyPair(age.GenX25519KeyPair())
}

//export genHybridKeyPair
func genHybridKeyPair() *C.char {
	return marshalKeyPair(age.GenHybridKeyPair())
}

//export veritySecretKeys
func veritySecretKeys(secretKeys C.c_string) C.int {
	if age.VeritySecretKeys(C.GoString(secretKeys)) != nil {
		return 0
	}

	return 1
}

//export toPublicKeys
func toPublicKeys(secretKeys C.c_string) *C.char {
	publicKeys, err := age.ToPublicKeys(C.GoString(secretKeys))
	if err != nil {
		return nil
	}

	return marshalJson(publicKeys)
}

//export verityPublicKeys
func verityPublicKeys(publicKeys C.c_string) C.int {
	if age.VerityPublicKeys(C.GoString(publicKeys)) != nil {
		return 0
	}

	return 1
}
