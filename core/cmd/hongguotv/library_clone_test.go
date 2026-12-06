package main

import (
	"encoding/json"
	"reflect"
	"testing"
)

func TestLibraryCloneIsolation(t *testing.T) {
	entry := LibraryEntry{Drama: Drama{SeriesID: "1", VidList: []string{"v"}, Tags: []string{"tag"}, StatusTags: []string{"status"}, Episodes: []Episode{{Title: "episode"}}}, LikedVideos: []LikedVideo{{VideoID: "liked"}}}
	original := LibraryData{Version: 1, Entries: []LibraryEntry{entry}, Cloud: &cloudLibraryState{Hidden: map[string]int64{"x": 1}, GuestHistory: map[string]int64{"y": 2}, Pending: []cloudMutation{{Entry: entry}}}}
	before, _ := json.Marshal(original)
	cloned := cloneLibrary(original)
	if !reflect.DeepEqual(original, cloned) {
		t.Fatal("clone changed data")
	}
	for _, e := range []*LibraryEntry{&cloned.Entries[0], &cloned.Cloud.Pending[0].Entry} {
		e.Drama.VidList[0] = "changed"
		e.Drama.Tags[0] = "changed"
		e.Drama.StatusTags[0] = "changed"
		e.Drama.Episodes[0].Title = "changed"
		e.LikedVideos[0].VideoID = "changed"
	}
	cloned.Cloud.Hidden["x"] = 3
	cloned.Cloud.GuestHistory["y"] = 4
	after, _ := json.Marshal(original)
	if string(before) != string(after) {
		t.Fatal("snapshot mutated original storage")
	}
}

func BenchmarkLibraryClone(b *testing.B) {
	data := LibraryData{Version: 1, Entries: make([]LibraryEntry, 1000)}
	for i := range data.Entries {
		data.Entries[i] = LibraryEntry{Drama: Drama{SeriesID: "1", Title: "title", Tags: []string{"tag"}, Episodes: []Episode{{Index: 1, VideoID: "v"}}}}
	}
	b.Run("typed", func(b *testing.B) {
		b.ReportAllocs()
		for i := 0; i < b.N; i++ {
			_ = cloneLibrary(data)
		}
	})
	b.Run("json", func(b *testing.B) {
		b.ReportAllocs()
		for i := 0; i < b.N; i++ {
			raw, _ := json.Marshal(data)
			var result LibraryData
			_ = json.Unmarshal(raw, &result)
		}
	})
}
