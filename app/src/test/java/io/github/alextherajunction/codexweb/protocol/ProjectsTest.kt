package io.github.alextherajunction.codexweb.protocol

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectsTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `threads are grouped by cwd with the active project first`() {
        val groups = groupThreadsByProjects(
            threads = listOf(
                thread("a-old", "/work/alpha", 10),
                thread("b-new", "/work/beta", 20),
                thread("a-new", "/work/alpha", 30),
            ),
            activeWorkingDirectory = "/work/beta",
        )

        assertEquals(listOf("beta", "alpha"), groups.map { it.displayName })
        assertEquals(listOf("a-new", "a-old"), groups.last().threads.map { it.id })
        assertEquals(30L, groups.last().latestUpdatedAt)
    }

    @Test
    fun `active empty project appears once and before projects with threads`() {
        val groups = groupThreadsByProjects(
            threads = listOf(thread("existing", "/work/alpha", 10)),
            activeWorkingDirectory = "/work/new-project/",
        )

        assertEquals(listOf("/work/new-project", "/work/alpha"), groups.map { it.workingDirectory })
        assertTrue(groups.first().threads.isEmpty())
        assertEquals(1, groups.count { it.workingDirectory == "/work/new-project" })
    }

    @Test
    fun `blank thread cwd is shown as no project instead of being dropped`() {
        val group = groupThreadsByProjects(listOf(thread("legacy", "", 5))).single()

        assertEquals("", group.workingDirectory)
        assertEquals("No project", group.displayName)
        assertEquals(listOf("legacy"), group.threads.map { it.id })
    }

    @Test
    fun `project display name handles unix and windows separators`() {
        assertEquals("codex-web", projectDisplayName("/home/user/codex-web/"))
        assertEquals("codex-web", projectDisplayName("C:\\Users\\user\\codex-web"))
        assertEquals("/", projectDisplayName("/"))
    }

    @Test
    fun `directory browser joins paths and walks to parents`() {
        assertEquals("/home/test/other", joinServerPath("/home/test", "other"))
        assertEquals("/other", joinServerPath("/", "other"))
        assertEquals("/home", serverParentPath("/home/test/"))
        assertEquals("/", serverParentPath("/home"))
        assertNull(serverParentPath("/"))
        assertNull(serverParentPath(" "))
    }

    @Test
    fun `typed server paths resolve against the current folder`() {
        assertEquals("/home/test/other", resolveServerPathInput("other", "/home/test"))
        assertEquals("/home/test/reports/2026", resolveServerPathInput("reports/2026", "/home/test"))
        assertEquals("/home/test", resolveServerPathInput(".", "/home/test"))
        assertEquals("/home", resolveServerPathInput("..", "/home/test"))
        assertEquals("/", resolveServerPathInput("..", "/home"))
        assertEquals("/tmp/new-project", resolveServerPathInput("/tmp/new-project/", "/home/test"))
        assertEquals("C:/work/new", resolveServerPathInput("C:/work/new/", "/home/test"))
        assertNull(resolveServerPathInput(" ", "/home/test"))
        assertNull(resolveServerPathInput("child", " "))
    }

    @Test
    fun `new folder names reject empty reserved and separator values`() {
        assertNull(validateNewServerDirectoryName("new-project"))
        assertEquals(ServerDirectoryNameError.EMPTY, validateNewServerDirectoryName("  "))
        assertEquals(ServerDirectoryNameError.RESERVED, validateNewServerDirectoryName("."))
        assertEquals(ServerDirectoryNameError.RESERVED, validateNewServerDirectoryName(".."))
        assertEquals(ServerDirectoryNameError.SEPARATOR, validateNewServerDirectoryName("nested/name"))
        assertEquals(ServerDirectoryNameError.SEPARATOR, validateNewServerDirectoryName("nested\\name"))
    }

    @Test
    fun `create directory params include the path and recursive flag`() {
        val params = buildCreateDirectoryParams("/home/test/new-project", recursive = false)

        assertEquals("\"/home/test/new-project\"", params["path"].toString())
        assertEquals("false", params["recursive"].toString())
    }

    @Test
    fun `fs readDirectory response keeps only directories and joins their paths`() {
        val listing = parseServerDirectoryListing(
            parentPath = "/home/test",
            response = json.parseToJsonElement(
                """
                    {"entries":[
                      {"fileName":"work","isDirectory":true,"isFile":false},
                      {"fileName":"README.md","isDirectory":false,"isFile":true},
                      {"fileName":"other","isDirectory":true,"isFile":false}
                    ]}
                """,
            ),
        )

        assertEquals(listOf("other", "work"), listing.directories.map { it.name })
        assertEquals(listOf("/home/test/other", "/home/test/work"), listing.directories.map { it.path })
        assertEquals(listOf("work", "README.md", "other"), listing.entryNames)
        assertEquals(listing.directories, parseServerDirectories("/home/test", json.parseToJsonElement("""
            {"entries":[
              {"fileName":"work","isDirectory":true,"isFile":false},
              {"fileName":"README.md","isDirectory":false,"isFile":true},
              {"fileName":"other","isDirectory":true,"isFile":false}
            ]}
        """)))
    }

    @Test
    fun `fs readDirectory response also exposes browsable files sorted after directories`() {
        val listing = parseServerDirectoryListing(
            parentPath = "/home/test",
            response = json.parseToJsonElement(
                """
                    {"entries":[
                      {"fileName":"README.md","isDirectory":false,"isFile":true},
                      {"fileName":"work","isDirectory":true,"isFile":false},
                      {"fileName":"data.csv","isDirectory":false,"isFile":true},
                      {"fileName":"link","isDirectory":false,"isFile":false}
                    ]}
                """,
            ),
        )

        assertEquals(listOf("work", "data.csv", "README.md"), listing.entries.map { it.name })
        assertTrue(listing.entries.first().isDirectory)
        assertEquals("data.csv", listing.entries[1].name)
        assertTrue(listing.entries[1].isFile)
        assertEquals("/home/test/data.csv", listing.entries[1].path)
    }

    @Test
    fun `directory name lookup matches platform case sensitivity`() {
        assertTrue(directoryContainsName("""C:\work""", listOf("Codex"), "codex"))
        assertFalse(directoryContainsName("/work", listOf("codex"), "Codex"))
        assertTrue(directoryContainsName("/work", listOf("codex"), "codex"))
    }

    private fun thread(id: String, cwd: String, updatedAt: Long): ThreadInfo = ThreadInfo(
        id = id,
        preview = id,
        name = null,
        cwd = cwd,
        updatedAt = updatedAt,
        status = "idle",
    )
}
