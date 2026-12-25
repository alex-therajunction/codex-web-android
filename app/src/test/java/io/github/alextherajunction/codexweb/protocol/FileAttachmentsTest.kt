package io.github.alextherajunction.codexweb.protocol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FileAttachmentsTest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Test
    fun `builds the official files mentioned envelope`() {
        val prompt = buildFilesMentionedPrompt(
            content = "Summarize this",
            attachments = listOf(
                FileAttachment(
                    id = "1",
                    name = "notes.md",
                    mimeType = "text/markdown",
                    filePath = "/codex-home/attachments/id/notes.md",
                ),
            ),
        )

        assertEquals(
            "\n# Files mentioned by the user:\n\n" +
                "## notes.md: /codex-home/attachments/id/notes.md\n\n" +
                "## My request for Codex:\nSummarize this\n",
            prompt,
        )
        assertEquals(
            "plain text",
            buildFilesMentionedPrompt(
                "plain text",
                listOf(FileAttachment("2", "draft.txt", "text/plain")),
            ),
        )
    }

    @Test
    fun `parses unix windows and relative attachment envelopes`() {
        val parsed = parseFilesMentionedPrompt(
            "\n# Files mentioned by the user:\n\n" +
                "## notes.md: /codex-home/attachments/a/notes.md\n\n" +
                "## report.pdf: C:\\Codex\\attachments\\b\\report.pdf\n\n" +
                "## data.csv: data/rows.csv\n\n" +
                "## My request for Codex:\nCompare files\n",
            "item-1",
        )

        assertEquals("Compare files", parsed.content)
        assertEquals(listOf("notes.md", "report.pdf", "data.csv"), parsed.files.map { it.name })
        assertEquals(
            listOf("text/markdown", "application/pdf", "text/csv"),
            parsed.files.map { it.mimeType },
        )
        assertEquals("C:\\Codex\\attachments\\b\\report.pdf", parsed.files[1].filePath)
    }

    @Test
    fun `parses message history attachments and inline image data`() {
        val item = parseChatItem(
            json.parseToJsonElement(
                """
                {
                  "id":"user-1",
                  "type":"userMessage",
                  "content":[
                    {"type":"image","url":"data:image/png;base64,AAAA"},
                    {"type":"text","text":"\n# Files mentioned by the user:\n\n## photo.png: /codex-home/attachments/id/photo.png\n\n## My request for Codex:\nInspect this\n","text_elements":[]}
                  ]
                }
                """.trimIndent(),
            ).jsonObject,
        )

        assertEquals("Inspect this", item.text)
        assertEquals(1, item.attachments.size)
        assertEquals("photo.png", item.attachments.single().name)
        assertEquals("/codex-home/attachments/id/photo.png", item.attachments.single().filePath)
        assertEquals("AAAA", item.attachments.single().dataBase64)
        assertTrue(item.attachments.single().canDownload)
    }

    @Test
    fun `sanitizes attachment names and uses platform paths`() {
        assertEquals("capture_.png", safeAttachmentFileName("../shots\\capture?.png"))
        assertEquals("attachment", safeAttachmentFileName(".."))
        assertEquals(
            "/codex-home/attachments/attachment-id/notes.md",
            attachmentFilePath("/codex-home/", "unix", "attachment-id", "notes.md"),
        )
        assertEquals(
            "C:\\Users\\tester\\.codex\\attachments\\attachment-id\\capture_.png",
            attachmentFilePath(
                "C:\\Users\\tester\\.codex\\",
                "windows",
                "attachment-id",
                "capture?.png",
            ),
        )
    }

    @Test
    fun `base64 round trip preserves arbitrary binary bytes`() {
        val bytes = byteArrayOf(0x00, 0x01, 0x02, 0x7f, 0x80.toByte(), 0xff.toByte())
        val encoded = encodeBase64(bytes)

        assertArrayEquals(bytes, decodeBase64(encoded))
        assertArrayEquals(bytes, decodeBase64(encoded.chunked(4).joinToString("\n")))
        assertEquals(bytes.size.toLong(), base64DecodedSize(encoded))
        assertArrayEquals(
            bytes,
            parseServerFileContent(
                "/tmp/data.bin",
                json.parseToJsonElement("""{"dataBase64":"$encoded"}"""),
            ).decode(),
        )
        assertThrows(IllegalArgumentException::class.java) {
            decodeBase64("not-valid-base64!")
        }
    }
}
