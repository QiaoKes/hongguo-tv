package main

import (
	"context"
	"errors"
	"net/http"
	"net/http/httptest"
	"os"
	"reflect"
	"testing"
	"time"
)

type completedMediaRequest struct {
	series, vid, quality, codec, contentType string
	fallback                                 bool
}

func (r completedMediaRequest) token(mode string) string {
	return miniReelCacheTokenWithCodecAndContentType(r.series, r.vid, r.quality, r.fallback, mode, r.codec, r.contentType)
}

func cacheCompletedTestMedia(t *testing.T, root string, r completedMediaRequest) *miniReelMediaJob {
	t.Helper()
	job := &miniReelMediaJob{
		Ready: make(chan struct{}), Mode: "full", CodecMode: r.codec, ContentType: r.contentType,
		Accessed: time.Now().Add(-time.Minute), Qualities: []string{"1080P", "720P"},
		VideoWidth: 1922, VideoHeight: 1080, VideoCodec: "bytevc1",
	}
	completedTestMedia(root, job, r.token("full"), r.quality)
	if job.Err != nil {
		t.Fatal(job.Err)
	}
	close(job.Ready)
	miniReelState.Lock()
	miniReelState.jobs[r.token("full")] = job
	miniReelState.Unlock()
	return job
}

func TestMiniReelForegroundRangeReusesCompletedFullFile(t *testing.T) {
	root := isolatedMediaJobs(t)
	r := completedMediaRequest{"123", "456", "1080P", "auto", "1004", true}
	job := cacheCompletedTestMedia(t, root, r)
	previousAccess := job.Accessed
	// Exercise the public resolver with aliases, and without a Range job: any
	// preparation would create a second job and attempt upstream networking.
	ctx, cancel := context.WithTimeout(context.Background(), time.Second)
	defer cancel()
	result, err := resolveMiniReelMediaRangeQualityMode(ctx, r.series, r.vid, " 1080p ", r.fallback, true, "mpv_auto", " 1004 ")
	if err != nil {
		t.Fatal(err)
	}
	want := map[string]any{
		"path":    "/minireel-proxy/media/" + r.token("full") + ".mp4",
		"quality": "1080P", "qualities": []string{"1080P", "720P"},
		"video_width": 1922, "video_height": 1080, "video_codec": "bytevc1",
		"content_type": "1004", "vid": "456", "mode": "full",
	}
	if !reflect.DeepEqual(result, want) {
		t.Fatalf("completed result = %#v, want %#v", result, want)
	}
	miniReelState.Lock()
	count, waiters, accessed := len(miniReelState.jobs), job.Waiters, job.Accessed
	miniReelState.Unlock()
	if count != 1 || waiters != 0 || !accessed.After(previousAccess) {
		t.Fatalf("cache hit prepared/joined a job or failed to refresh LRU: jobs=%d waiters=%d accessed=%v", count, waiters, accessed)
	}
	// The reused token must still serve the completed file through the normal
	// HTTP media lifecycle, including byte-range reads needed by MPV.
	request := httptest.NewRequest(http.MethodGet, result["path"].(string), nil)
	request.Header.Set("Range", "bytes=0-6")
	response := httptest.NewRecorder()
	handleMiniReelMedia(response, request)
	if response.Code != http.StatusPartialContent || response.Body.String() != "fixture" {
		t.Fatalf("reused media unavailable: status=%d body=%q", response.Code, response.Body.String())
	}
}

func TestMiniReelRangeDoesNotJoinOrMisuseFullCache(t *testing.T) {
	base := completedMediaRequest{"123", "456", "1080P", "auto", "1004", true}
	for _, name := range []string{
		"pending", "expired", "expired with active waiter", "missing file", "failed", "empty path", "range source",
		"different series", "different vid", "different quality", "different fallback", "different codec", "different content type",
		"background range",
	} {
		t.Run(name, func(t *testing.T) {
			root := isolatedMediaJobs(t)
			job := cacheCompletedTestMedia(t, root, base)
			request := base
			foreground := true
			switch name {
			case "pending":
				job.Ready = make(chan struct{})
				defer close(job.Ready)
			case "expired", "expired with active waiter":
				job.Accessed = time.Now().Add(-miniReelTTL - time.Minute)
				if name == "expired with active waiter" {
					job.Waiters = 1
				}
			case "missing file":
				if err := os.Remove(job.Path); err != nil {
					t.Fatal(err)
				}
			case "failed":
				job.Err = errors.New("previous download failed")
			case "empty path":
				job.Path = ""
			case "range source":
				job.Range = &miniReelRangeSource{}
			case "different series":
				request.series = "124"
			case "different vid":
				request.vid = "457"
			case "different quality":
				request.quality = "720P"
			case "different fallback":
				request.fallback = false
			case "different codec":
				request.codec = "default"
			case "different content type":
				request.contentType = "1005"
			case "background range":
				foreground = false
			}
			previousAccess, previousWaiters := job.Accessed, job.Waiters
			// A ready Range entry is the independent path's sentinel. In
			// particular, pending full must not block this ready Range response.
			ready := make(chan struct{})
			close(ready)
			rangeToken := request.token("range")
			miniReelState.Lock()
			miniReelState.jobs[rangeToken] = &miniReelMediaJob{
				Ready: ready, Accessed: time.Now(), Mode: "range", Range: &miniReelRangeSource{},
				Quality: request.quality, ContentType: request.contentType,
			}
			miniReelState.Unlock()
			ctx, cancel := context.WithTimeout(context.Background(), time.Second)
			defer cancel()
			result, err := resolveMiniReelMediaRangeQualityMode(ctx, request.series, request.vid, request.quality, request.fallback, foreground, request.codec, request.contentType)
			if err != nil || result["mode"] != "range" || result["path"] != "/minireel-proxy/media/"+rangeToken+".mp4" {
				t.Fatalf("full cache was reused or blocked Range: result=%#v err=%v", result, err)
			}
			if job.Accessed != previousAccess || job.Waiters != previousWaiters {
				t.Fatalf("miss changed full job ownership/LRU: waiters=%d accessed=%v", job.Waiters, job.Accessed)
			}
		})
	}
}

func TestMiniReelCompletedFullCacheRespectsCancellation(t *testing.T) {
	root := isolatedMediaJobs(t)
	r := completedMediaRequest{"123", "456", "1080P", "auto", "1004", true}
	job := cacheCompletedTestMedia(t, root, r)
	previousAccess := job.Accessed
	ctx, cancel := context.WithCancel(context.Background())
	cancel()
	_, err := resolveMiniReelMediaRangeQualityMode(ctx, r.series, r.vid, r.quality, r.fallback, true, r.codec, r.contentType)
	if !errors.Is(err, context.Canceled) || job.Accessed != previousAccess {
		t.Fatalf("canceled request accessed cache: err=%v accessed=%v", err, job.Accessed)
	}
}
