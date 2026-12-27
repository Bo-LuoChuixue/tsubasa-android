// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package engine

import (
	"encoding/json"
	"strings"
	"testing"
	"time"
)

// defaultOptions mirrors what the Android app sends for a stock configuration.
func defaultOptions() options {
	return options{
		Server:    "example.com:15300",
		Password:  "a long random secret",
		TunAddr:   "10.9.0.2/24",
		TunMTU:    1380,
		MTU:       1452,
		Window:    "auto",
		FEC:       true,
		FECGen:    16,
		FECTarget: 0.001,
		HARQ:      true,
		ObfsPrefix: "none",
		Paths:     4,
		Calibrate: true,
		PMTU:      true,
		Reorder:   true,
		Keepalive: 15,
	}
}

func TestBuildConfigDefaults(t *testing.T) {
	cfg, servers, keepalive, err := buildConfig(defaultOptions(), nil)
	if err != nil {
		t.Fatalf("buildConfig: %v", err)
	}
	if len(servers) != 1 || servers[0].Port != 15300 {
		t.Fatalf("servers = %v", servers)
	}
	if keepalive != 15*time.Second {
		t.Fatalf("keepalive = %v", keepalive)
	}
	if !cfg.FEC.Enabled || !cfg.FEC.HARQ || cfg.FEC.MaxGen != 16 {
		t.Fatalf("fec = %+v", cfg.FEC)
	}
	if cfg.Paths != 4 || cfg.Transport != "udp" || !cfg.Reorder || !cfg.Calibrate || !cfg.Calib.DiscoverMTU {
		t.Fatalf("cfg = %+v", cfg)
	}
	if len(cfg.Inner) != 1 || cfg.Inner[0].String() != "10.9.0.2/32" {
		t.Fatalf("inner = %v", cfg.Inner)
	}
	if len(cfg.PSK) != 32 {
		t.Fatalf("psk len = %d", len(cfg.PSK))
	}
}

func TestBuildConfigMultiAddrAndAlso(t *testing.T) {
	o := defaultOptions()
	o.Server = "1.1.1.1:15300, 2.2.2.2:15301"
	o.TunAddr = "10.9.0.3/24,fd09::3/64"
	o.Also = "2001:db8::1,3.3.3.3:15302"
	cfg, servers, _, err := buildConfig(o, nil)
	if err != nil {
		t.Fatalf("buildConfig: %v", err)
	}
	if len(servers) != 2 || len(cfg.Also) != 2 || len(cfg.Inner) != 2 {
		t.Fatalf("servers=%v also=%v inner=%v", servers, cfg.Also, cfg.Inner)
	}
	if cfg.Also[0].Port() != 0 || cfg.Also[1].Port() != 15302 {
		t.Fatalf("also = %v", cfg.Also)
	}
}

func TestBuildConfigRejects(t *testing.T) {
	cases := []struct {
		name string
		mod  func(*options)
	}{
		{"no server", func(o *options) { o.Server = "" }},
		{"no password", func(o *options) { o.Password = "" }},
		{"bad tun addr", func(o *options) { o.TunAddr = "nonsense" }},
		{"bad window", func(o *options) { o.Window = "abc" }},
		{"bad hop", func(o *options) { o.Hop = "soon" }},
		{"obfs and look", func(o *options) { o.Obfs = true; o.Look = "quic"; o.LookName = "www.example.com" }},
		{"look without name", func(o *options) { o.Look = "quic" }},
		{"bad also", func(o *options) { o.Also = "not-an-ip" }},
		{"paths too many", func(o *options) { o.Paths = 99 }},
	}
	for _, tc := range cases {
		o := defaultOptions()
		tc.mod(&o)
		if _, _, _, err := buildConfig(o, nil); err == nil {
			t.Errorf("%s: expected an error", tc.name)
		}
	}
}

func TestBuildConfigObfsAndLook(t *testing.T) {
	o := defaultOptions()
	o.Obfs = true
	o.ObfsPrefix = "tls"
	if cfg, _, _, err := buildConfig(o, nil); err != nil || !cfg.Obfs || cfg.ObfsPrefix != "tls" {
		t.Fatalf("obfs: cfg=%+v err=%v", cfg, err)
	}
	o = defaultOptions()
	o.Look = "quic"
	o.LookName = "www.apple.com"
	if cfg, _, _, err := buildConfig(o, nil); err != nil || cfg.Look != "quic" || cfg.LookName != "www.apple.com" {
		t.Fatalf("look: cfg=%+v err=%v", cfg, err)
	}
}

func TestParseLink(t *testing.T) {
	uri := "tsubasa://secret@example.com:15300?obfs=tls&look=quic&sni=www.apple.com#Main"
	// look and obfs together are rejected by the link parser itself; use a valid one.
	uri = "tsubasa://secret@example.com:15300?look=quic&sni=www.apple.com&ip=10.9.0.7%2F24#Main"
	out, err := ParseLink(uri)
	if err != nil {
		t.Fatalf("ParseLink: %v", err)
	}
	var node map[string]any
	if err := json.Unmarshal([]byte(out), &node); err != nil {
		t.Fatalf("json: %v", err)
	}
	if node["server"] != "example.com:15300" || node["password"] != "secret" ||
		node["look"] != "quic" || node["sni"] != "www.apple.com" || node["ip"] != "10.9.0.7/24" {
		t.Fatalf("node = %v", node)
	}
	if _, err := ParseLink("https://example.com"); err == nil {
		t.Fatal("expected error for non-tsubasa URI")
	}
}

func TestVersion(t *testing.T) {
	if !strings.HasPrefix(VersionLine(), "tsubasa-android ") {
		t.Fatalf("version line = %q", VersionLine())
	}
}
