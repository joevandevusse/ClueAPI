package org.clueapi.model;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.UUID;

/** One graded clue. Only canonicalTopic and passed are always required; a batch also needs clientUuid. */
public record StatEntry(
    @JsonProperty("canonicalTopic")   String canonicalTopic,
    @JsonProperty("passed")           Boolean passed,
    @JsonProperty("clueId")           String clueId,
    @JsonProperty("jeopardyCategory") String jeopardyCategory,
    @JsonProperty("responseMs")       Integer responseMs,
    @JsonProperty("source")           String source,       // "web" (default) or "android"
    @JsonProperty("clientUuid")       UUID clientUuid,     // a repeat is ignored
    @JsonProperty("recordedAt")       Long recordedAt      // epoch milliseconds; default now
) {}
