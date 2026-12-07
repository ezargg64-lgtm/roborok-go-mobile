package vision

import (
	"context"
	"net"
	"strings"
	"testing"
	"time"
)

// TestBotHTTPClientWiring pins the structural guarantee behind the
// on-device DNS fix: every HTTP client this package builds (Roboflow
// in roboflow.go, Gemini in gemini.go — all via botHTTPClient) rides
// the one shared transport whose DialContext resolves through public
// DNS. If a future call site constructs its own client or transport,
// it bypasses the fix and this test's premise should be revisited.
func TestBotHTTPClientWiring(t *testing.T) {
	roboflowClient := botHTTPClient(10 * time.Second)
	geminiClient := botHTTPClient(30 * time.Second)

	if roboflowClient.Timeout != 10*time.Second {
		t.Errorf("roboflow client timeout = %v, want 10s", roboflowClient.Timeout)
	}
	if geminiClient.Timeout != 30*time.Second {
		t.Errorf("gemini client timeout = %v, want 30s", geminiClient.Timeout)
	}

	if roboflowClient.Transport != geminiClient.Transport {
		t.Fatal("clients from botHTTPClient do not share one transport")
	}
	if roboflowClient.Transport != sharedBotTransport {
		t.Fatal("botHTTPClient does not use sharedBotTransport")
	}
	if sharedBotTransport.DialContext == nil {
		t.Fatal("sharedBotTransport has no custom DialContext — public DNS fix is not wired")
	}
	if sharedBotTransport.Proxy != nil {
		t.Fatal("sharedBotTransport must not use a proxy (on-device process dials directly)")
	}
}

// TestPublicDNSResolversConfigured checks the resolver chain shape:
// one Go resolver per public DNS server, in order, each ignoring the
// system resolver address.
func TestPublicDNSResolversConfigured(t *testing.T) {
	if len(publicDNSResolvers) != len(publicDNSServers) {
		t.Fatalf("got %d resolvers for %d DNS servers", len(publicDNSResolvers), len(publicDNSServers))
	}
	for i, r := range publicDNSResolvers {
		if r == nil {
			t.Fatalf("resolver %d is nil", i)
		}
		if !r.PreferGo {
			t.Errorf("resolver %d: PreferGo = false, want true", i)
		}
		if r.Dial == nil {
			t.Errorf("resolver %d: Dial is nil, want the fixed-server dial function", i)
		}
	}
}

// TestBotDialContextIPLiteral exercises the dialer's fast path: an IP
// literal must be dialed directly, with no DNS lookup involved. It
// runs entirely against a local listener, so it works offline.
func TestBotDialContextIPLiteral(t *testing.T) {
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("listen: %v", err)
	}
	defer ln.Close()
	go func() {
		for {
			conn, err := ln.Accept()
			if err != nil {
				return
			}
			conn.Close()
		}
	}()

	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	conn, err := botDialContext(ctx, "tcp", ln.Addr().String())
	if err != nil {
		t.Fatalf("botDialContext to IP literal: %v", err)
	}
	conn.Close()
}

func TestRedactAPIKey(t *testing.T) {
	cases := []struct {
		name string
		in   string
		want string
	}{
		{
			name: "url error from the field",
			in:   `Post "https://detect.roboflow.com/rok_tutorial/1?api_key=Lt9b7r8Kd11HFAPnGfok": dial tcp: lookup detect.roboflow.com on [::1]:53: read: connection refused`,
			want: `Post "https://detect.roboflow.com/rok_tutorial/1?api_key=***": dial tcp: lookup detect.roboflow.com on [::1]:53: read: connection refused`,
		},
		{
			name: "key followed by another parameter",
			in:   "https://example.com/x?api_key=SECRET123&foo=bar",
			want: "https://example.com/x?api_key=***&foo=bar",
		},
		{
			name: "no key present",
			in:   "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent",
			want: "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent",
		},
		{
			name: "empty string",
			in:   "",
			want: "",
		},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			if got := RedactAPIKey(tc.in); got != tc.want {
				t.Errorf("RedactAPIKey(%q)\n = %q\nwant %q", tc.in, got, tc.want)
			}
			if strings.Contains(RedactAPIKey(tc.in), "SECRET123") || strings.Contains(RedactAPIKey(tc.in), "Lt9b7r8Kd11HFAPnGfok") {
				t.Errorf("RedactAPIKey(%q) still contains a key value", tc.in)
			}
		})
	}
}

func TestOneLine(t *testing.T) {
	in := "first line\nsecond line\r\n  third   line  "
	want := "first line second line third line"
	if got := OneLine(in); got != want {
		t.Errorf("OneLine(%q) = %q, want %q", in, got, want)
	}
	if got := OneLine("already one line"); got != "already one line" {
		t.Errorf("OneLine single-line = %q", got)
	}
}
