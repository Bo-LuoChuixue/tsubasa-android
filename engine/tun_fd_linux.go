// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

//go:build linux

package tun

import (
	"fmt"
	"os"
	"time"

	"golang.org/x/sys/unix"
)

// FromFD wraps a TUN descriptor that was created elsewhere and hands it to a
// Device. On Android the VPN interface is made by VpnService.Builder and its
// descriptor comes from ParcelFileDescriptor; the rest of the VPN mode (relay,
// link, FEC) runs unchanged on top of it.
//
// The descriptor is duplicated, so the caller keeps ownership of its own and
// must close it itself. The duplicate is set non-blocking so the Go runtime
// poller handles read deadlines and concurrent Close, as Open does.
func FromFD(fd int, name string) (*Device, error) {
	if fd < 0 {
		return nil, fmt.Errorf("tun: bad descriptor %d", fd)
	}
	dup, err := unix.Dup(fd)
	if err != nil {
		return nil, fmt.Errorf("tun: dup descriptor: %w", err)
	}
	unix.CloseOnExec(dup)
	if err := unix.SetNonblock(dup, true); err != nil {
		unix.Close(dup)
		return nil, fmt.Errorf("tun: set nonblock: %w", err)
	}
	if name == "" {
		name = "tun0"
	}
	return &Device{f: os.NewFile(uintptr(dup), "/dev/"+name), name: name}, nil
}

// compile-time check that the deadline helper is usable on this platform.
var _ = func(d *Device) error { return d.SetReadDeadline(time.Time{}) }
