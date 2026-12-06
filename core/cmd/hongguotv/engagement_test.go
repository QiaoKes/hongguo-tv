package main

import (
	"context"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"testing"
)

func TestEngagementSelectsExactEpisodeAndDistinguishesMissingFromZero(t *testing.T) {
	video := map[string]any{"series_id_str": fixtureSeries, "followed_cnt": json.Number("388000"), "digg_cnt": 999999,
		"content_type": json.Number("1004"), "video_category_type": "ai_video", "category_schema": `[{"name":"爱情"},{"name":"都市爱情"}]`, "video_list": []any{
			map[string]any{"vid": "11111", "digged_count": 13000, "comment_count": 529},
			map[string]any{"vid": fixtureVideo, "digged_count": 0, "episode_cover": "https://p3-novel.example/episode-2.jpg"},
		}}
	out, err := engagementFromVideo(fixtureSeries, fixtureVideo, video)
	if err != nil || out.Likes == nil || *out.Likes != 0 || out.Comments != nil || *out.Favorites != 388000 || out.EpisodeCover != "https://p3-novel.example/episode-2.jpg" {
		t.Fatalf("wrong episode or missing count: %+v %v", out, err)
	}
	if out.Metadata == nil || out.Metadata.ContentType != "1004" || out.Metadata.VideoCategoryType != "ai_video" || len(out.Metadata.Tags) != 2 || out.Metadata.Tags[0] != "爱情" {
		t.Fatalf("existing preload classification lost: %+v", out.Metadata)
	}
	if _, err = engagementFromVideo(fixtureSeries, "99999", video); err == nil {
		t.Fatal("missing video accepted")
	}
	if _, err = engagementFromVideo("99999", fixtureVideo, video); err == nil {
		t.Fatal("wrong series accepted")
	}
	for _, bad := range []any{nil, -1, "1.3万", "NaN", 2.5, json.Number("9007199254740992")} {
		if engagementCount(bad) != nil {
			t.Fatalf("invalid count accepted: %v", bad)
		}
	}
}

func TestEpisodeCoverRequiresHTTPSURL(t *testing.T) {
	for _, value := range []any{"http://images.example/cover.jpg", "javascript:alert(1)", "//images.example/cover.jpg", nil} {
		if got := episodeCoverURL(value); got != "" {
			t.Fatalf("unsafe cover URL accepted: %v => %q", value, got)
		}
	}
	if got := episodeCoverURL("  https://images.example/cover.jpg  "); got != "https://images.example/cover.jpg" {
		t.Fatalf("valid cover URL rejected: %q", got)
	}
}

func TestEngagementRejectsConflictingSeriesIdentities(t *testing.T) {
	for _, where := range []string{"video", "episode"} {
		t.Run(where, func(t *testing.T) {
			row := map[string]any{"vid": fixtureVideo, "series_id_str": fixtureSeries, "digged_count": 7}
			video := map[string]any{"series_id_str": fixtureSeries, "video_list": []any{row}}
			if where == "video" {
				video["series_id"] = "99999"
			} else {
				row["series_id"] = "99999"
			}
			if _, err := engagementFromVideo(fixtureSeries, fixtureVideo, video); err == nil {
				t.Fatal("conflicting series identity accepted")
			}
		})
	}
}

func TestEngagementReadProtocolAndMissingCommentFallback(t *testing.T) {
	calls := []string{}
	upstream := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		calls = append(calls, r.URL.Path)
		switch r.URL.Path {
		case "/novel/player/multi_video_detail/preload/v1":
			if r.UserAgent() != miniReelMobileV5UA {
				// The live endpoint returns an empty HTTP 200 for the account UA.
				return
			}
			if r.Method != http.MethodPost {
				t.Error("wrong preload method")
			}
			var body map[string]any
			json.NewDecoder(r.Body).Decode(&body)
			biz, _ := asMap(body["biz_param"])
			if body["series_id"] != fixtureSeries || asBool(biz["disable_digg_stat"]) {
				t.Error("statistics request mismatch")
			}
			ioJSON(w, `{"code":0,"data":{"`+fixtureSeries+`":{"video_data":{"series_id_str":"`+fixtureSeries+`","followed_cnt":388000,"video_list":[{"vid":"`+fixtureVideo+`","digged_count":13000}]}}}}`)
		case "/novel/commentapi/comment/list/" + fixtureVideo + "/v1/":
			if r.UserAgent() != defaultHongguoUA {
				t.Error("preload User-Agent leaked into comment requests")
			}
			if r.URL.Query().Get("book_id") != fixtureSeries {
				t.Error("wrong comment series")
			}
			ioJSON(w, `{"code":0,"data":{"common_list_info":{"total":529},"data_list":[]}}`)
		default:
			t.Error("unexpected request")
			http.Error(w, "bad path", 404)
		}
	}))
	defer upstream.Close()
	c := newPassportClient(accountSession{Cookies: map[string]string{}})
	c.base = upstream.URL
	c.http = upstream.Client()
	result, err := c.Engagement(context.Background(), fixtureSeries, fixtureVideo)
	if err != nil || result.Likes == nil || *result.Likes != 13000 || result.Favorites == nil || *result.Favorites != 388000 || result.Comments == nil || *result.Comments != 529 {
		t.Fatalf("bad stats: %+v %v", result, err)
	}
	if len(calls) != 2 {
		t.Fatalf("wrong requests: %v", calls)
	}
	if c.userAgent != "" {
		t.Fatal("engagement mutated the shared account client")
	}
}

