package com.pereiranord.book

import com.pereiranord.book.core.browser.AdBlock
import com.pereiranord.book.core.browser.UrlInput
import com.pereiranord.book.core.crypto.Rand
import com.pereiranord.book.core.folder.FolderProtocol
import com.pereiranord.book.core.notes.NoteLine
import com.pereiranord.book.core.notes.NoteText
import com.pereiranord.book.core.passwords.GeneratorOptions
import com.pereiranord.book.core.passwords.PasswordTools
import com.pereiranord.book.core.passwords.Strength
import com.pereiranord.book.core.vault.Note
import com.pereiranord.book.core.vault.PasswordEntry
import com.pereiranord.book.core.vault.Vault
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class NoteTextTest {
    private val body = "# Compras\n- [ ] pão\n- [x] leite\n- item **forte** e *leve*\ntexto"

    @Test fun parsesLines() {
        val l = NoteText.lines(body)
        assertTrue(l[0] is NoteLine.Heading && (l[0] as NoteLine.Heading).level == 1)
        assertEquals(NoteLine.Task(1, false, "pão"), l[1])
        assertEquals(NoteLine.Task(2, true, "leite"), l[2])
        assertTrue(l[3] is NoteLine.Bullet)
        assertTrue(l[4] is NoteLine.Para)
        assertEquals(1 to 2, NoteText.taskProgress(body))
    }

    @Test fun togglesTask() {
        val t = NoteText.toggleTask(body, 1)
        assertTrue(t.contains("- [x] pão"))
        assertTrue(NoteText.toggleTask(t, 1).contains("- [ ] pão"))
        assertEquals(body, NoteText.toggleTask(body, 0)) // linha que não é tarefa não muda
    }

    @Test fun inlineAndPlain() {
        val runs = NoteText.inline("a **b** c *d*")
        assertTrue(runs.any { it.text == "b" && it.bold })
        assertTrue(runs.any { it.text == "d" && it.italic })
        assertFalse(NoteText.plain(body).contains("**"))
        assertTrue(NoteText.plain(body).contains("☑ leite"))
    }

    @Test fun wrapAndUnwrap() {
        val e = NoteText.wrap("ola mundo", 4, 9, "**")
        assertEquals("ola **mundo**", e.text)
        assertEquals("mundo", e.text.substring(e.selStart, e.selEnd))
        val back = NoteText.wrap(e.text, e.selStart, e.selEnd, "**")
        assertEquals("ola mundo", back.text)
    }

    @Test fun togglePrefixOnLines() {
        val e = NoteText.togglePrefix("um\ndois", 0, 7, "- [ ] ")
        assertEquals("- [ ] um\n- [ ] dois", e.text)
        assertEquals("um\ndois", NoteText.togglePrefix(e.text, 0, e.text.length, "- [ ] ").text)
        assertEquals("# um\ndois", NoteText.togglePrefix("um\ndois", 1, 1, "# ").text)
    }
}

class PasswordToolsTest {
    @Test fun generatesWithAllClasses() {
        repeat(50) {
            val p = PasswordTools.generate(GeneratorOptions(length = 16))
            assertEquals(16, p.length)
            assertTrue(p.any { it.isUpperCase() }); assertTrue(p.any { it.isLowerCase() })
            assertTrue(p.any { it.isDigit() }); assertTrue(p.any { !it.isLetterOrDigit() })
            assertFalse(p.any { it in "Il1O0o" })
        }
    }

    @Test fun respectsChoices() {
        val p = PasswordTools.generate(GeneratorOptions(length = 30, upper = false, symbols = false, avoidAmbiguous = false))
        assertTrue(p.all { it.isLowerCase() || it.isDigit() })
        assertEquals(30, p.length)
    }

    @Test fun isRandom() {
        val set = (1..200).map { PasswordTools.generate(GeneratorOptions()) }.toSet()
        assertEquals(200, set.size)
    }

    @Test fun strength() {
        assertEquals(Strength.WEAK, PasswordTools.strength("123456"))
        assertEquals(Strength.WEAK, PasswordTools.strength("aaaaaaaaaaaa"))
        assertTrue(PasswordTools.strength(PasswordTools.generate(GeneratorOptions(length = 24))) >= Strength.STRONG)
    }
}

