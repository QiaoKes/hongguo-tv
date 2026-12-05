package jsresolver

import (
	"context"
	"encoding/json"
	"reflect"
	"testing"

	"github.com/aston314/hongguo-tv/core/internal/resolverwire"
)

func TestResolverValidatesBackupURLs(t *testing.T) {
	main, one, two := "https://media.example/main", "https://backup.example/one", "https://backup.example/two"
	cases := []struct {
		backups []string
		valid   bool
	}{
		{nil, true}, {[]string{one, two}, true}, {[]string{""}, false}, {[]string{"http://backup.example/video"}, false},
		{[]string{main}, false}, {[]string{one, one}, false}, {[]string{one, two, "https://extra.example/video"}, false},
	}
	for i, tc := range cases {
		t.Run(string(rune('a'+i)), func(t *testing.T) {
			response, _ := json.Marshal(resolverwire.Response{Options: []resolverwire.Option{{URL: main, BackupURLs: tc.backups, Codec: "h265", Quality: "1080P"}}})
			literal, _ := json.Marshal(string(response))
			script := []byte(`({resolve:function(){return ` + string(literal) + `;}})`)
			r, err := New(context.Background(), script, noHTTP)
			if err != nil {
				t.Fatal("fixture script failed")
			}
			defer r.Close(context.Background())
			opts, err := r.Resolve(context.Background(), resolverwire.Request{VID: "123"})
			if (err == nil) != tc.valid {
				t.Fatal("resolver backup validation mismatch")
			}
			if tc.valid && (len(opts) != 1 || !reflect.DeepEqual(opts[0].BackupURLs, tc.backups)) {
				t.Fatal("resolver dropped optional backups")
			}
		})
	}
}
