// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

// Package engine is the Android binding of the tsubasa VPN client: the same
// relay/link/FEC code the desktop tsubasa-tun runs, wrapped behind a small API
// that the Android app calls through gomobile. The app owns the VPN interface
// (VpnService), passes its descriptor to Start, and the engine's UDP sockets
// call back into VpnService.protect so the wire never rides inside its own
// tunnel.
package engine

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"log"
	"net"
	"net/netip"
	"strings"
	"sync"
	"syscall"
	"time"

	"github.com/AFK-in-RL/tsubasa/crypto"
	"github.com/AFK-in-RL/tsubasa/metrics"
	"github.com/AFK-in-RL/tsubasa/relay"
	"github.com/AFK-in-RL/tsubasa/subscribe"
	"github.com/AFK-in-RL/tsubasa/tun"
	"github.com/AFK-in-RL/tsubasa/version"
)

// Protector is implemented by the Android app, backed by VpnService.protect.
// The engine calls it for every socket it opens to the server, before the
// socket is connected. Returning false makes that dial fail.
type Protector interface {
	Protect(fd int) bool
}

// Options is the JSON document Start takes. Field names mirror the command
// line flags of tsubasa-tun where one exists. Zero values mean the same as
// the flag defaults, except where noted.
type options struct {
	Server    string `json:"server"`    // host:port[,host:port...] failover list
	Password  string `json:"password"`  // PSK password
	TunAddr   string `json:"tunAddr"`   // inner address(es): 10.9.0.2/24 or 10.9.0.2/24,fd09::2/64
	Also      string `json:"also"`      // further server addresses: IP or IP:PORT, comma-separated
	TunMTU    int    `json:"tunMtu"`    // TUN MTU (default 1380)
	MTU       int    `json:"mtu"`       // max UDP payload on the wire (default 1452)
	Window    string `json:"window"`    // drop window, "auto" or LO-HI
	FEC       bool   `json:"fec"`       // forward error correction
	FECGen    int    `json:"fecGen"`    // FEC sources per generation (default 16)
	FECMin    int    `json:"fecMin"`    // least repairs per generation (default 0)
	FECTarget float64 `json:"fecTarget"` // residual loss budget (default 0.001)
	HARQ      bool   `json:"harq"`      // FEC HARQ
	Obfs      bool   `json:"obfs"`      // PSK-keyed obfuscation
	ObfsPrefix string `json:"obfsPrefix"` // none | tls
	Look      string `json:"look"`      // "" or "quic"
	LookName  string `json:"lookName"`  // site name the QUIC look asks for
	Paths     int    `json:"paths"`     // sockets per session (default 1)
	Calibrate bool   `json:"calibrate"` // self-calibrate drop window / path MTU
	PMTU      bool   `json:"pmtu"`      // probe path MTU during calibration
	Reorder   bool   `json:"reorder"`   // resequence received packets
	Keepalive int    `json:"keepalive"` // seconds (default 15; 0 disables)
	Hop       string `json:"hop"`       // session rotation: "", "0", "15m"
	CC        bool   `json:"cc"`        // experimental pacing
	BlockIPv6 bool   `json:"blockIPv6"` // answer IPv6 with ICMPv6 no-route
	Verbose   bool   `json:"verbose"`
}

// Version returns the tsubasa release this engine was built from (312.25).
func Version() string { return version.Version }

// VersionLine is what `tsubasa-tun -version` would print.
func VersionLine() string { return version.String("tsubasa-android") }

// logRing keeps the most recent engine output for the app to display. Polling
// text is simpler and safer across the JNI boundary than pushing callbacks
// from arbitrary Go goroutines.
type logRing struct {
	mu    sync.Mutex
	lines []string
}

const maxLogLines = 800

func (r *logRing) Write(p []byte) (int, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	now := time.Now().Format("15:04:05.000")
	for _, ln := range strings.Split(strings.TrimRight(string(p), "\n"), "\n") {
		if strings.TrimSpace(ln) == "" {
			continue
		}
		r.lines = append(r.lines, now+" "+ln)
	}
	if n := len(r.lines); n > maxLogLines {
		r.lines = append([]string(nil), r.lines[n-maxLogLines:]...)
	}
	return len(p), nil
}

func (r *logRing) text() string {
	r.mu.Lock()
	defer r.mu.Unlock()
	return strings.Join(r.lines, "\n")
}

func (r *logRing) clear() {
	r.mu.Lock()
	r.lines = nil
	r.mu.Unlock()
}

type running struct {
	conn    *relay.Client
	dev     *tun.Device
	cancel  context.CancelFunc
	server  string
	started time.Time
	done    chan struct{}
}

var (
	mu      sync.Mutex
	cur     *running
	state   = "stopped"
	lastErr string
	logs    = &logRing{}
)

