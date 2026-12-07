package rocks.aston.hongguotv.feature.player

import org.junit.Assert.*
import org.junit.Test
import rocks.aston.hongguotv.core.model.*

class DiscussionListRowsTest {
    @Test fun collapsingRetainsLoadedRepliesWithoutRenderingThem() {
        val comment = DiscussionItem("c","Comment","Author",createdAtMs = 0,replies = 2)
        val reply = DiscussionItem("r","Reply","Author",createdAtMs = 0)
        val state = PlayerUiState(RequestContext("",0),comments = listOf(comment),replies = mapOf("c" to listOf(reply)),replyLoaded = setOf("c"))
        assertEquals(listOf("discussion:comment-c"),discussionListRows(state).map { it.key })
        assertEquals(listOf("discussion:comment-c","discussion:reply-c-r"),discussionListRows(state.copy(expandedReplies = setOf("c"))).map { it.key })
        assertEquals(listOf("discussion:comment-c"),discussionListRows(state.copy(expandedReplies = emptySet())).map { it.key })
    }
    @Test fun replyKeysRemainUniqueForDifferentParentThreads() {
        val first = DiscussionItem("first","First","A",createdAtMs = 0)
        val second = DiscussionItem("second","Second","B",createdAtMs = 0)
        val reply = DiscussionItem("same-id","Reply","C",createdAtMs = 0)
        val rows = discussionListRows(PlayerUiState(RequestContext("",0),comments = listOf(first,second),replies = mapOf("first" to listOf(reply),"second" to listOf(reply)),expandedReplies = setOf("first","second")))
        assertEquals(4,rows.map { it.key }.distinct().size)
        assertEquals(listOf(null,"first",null,"second"),rows.map { it.parent?.id })
    }
}