class BrowserLogicTest {
    @Test fun adBlockMatchesSubdomains() {
        assertTrue(AdBlock.isBlocked("doubleclick.net"))
        assertTrue(AdBlock.isBlocked("stats.g.doubleclick.net"))
        assertTrue(AdBlock.isBlocked("www.google-analytics.com"))
        assertFalse(AdBlock.isBlocked("example.com"))
        assertFalse(AdBlock.isBlocked("notdoubleclick.net"))
        assertFalse(AdBlock.isBlocked(null))
    }

    @Test fun urlInput() {
        assertEquals("https://example.com", UrlInput.resolve("example.com"))
        assertEquals("https://example.com/a", UrlInput.resolve("http://example.com/a"))
        assertEquals("https://x.org", UrlInput.resolve("https://x.org"))
        assertTrue(UrlInput.resolve("receita de bolo").startsWith(UrlInput.SEARCH))
        assertTrue(UrlInput.resolve("bolo").startsWith(UrlInput.SEARCH))
        assertEquals("", UrlInput.resolve("   "))
        assertEquals("https://a.com", UrlInput.upgrade("http://a.com"))
    }
}

class FolderProtocolTest {
    private val secret = Rand.bytes(32)

    @Test fun signAndVerify() {
        val now = 1_000_000L
        val p = FolderProtocol.payload(FolderProtocol.Cmd.LAUNCH, "com.app", 5, now, "n1", 0)
        val sig = FolderProtocol.sign(secret, p)
        assertTrue(FolderProtocol.verify(secret, p, sig, now, now + 1000))
    }

    @Test fun rejectsTamperWrongKeyAndOldCommands() {
        val now = 1_000_000L
        val p = FolderProtocol.payload(FolderProtocol.Cmd.UNFREEZE, null, 5, now, "n2", 0)
        val sig = FolderProtocol.sign(secret, p)
        val tampered = FolderProtocol.payload(FolderProtocol.Cmd.UNFREEZE, null, 999999, now, "n2", 0)
        assertFalse(FolderProtocol.verify(secret, tampered, sig, now, now))
        assertFalse(FolderProtocol.verify(Rand.bytes(32), p, sig, now, now))
        assertFalse(FolderProtocol.verify(secret, p, sig, now, now + 10 * 60_000))
        assertFalse(FolderProtocol.verify(secret, p, null, now, now))
    }

    @Test fun freezeNeedsNoSignatureButOthersDo() {
        assertFalse(FolderProtocol.Cmd.FREEZE.needsSignature)
        FolderProtocol.Cmd.entries.filter { it != FolderProtocol.Cmd.FREEZE }.forEach { assertTrue(it.name, it.needsSignature) }
    }
}

class SecureDocTest {
    @Test fun notesAndPasswordsEncryptedAndPersist() = runBlocking {
        val dir = Files.createTempDirectory("book4").toFile()
        val mk = Rand.bytes(32)
        val v = Vault("x", dir, mk).apply { load() }
        v.notes.update { it.copy(notes = it.notes + Note("n1", "Diário secreto", "conteúdo íntimo", createdAt = 1, updatedAt = 1)) }
        v.passwords.update { it.copy(entries = it.entries + PasswordEntry("p1", "Banco", "eu", "SenhaMuitoForte!", createdAt = 1, updatedAt = 1)) }
        dir.walk().filter { it.isFile }.forEach { f ->
            val raw = String(f.readBytes(), Charsets.ISO_8859_1)
            assertFalse(f.name, raw.contains("secreto") || raw.contains("SenhaMuitoForte") || raw.contains("Banco"))
        }
        val again = Vault("x", dir, mk).apply { load() }
        assertEquals("conteúdo íntimo", again.notes.value.value.notes.single().body)
        assertEquals("SenhaMuitoForte!", again.passwords.value.value.entries.single().password)
        val wrong = Vault("x", dir, Rand.bytes(32)).apply { load() }
        assertTrue(wrong.notes.value.value.notes.isEmpty())
        assertTrue(wrong.passwords.value.value.entries.isEmpty())
        v.close()
        assertTrue(v.notes.value.value.notes.isEmpty()) // ao trancar, some da memória
        dir.deleteRecursively()
        Unit
    }
}

@Suppress("unused")
private fun keep(f: File) = f
