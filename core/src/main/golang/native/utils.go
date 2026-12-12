package main

import "C"

import "encoding/json"

func marshalJson(obj any) *C.char {
	res, err := json.Marshal(obj)
	if err != nil {
		panic(err.Error())
	}

	return C.CString(string(res))
}

func marshalError(err error) *C.char {
	if err == nil {
		return nil
	}
	return C.CString(err.Error())
}
