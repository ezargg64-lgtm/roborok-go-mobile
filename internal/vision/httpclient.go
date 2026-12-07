package vision

import (
	"context"
	"fmt"
	"net"
	"net/http"
	"regexp"
	"strings"
	"time"
)

// Why this file exists: on-device the bot process runs as the shell uid
// via Shizuku, and Android hands such processes no working resolver
// configuration — Go's default resolver asks ::1:53, where nothing
// listens, so every HTTPS call (Roboflow, Gemini) died with
// "lookup ... on [::1]:53: read: connection refused" before it started.
// The shared transport below resolves hostnames through public DNS
// instead, and every HTTP client in this package is built on it.

// publicDNSServers are the DNS endpoints botDialContext tries, in
// order: Google Public DNS first, Cloudflare as fallback.
var publicDNSServers = []string{"8.8.8.8:53", "1.1.1.1:53"}

// dnsResolverFor builds a Go resolver that talks UDP to one fixed DNS
// server, ignoring whatever address the system configuration suggests.
func dnsResolverFor(server string) *net.Resolver {
	return &net.Resolver{
		PreferGo: true,
		Dial: func(ctx context.Context, network, address string) (net.Conn, error) {
			d := net.Dialer{Timeout: 5 * time.Second}
			return d.DialContext(ctx, "udp", server)
		},
	}
}

// publicDNSResolvers mirrors publicDNSServers, same order.
var publicDNSResolvers = func() []*net.Resolver {
	rs := make([]*net.Resolver, len(publicDNSServers))
	for i, server := range publicDNSServers {
		rs[i] = dnsResolverFor(server)
	}
	return rs
}()

// lookupHostPublic resolves host through the public resolvers in
// order, returning the first successful non-empty answer.
func lookupHostPublic(ctx context.Context, host string) ([]string, error) {
	var lastErr error
	for _, r := range publicDNSResolvers {
		addrs, err := r.LookupHost(ctx, host)
		if err == nil && len(addrs) > 0 {
			return addrs, nil
		}
		if err != nil {
			lastErr = err
		}
	}
	if lastErr == nil {
		lastErr = fmt.Errorf("no addresses found for %s", host)
	}
	return nil, lastErr
}

// botDialContext is the DialContext of the shared bot transport: it
// resolves the destination host via public DNS and then dials the
// resulting IPs directly. IP literals skip resolution entirely.
func botDialContext(ctx context.Context, network, addr string) (net.Conn, error) {
	host, port, err := net.SplitHostPort(addr)
	if err != nil {
		return nil, err
	}
	d := net.Dialer{Timeout: 30 * time.Second, KeepAlive: 30 * time.Second}
	if ip := net.ParseIP(host); ip != nil {
		return d.DialContext(ctx, network, addr)
	}
	ips, err := lookupHostPublic(ctx, host)
	if err != nil {
		return nil, fmt.Errorf("dns lookup for %s failed: %w", host, err)
	}
	var lastErr error
	for _, ip := range ips {
		conn, err := d.DialContext(ctx, network, net.JoinHostPort(ip, port))
		if err == nil {
			return conn, nil
		}
		lastErr = err
	}
	return nil, lastErr
}

// sharedBotTransport is the single transport behind every vision HTTP
// client (settings mirror http.DefaultTransport except for the custom
// dialer). Proxy is disabled on purpose: the on-device bot process
// must reach the APIs directly, never through an inherited proxy
// setting.
var sharedBotTransport = &http.Transport{
	Proxy:                 nil,
	DialContext:           botDialContext,
	ForceAttemptHTTP2:     true,
	MaxIdleConns:          100,
	IdleConnTimeout:       90 * time.Second,
	TLSHandshakeTimeout:   10 * time.Second,
	ExpectContinueTimeout: 1 * time.Second,
}

// botHTTPClient returns an HTTP client on the shared transport. All
// call sites (Roboflow, Gemini detection, Gemini free-form questions)
// go through here so the public-DNS behavior cannot be bypassed by
// accident.
func botHTTPClient(timeout time.Duration) *http.Client {
	return &http.Client{Timeout: timeout, Transport: sharedBotTransport}
}

// apiKeyParamPattern matches an api_key query parameter together with
// its value, up to the next &, quote, or whitespace.
var apiKeyParamPattern = regexp.MustCompile(`(?i)(api_key=)[^&\s"']+`)

// RedactAPIKey replaces the value of every api_key query parameter in
// s with ***. Go's *url.Error embeds the full request URL — including
// the Roboflow api_key — in its message, so any error or URL string
// that may reach a log must pass through here first.
func RedactAPIKey(s string) string {
	return apiKeyParamPattern.ReplaceAllString(s, "${1}***")
}

// OneLine collapses a possibly multi-line message into a single line
// so one failure produces exactly one log line.
func OneLine(s string) string {
	return strings.Join(strings.Fields(s), " ")
}
