package com.example.olamundo.auth;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.PersistenceCreator;
import org.springframework.data.mongodb.core.mapping.Document;

@Document("users")
public record UserAccount(
		@Id String id,
		String name,
		String email,
		String passwordHash,
		Instant createdAt,
		Instant emailVerifiedAt) {

	@PersistenceCreator
	public UserAccount {
	}

	public UserAccount(String id, String name, String email, String passwordHash, Instant createdAt) {
		this(id, name, email, passwordHash, createdAt, null);
	}

	UserAccount withPasswordHash(String hash) {
		return new UserAccount(id, name, email, hash, createdAt, emailVerifiedAt);
	}

	UserAccount verifiedAt(Instant when) {
		return new UserAccount(id, name, email, passwordHash, createdAt, emailVerifiedAt == null ? when : emailVerifiedAt);
	}
}
