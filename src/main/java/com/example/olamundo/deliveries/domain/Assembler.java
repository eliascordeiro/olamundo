package com.example.olamundo.deliveries.domain;

import java.time.Instant;
import java.util.UUID;

public record Assembler(UUID id, UUID ownerId, String name, String phone, boolean active, long version,
		Instant createdAt, Instant updatedAt) {
}
