package rocks.aston.hongguotv.feature.player

import android.view.KeyEvent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import rocks.aston.hongguotv.core.designsystem.*
import rocks.aston.hongguotv.core.model.*

internal data class DiscussionListRow(val item: DiscussionItem,val parent: DiscussionItem? = null) {
    val key: String get() = if (parent == null) "discussion:comment-${item.id}" else "discussion:reply-${parent.id}-${item.id}"
}

private data class WaitingDiscussionPage(val anchor: String,val parentId: String?,val previousKeys: Set<String>)

internal fun discussionListRows(s: PlayerUiState): List<DiscussionListRow> = buildList {
    s.comments.forEach { parent ->
        add(DiscussionListRow(parent))
        if (parent.id in s.expandedReplies) s.replies[parent.id].orEmpty().forEach { add(DiscussionListRow(it,parent)) }
    }
}

/** The old discussion/reply pagers load at the visible tail, without a load-more action. */
@Composable
internal fun PlayerDiscussionList(s: PlayerUiState,vm: PlayerViewModel,onDelete:(DiscussionItem)->Unit,modifier: Modifier = Modifier) {
    val list = rememberLazyListState()
    val registry = LocalTvFocusRegistry.current
    val rows = discussionListRows(s)
    var focusedKey by remember { mutableStateOf<String?>(null) }
    var waiting by remember { mutableStateOf<WaitingDiscussionPage?>(null) }
    val currentState by rememberUpdatedState(s)
    val currentRows by rememberUpdatedState(rows)
    val currentFocusedKey by rememberUpdatedState(focusedKey)
    LaunchedEffect(list,s.discussionCursor,s.discussionLoading,s.commentsFailure,s.replyCursors,s.replyLoading,s.replyFailures,s.expandedReplies,focusedKey,rows.map { it.key }) {
        snapshotFlow { list.layoutInfo.visibleItemsInfo.map { it.key }.toSet() }.collect { visible ->
            val latest = currentState
            val focused = currentRows.firstOrNull { it.key == currentFocusedKey }
            val thread = focused?.parent?.id ?: focused?.item?.id
            val replyPager = latest.comments.firstOrNull { it.id == thread && it.id in latest.expandedReplies && latest.replyCursors[it.id] != null }
            if (replyPager != null) {
                val tail = currentRows.lastOrNull { it.parent?.id == replyPager.id }?.key ?: "discussion:comment-${replyPager.id}"
                if (tail in visible && replyPager.id in latest.replyLoaded && replyPager.id !in latest.replyLoading && replyPager.id !in latest.replyFailures) vm.loadReplies(replyPager,true)
            } else {
                val tailVisible = currentRows.lastOrNull()?.key?.let { it in visible } ?: visible.isNotEmpty()
                if (tailVisible && latest.discussionCursor != null && !latest.discussionLoading && latest.commentsFailure == null) vm.loadComments(true)
            }
        }
    }
    LaunchedEffect(rows.map { it.key }) {
        val pending = waiting
        if (pending != null && focusedKey == pending.anchor) {
            val next = rows.indexOfFirst { it.parent?.id == pending.parentId && it.key !in pending.previousKeys }
            if (next >= 0) { list.scrollToItem(next); registry?.request(rows[next].key); waiting = null }
        }
    }
    LazyColumn(modifier, state = list,contentPadding = PaddingValues(top = tvDp(8),bottom = tvDp(30))) {
        itemsIndexed(rows,key = { _,row -> row.key }) { index,row ->
            val parent = row.parent
            val root = parent ?: row.item
            val replyTail = root.id in s.expandedReplies && rows.getOrNull(index+1)?.parent?.id != root.id
            val continueReplies = replyTail && s.replyCursors[root.id] != null && root.id !in s.replyFailures
            val canContinue = continueReplies || index == rows.lastIndex && s.discussionCursor != null && s.commentsFailure == null
            val rowModifier = Modifier.onFocusChanged { if (it.hasFocus) focusedKey = row.key else if (focusedKey == row.key) focusedKey = null }.onPreviewKeyEvent { event ->
                if (event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_DOWN && canContinue) {
                    if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
                        val thread = if (continueReplies) root.id else null
                        waiting = WaitingDiscussionPage(row.key,thread,rows.filter { it.parent?.id == thread }.map { it.key }.toSet())
                        if (continueReplies) vm.loadReplies(root,true) else vm.loadComments(true)
                    }
                    true
                } else false
            }
            if (parent == null) {
                DiscussionComment(row.item,row.key,rowModifier,onLike = { vm.likeDiscussion(row.item) },onReply = { vm.replyTo(row.item) },onDelete = { onDelete(row.item) },expanded = row.item.id in s.expandedReplies,canExpand = row.item.replies > 0 || row.item.id in s.replyLoaded,onToggleReplies = { vm.toggleReplies(row.item) })
            } else DiscussionReply(row.item,row.key,rowModifier)
            if (row.item.id in s.expandedReplies || replyTail) {
                val tailRoot = if (parent == null) row.item else parent
                if (rows.getOrNull(index+1)?.parent?.id != tailRoot.id) {
                    if (tailRoot.id in s.replyLoaded && s.replies[tailRoot.id].orEmpty().isEmpty() && tailRoot.id !in s.replyLoading && tailRoot.id !in s.replyFailures) Text(tvText("content.noReplies"),Modifier.padding(start = tvDp(42),top = tvDp(10)),fontSize = tvSp(15),color = HongguoColors.Muted)
                    if (tailRoot.id in s.replyLoading) Text(tvText("content.readingReplies"),Modifier.padding(start = tvDp(42),top = tvDp(10)),fontSize = tvSp(15),color = HongguoColors.Muted)
                    s.replyFailures[tailRoot.id]?.let { failure -> TvButton(failure.message,{ vm.loadReplies(tailRoot,tailRoot.id in s.replyLoaded) },Modifier.padding(start = tvDp(42),top = tvDp(10))) }
                }
            }
        }
        if (s.discussionLoading) item(key = "loading") { Text(tvText("common.loading"),fontSize = tvSp(16),color = HongguoColors.Muted) }
        if (!s.discussionLoading && s.comments.isEmpty() && s.commentsFailure == null) item(key = "empty") { Text(tvText("content.noComments"),fontSize = tvSp(16),color = HongguoColors.Muted) }
        s.commentsFailure?.let { failure -> item(key = "retry") { TvButton(failure.message,{ vm.loadComments(s.discussionCursor != null) }) } }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiscussionComment(item: DiscussionItem,key: String,modifier: Modifier,onLike:()->Unit,onReply:()->Unit,onDelete:()->Unit,expanded: Boolean,canExpand: Boolean,onToggleReplies:()->Unit) {
    var focused by remember { mutableStateOf(false) }
    var likeFocused by remember { mutableStateOf(false) }
    val likeLabel = tvText("content.commentLike")
    Column(modifier.fillMaxWidth().padding(vertical = tvDp(8)).background(if (focused) Color(0xFF343541) else Color.Transparent,RoundedCornerShape(tvDp(8))).border(if (focused) tvDp(2) else tvDp(0),if (focused) Color.White else Color.Transparent,RoundedCornerShape(tvDp(8))).tvFocus(key).onFocusChanged { focused = it.isFocused }.focusable().padding(horizontal = tvDp(6),vertical = tvDp(18))) {
        Row(horizontalArrangement = Arrangement.spacedBy(tvDp(12))) {
            AsyncImage(item.avatar,null,Modifier.size(tvDp(40)).clip(RoundedCornerShape(50)).background(Color(0xFF454653)))
            Column(Modifier.weight(1f)) {
                Text(tvContent(item.author),fontSize = tvSp(16),fontWeight = FontWeight.Bold,color = Color(0xFFF78CA4))
                EmojiText(item.text,Modifier.padding(top = tvDp(6)),scale = .9f,lineHeight = tvSp(28))
                if (item.createdAtMs > 0) {
                    val seconds = ((System.currentTimeMillis()-item.createdAtMs).coerceAtLeast(0)/1_000)
                    val age = when { seconds < 60 -> tvText("common.justNow"); seconds < 3_600 -> tvText("common.minuteAgo","value" to seconds/60); seconds < 86_400 -> tvText("common.hourAgo","value" to seconds/3_600); else -> tvText("common.dayAgo","value" to seconds/86_400) }
                    Text(age,Modifier.padding(top = tvDp(6)),fontSize = tvSp(13),color = HongguoColors.Muted)
                }
                FlowRow(Modifier.padding(top = tvDp(8)),horizontalArrangement = Arrangement.spacedBy(tvDp(6)),verticalArrangement = Arrangement.spacedBy(tvDp(6))) {
                    DiscussionTextAction(tvText("ui.reply"),onReply)
                    if (canExpand) DiscussionTextAction(tvText(if (expanded) "ui.collapseReplies" else "ui.expandReplies","count" to item.replies),onToggleReplies)
                    if (item.own) DiscussionTextAction(tvText("common.delete"),onDelete)
                }
            }
            Column(Modifier.width(tvDp(48)).onFocusChanged { likeFocused = it.isFocused }.border(if (likeFocused) tvDp(3) else tvDp(0),if (likeFocused) Color.White else Color.Transparent,RoundedCornerShape(tvDp(7))).clickable(onClick = onLike).semantics { contentDescription = "$likeLabel ${item.likes}" }.padding(vertical = tvDp(8)),horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (item.liked) "♥" else "♡",fontSize = tvSp(24),color = if (item.liked) HongguoColors.Accent else HongguoColors.Muted)
                Text(item.likes.toString(),fontSize = tvSp(13),color = HongguoColors.Muted)
            }
        }
        Spacer(Modifier.padding(top = tvDp(18)).fillMaxWidth().height(tvDp(1)).background(Color(0xFF3D3E49)))
    }
}

