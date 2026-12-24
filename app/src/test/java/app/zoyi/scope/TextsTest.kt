package app.zoyi.scope

import app.zoyi.scope.core.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/** The string resources, read from their files: unit tests have no Android to resolve them. */
class Texts(folder: String) {
    private val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/res/$folder/strings.xml")).getElementsByTagName("string")
    val byName = (0 until nodes.length).map { nodes.item(it) }.filter { it.attributes.getNamedItem("translatable")?.nodeValue != "false" }
        .associate { it.attributes.getNamedItem("name").nodeValue to it.textContent }
    private val names = R.string::class.java.fields.associate { it.getInt(null) to it.name }

    fun of(s: Say): String = s.text ?: byName.getValue(names.getValue(s.id)).replace("\\'", "'").replace("\\u0020", " ").let { t ->
        if (s.args.isEmpty()) t else String.format(Locale.US, t, *s.args.map { if (it is Say) of(it) else it }.toTypedArray())
    }
}

class TextsTest {
    private val english = Texts("values")
    private val portuguese = Texts("values-pt")
    private val argument = Regex("""%\d+\$[a-z]|%%""")
    private val sources = File("src/main/java").walk().filter { it.extension == "kt" }.toList()

    @Test fun everyTextIsInBothLanguages() {
        assertEquals(english.byName.keys, portuguese.byName.keys)
        for ((name, text) in english.byName) {
            val other = portuguese.byName.getValue(name)
            assertTrue(name, text.isNotBlank() && other.isNotBlank())
            assertEquals(name, argument.findAll(text).map { it.value }.sorted().toList(), argument.findAll(other).map { it.value }.sorted().toList())
        }
    }

    @Test fun englishHasNoPortugueseAndNoTextIsLeftOver() {
        for ((name, text) in english.byName) assertFalse("$name: $text", text.any { it in "áàâãéêíóôõúçÁÀÂÃÉÊÍÓÔÕÚÇ" })
        val code = sources.joinToString("\n") { it.readText() }
        for (name in english.byName.keys) assertTrue("unused: $name", Regex("""R\.string\.$name\b""").containsMatchIn(code))
    }

    /** Words written straight into the code would show in one language only. */
    @Test fun codeHasNoTextsOfItsOwn() {
        val accented = Regex(""""[^"\n]*[áàâãéêíóôõúçÁÀÂÃÉÊÍÓÔÕÚÇ][^"\n]*"""")
        val shown = Regex("""\b(Text|Key|Title|Pick|SwitchRow|Stepper|NumberDialog)\("([^"$]*[a-z]{2,}[^"$]*)"""")
        val same = setOf("Bluetooth", "Wi-Fi", "Auto", "Normal", "Runt", "Hold", "Rel") // as on the meter
        for (f in sources) {
            accented.find(f.readText())?.let { fail("${f.name}: ${it.value}") }
            shown.findAll(f.readText()).forEach { if (it.groupValues[2] !in same) fail("${f.name}: ${it.value}") }
        }
    }

    @Test fun messagesInsideMessages() {
        val lost = say(R.string.not_connected_because, LinkClosed(say(R.string.host_no_answer, "10.0.0.7")).said())
        assertEquals("Could not connect: 10.0.0.7 did not answer", english.of(lost))
        assertEquals("Não conectou: 10.0.0.7 não respondeu", portuguese.of(lost))
        assertEquals("boom", english.of(java.io.IOException("boom").said()))
        for (r in Reading.entries) { english.of(r.title); portuguese.of(r.tag) }
        for (p in Protocol.entries) for (o in p.options) (o.choices + o.label + p.title + p.lines).forEach { english.of(it) }
        for (f in DmmFunction.entries) portuguese.of(f.label)
    }

    @Test fun numbersFollowTheLanguageAndCommandsDoNot() {
        val before = Locale.getDefault()
        try {
            for ((language, reading) in listOf("pt-BR" to "1,250 kHz", "en-US" to "1.250 kHz", "ar-EG" to "1.250 kHz")) {
                Locale.setDefault(Locale.forLanguageTag(language))
                assertEquals(language, reading, si(1250.0, "Hz")); assertEquals("200 µs", si(2e-4, "s", trim = true))
                assertEquals("1.250000e+03", arg(1250.0)); assertEquals("12.5", GenField.Duty.format(12.5))
                assertEquals(1250.0, parseSi(reading)!!, 1e-9)
            }
        } finally { Locale.setDefault(before) }
    }
}
