package resolverwire

import (
	"encoding/json"
	"reflect"
	"strings"
	"testing"
)

func TestOptionMediaURLs(t *testing.T) {
	main := "https://media.example/main?sig=a%2fb%2BC&same=1&same=2"
	one, two := "https://backup.example/one", "https://backup.example/two"
	for _, backups := range [][]string{nil, {}, {one}, {one, two}} {
		option := Option{URL: main, BackupURLs: backups}
		if !option.ValidMediaURLs() {
			t.Fatal("valid optional backups rejected")
		}
		data, err := json.Marshal(option)
		var decoded Option
		if err != nil || json.Unmarshal(data, &decoded) != nil || !reflect.DeepEqual(option, decoded) {
			t.Fatal("wire round trip changed signed bytes")
		}
	}
	for _, invalid := range []string{"", "http://media.example/video", "https:///video", "https://user@media.example/video", "https://media.example/video#fragment", "https://media.example/" + strings.Repeat("x", 8192)} {
		if (Option{URL: invalid}).ValidMediaURLs() || (Option{URL: main, BackupURLs: []string{invalid}}).ValidMediaURLs() {
			t.Fatal("invalid main or backup accepted")
		}
	}
	for _, backups := range [][]string{{main}, {one, one}, {one, two, "https://backup.example/three"}} {
		if (Option{URL: main, BackupURLs: backups}).ValidMediaURLs() {
			t.Fatal("duplicate or excessive backups accepted")
		}
	}
	var legacy Option
	if json.Unmarshal([]byte(`{"URL":"https://media.example/video"}`), &legacy) != nil || !legacy.ValidMediaURLs() {
		t.Fatal("legacy script option without backups became incompatible")
	}
}
