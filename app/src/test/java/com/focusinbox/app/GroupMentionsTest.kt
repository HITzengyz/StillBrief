package com.focusinbox.app

import org.junit.Assert.*
import org.junit.Test

class GroupMentionsTest {
    private val group=Notice(1,"team","im","Chat","项目组","普通讨论",100,"group")
    private val rule=MessageRule(NoticeMatch("im","Chat","项目组","@小安,Alex"),Feedback.MENTIONS)

    @Test fun onlyMentionsPassForTheExactGroupAndGetKept() {
        val keep=listOf("有人@我","小张：@所有人 明天开会","＠小安 看一下", "Hi @alex", "Someone mentioned you", "Hello @everyone")
        val other=listOf("普通聊天","@王明 好的","user@some.com","Alex 已回复")
        val result=applyFeedback((keep+other).map { group.copy(body=it) },listOf(rule))
        assertEquals(keep,result.map { it.body })
        assertTrue(result.all { it.forceKeep })
    }
    @Test fun sameTitleInAnotherAppOrPrivateChatIsNotMuted() {
        val others=listOf(group.copy(pkg="elsewhere"),group.copy(title="新项目组"),
            group.copy(kind="message"),group.copy(kind="private"))
        assertEquals(others,applyFeedback(others,listOf(rule)))
        val mute=MessageRule(rule.match.copy(keywords=""),Feedback.TODAY,expiresAt=150)
        assertTrue(applyFeedback(listOf(group.copy(body="有人@我")),listOf(mute,rule)).isEmpty())
    }

    @Test fun nicknamesDoNotMatchPrefixesOrEmailAddresses() {
        val other=listOf("@小安同学 请核对","@alexander please check","mail@alex.net","@Alex_2 ok")
        val mine=listOf("小张：＠小安，收到吗？","Hi @Alex!","@小安\u2005请确认")
        val result=applyFeedback((other+mine).map { group.copy(body=it) },listOf(rule))
        assertEquals(mine,result.map { it.body })
    }
}