// Start opens the tunnel. fd is VpnService's TUN descriptor (the engine
// duplicates it). It returns once the client is created; the handshake runs in
// the background and its outcome shows in Status and Logs. Call Stop first if
// a tunnel is already up.
func Start(optionsJSON string, fd int, p Protector) error {
	mu.Lock()
	defer mu.Unlock()
	if cur != nil {
		return errors.New("engine: already running; stop it first")
	}
	logs.clear()
	lastErr = ""

	var o options
	if err := json.Unmarshal([]byte(optionsJSON), &o); err != nil {
		lastErr = "配置解析失败: " + err.Error()
		state = "failed"
		return errors.New(lastErr)
	}
	cfg, servers, keepalive, err := buildConfig(o, p)
	if err != nil {
		lastErr = err.Error()
		state = "failed"
		return err
	}
	dev, err := tun.FromFD(fd, "tun0")
	if err != nil {
		lastErr = err.Error()
		state = "failed"
		return err
	}
	conn := relay.NewTunClient(dev, servers, cfg, keepalive)
	ctx, cancel := context.WithCancel(context.Background())
	r := &running{conn: conn, dev: dev, cancel: cancel, server: o.Server, started: time.Now(), done: make(chan struct{})}
	cur, state = r, "starting"

	go func() {
		defer close(r.done)
		err := conn.Start(ctx)
		if err != nil {
			mu.Lock()
			if cur == r {
				state, lastErr = "failed", err.Error()
				cur = nil
			}
			mu.Unlock()
			_ = dev.Close()
			logs.Write([]byte("engine: 启动失败: " + err.Error() + "\n"))
			return
		}
		mu.Lock()
		if cur == r {
			state = "running"
		}
		mu.Unlock()
		conn.Wait()
		mu.Lock()
		if cur == r {
			select {
			case <-ctx.Done():
				state = "stopped"
			default:
				state, lastErr = "stopped", "会话已结束"
			}
			cur = nil
		}
		mu.Unlock()
		_ = dev.Close()
	}()
	return nil
}

// Stop tears the tunnel down and waits briefly for its goroutines.
func Stop() {
	mu.Lock()
	r := cur
	cur = nil
	if r != nil {
		state = "stopped"
	}
	mu.Unlock()
	if r == nil {
		return
	}
	r.cancel()
	select {
	case <-r.done:
	case <-time.After(4 * time.Second):
	}
	_ = r.dev.Close()
}

type statusDoc struct {
	State   string `json:"state"`
	Error   string `json:"error,omitempty"`
	Server  string `json:"server,omitempty"`
	Uptime  int64  `json:"uptime"`
	Version string `json:"version"`
	Stats   any    `json:"stats,omitempty"`
	Hops    any    `json:"hops,omitempty"`
}

// Status returns a JSON snapshot: state (stopped|starting|running|failed),
// error, server, uptime seconds, and the client's measured stats and hops.
func Status() string {
	mu.Lock()
	r, st, e := cur, state, lastErr
	mu.Unlock()
	doc := statusDoc{State: st, Error: e, Version: version.Version}
	if r != nil {
		doc.Server = r.server
		doc.Uptime = int64(time.Since(r.started).Seconds())
		doc.Stats = metrics.Snapshot(r.conn.Stats(), r.conn.Hops())
		doc.Hops = r.conn.Hops()
	}
	b, err := json.Marshal(doc)
	if err != nil {
		return `{"state":"failed","error":"status marshal"}`
	}
	return string(b)
}

// Logs returns the engine's recent output, oldest first.
func Logs() string { return logs.text() }

// ParseLink parses one tsubasa:// share-link into the JSON form of a node:
// {"name","server","password","transport","obfs","obfs_prefix","sni","look","also","via","ip"}.
func ParseLink(uri string) (string, error) {
	n, err := subscribe.ParseURI(uri)
	if err != nil {
		return "", err
	}
	b, err := json.Marshal(n)
	if err != nil {
		return "", err
	}
	return string(b), nil
}

// FetchSubscription downloads a subscription URL (tsubasa:// links, optionally
// base64-wrapped) and returns the nodes as a JSON array.
func FetchSubscription(url string) (string, error) {
	nodes, err := subscribe.Fetch(context.Background(), url)
	if err != nil {
		return "", err
	}
	b, err := json.Marshal(nodes)
	if err != nil {
		return "", err
	}
	return string(b), nil
}

