package com.openband.app.ai

import com.openband.app.model.*
import kotlin.test.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

class MemoryTest {
    private val personal = FakePersonal()
    private var read = ""
    private var say = "Good to know."
    private val model = FakeModel(true) { system, _ -> if ("Sort the new message" in system) read else say }
    private fun TestScope.person(personal: PersonalStore? = this@MemoryTest.personal, model: LanguageModel = this@MemoryTest.model) =
        FakeStore().let { store -> Person(scope = backgroundScope) { c, s -> OpenBandAssistant(store, store, store, c, model, s, { ZONE }, { at("2030-03-10T16:00") }, personal = personal) } }
    private fun reading(about: String = "", forget: String = "") = """{"answers":[],"corrects":false,"calculations":[],"items":[],"about":[$about],"forget":[$forget]}"""
    private fun about(quote: String, replaces: Int? = null) = """{"quote":"$quote","replaces":$replaces}"""
    private suspend fun Person.known() = assistant.remembered().first().map { it.text }

    @Test fun `remembers their words, uses them later and forgets when asked`() = runTest {
        val a = person()
        read = reading(about("I work nights")); assertEquals("Good to know.", a.send("btw I work nights").text)
        assertContains(model.sent.last(), "From now on you will remember this about them: \"I work nights\"")
        assertEquals(listOf("I work nights"), a.known())
        read = reading(); a.send("hi"); assertContains(model.sent.last(), "- I work nights"); assertContains(model.sent.takeLast(2).first(), "1: I work nights")
        read = reading(about("I work days now", 1)); a.send("I work days now"); assertEquals(listOf("I work days now"), a.known())
        assertContains(a.send("What do you know about me?").text, "I work days now")
        read = reading(forget = "1"); a.send("please forget that I work days"); assertTrue(a.known().isEmpty())
    }

    @Test fun `nothing made up, nothing twice, and nothing deleted unless asked`() = runTest {
        val a = person()
        read = reading(about("I have insomnia")); a.send("slept badly again"); assertTrue(a.known().isEmpty())
        read = reading(about("I run on Mondays")); a.send("I run on Mondays"); a.send("I run on Mondays"); assertEquals(1, a.known().size)
        read = reading(forget = "1"); a.send("how are you"); assertEquals(1, a.known().size)
    }

    @Test fun `no promise to remember what isn't kept`() = runTest {
        read = reading(); say = "Sure, I'll remember that."
        assertFalse("remember" in person().send("nice weather").text)
        read = reading(about("I work nights")); assertEquals(say, person().send("I work nights").text)
        assertNotEquals(say, person(personal = null).send("I work nights").text)
    }

    @Test fun `the list can be seen and shortened without a key, and bad rows are skipped`() = runTest {
        personal.savePersonal(PersonalItem(PersonalKind.ABOUT_ME, 1, "not json"))
        personal.savePersonal(PersonalItem(PersonalKind.ABOUT_ME, 2, """{"text":"I hate mornings","format":2,"new":1}"""))
        val a = person(model = FakeModel())
        assertContains(a.send("what do you remember about me").text, "I hate mornings")
        a.assistant.forget(a.assistant.remembered().first().single().id)
        assertContains(a.send("what do you remember about me").text, "Nothing yet")
    }
}
