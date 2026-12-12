//go:build !windows

package app

import "syscall"

func setNonblock(fd int) {
	_ = syscall.SetNonblock(fd, true)
}
