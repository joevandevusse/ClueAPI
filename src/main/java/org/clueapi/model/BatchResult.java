package org.clueapi.model;

import java.util.List;
import java.util.UUID;

/** The results that are now stored, whether from this request or an earlier one. */
public record BatchResult(List<UUID> accepted) {}
