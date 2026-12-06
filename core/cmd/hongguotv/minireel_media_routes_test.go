package main

import (
	"bytes"
	"context"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"reflect"
	"strings"
	"sync"
	"testing"
	"time"
)

func TestMiniReelPreparationUsesSameRenditionBackupBeforeAnotherProvider(t *testing.T) {
	for _, failure := range []string{"http", "timeout", "decrypt", "storage", "cancel", "invalid"} {
		t.Run(failure, func(t *testing.T) {
			ctx, cancel := context.WithCancel(context.Background())
			defer cancel()
			model := map[string]any{"video_list": []any{map[string]any{"main_url": "https://primary.example/video", "backup_url": "https://backup.example/video", "codec_type": "h264", "height": 720}}}
			options := miniReelOptionsFromModel(model)
			sources := miniReelPlaybackSources{profile: func(context.Context, string, string, string) ([]miniReelOption, error) { return options, nil }}
			job := &miniReelMediaJob{CodecMode: "default", ContentType: "1004"}
			var tried []string
			prepareMiniReelWithSources(ctx, job, "12", "123", "720P", false, sources, func(candidate miniReelOption) error {
				tried = append(tried, candidate.URL)
				if candidate.Quality != "720P" || candidate.Codec != "h264" || !bytes.Equal(candidate.Key, options[0].Key) {
					t.Fatal("rendition changed")
				}
				if len(tried) > 1 {
					return nil
				}
				switch failure {
				case "http":
					status := 503
					return &playbackPreparationError{diagnostic: playbackPreparationDiagnostic{Code: "RANGE_INIT_HTTP", Stage: "range_init", HTTPStatus: &status}, cause: errors.New("upstream unavailable")}
				case "timeout":
					return wrapPlaybackPreparation(context.DeadlineExceeded, "range_init", "RANGE_INIT_TRANSPORT")
				case "decrypt":
					return wrapPlaybackPreparation(errors.New("bad key"), "media_decrypt", "MEDIA_DECRYPT_FAILED")
				case "storage":
					return playbackStorageError(errors.New("disk full"))
				case "cancel":
					cancel()
					return context.Canceled
				default:
					return wrapPlaybackPreparation(errors.New("invalid layout"), "range_init", "RANGE_INIT_INVALID")
				}
			})
			want := []string{"https://primary.example/video"}
			if failure == "http" || failure == "timeout" {
				want = append(want, "https://backup.example/video")
				if job.Err != nil {
					t.Fatal(job.Err)
				}
			}
			if !reflect.DeepEqual(tried, want) {
				t.Fatalf("attempted %v, want %v", tried, want)
			}
		})
	}
}

func TestMiniReelSourceBudgetPreservesTimeoutDiagnostic(t *testing.T) {
	sequence := newMiniReelSourceSequence(miniReelPlaybackSources{}, "123", "default", "1004", "")
	sequence.spent = miniReelPlaybackRaceTimeout
	_, err := sequence.next(context.Background())
	d := playbackPreparationDetails(err)
	if !errors.Is(err, context.DeadlineExceeded) || d.Code != "VIDEO_SOURCE_TIMEOUT" || d.Stage != "source_select" || d.NetworkReason != "timeout" || d.ElapsedMS == nil || *d.ElapsedMS != miniReelPlaybackRaceTimeout.Milliseconds() {
		t.Fatalf("lost timeout: %+v", d)
	}
}

func TestMiniReelSourceFailureDoesNotRestartAsFullDownload(t *testing.T) {
	isolatedMediaJobs(t)
	token := miniReelCacheTokenWithCodecAndContentType("123", "456", "", true, "range", "default", "1004")
	ctx, cancel := context.WithTimeout(context.Background(), time.Second)
	defer cancel()
	failure := (&miniReelSourceSequence{spent: miniReelPlaybackRaceTimeout}).timeoutError()
	miniReelState.Lock()
	// resolve discards completed failures intentionally. Keep one active failed
	// job until this request has joined it, as on a prefetch/foreground handoff.
	miniReelState.jobs[token] = &miniReelMediaJob{Ready: make(chan struct{}), Accessed: time.Now(), Err: failure}
	job := miniReelState.jobs[token]
	miniReelState.Unlock()
	go func() {
		for ctx.Err() == nil {
			miniReelState.Lock()
			joined := job.Waiters > 0
			if joined {
				close(job.Ready)
			}
			miniReelState.Unlock()
			if joined {
				return
			}
			time.Sleep(time.Millisecond)
		}
	}()
	_, err := resolveMiniReelMediaRangeQualityMode(ctx, "123", "456", "", true, true, "default", "1004")
	if playbackPreparationDetails(err).Code != "VIDEO_SOURCE_TIMEOUT" {
		t.Fatalf("source error replaced: %v", playbackPreparationDetails(err))
	}
	fullToken := miniReelCacheTokenWithCodecAndContentType("123", "456", "", true, "full", "default", "1004")
	miniReelState.Lock()
	defer miniReelState.Unlock()
	if miniReelState.jobs[fullToken] != nil {
		t.Fatal("started redundant whole-file source resolution")
	}
}

