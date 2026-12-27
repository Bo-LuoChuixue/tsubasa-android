// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

//go:build !linux

package tun

import "errors"

// FromFD wraps a descriptor created elsewhere (Android's VpnService, on
// Linux). Elsewhere it only exists so callers compile everywhere.
func FromFD(int, string) (*Device, error) {
	return nil, errors.New("tun: wrapping an existing descriptor is supported on Linux and Android only")
}
