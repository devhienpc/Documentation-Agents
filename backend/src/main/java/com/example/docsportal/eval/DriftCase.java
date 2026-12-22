package com.example.docsportal.eval;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record DriftCase(
        @JsonProperty("case_id") String caseId,
        @JsonProperty("base_sha") String baseSha,
        @JsonProperty("case_sha") String caseSha,
        @JsonProperty("fork_repo") String forkRepo,
        @JsonProperty("changed_files") List<String> changedFiles,
        @JsonProperty("description") String description,
        @JsonProperty("label") String label,
        @JsonProperty("expected_affected_doc_ids")
        List<String> expectedAffectedDocIds,
        @JsonProperty("reason") String reason,

        @JsonProperty("labeled_by")
        @JsonDeserialize(using = LabeledByDeserializer.class)
        String labeledBy,

        @JsonProperty("ambiguous") boolean ambiguous,
        @JsonProperty("sample") boolean sample
) {
    public DriftCase {
        changedFiles = changedFiles != null
                ? List.copyOf(changedFiles) : List.of();

        expectedAffectedDocIds = expectedAffectedDocIds != null
                ? List.copyOf(expectedAffectedDocIds) : List.of();
    }

    public static class LabeledByDeserializer
            extends JsonDeserializer<String> {

        @Override
        public String deserialize(
                JsonParser parser,
                DeserializationContext context
        ) throws IOException {

            JsonNode node = parser.getCodec().readTree(parser);

            if (node.isNull()) {
                return null;
            }

            if (node.isTextual()) {
                return node.asText();
            }

            if (node.isArray()) {
                List<String> reviewers = new ArrayList<>();

                for (JsonNode item : node) {
                    if (!item.isTextual()) {
                        throw new IOException(
                                "Invalid labeled_by item"
                        );
                    }

                    reviewers.add(item.asText());
                }

                return String.join(", ", reviewers);
            }

            throw new IOException("Invalid labeled_by format");
        }
    }
}