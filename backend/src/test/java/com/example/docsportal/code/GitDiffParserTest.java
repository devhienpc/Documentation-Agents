package com.example.docsportal.code;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GitDiffParserTest {

    @Test
    void testModifiedFile() {

        String diff = """
                diff --git a/auth.js b/auth.js
                --- a/auth.js
                +++ b/auth.js
                @@ -13,2 +13,5 @@
                """;

        var result = GitDiffParser.parseUnifiedDiff(diff);
        var file = result.get("auth.js");

        assertNotNull(file);
        assertFalse(file.added());
        assertFalse(file.deleted());
        assertFalse(file.renamed());

        var range = file.oldLineRanges().get(0);

        assertEquals(13, range.startLine());
        assertEquals(14, range.endLine());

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
                """;

        var result = GitDiffParser.parseUnifiedDiff(diff);

        var range = result.get("auth.js")
                .oldLineRanges().get(0);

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
}