package org.clueapi.model;

public record ClueDto(
    String id,
    String question,
    String answer,
    String clueValue,
    String round,
    String gameDate,
    String canonicalTopic,
    String category
) {}