@Composable
private fun DiscussionTextAction(label: String,onClick:()->Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(Modifier.onFocusChanged { focused = it.isFocused }.background(Color(0xFF32333E),RoundedCornerShape(tvDp(7))).border(if (focused) tvDp(2) else tvDp(0),if (focused) Color.White else Color.Transparent,RoundedCornerShape(tvDp(6))).clickable(onClick = onClick).heightIn(min = tvDp(44)).padding(horizontal = tvDp(8),vertical = tvDp(12)),contentAlignment = Alignment.Center) {
        Text(label,fontSize = tvSp(15),color = HongguoColors.Muted,textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
private fun DiscussionReply(item: DiscussionItem,key: String,modifier: Modifier) {
    var focused by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth().padding(start = tvDp(42),top = tvDp(10)).background(Color(0xFF24252E),RoundedCornerShape(tvDp(8))).border(if (focused) tvDp(2) else tvDp(0),if (focused) Color.White else Color.Transparent,RoundedCornerShape(tvDp(8))).tvFocus(key).onFocusChanged { focused = it.isFocused }.focusable().padding(tvDp(12))) {
        Text(tvContent(item.author),fontSize = tvSp(16),fontWeight = FontWeight.Bold,color = Color(0xFFF78CA4))
        EmojiText(item.text,Modifier.padding(top = tvDp(6)),scale = .9f,lineHeight = tvSp(28))
    }
}
