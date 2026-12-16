package com.focuslockapp.myapplication

import com.focuslockapp.myapplication.FocusCoach.ROLE_MODEL
import com.focuslockapp.myapplication.FocusCoach.ROLE_USER
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date

class FocusCoachHistoryTest {

    private fun user(t: String) = ChatMessage(t, true)
    private fun bot(t: String) = ChatMessage(t, false)

    @Test fun alternatesRolesAndEndsOnModel() {
        val turns = FocusCoach.buildHistory(listOf(user("hi"), bot("hello"), user("block insta"), bot("done")))
        assertEquals(listOf(ROLE_USER to "hi", ROLE_MODEL to "hello", ROLE_USER to "block insta", ROLE_MODEL to "done"), turns)
    }

    @Test fun dropsLeadingGreetingFromTheCoach() {
        val turns = FocusCoach.buildHistory(listOf(bot("What should I call you?"), user("Sam"), bot("Hi Sam")))
        assertEquals(ROLE_USER, turns.first().first)
    }

    @Test fun mergesBackToBackMessagesFromTheSameSide() {
        val turns = FocusCoach.buildHistory(listOf(user("a"), bot("b"), bot("c"), user("d"), bot("e")))
        assertEquals(ROLE_MODEL to "b\nc", turns[1])
        assertEquals(4, turns.size)
    }

    @Test fun skipsThinkingPlaceholderAndTrailingUserTurn() {
        val turns = FocusCoach.buildHistory(listOf(user("a"), bot("b"), user("c"), bot(ChatHistory.THINKING)))
        assertEquals(listOf(ROLE_USER to "a", ROLE_MODEL to "b"), turns)
    }

    @Test fun truncatesLongMessages() {
        val turns = FocusCoach.buildHistory(listOf(user("x".repeat(1000)), bot("ok")), maxCharsPerMessage = 300)
        assertEquals(300, turns[0].second.length)
    }

    @Test fun emptyHistory() {
        assertTrue(FocusCoach.buildHistory(emptyList()).isEmpty())
    }

    @Test fun systemPromptCarriesBrandAndUserStats() {
        val prompt = FocusCoach.systemPrompt("omaLOCK Coach", "Sam", 12, 4, Date(0))
        assertTrue("omaLOCK Coach" in prompt)
        assertTrue("Sam" in prompt)
        assertTrue("12" in prompt && "4 day(s)" in prompt)
        assertTrue("schedule_focus_block" in prompt)
    }
}