func TestEngagementMissingDiscussionTotalDoesNotInventZero(t *testing.T) {
	c, close := listFixtureClient(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == "/novel/player/multi_video_detail/preload/v1" {
			ioJSON(w, `{"code":0,"data":{"`+fixtureSeries+`":{"video_data":{"series_id_str":"`+fixtureSeries+`","followed_cnt":2,"video_list":[{"vid":"`+fixtureVideo+`","digged_count":0}]}}}}`)
		} else {
			ioJSON(w, `{"code":0,"data":{"common_list_info":{},"data_list":[]}}`)
		}
	})
	defer close()
	out, err := c.Engagement(context.Background(), fixtureSeries, fixtureVideo)
	if err != nil || out.Likes == nil || *out.Likes != 0 || out.Favorites == nil || *out.Favorites != 2 || out.Comments != nil {
		t.Fatalf("missing comment total was reported as zero: %+v %v", out, err)
	}
}

func TestEngagementCreatorAlbumUsesVerifiedUploadStatistics(t *testing.T) {
	const uploadID = "7699812380099742744"
	for _, mode := range []string{"counts", "comment-fallback", "not-member", "wrong-album", "conflicting-album", "wrong-upload", "wrong-type"} {
		t.Run(mode, func(t *testing.T) {
			vid := uploadID
			if mode == "not-member" {
				vid = "99999"
			}
			reads, uploadReads := 0, 0
			album := creatorAlbumFixture(t)
			c, close := listFixtureClient(func(w http.ResponseWriter, r *http.Request) {
				reads++
				switch r.URL.Path {
				case "/novel/player/album_detail/v1/":
					if r.UserAgent() != defaultHongguoUA {
						t.Error("album request inherited preload UA")
					}
					json.NewEncoder(w).Encode(album)
				case "/novel/player/multi_video_detail/preload/v1":
					if r.UserAgent() != miniReelMobileV5UA {
						t.Error("upload metadata missed preload UA")
					}
					var body struct {
						SeriesID string `json:"series_id"`
					}
					json.NewDecoder(r.Body).Decode(&body)
					id := body.SeriesID
					video := map[string]any{"series_id_str": id, "content_type": "1003", "followed_cnt": 42}
					if id == fixtureAlbumID {
						if mode == "conflicting-album" {
							video["series_id"] = "99999"
						}
						if mode == "wrong-album" {
							video["series_id_str"] = "99999"
						}
					} else {
						uploadReads++
						if id != uploadID {
							t.Error("requested non-member upload")
						}
						video["content_type"], video["followed_cnt"] = "1001", 901
						row := map[string]any{"vid": id, "digged_count": 7, "comment_count": 9}
						if mode == "comment-fallback" {
							delete(row, "comment_count")
						}
						if mode == "wrong-upload" {
							video["series_id_str"] = "99999"
						}
						if mode == "wrong-type" {
							video["content_type"] = "1004"
						}
						video["video_list"] = []any{row}
					}
					json.NewEncoder(w).Encode(map[string]any{"code": 0, "data": map[string]any{id: map[string]any{"video_data": video}}})
				case "/novel/commentapi/comment/list/" + uploadID + "/v1/":
					if r.URL.Query().Get("book_id") != uploadID {
						t.Error("comment fallback used catalogue ID")
					}
					ioJSON(w, `{"code":0,"data":{"common_list_info":{"total":9},"data_list":[]}}`)
				default:
					t.Error("unexpected statistics request")
				}
			})
			defer close()
			out, err := c.Engagement(context.Background(), fixtureAlbumID, vid)
			if mode != "counts" && mode != "comment-fallback" {
				if err == nil {
					t.Fatal("unverified upload statistics accepted")
				}
				if (mode == "not-member" || mode == "wrong-album" || mode == "conflicting-album") && uploadReads != 0 {
					t.Fatal("unverified membership triggered upload read")
				}
				return
			}
			if err != nil || out.SeriesID != fixtureAlbumID || out.VideoID != vid || out.Likes == nil || *out.Likes != 7 || out.Comments == nil || *out.Comments != 9 || out.Favorites == nil || *out.Favorites != 42 || out.Metadata == nil || out.Metadata.ContentType != "1003" {
				t.Fatalf("wrong album/upload statistics: %+v err=%v", out, err)
			}
			wantReads := 3
			if mode == "comment-fallback" {
				wantReads = 4
			}
			if reads != wantReads {
				t.Fatalf("unexpected extra reads: %d", reads)
			}
		})
	}
}
