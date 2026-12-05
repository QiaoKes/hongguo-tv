package main

import (
	"encoding/base64"
	"encoding/json"
	"os"
	"reflect"
	"testing"

	"github.com/aston314/hongguo-tv/core/internal/resolverwire"
)

func TestMiniReelModelBackupURLs(t *testing.T) {
	main := "https://media.example/main.mp4?sig=a%2fb%2BC&same=1&same=2"
	one := "https://backup.example/one.mp4?sig=x%3D&part=2&part=1"
	two := "https://backup.example/two.mp4"
	row := map[string]any{"main_url": main, "backup_url": base64.StdEncoding.EncodeToString([]byte(one)),
		"backup_url_list": []any{main, "", "http://bad.example/video", one, two, "https://extra.example/video"},
		"codec_type":      "h265", "vwidth": 1922, "vheight": 1080}
	model := map[string]any{"video_list": []any{row}, "video_duration": 90}
	opts := miniReelOptionsFromModel(model)
	if len(opts) != 1 || opts[0].URL != main || !reflect.DeepEqual(opts[0].BackupURLs, []string{one, two}) {
		t.Fatal("main/backup order, URL bytes or bounded deduplication changed")
	}
	o := opts[0]
	if o.Width != 1922 || o.Height != 1080 || o.Codec != "h265" || o.Quality != "1080P" || o.Duration != 90 {
		t.Fatal("alternatives lost their row metadata")
	}
	wire := resolverwire.Option(o)
	if !wire.ValidMediaURLs() || !reflect.DeepEqual(miniReelOption(wire), o) {
		t.Fatal("native profile wire conversion lost alternatives")
	}
	row["main_url"] = "https:///missing-host"
	opts = miniReelOptionsFromModel(model)
	if len(opts) != 1 || opts[0].URL != one || len(opts[0].BackupURLs) != 2 || opts[0].BackupURLs[0] != main {
		t.Fatal("invalid main did not promote first valid alternative")
	}
	row["backup_url"] = ""
	row["backup_url_list"] = []string{"", "http://bad.example/video", "https://user@media.example/video", "https:///bad"}
	if len(miniReelOptionsFromModel(model)) != 0 {
		t.Fatal("invalid media alternatives accepted")
	}
	row["backup_url_1"] = two
	opts = miniReelOptionsFromModel(model)
	if len(opts) != 1 || opts[0].URL != two {
		t.Fatal("official first backup field was not recognized")
	}
}

func TestMiniReelEncryptedBackupURLPromotion(t *testing.T) {
	data, err := os.ReadFile("testdata/playback-url-vector.json")
	if err != nil {
		t.Fatal(err)
	}
	var v struct{ Seed, Encoded, Plain string }
	if json.Unmarshal(data, &v) != nil {
		t.Fatal("invalid encrypted URL fixture")
	}
	row := map[string]any{"main_url": "!invalid", "backup_url": v.Encoded,
		"backup_url_list": []any{v.Encoded, "!invalid"}, "codec_type": "h265", "vwidth": 1922, "vheight": 1080}
	model := map[string]any{"key_seed": v.Seed, "video_list": []any{row}}
	opts := miniReelOptionsFromModel(model)
	if len(opts) != 1 || opts[0].URL != v.Plain || len(opts[0].BackupURLs) != 0 || len(opts[0].Key) != 0 {
		t.Fatal("encrypted backup promotion changed URL or content-key contract")
	}
	row["encrypt"] = true
	if len(miniReelOptionsFromModel(model)) != 0 {
		t.Fatal("backup URL bypassed missing media content key")
	}
}