// buildConfig turns Options into relay.Config exactly as tsubasa-tun's client
// mode does, minus the host-networking parts Android's VpnService already did.
func buildConfig(o options, p Protector) (relay.Config, []*net.UDPAddr, time.Duration, error) {
	var cfg relay.Config
	if strings.TrimSpace(o.Server) == "" {
		return cfg, nil, 0, errors.New("服务器地址不能为空（host:port）")
	}
	if o.Password == "" {
		return cfg, nil, 0, errors.New("密码不能为空")
	}
	if o.TunAddr == "" {
		o.TunAddr = "10.9.0.2/24"
	}
	if o.TunMTU <= 0 {
		o.TunMTU = 1380
	}
	if o.MTU <= 0 {
		o.MTU = 1452
	}
	if o.FECGen <= 0 {
		o.FECGen = 16
	}
	if o.FECTarget <= 0 {
		o.FECTarget = 0.001
	}
	if o.Paths <= 0 {
		o.Paths = 1
	}
	if o.Window == "" {
		o.Window = "auto"
	}
	if o.ObfsPrefix == "" {
		o.ObfsPrefix = "none"
	}
	if o.Keepalive < 0 {
		o.Keepalive = 15
	}

	pw, err := relay.Password(o.Password)
	if err != nil {
		return cfg, nil, 0, err
	}
	win, err := relay.ParseWindowIPTotal(o.Window)
	if err != nil {
		return cfg, nil, 0, fmt.Errorf("window: %w", err)
	}
	pol, err := relay.ParsePolicy("auto")
	if err != nil {
		return cfg, nil, 0, err
	}
	if o.Look == "quic" && strings.TrimSpace(o.LookName) == "" {
		return cfg, nil, 0, errors.New("look=quic 需要 lookName（伪装的网站域名）")
	}
	hop, err := relay.ParseHop(o.Hop)
	if err != nil {
		return cfg, nil, 0, fmt.Errorf("hop: %w", err)
	}

	cfg = relay.Config{
		PSK:       crypto.DerivePSK(pw),
		Win:       win,
		MaxWire:   o.MTU,
		Policy:    pol,
		FEC:       relay.FECConfig{Enabled: o.FEC, MaxGen: o.FECGen, MinRedundancy: o.FECMin, ResidualTarget: o.FECTarget, HARQ: o.HARQ},
		CC:        o.CC,
		Measure:   o.CC,
		Obfs:      o.Obfs,
		ObfsPrefix: o.ObfsPrefix,
		Look:      o.Look,
		LookName:  o.LookName,
		Paths:     o.Paths,
		Hop:       hop,
		Reorder:   o.Reorder,
		Transport: "udp",
		Calibrate: o.Calibrate,
		BlockIPv6: o.BlockIPv6,
	}
	cfg.Calib.DiscoverMTU = o.PMTU

	logger := log.New(logs, "", 0)
	log.SetOutput(logs)
	log.SetFlags(0)
	// The engine's log lines are the only diagnostic the app shows, so the
	// logger is always wired to the ring buffer.
	cfg.Logger = logger
	cfg.Calib.Logger = logger
	cfg.OnSession = func(server string, streams bool) {
		logs.Write([]byte(fmt.Sprintf("engine: session with %s, streams=%v", server, streams) + "\n"))
	}

	// Inner: the addresses this client holds, told to a multi-client server so
	// it knows where to send what is for them.
	for _, part := range strings.Split(o.TunAddr, ",") {
		part = strings.TrimSpace(part)
		if part == "" {
			continue
		}
		pfx, err := netip.ParsePrefix(part)
		if err != nil {
			return cfg, nil, 0, fmt.Errorf("tunAddr %q: %w", part, err)
		}
		cfg.Inner = append(cfg.Inner, netip.PrefixFrom(pfx.Addr(), pfx.Addr().BitLen()))
	}

	if o.Also != "" {
		for _, s := range strings.Split(o.Also, ",") {
			s = strings.TrimSpace(s)
			if s == "" {
				continue
			}
			if a, err := netip.ParseAddr(s); err == nil {
				cfg.Also = append(cfg.Also, netip.AddrPortFrom(a.Unmap(), 0))
			} else if ap, err := netip.ParseAddrPort(s); err == nil && ap.Port() != 0 {
				cfg.Also = append(cfg.Also, netip.AddrPortFrom(ap.Addr().Unmap(), ap.Port()))
			} else {
				return cfg, nil, 0, fmt.Errorf("also %q: want IP or IP:PORT", s)
			}
		}
	}

	if p != nil {
		// Every socket the client opens to the server goes through here before
		// connect: VpnService.protect(fd) binds it to the underlying network,
		// so the wire never loops back into the tunnel it carries.
		cfg.Control = func(network, address string, c syscall.RawConn) error {
			var perr error
			if err := c.Control(func(fd uintptr) {
				if !p.Protect(int(fd)) {
					perr = errors.New("VpnService.protect failed")
				}
			}); err != nil {
				return err
			}
			return perr
		}
	}

	if err := cfg.Validate(); err != nil {
		return cfg, nil, 0, err
	}

	var servers []*net.UDPAddr
	for _, s := range strings.Split(o.Server, ",") {
		s = strings.TrimSpace(s)
		if s == "" {
			continue
		}
		a, err := net.ResolveUDPAddr("udp", s)
		if err != nil {
			return cfg, nil, 0, fmt.Errorf("解析服务器 %q 失败: %w", s, err)
		}
		if w := relay.ObfsWarning(o.Obfs || o.Look != "", s); w != "" {
			logs.Write([]byte("engine: " + w + "\n"))
		}
		servers = append(servers, a)
	}
	if len(servers) == 0 {
		return cfg, nil, 0, errors.New("没有可用的服务器地址")
	}
	return cfg, servers, time.Duration(o.Keepalive) * time.Second, nil
}
