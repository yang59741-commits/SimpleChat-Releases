package com.simplechat.app.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationPermissionTest {
    @Test fun `direct current-turn permission allows Chinese and English requests`() {
        listOf(
            "你可以查看其余对话，帮我整理项目计划。",
            "请搜索其他会话，找出我们上次讨论的结论。",
            "允许你参考以前的聊天记录。",
            "查看其他对话里的发布计划。",
            "Please search other conversations for the release plan.",
            "You may read previous chats.",
            "I authorize you to check other conversations.",
        ).forEach { assertTrue(it, permitsConversationLookup(it)) }
    }

    @Test fun `ordinary questions denials and questions about permission do not authorize`() {
        listOf(
            "帮我整理项目计划。", "我们之前聊过什么？", "其他会话里有什么？",
            "不要查看其他对话。", "不用搜索其他会话。", "你可以查看其余对话，但是不要搜索其他会话。",
            "你是否可以查看其余对话？", "你可以查看其余对话吗？", "能否搜索其他会话？", "你可以查看其余对话么？",
            "Can you please search other conversations?", "Could you please read other chats?",
            "Do not search other conversations.", "Never read previous chats.",
        ).forEach { assertFalse(it, permitsConversationLookup(it)) }
    }

    @Test fun `quoted examples inline code fenced code and blockquotes cannot grant access`() {
        listOf(
            "用户说“你可以查看其余对话”是什么意思？",
            "示例：\"请搜索其他会话\"。",
            "示例：‘请搜索其他会话’。",
            "Example: 'please search other conversations'.",
            "`请搜索其他会话`", "```text\n请搜索其他会话\n```",
            "~~~text\n你可以查看其余对话\n~~~", "> 请搜索其他会话\n解释这个例子。",
            "```text\n请搜索其他会话",
        ).forEach { assertFalse(it, permitsConversationLookup(it)) }
    }

    @Test fun `hypothetical and conditional wording is not current permission`() {
        listOf(
            "假如我说你可以查看其余对话，你会做什么？",
            "如果允许你搜索其他会话，会发生什么？",
            "If needed, please search other conversations.",
            "Suppose I say please search other conversations.",
        ).forEach { assertFalse(it, permitsConversationLookup(it)) }
    }

    @Test fun `looking at or summarizing other conversations without a keyword is permission`() {
        listOf(
            "看看其他对话最近我说了什么", "看一下其他会话里我最近聊了什么。", "总结一下其他对话最近的内容",
            "帮我回顾其他会话", "你可以查看其他对话，告诉我我说过什么", "我想让你翻翻之前的对话记录", "请梳理别的对话里我提过的事。",
        ).forEach { assertTrue(it, permitsConversationLookup(it)) }
    }

    @Test fun `one short follow-up inherits the explicit grant of the turn before it`() {
        val grant = "看看其他对话最近我说了什么"
        assertTrue(conversationLookupAuthorized("关于饮食的", grant))
        assertTrue(conversationLookupAuthorized("就看饮食方面", grant))
        // A follow-up carrying its own wording is authorized by itself.
        assertTrue(conversationLookupAuthorized("请搜索其他会话，找饮食", null))
    }

    @Test fun `follow-up never chains and is revoked by denial length or an ungranted predecessor`() {
        val grant = "看看其他对话最近我说了什么"
        assertFalse(conversationLookupAuthorized("关于饮食的", null))
        assertFalse(conversationLookupAuthorized("关于饮食的", "我们聊聊饮食"))
        // The previous turn was itself only a follow-up, so it cannot pass the grant on.
        assertFalse(conversationLookupAuthorized("再说说睡眠", "关于饮食的"))
        assertFalse(conversationLookupAuthorized("不要查看其他对话，直接回答饮食问题", grant))
        assertFalse(conversationLookupAuthorized("关于饮食" + "的细节".repeat(40), grant))
    }

    @Test fun `open access needs no trigger wording and only an explicit refusal turns it off`() {
        listOf("我最近都聊了什么", "我之前聊过饮食吗", "关于饮食的", "总结一下我的聊天").forEach { assertTrue(it, conversationLookupAllowed(it)) }
        listOf("不要查看其他对话，直接回答", "Please do not use other conversations.").forEach { assertFalse(it, conversationLookupAllowed(it)) }
        // Quoted examples of a refusal do not count.
        assertTrue(conversationLookupAllowed("把“不要查看其他对话”翻译成英文"))
    }

    @Test fun casualOptOutAlsoStopsDirectoryAccessWithoutNeedingTheWordsOtherChats() {
        for (text in listOf("就陪我聊聊，别翻历史啦", "不要再查聊天记录", "别翻旧账", "Don't look at my chat history.")) {
            assertFalse(text, conversationLookupAllowed(text))
        }
        assertTrue(conversationLookupAllowed("把“别翻历史”翻译成英文"))
        assertTrue(conversationLookupAllowed("这次别查历史人物的资料"))
    }
}
