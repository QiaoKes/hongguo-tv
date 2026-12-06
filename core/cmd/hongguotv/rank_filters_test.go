package main

import (
	"context"
	"net/http"
	"net/url"
	"testing"
)

func TestRankHistoryAndOfficialMetric(t *testing.T) {
	c, close := listFixtureClient(func(w http.ResponseWriter, r *http.Request) {
		q := r.URL.Query()
		if q.Get("background_selected_items") != "date_all" || q.Get("panel_selected_items") != "" {
			t.Errorf("rank period lost: %v", q)
		}
		ioJSON(w, `{"code":0,"data":{"cell_view":{"cell_selector":{"outer_row":{"items":[{"selector_item_id":"all","show_name":"全部","is_selected":true,"sub_cell_selector":{"outer_row":{"items":[{"selector_item_id":"ranklist_prestige","show_name":"臻果榜","is_selected":true,"background_selector":{"inner_rows":[{"type":"month","row_name":"综合","items":[{"selector_item_id":"date_all","show_name":"总榜","is_selected":true}]},{"type":"month","row_name":"2026年","items":[{"selector_item_id":"date_202611","show_name":"11月","outer_text":"2026-11 月榜"}]}]}}]}}}]}},"cell_data":[{"video_data":[{"series_id":"9000000000000000001","title":"评分样本","score":"8.3","rec_text_item":{"RecommendText":"9.6分"}},{"series_id":"9000000000000000002","title":"收藏样本","score":"8.1","rec_text_item":{"RecommendText":"289万收藏"}},{"series_id":"invalid","title":"无效"}]}]}}}`)
	})
	defer close()
	out, err := c.RankList(context.Background(), url.Values{"rank": {"all"}, "rank_sub": {"ranklist_prestige"}, "rank_background": {"date_all"}})
	if err != nil {
		t.Fatal(err)
	}
	sub := out.Ranks[0].Children[0]
	if len(sub.Panels) != 0 || len(sub.Background) != 2 || !sub.Background[0].Options[0].Selected || sub.Background[1].Options[0].Label != "2026-11 月榜" {
		t.Fatalf("lost history selector: %+v", sub)
	}
	if len(out.Items) != 2 || out.Items[0].Score != "9.6" || out.Items[0].Heat != "9.6分" || out.Items[1].Heat != "289万收藏" || out.Items[1].Score != "8.1" {
		t.Fatalf("incorrect rank metric: %+v", out.Items)
	}
}
