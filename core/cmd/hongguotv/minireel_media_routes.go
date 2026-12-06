package main

import (
	"context"
	"net/http"

	"github.com/aston314/hongguo-tv/core/internal/resolverwire"
)

func miniReelMediaURLs(option miniReelOption) []string {
	urls := []string{option.URL}
	for _, target := range option.BackupURLs {
		if len(urls) >= 1+resolverwire.MaxBackupURLs {
			break
		}
		duplicate := false
		for _, old := range urls {
			if old == target {
				duplicate = true
				break
			}
		}
		if !duplicate {
			urls = append(urls, target)
		}
	}
	return urls
}

func miniReelMediaURLFallbackAllowed(ctx context.Context, err error) bool {
	if ctx.Err() != nil {
		return false
	}
	d := playbackPreparationDetails(err)
	if d.Stage != "range_init" && d.Stage != "media_download" || d.BusinessCode != "" {
		return false
	}
	switch d.Code {
	case "RANGE_INIT_TRANSPORT", "RANGE_INIT_TRANSPORT_TIMEOUT", "MEDIA_DOWNLOAD_FAILED", "MEDIA_DOWNLOAD_FAILED_TIMEOUT":
		return d.NetworkReason != "cancelled" && d.NetworkReason != "tls"
	case "RANGE_INIT_HTTP", "MEDIA_DOWNLOAD_HTTP":
		if d.HTTPStatus != nil {
			status := *d.HTTPStatus
			// Signed media URLs can expire independently of API permissions.
			return status == http.StatusForbidden || status == http.StatusNotFound || status == http.StatusGone ||
				status == http.StatusRequestTimeout || status == http.StatusTooEarly || status >= 500 && status <= 599
		}
	}
	return false
}
