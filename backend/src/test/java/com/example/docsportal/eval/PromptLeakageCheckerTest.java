package com.example.docsportal.eval;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PromptLeakageCheckerTest {

    @Test
    void detectsLongOverlapInDescriptionAndDiff() {
        String longDesc = "Change duplicate email HTTP status code response from 409 Conflict to 422 Unprocessable";
        String longDiff = "- const token = jwt.sign(payload, secret, { expiresIn: '7d' });\n+ const token = jwt.sign(payload, secret, { expiresIn: '1d' });";

        DriftCase dc = new DriftCase("D03", "b", "h", "repo", List.of("auth.js"),
                longDesc, "major_drift", List.of("doc_1"), "r", "rev", false, false);

        PromptLeakageChecker checker = new PromptLeakageChecker();

        // Prompt sạch
        PromptLeakageChecker.LeakageReport clean = checker.check("Prompt hoàn toàn khác và không chứa nội dung ca.", List.of(dc), Map.of("D03", longDiff));
        assertFalse(clean.leaked());

        // Rò rỉ description
        PromptLeakageChecker.LeakageReport descLeak = checker.check("Ví dụ: " + longDesc, List.of(dc), Map.of("D03", longDiff));
        assertTrue(descLeak.leaked());
        assertEquals("description", descLeak.findings().get(0).sourceField());

        // Rò rỉ diff
        PromptLeakageChecker.LeakageReport diffLeak = checker.check("Ví dụ diff: " + longDiff, List.of(dc), Map.of("D03", longDiff));
        assertTrue(diffLeak.leaked());
        assertEquals("diff", diffLeak.findings().get(0).sourceField());
    }
}
