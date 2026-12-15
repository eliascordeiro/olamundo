package com.example.olamundo.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;

import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.data.domain.Sort.Direction;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

@Service
public class AuthTokenService {
	public static final String RESET = "RESET_PASSWORD";
	public static final String VERIFY = "VERIFY_EMAIL";
	private final MongoTemplate mongo;
	private final SecureRandom random = new SecureRandom();
	private final Clock clock = Clock.systemUTC();

	public AuthTokenService(MongoTemplate mongo) {
		this.mongo = mongo;
	}

	@Bean
	ApplicationRunner authTokenIndexes(MongoTemplate template) {
		return args -> {
			var ops = template.indexOps(AuthToken.class);
			ops.createIndex(new Index().on("expiresAt", Direction.ASC).expire(Duration.ofDays(1)));
			ops.createIndex(new Index().on("tokenHash", Direction.ASC).unique());
		};
	}

	/** Emite um novo token e invalida os anteriores ainda abertos do mesmo tipo e usuário. */
	public String issue(String userId, String email, String purpose, Duration ttl) {
		Instant now = clock.instant();
		mongo.updateMulti(Query.query(Criteria.where("userId").is(userId).and("purpose").is(purpose)
				.and("usedAt").is(null)), Update.update("usedAt", now), AuthToken.class);
		byte[] bytes = new byte[32];
		random.nextBytes(bytes);
		String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
		mongo.insert(new AuthToken(null, userId, email, purpose, hash(raw), now, now.plus(ttl), null));
		return raw;
	}

	/** Consome o token de forma atômica: só um pedido consegue usá-lo. */
	public Optional<AuthToken> consume(String raw, String purpose) {
		if (raw == null || raw.isBlank() || raw.length() > 100) {
			return Optional.empty();
		}
		Instant now = clock.instant();
		return Optional.ofNullable(mongo.findAndModify(
				Query.query(Criteria.where("tokenHash").is(hash(raw)).and("purpose").is(purpose)
						.and("usedAt").is(null).and("expiresAt").gt(now)),
				Update.update("usedAt", now), FindAndModifyOptions.options().returnNew(false), AuthToken.class));
	}

	public boolean issuedRecently(String userId, String purpose, Duration window) {
		return mongo.exists(Query.query(Criteria.where("userId").is(userId).and("purpose").is(purpose)
				.and("createdAt").gt(clock.instant().minus(window))), AuthToken.class);
	}

	static String hash(String raw) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
					.digest(raw.getBytes(StandardCharsets.UTF_8)));
		} catch (NoSuchAlgorithmException exception) {
			throw new IllegalStateException(exception);
		}
	}
}
