package com.example.docsportal.code;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class GitDiffParserTest {

    @Test
    void testModifiedFile() {

        String diff = """
                diff --git a/auth.js b/auth.js
                --- a/auth.js
                +++ b/auth.js
                @@ -13,2 +13,5 @@
                -old line 13
                -old line 14
                +new line 13
                +new line 14
                +new line 15
                +new line 16
                +new line 17
                """;

        var result = GitDiffParser.parseUnifiedDiff(diff);
        var file = result.get("auth.js");

        assertNotNull(file);
        assertFalse(file.added());
        assertFalse(file.deleted());
        assertFalse(file.renamed());

        var ranges = file.oldLineRanges();

        assertEquals(2, ranges.size());

        var range = ranges.get(0);

        assertEquals(13, range.startLine());
        assertEquals(13, range.endLine());

        assertEquals(14, ranges.get(1).startLine());
        assertEquals(14, ranges.get(1).endLine());

        assertTrue(range.overlaps(5, 19));
        assertFalse(range.overlaps(20, 30));

        System.out.println("PASS: Modified file");
    }

    @Test
    void testAddedFile() {

        String diff = """
                diff --git a/new.js b/new.js
                new file mode 100644
                --- /dev/null
                +++ b/new.js
                @@ -0,0 +1,2 @@
                +const a = 1;
                +const b = 2;
                """;

        var result = GitDiffParser.parseUnifiedDiff(diff);
        var file = result.get("new.js");

        assertNotNull(file);
        assertTrue(file.added());
        assertFalse(file.deleted());
        assertNull(file.oldPath());
        assertEquals("new.js", file.newPath());

        System.out.println("PASS: Added file");
    }

    @Test
    void testDeletedFile() {

        String diff = """
                diff --git a/old.js b/old.js
                deleted file mode 100644
                --- a/old.js
                +++ /dev/null
                @@ -1,2 +0,0 @@
                -const a = 1;
                -const b = 2;
                """;

        var result = GitDiffParser.parseUnifiedDiff(diff);
        var file = result.get("old.js");

        assertNotNull(file);
        assertTrue(file.deleted());
        assertEquals("old.js", file.oldPath());
        assertNull(file.newPath());

        System.out.println("PASS: Deleted file");
    }

    @Test
    void testRenamedFile() {

        String diff = """
                diff --git a/old.js b/renamed.js
                similarity index 100%
                rename from old.js
                rename to renamed.js
                """;

        var result = GitDiffParser.parseUnifiedDiff(diff);
        var file = result.get("old.js");

        assertNotNull(file);
        assertTrue(file.renamed());
        assertFalse(file.deleted());
        assertEquals("old.js", file.oldPath());
        assertEquals("renamed.js", file.newPath());

        System.out.println("PASS: Renamed file");
    }

    @Test
    void testPureInsertion() {

        String diff = """
                diff --git a/auth.js b/auth.js
                --- a/auth.js
                +++ b/auth.js
                @@ -10,0 +11,3 @@
                +new line 11
                +new line 12
                +new line 13
                """;

        var result = GitDiffParser.parseUnifiedDiff(diff);

        var ranges = result.get("auth.js").oldLineRanges();

        assertEquals(1, ranges.size());

        var range = ranges.get(0);

        assertEquals(10, range.startLine());
        assertEquals(10, range.endLine());
        assertTrue(range.pureInsertion());

        assertTrue(range.overlaps(5, 19));
        assertFalse(range.overlaps(11, 20));

        System.out.println("PASS: Pure insertion");
    }

    @Test
    void testEmptyDiff() {

        assertTrue(
                GitDiffParser.parseUnifiedDiff("").isEmpty()
        );

        System.out.println("PASS: Empty diff");
    }

    @Test
    void testD01IgnoresContextLines() throws Exception {

        String diff = readPatch("D01.patch");

        var file = GitDiffParser.parseUnifiedDiff(diff)
                .get("server/routes/auth.js");

        assertNotNull(file);

        var ranges = file.oldLineRanges();

        assertEquals(1, ranges.size());

        var range = ranges.get(0);

        assertEquals(10, range.startLine());
        assertEquals(10, range.endLine());
        assertFalse(range.pureInsertion());

        assertTrue(range.overlaps(9, 11));

        assertFalse(range.overlaps(13, 19));

        System.out.println("PASS: D01 ignores context lines");
    }

    @Test
    void testD04DoesNotAffectLoginNode() throws Exception {

        String diff = readPatch("D04.patch");

        var file = GitDiffParser.parseUnifiedDiff(diff)
                .get("server/routes/auth.js");

        assertNotNull(file);

        var ranges = file.oldLineRanges();

        assertEquals(1, ranges.size());

        var range = ranges.get(0);

        assertEquals(82, range.startLine());
        assertEquals(82, range.endLine());
        assertTrue(range.pureInsertion());

        // Route mới nằm ngoài node login cũ
        assertFalse(range.overlaps(55, 81));

        System.out.println("PASS: D04 does not affect login node");
    }

    private String readPatch(String fileName) throws Exception {

        Path path = Path.of("eval", "patches", fileName);

        if (!Files.isRegularFile(path)) {
            path = Path.of("..", "eval", "patches", fileName);
        }

        assertTrue(
                Files.isRegularFile(path),
                "Patch not found: " + path
        );

        return Files.readString(path);
    }
}