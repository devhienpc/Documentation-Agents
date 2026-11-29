package com.example.docsportal.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * DTO biểu diễn một cặp thông số kỹ thuật (key-value) gắn với tài liệu.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SpecItem(
        @JsonProperty("key") String key,
        @JsonProperty("value") String value
) {
}
