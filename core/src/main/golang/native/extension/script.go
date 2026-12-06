// Package extension applies a Clash Verge global script to a fresh profile snapshot.
package extension

import (
	"bytes"
	"errors"
	"time"

	"github.com/dop251/goja"
	"github.com/dop251/goja/parser"
	"github.com/goccy/go-yaml"
)

func withMain(source string, run func(*goja.Runtime, goja.Value) error) error {
	vm := goja.New()
	vm.SetParserOptions(parser.WithDisableSourceMaps)
	vm.SetMaxCallStackSize(1024)
	timer := time.AfterFunc(3*time.Second, func() { vm.Interrupt("script timed out") })
	defer timer.Stop()

	// Keep script logs local to the invocation. Profiles may contain credentials.
	if _, err := vm.RunString("var console = {log(){}, info(){}, warn(){}, error(){}, debug(){}}"); err != nil {
		return err
	}
	if _, err := vm.RunScript("global-extension.js", source); err != nil {
		return err
	}
	fn, err := vm.RunString("typeof main === 'undefined' ? undefined : main")
	if err != nil {
		return err
	}
	_, ok := goja.AssertFunction(fn)
	if !ok {
		return errors.New("expected function main(config, profileName)")
	}
	return run(vm, fn)
}

func Validate(source string) error {
	return withMain(source, func(*goja.Runtime, goja.Value) error { return nil })
}

func Apply(source string, data []byte, profileName string) ([]byte, error) {
	input, err := yaml.YAMLToJSON(data)
	if err != nil {
		return nil, err
	}
	input = bytes.TrimSpace(input)
	if bytes.Equal(input, []byte("null")) || len(input) == 0 {
		input = []byte("{}")
	}
	if input[0] != '{' {
		return nil, errors.New("expected a configuration mapping")
	}

	var output []byte
	err = withMain(source, func(vm *goja.Runtime, main goja.Value) error {
		// JSON.parse gives the script ordinary JS arrays and objects, including push/splice.
		wrapper, err := vm.RunString(`(function(main, input, name) {
            const result = main(JSON.parse(input), name);
            if (!result || typeof result !== "object" || Array.isArray(result) ||
                typeof result.then === "function")
                throw new TypeError("main must return a configuration object synchronously");
            return JSON.stringify(result);
        })`)
		if err != nil {
			return err
		}
		call, _ := goja.AssertFunction(wrapper)
		result, err := call(goja.Undefined(), main, vm.ToValue(string(input)), vm.ToValue(profileName))
		if err != nil {
			return err
		}
		output = []byte(result.String())
		if len(output) == 0 || output[0] != '{' {
			return errors.New("main returned an invalid configuration")
		}
		return nil
	})
	return output, err
}
