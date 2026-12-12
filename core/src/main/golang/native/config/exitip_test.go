package config

import (
	"io"
	"net/http"
	"strings"
	"testing"
)

func TestFormatExitIP(t *testing.T) {
	for _, tc := range []struct {
		ip    string
		codes []string
		want  string
	}{
		{"203.0.113.9", []string{"sg"}, "203.0.113.9 (SG)"},
		{"2001:db8::1", []string{"cloud", "hK", "us"}, "2001:db8::1 (HK)"},
		{"203.0.113.9", nil, "203.0.113.9"},
		{"203.0.113.9", []string{"private", "zz", "A1"}, "203.0.113.9"},
	} {
		if got := formatExitIP(tc.ip, tc.codes); got != tc.want {
			t.Errorf("formatExitIP(%q, %v) = %q, want %q", tc.ip, tc.codes, got, tc.want)
		}
	}
}

func TestReadExitIP(t *testing.T) {
	for _, tc := range []struct {
		status int
		body   string
		want   string
	}{
		{200, "203.0.113.9\n", "203.0.113.9"},
		{200, "2001:db8::1", "2001:db8::1"},
		{200, "::ffff:203.0.113.9", "203.0.113.9"},
		{200, "127.0.0.1", ""},
		{200, "192.168.1.2", ""},
		{200, "<html>blocked</html>", ""},
		{200, "203.0.113.9" + strings.Repeat(" ", 64), ""},
		{503, "203.0.113.9", ""},
	} {
		resp := &http.Response{StatusCode: tc.status, Body: io.NopCloser(strings.NewReader(tc.body))}
		if got := readExitIP(resp); got != tc.want {
			t.Errorf("status %d, body %q: got %q, want %q", tc.status, tc.body, got, tc.want)
		}
	}
}
