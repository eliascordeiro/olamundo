package com.example.olamundo.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Pattern;

import com.example.olamundo.MongoIntegrationTest;
import com.example.olamundo.mail.MailSender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.security.crypto.password.PasswordEncoder;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AccountRecoveryIntegrationTests extends MongoIntegrationTest {
	record Sent(String to, String subject, String text) {
	}

	static final List<Sent> OUTBOX = new CopyOnWriteArrayList<>();

	@TestConfiguration
	static class Config {
		@Bean
		@Primary
		MailSender recordingMailSender() {
			return (to, subject, html, text) -> OUTBOX.add(new Sent(to, subject, text));
		}
	}

	@LocalServerPort int port;
	@Autowired ObjectMapper json;
	@Autowired UserAccountRepository users;
	@Autowired MongoTemplate mongo;
	@Autowired PasswordEncoder encoder;

	private final String email = "rec-" + UUID.randomUUID() + "@example.com";
	private final String password = "an-exclusive-passphrase";
	private final String newPassword = "another-exclusive-phrase";
	private final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
	private final HttpClient client = HttpClient.newBuilder().cookieHandler(cookies).build();

	@BeforeEach
	void clear() {
		OUTBOX.clear();
	}

	@AfterEach
	void cleanup() {
		users.findByEmail(email).ifPresent(account -> {
			mongo.remove(Query.query(Criteria.where("userId").is(account.id())), AuthToken.class);
			users.delete(account);
		});
	}

	@Test
	void registrationSendsVerificationLinkThatConfirmsTheEmailOnce() throws Exception {
		register();
		assertThat(users.findByEmail(email).orElseThrow().emailVerifiedAt()).isNull();
		assertThat(OUTBOX).hasSize(1);
		assertThat(OUTBOX.get(0).to()).isEqualTo(email);
		String token = tokenIn(OUTBOX.get(0), "verificar");
		assertThat(token).isNotBlank();
		assertThat(mongo.findAll(AuthToken.class)).noneMatch(stored -> stored.tokenHash().equals(token));

		assertThat(post("/api/auth/email/verify", Map.of("token", "invalido")).statusCode()).isEqualTo(400);
		assertThat(post("/api/auth/email/verify", Map.of("token", token)).statusCode()).isEqualTo(204);
		assertThat(users.findByEmail(email).orElseThrow().emailVerifiedAt()).isNotNull();
		assertThat(post("/api/auth/email/verify", Map.of("token", token)).statusCode()).isEqualTo(400);

		assertThat(post("/api/auth/login", Map.of("email", email, "password", password)).statusCode()).isEqualTo(200);
		assertThat(get("/api/auth/me").body()).contains("\"emailVerified\":true");
	}

	@Test
	void unverifiedUserCanResendButOnlyAfterTheCooldown() throws Exception {
		register();
		post("/api/auth/login", Map.of("email", email, "password", password));
		assertThat(get("/api/auth/me").body()).contains("\"emailVerified\":false");
		assertThat(post("/api/auth/email/resend", Map.of()).statusCode()).isEqualTo(429);
		assertThat(OUTBOX).hasSize(1);
	}

	@Test
	void passwordResetWorksOnceReplacesThePasswordAndEndsOtherSessions() throws Exception {
		register();
		assertThat(post("/api/auth/login", Map.of("email", email, "password", password)).statusCode()).isEqualTo(200);
		assertThat(get("/api/auth/me").statusCode()).isEqualTo(200);
		OUTBOX.clear();

		var other = new Browser();
		assertThat(other.post("/api/auth/password/forgot", Map.of("email", email)).statusCode()).isEqualTo(202);
		assertThat(OUTBOX).hasSize(1);
		assertThat(OUTBOX.get(0).text()).doesNotContain(password);
		String token = tokenIn(OUTBOX.get(0), "redefinir");

		assertThat(other.post("/api/auth/password/reset", Map.of("token", token, "password", "curta")).statusCode())
				.isEqualTo(400);
		assertThat(other.post("/api/auth/password/reset", Map.of("token", token, "password", newPassword)).statusCode())
				.isEqualTo(204);
		assertThat(other.post("/api/auth/password/reset", Map.of("token", token, "password", "yet-another-phrase"))
				.statusCode()).isEqualTo(400);

		var account = users.findByEmail(email).orElseThrow();
		assertThat(encoder.matches(newPassword, account.passwordHash())).isTrue();
		assertThat(account.emailVerifiedAt()).isNotNull();
		assertThat(get("/api/auth/me").statusCode()).isEqualTo(401);
		assertThat(other.post("/api/auth/login", Map.of("email", email, "password", password)).statusCode())
				.isEqualTo(401);
		assertThat(other.post("/api/auth/login", Map.of("email", email, "password", newPassword)).statusCode())
				.isEqualTo(200);
	}

	@Test
	void forgotPasswordAnswersTheSameForUnknownEmailsAndThrottlesRepeats() throws Exception {
		register();
		OUTBOX.clear();
		var unknown = post("/api/auth/password/forgot", Map.of("email", "nobody-" + UUID.randomUUID() + "@example.com"));
		var known = post("/api/auth/password/forgot", Map.of("email", email));
		assertThat(unknown.statusCode()).isEqualTo(202);
		assertThat(known.statusCode()).isEqualTo(202);
		assertThat(unknown.body()).isEqualTo(known.body());
		assertThat(OUTBOX).hasSize(1);
		assertThat(post("/api/auth/password/forgot", Map.of("email", email)).statusCode()).isEqualTo(202);
		assertThat(OUTBOX).hasSize(1);
	}

	private String tokenIn(Sent sent, String param) {
		var matcher = Pattern.compile("https://app\\.test/\\?" + param + "=([A-Za-z0-9_-]+)").matcher(sent.text());
		assertThat(matcher.find()).as("link in e-mail").isTrue();
		return matcher.group(1);
	}

	private void register() throws Exception {
		assertThat(post("/api/auth/register", Map.of("name", "Test User", "email", email, "password", password))
				.statusCode()).isEqualTo(201);
	}

	private HttpResponse<String> get(String path) throws Exception {
		return client.send(HttpRequest.newBuilder(uri(path)).GET().build(), HttpResponse.BodyHandlers.ofString());
	}

	private HttpResponse<String> post(String path, Map<String, String> body) throws Exception {
		return new Browser(client).post(path, body);
	}

	private URI uri(String path) {
		return URI.create("http://localhost:" + port + path);
	}

	private class Browser {
		final HttpClient http;

		Browser() {
			this(HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build());
		}

		Browser(HttpClient http) {
			this.http = http;
		}

		HttpResponse<String> post(String path, Map<String, String> body) throws Exception {
			var csrf = json.readTree(http.send(HttpRequest.newBuilder(uri("/api/auth/csrf")).GET().build(),
					HttpResponse.BodyHandlers.ofString()).body()).get("token").asText();
			return http.send(HttpRequest.newBuilder(uri(path)).header("Content-Type", "application/json")
					.header("X-CSRF-TOKEN", csrf)
					.POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build(),
					HttpResponse.BodyHandlers.ofString());
		}
	}
}
