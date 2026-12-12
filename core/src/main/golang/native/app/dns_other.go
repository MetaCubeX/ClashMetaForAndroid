//go:build !android

package app

// NotifyDnsChanged only has an effect on Android, other hosts build this
// package for tests.
func NotifyDnsChanged(string) {}
