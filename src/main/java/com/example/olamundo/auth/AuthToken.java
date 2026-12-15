package com.example.olamundo.auth;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** Token de uso único (redefinição de senha ou verificação de e-mail); só o hash é guardado. */
@Document("auth_tokens")
public record AuthToken(
		@Id String id,
		String userId,
		String email,
		String purpose,
		String tokenHash,
		Instant createdAt,
		Instant expiresAt,
		Instant usedAt) {
}