func TestMiniReelSourceRequestFailureAdvancesWhileOwnerAlive(t *testing.T) {
	for _, failure := range []string{"timeout", "reset", "http503", "http403", "cancel"} {
		t.Run(failure, func(t *testing.T) {
			ctx, cancel := context.WithCancel(context.Background())
			defer cancel()
			var paths []string
			client := &http.Client{Transport: miniReelTestRoundTripper(func(r *http.Request) (*http.Response, error) {
				paths = append(paths, r.URL.Path)
				if r.URL.Path == "/tab" {
					switch failure {
					case "timeout":
						return nil, context.DeadlineExceeded
					case "reset":
						return nil, io.ErrUnexpectedEOF
					case "cancel":
						cancel()
						return nil, context.Canceled
					case "http503":
						return &http.Response{StatusCode: 503, Body: io.NopCloser(strings.NewReader("")), Header: make(http.Header)}, nil
					case "http403":
						return &http.Response{StatusCode: 403, Body: io.NopCloser(strings.NewReader("")), Header: make(http.Header)}, nil
					}
				}
				return &http.Response{StatusCode: 200, Body: io.NopCloser(strings.NewReader(miniReelRecoveryModel)), Header: make(http.Header)}, nil
			})}
			sources := miniReelPlaybackSources{client: client, tabEndpoint: "https://source.example/tab", tabIdentity: newMiniReelPlaybackDeviceCache(func() (miniReelDevice, error) { return miniReelRecoveryDevice("tab"), nil }), singleEndpoint: "https://source.example/single", registerSingle: func(context.Context) (miniReelDevice, error) { return miniReelRecoveryDevice("single"), nil }}
			options, err := miniReelNativeOptionsWithSources(ctx, "123", "default", "1004", sources)
			if failure == "http403" || failure == "cancel" {
				if err == nil || len(paths) != 1 {
					t.Fatal("retried permanent/cancelled failure", paths, err)
				}
				return
			}
			if err != nil || len(options) != 1 || !reflect.DeepEqual(paths, []string{"/tab", "/single"}) {
				t.Fatalf("did not advance: %v %v", paths, err)
			}
		})
	}
}

func TestMiniReelRangeBackupPreservesPartialBytesAndRejectsOtherMedia(t *testing.T) {
	const etag = `"same-file"`
	media := []byte("partial bytes must survive a CDN change")
	var mu sync.Mutex
	var requests []string
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		mu.Lock()
		requests = append(requests, r.URL.Path+":"+r.Header.Get("Range"))
		mu.Unlock()
		start, end, partial, err := parseMiniReelByteRange(r.Header.Get("Range"), int64(len(media)))
		if err != nil || !partial {
			w.WriteHeader(400)
			return
		}
		w.Header().Set("Content-Range", fmt.Sprintf("bytes %d-%d/%d", start, end, len(media)))
		w.Header().Set("ETag", etag)
		if r.URL.Path == "/wrong" {
			w.Header().Set("ETag", `"another-file"`)
		}
		w.Header().Set("Content-Length", fmt.Sprint(end-start+1))
		w.WriteHeader(206)
		if r.URL.Path == "/primary" {
			_, _ = w.Write(media[start : start+7])
			return
		}
		_, _ = w.Write(media[start : end+1])
	}))
	defer server.Close()
	source := &miniReelRangeSource{URL: server.URL + "/primary", BackupURLs: []string{server.URL + "/wrong", server.URL + "/backup"}, ETag: etag, Length: int64(len(media))}
	got, err := source.fetch(context.Background(), 0, int64(len(media))-1)
	if err != nil || !bytes.Equal(got, media) {
		t.Fatalf("media changed/truncated: %q %v", got, err)
	}
	mu.Lock()
	defer mu.Unlock()
	want := []string{fmt.Sprintf("/primary:bytes=0-%d", len(media)-1), "/wrong:bytes=0-0", "/backup:bytes=0-0", fmt.Sprintf("/backup:bytes=7-%d", len(media)-1)}
	if !reflect.DeepEqual(requests, want) {
		t.Fatalf("unexpected routes: %v", requests)
	}
	if source.URL != server.URL+"/backup" || len(source.BackupURLs) != 0 {
		t.Fatal("backup not consumed/promoted")
	}
}

func TestMiniReelRangeCancelledBackupDoesNotRequest(t *testing.T) {
	ctx, cancel := context.WithCancel(context.Background())
	cancel()
	source := &miniReelRangeSource{URL: "https://primary.example", BackupURLs: []string{"https://backup.example"}}
	if source.useBackup(ctx, source.URL) || len(source.BackupURLs) != 1 {
		t.Fatal("cancelled recovery consumed candidate")
	}
}
