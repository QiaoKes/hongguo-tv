package main

import (
	"context"
	"io"
	"net/http"
	"strings"
	"testing"
)

func TestPassportLargeFeedResponseLimitIsScoped(t *testing.T) {
	for _, tc := range []struct {
		name      string
		path      string
		size      int
		wantError bool
	}{
		{"initial-feed", "/reading/bookapi/bookmall/tab/v", 5 << 20, false},
		{"next-feed", "/reading/bookapi/bookmall/cell/change/v", 5 << 20, false},
		{"new-series", "/reading/bookapi/bookmall/cell/change/v1/", 5 << 20, false},
		{"account-cap", "/reading/user/info/v1/", 5 << 20, true},
		{"feed-cap", "/reading/bookapi/bookmall/cell/change/v", 17 << 20, true},
	} {
		t.Run(tc.name, func(t *testing.T) {
			c := newPassportClient(accountSession{})
			c.http.Transport = miniReelTestRoundTripper(func(*http.Request) (*http.Response, error) {
				// Embedded model strings can make a valid feed exceed the old cap.
				body := io.MultiReader(strings.NewReader(`{"code":0,"data":{"model":"`), io.LimitReader(repeatedByteReader('x'), int64(tc.size)), strings.NewReader(`"}}`))
				return &http.Response{StatusCode: 200, Header: http.Header{}, Body: io.NopCloser(body)}, nil
			})
			_, err := c.cloudJSON(context.Background(), tc.path, http.MethodGet, nil, nil)
			if (err != nil) != tc.wantError {
				t.Fatalf("response limit: error=%v wantError=%t", err, tc.wantError)
			}
		})
	}
}

type repeatedByteReader byte

func (b repeatedByteReader) Read(p []byte) (int, error) {
	for i := range p {
		p[i] = byte(b)
	}
	return len(p), nil
}
